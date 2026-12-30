package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PendingPlaybackReport
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackReportAndHistoryStoreTest {

    private class FixedClock(val nowMs: Long) : FeatureClock {
        override fun nowEpochMillis(): Long = nowMs
    }

    private fun makeReport(
        id: String,
        ownerId: Long = 100L,
        recordedAtMs: Long = 1_700_000_000_000L,
        trackId: Long = 42L,
        seconds: Int = 120,
    ): PendingPlaybackReport = PendingPlaybackReport(
        id = id,
        ownerId = ownerId,
        trackId = trackId,
        sourceId = 999L,
        sourceType = PlaybackReportSource.LIST,
        seconds = seconds,
        endReason = PlaybackReportEndReason.PLAY_END,
        downloaded = false,
        wifi = true,
        recordedAtMs = recordedAtMs,
    )

    private fun makeTrack(id: Long = 1L): Track = Track(
        id = id,
        title = "Track $id",
        artist = "Artist $id",
        album = "Album $id",
        artworkUrl = "https://example.com/$id.jpg",
        durationSeconds = 200.0,
    )

    @Test
    fun playbackReportPersistsAcrossRestartPromotesDraftAndDeduplicates() = withTempDirectory { dir ->
        runTest {
            val baseTime = 1_700_000_000_000L
            val fs = platformFileSystem(dir)
            val store = NeteasePlaybackReportStore(fs, FixedClock(baseTime))
            val owner = 100L
            val first = makeReport(id = "r-1", ownerId = owner, recordedAtMs = baseTime, trackId = 10L)
            val draft = makeReport(id = "r-draft", ownerId = owner, recordedAtMs = baseTime, trackId = 20L)

            store.append(first, nowMs = baseTime)
            store.append(first.copy(seconds = 999), nowMs = baseTime)
            store.saveDraft(draft, ownerId = owner, nowMs = baseTime)

            val restarted = NeteasePlaybackReportStore(fs, FixedClock(baseTime + 1000L))
            val withoutDraft = restarted.loadForFlush(owner, promoteDraft = false, nowMs = baseTime + 1000L)
            assertEquals(listOf(first), withoutDraft)

            val withDraft = restarted.loadForFlush(owner, promoteDraft = true, nowMs = baseTime + 1000L)
            assertEquals(listOf(first, draft), withDraft)

            restarted.remove(first.id, owner, nowMs = baseTime + 1000L)
            restarted.remove(draft.id, owner, nowMs = baseTime + 1000L)
            assertNull(fs.stat("pending-$owner.json"))
            assertNull(fs.stat("pending-$owner.json.good"))
        }
    }

    @Test
    fun playbackReportPrunesExpiredEntriesAndDropsOldestOverflow() = withTempDirectory { dir ->
        runTest {
            val nowMs = 1_700_000_000_000L
            val fs = platformFileSystem(dir)
            val store = NeteasePlaybackReportStore(fs, FixedClock(nowMs))
            val owner = 7L

            val expired = makeReport(
                id = "expired",
                ownerId = owner,
                recordedAtMs = nowMs - NeteasePlaybackReportStore.RETENTION_MS - 1L,
            )
            store.append(expired, nowMs = nowMs)
            assertNull(fs.stat("pending-$owner.json"))

            store.saveDraft(expired.copy(id = "expired-draft"), ownerId = owner, nowMs = nowMs)
            assertNull(fs.stat("pending-$owner.json"))

            for (i in 0 until NeteasePlaybackReportStore.MAX_QUEUED_ENTRIES + 5) {
                store.append(
                    makeReport(id = "id-$i", ownerId = owner, recordedAtMs = nowMs, trackId = i.toLong()),
                    nowMs = nowMs,
                )
            }
            val loaded = store.loadForFlush(owner, promoteDraft = false, nowMs = nowMs)
            assertEquals(NeteasePlaybackReportStore.MAX_QUEUED_ENTRIES, loaded.size)
            assertEquals("id-5", loaded.first().id)
            assertEquals("id-${NeteasePlaybackReportStore.MAX_QUEUED_ENTRIES + 4}", loaded.last().id)

            store.removeAll(owner)
            assertNull(fs.stat("pending-$owner.json"))
        }
    }

    @Test
    fun clientRejectedReportErrorClassifierMatchesUpstreamRule() {
        assertTrue(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(400)))
        assertTrue(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(404)))
        assertTrue(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(422)))
        assertTrue(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Server(400)))

        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Server(-460)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(401)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(405)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(408)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(429)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Http(500)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Server(401)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Server(429)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.Network(-1)))
        assertFalse(NeteasePlaybackReportStore.isClientRejectedReportError(DomainError.AuthenticationRequired))
    }

    @Test
    fun dailyHistoryRoundTripsAndRejectsPathTraversal() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val store = DailyHistoryStore(fs)
            val uuid = "123e4567-e89b-42d3-a456-426614174000"
            val dateKey = "2026-12-29"
            val snapshotByUuid = DailySnapshot(date = dateKey, tracks = listOf(makeTrack(1L)), id = uuid)
            val snapshotByDate = DailySnapshot(date = dateKey, tracks = listOf(makeTrack(2L)), id = dateKey)

            store.save(101L, snapshotByUuid)
            store.save(101L, snapshotByDate)

            val restarted = DailyHistoryStore(fs)
            assertEquals(snapshotByUuid, restarted.load(101L, uuid))
            assertEquals(snapshotByDate, restarted.load(101L, dateKey))

            assertFailsWith<IllegalArgumentException> {
                store.save(0L, snapshotByDate)
            }
            assertFailsWith<IllegalArgumentException> {
                store.save(101L, snapshotByDate.copy(id = "../escape"))
            }
            assertFailsWith<IllegalArgumentException> {
                store.save(101L, snapshotByDate.copy(id = "sub/file"))
            }
            assertNull(store.load(0L, dateKey))
            assertNull(store.load(101L, "../escape"))
            assertNull(store.load(101L, "not-a-valid-key"))

            fs.writeTextAtomically("DailyHistory/101/$uuid.json", "{corrupt")
            fs.deleteFile("DailyHistory/101/$uuid.json.good")
            assertNull(restarted.load(101L, uuid))

            restarted.deleteAll(101L)
            assertNull(restarted.load(101L, dateKey))
        }
    }

    @Test
    fun avatarSnapshotEnforcesSizeCapAndOwnerCheck() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val store = AvatarSnapshotStore(fs)
            val owner = UserProfile(userId = 55L, nickname = "Alice", avatarUrl = "https://example.com/a.png")
            val other = UserProfile(userId = 99L, nickname = "Bob", avatarUrl = "https://example.com/b.png")
            val snapshot = AvatarSnapshot(
                userId = 55L,
                avatarUrl = "https://example.com/a.png",
                imageBytes = byteArrayOf(1, 2, 3, 4, 5),
            )

            assertTrue(snapshot.belongsTo(owner))
            assertFalse(snapshot.belongsTo(other))

            assertFalse(store.save(snapshot.copy(imageBytes = ByteArray(0))))
            assertFalse(store.save(snapshot.copy(imageBytes = ByteArray(AvatarSnapshotStore.MAXIMUM_FILE_BYTES))))
            assertNull(store.load())

            assertTrue(store.save(snapshot))
            val restarted = AvatarSnapshotStore(fs)
            val loaded = assertNotNull(restarted.load())
            assertEquals(snapshot, loaded)
            assertEquals(snapshot.hashCode(), loaded.hashCode())
            assertTrue(loaded.belongsTo(owner))

            restarted.clear()
            assertNull(restarted.load())
            assertNull(fs.stat(AvatarSnapshotStore.FILE_NAME))
        }
    }
}
