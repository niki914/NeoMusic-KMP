package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PendingPlaybackReport
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.persistence.AtomicJsonStore
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.PendingPlaybackReportDto
import com.niki914.neomusic.feature.persistence.dto.PlaybackReportEnvelopeDto
import com.niki914.neomusic.feature.persistence.dto.toDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

class NeteasePlaybackReportStore(
    private val fs: PlatformFileSystem,
    private val clock: FeatureClock = SystemFeatureClock,
) {
    private val lockRegistryMutex = Mutex()
    private val ownerMutexes = mutableMapOf<Long, Mutex>()

    @Throws(Exception::class)
    suspend fun loadForFlush(
        ownerId: Long,
        promoteDraft: Boolean = false,
        nowMs: Long = clock.nowEpochMillis(),
    ): List<PendingPlaybackReport> = mutexFor(ownerId).withLock {
        val current = readEnvelope(ownerId)
        val pruned = prune(current, nowMs)
        var envelope = pruned.envelope
        var changed = pruned.changed
        val draft = envelope.draft
        if (promoteDraft && draft != null) {
            val promoted = if (isFresh(draft.recordedAtMs, nowMs) && envelope.pending.none { it.id == draft.id }) {
                trimOverflow(envelope.pending + draft)
            } else {
                envelope.pending
            }
            envelope = PlaybackReportEnvelopeDto(pending = promoted, draft = null)
            changed = true
        }
        if (changed) {
            writeEnvelope(ownerId, envelope)
        }
        envelope.pending.map { it.toDomain() }
    }

    @Throws(Exception::class)
    suspend fun append(
        entry: PendingPlaybackReport,
        nowMs: Long = clock.nowEpochMillis(),
    ) = mutexFor(entry.ownerId).withLock {
        val pruned = prune(readEnvelope(entry.ownerId), nowMs).envelope
        if (!isFresh(entry.recordedAtMs, nowMs)) {
            writeEnvelope(entry.ownerId, pruned)
            return@withLock
        }
        val nextPending = if (pruned.pending.none { it.id == entry.id }) {
            trimOverflow(pruned.pending + entry.toDto())
        } else {
            pruned.pending
        }
        writeEnvelope(entry.ownerId, pruned.copy(pending = nextPending))
    }

    @Throws(Exception::class)
    suspend fun remove(
        id: String,
        ownerId: Long,
        nowMs: Long = clock.nowEpochMillis(),
    ) = mutexFor(ownerId).withLock {
        val current = readEnvelope(ownerId)
        val filtered = current.pending.filterNot { it.id == id }
        val removed = filtered.size != current.pending.size
        val pruned = prune(current.copy(pending = filtered), nowMs)
        if (removed || pruned.changed) {
            writeEnvelope(ownerId, pruned.envelope)
        }
    }

    @Throws(Exception::class)
    suspend fun saveDraft(
        draft: PendingPlaybackReport?,
        ownerId: Long,
        nowMs: Long = clock.nowEpochMillis(),
    ) = mutexFor(ownerId).withLock {
        val pruned = prune(readEnvelope(ownerId), nowMs).envelope
        val nextDraft = draft?.takeIf { isFresh(it.recordedAtMs, nowMs) }?.toDto()
        writeEnvelope(ownerId, pruned.copy(draft = nextDraft))
    }

    @Throws(Exception::class)
    suspend fun removeAll(ownerId: Long) = mutexFor(ownerId).withLock {
        storeFor(ownerId).delete()
    }

    private fun storeFor(ownerId: Long): AtomicJsonStore =
        AtomicJsonStore(fs, "pending-$ownerId.json")

    private suspend fun mutexFor(ownerId: Long): Mutex = lockRegistryMutex.withLock {
        ownerMutexes.getOrPut(ownerId) { Mutex() }
    }

    private fun isFresh(recordedAtMs: Long, nowMs: Long): Boolean =
        nowMs - recordedAtMs <= RETENTION_MS

    private fun prune(envelope: PlaybackReportEnvelopeDto, nowMs: Long): PrunedEnvelope {
        val freshPending = envelope.pending.filter { isFresh(it.recordedAtMs, nowMs) }
        val freshDraft = envelope.draft?.takeIf { isFresh(it.recordedAtMs, nowMs) }
        val changed = freshPending.size != envelope.pending.size || freshDraft != envelope.draft
        return PrunedEnvelope(
            envelope = PlaybackReportEnvelopeDto(pending = freshPending, draft = freshDraft),
            changed = changed,
        )
    }

    private fun trimOverflow(entries: List<PendingPlaybackReportDto>): List<PendingPlaybackReportDto> =
        if (entries.size > MAX_QUEUED_ENTRIES) {
            entries.subList(entries.size - MAX_QUEUED_ENTRIES, entries.size)
        } else {
            entries
        }

    private suspend fun readEnvelope(ownerId: Long): PlaybackReportEnvelopeDto {
        val raw = storeFor(ownerId).readTextWithFallback() ?: return PlaybackReportEnvelopeDto()
        return try {
            FeatureJson.decodeFromString<PlaybackReportEnvelopeDto>(raw)
        } catch (_: SerializationException) {
            PlaybackReportEnvelopeDto()
        } catch (_: IllegalArgumentException) {
            PlaybackReportEnvelopeDto()
        }
    }

    private suspend fun writeEnvelope(ownerId: Long, envelope: PlaybackReportEnvelopeDto) {
        val store = storeFor(ownerId)
        if (envelope.pending.isEmpty() && envelope.draft == null) {
            store.delete()
            return
        }
        store.writeText(FeatureJson.encodeToString(envelope))
    }

    private data class PrunedEnvelope(
        val envelope: PlaybackReportEnvelopeDto,
        val changed: Boolean,
    )

    companion object {
        const val RETENTION_MS: Long = 7L * 24L * 60L * 60L * 1000L
        const val MAX_QUEUED_ENTRIES: Int = 500
        private val RETAINABLE_CLIENT_CODES = setOf(401, 405, 408, 429)

        fun isClientRejectedReportError(error: Throwable): Boolean {
            val code = when (error) {
                is DomainError.Http -> error.statusCode
                is DomainError.Server -> error.code
                else -> return false
            }
            return code in 400..499 && code !in RETAINABLE_CLIENT_CODES
        }
    }
}
