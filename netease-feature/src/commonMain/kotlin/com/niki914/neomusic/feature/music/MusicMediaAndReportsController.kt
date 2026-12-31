package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PendingPlaybackReport
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.feature.cache.NeteasePlaybackReportStore
import com.niki914.neomusic.feature.cache.OnlineAudioCacheStore
import com.niki914.neomusic.feature.cache.OnlineStreamCachePlan
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.infra.UuidGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class MusicMediaAndReportsController(
    private val playbackGateway: PlaybackGateway,
    private val lyricsGateway: LyricsGateway,
    private val persistence: MusicLibraryPersistence,
    private val onlineAudioCacheStore: OnlineAudioCacheStore?,
    private val playbackReportStore: NeteasePlaybackReportStore?,
    private val sessionScope: SessionScope,
    private val clock: FeatureClock,
    private val uuidGenerator: UuidGenerator,
    private val userIdProvider: () -> Long?,
    private val credentialProvider: () -> AuthCredential?,
    private val isOfflineProvider: () -> Boolean,
    private val isCellularProvider: () -> Boolean,
    private val isImmediateCellularProvider: () -> Boolean,
    private val playbackQualityProvider: () -> AudioQuality,
    private val runAuthorized: suspend (suspend (AuthCredential) -> Unit) -> Unit,
    private val onReportError: (Throwable) -> Unit = {},
) {
    private val lyricCache = mutableMapOf<Long, RawLyrics>()
    var playbackReportChain: Job? = null
        private set

    fun reset(into: SessionTaskBag) {
        val reportJob = playbackReportChain
        if (reportJob != null) {
            into.insert("music-playback-reports", reportJob)
            playbackReportChain = null
        }
        lyricCache.clear()
    }

    suspend fun stream(trackId: Long): PlaybackStream {
        val quality = playbackQualityProvider()
        var result: PlaybackStream? = null
        runAuthorized { credential ->
            result = playbackGateway.stream(trackId, quality, credential)
        }
        return result ?: throw DomainError.AuthenticationRequired
    }

    suspend fun accompanimentStream(trackId: Long): PlaybackStream? {
        val quality = playbackQualityProvider()
        var result: PlaybackStream? = null
        runAuthorized { credential ->
            result = playbackGateway.accompanimentStream(trackId, quality, credential)
        }
        return result
    }

    suspend fun cachedStreamFilePath(ownerId: Long, trackId: Long, stream: PlaybackStream): String? =
        onlineAudioCacheStore?.cachedFilePath(ownerId, trackId, stream)

    suspend fun cachedAccompanimentFilePath(ownerId: Long, trackId: Long): String? =
        onlineAudioCacheStore?.cachedAccompanimentFilePath(ownerId, trackId)

    fun streamCacheConfiguration(
        ownerId: Long,
        trackId: Long,
        stream: PlaybackStream,
    ): OnlineStreamCachePlan? = onlineAudioCacheStore?.makeStreamCacheConfiguration(
        ownerId = ownerId,
        trackId = trackId,
        stream = stream,
        isCellular = isImmediateCellularProvider(),
    )

    suspend fun lyrics(trackId: Long): RawLyrics {
        currentCoroutineContext().ensureActive()
        val userId = userIdProvider() ?: throw DomainError.AuthenticationRequired
        lyricCache[trackId]?.let { return it }
        val offline = isOfflineProvider()
        val scope = userId.toString()
        val revision = sessionScope.revision
        var loadedLyrics: RawLyrics? = null
        var needsSave = false
        runAuthorized { credential ->
            val cached = persistence.loadLyrics(scope, trackId)
            currentCoroutineContext().ensureActive()
            val hasCurrentTiming = cached?.timingVersion == RawLyrics.CURRENT_TIMING_VERSION
            if (cached != null && (offline || hasCurrentTiming)) {
                loadedLyrics = cached
                needsSave = false
                return@runAuthorized
            }
            try {
                val fresh = lyricsGateway.fetchRawLyrics(trackId, credential)
                if (fresh.original.isEmpty() && cached != null) {
                    loadedLyrics = cached
                    needsSave = false
                } else {
                    loadedLyrics = fresh
                    needsSave = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DomainError.AuthenticationRequired) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch cached lyrics serve as offline fallback
                currentCoroutineContext().ensureActive()
                if (cached == null) throw error
                loadedLyrics = cached
                needsSave = false
            }
        }
        val result = loadedLyrics ?: throw DomainError.AuthenticationRequired
        lyricCache[trackId] = result
        if (needsSave) {
            persistence.saveLyrics(scope, trackId, result) {
                sessionScope.isCurrent(revision) && userIdProvider() == userId
            }
        }
        return result
    }

    fun recordPlaybackStart(ownerId: String, trackId: Long, sourceId: Long?) {
        if (isOfflineProvider() || trackId <= 0L) return
        val userId = userIdProvider() ?: return
        if (userId.toString() != ownerId) return
        val credential = credentialProvider() ?: return
        enqueuePlaybackReport(ownerId, credential) { activeCredential ->
            playbackGateway.reportPlaybackStart(trackId, sourceId, activeCredential)
        }
    }

    suspend fun recordPlaybackDuration(
        ownerId: String,
        trackId: Long,
        sourceId: Long?,
        sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        seconds: Int,
        endReason: PlaybackReportEndReason = PlaybackReportEndReason.PLAY_END,
        downloaded: Boolean = false,
        recordedAtMs: Long = clock.nowEpochMillis(),
    ) {
        if (trackId <= 0L || seconds <= 0) return
        val userId = userIdProvider() ?: return
        if (userId.toString() != ownerId || credentialProvider() == null) return
        val entry = PendingPlaybackReport(
            id = uuidGenerator.nextUuid(),
            ownerId = userId,
            trackId = trackId,
            sourceId = sourceId,
            sourceType = sourceType,
            seconds = seconds,
            endReason = endReason,
            downloaded = downloaded,
            wifi = !isCellularProvider(),
            recordedAtMs = recordedAtMs,
        )
        playbackReportStore?.append(entry, nowMs = recordedAtMs)
        if (!isOfflineProvider()) {
            flushPendingPlaybackReports(promoteDraft = false, nowMs = recordedAtMs)
        }
    }

    suspend fun savePlaybackReportDraft(
        ownerId: String,
        trackId: Long,
        sourceId: Long?,
        sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        seconds: Int,
        downloaded: Boolean = false,
        recordedAtMs: Long = clock.nowEpochMillis(),
    ) {
        if (trackId <= 0L || seconds <= 0) return
        val userId = userIdProvider() ?: return
        if (userId.toString() != ownerId || credentialProvider() == null) return
        val draft = PendingPlaybackReport(
            id = uuidGenerator.nextUuid(),
            ownerId = userId,
            trackId = trackId,
            sourceId = sourceId,
            sourceType = sourceType,
            seconds = seconds,
            endReason = PlaybackReportEndReason.INTERRUPT,
            downloaded = downloaded,
            wifi = !isCellularProvider(),
            recordedAtMs = recordedAtMs,
        )
        playbackReportStore?.saveDraft(draft, ownerId = userId, nowMs = recordedAtMs)
    }

    suspend fun clearPlaybackReportDraft() {
        val userId = userIdProvider() ?: return
        playbackReportStore?.saveDraft(null, ownerId = userId)
    }

    suspend fun promoteDraftOnActivate(ownerId: Long) {
        playbackReportStore?.loadForFlush(ownerId, promoteDraft = true)
    }

    fun flushPendingPlaybackReports(
        promoteDraft: Boolean = false,
        nowMs: Long = clock.nowEpochMillis(),
    ) {
        if (isOfflineProvider()) return
        val userId = userIdProvider() ?: return
        val credential = credentialProvider() ?: return
        val reportStore = playbackReportStore ?: return
        val revision = sessionScope.revision
        val previous = playbackReportChain
        val job = sessionScope.launchTracked {
            previous?.join()
            if (!sessionScope.isCurrentActive(revision) || isOfflineProvider()) return@launchTracked
            if (userIdProvider() != userId || credentialProvider() != credential) return@launchTracked
            val entries = reportStore.loadForFlush(userId, promoteDraft = promoteDraft, nowMs = nowMs)
            for (entry in entries) {
                if (!sessionScope.isCurrentActive(revision) || isOfflineProvider()) break
                if (userIdProvider() != userId || credentialProvider() != credential) break
                try {
                    playbackGateway.reportPlaybackDuration(
                        trackId = entry.trackId,
                        sourceId = entry.sourceId,
                        sourceType = entry.sourceType,
                        seconds = entry.seconds,
                        endReason = entry.endReason,
                        downloaded = entry.downloaded,
                        wifi = entry.wifi,
                        credential = credential,
                    )
                    reportStore.remove(entry.id, userId, nowMs)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) { // githooks:ignore bare-catch client-rejected reports drop; others retain
                    onReportError(error)
                    if (NeteasePlaybackReportStore.isClientRejectedReportError(error)) {
                        reportStore.remove(entry.id, userId, nowMs)
                        continue
                    }
                    break
                }
            }
        }
        playbackReportChain = job
    }

    suspend fun flushPendingPlaybackReportsBeforeLogout(whileCurrent: () -> Boolean) {
        if (isOfflineProvider()) return
        val userId = userIdProvider() ?: return
        val credential = credentialProvider() ?: return
        val reportStore = playbackReportStore ?: return
        val entries = reportStore.loadForFlush(userId, promoteDraft = true)
        if (entries.isEmpty()) return
        playbackReportChain?.join()
        if (!whileCurrent() || isOfflineProvider()) return
        currentCoroutineContext().ensureActive()
        val remaining = reportStore.loadForFlush(userId, promoteDraft = false)
        for (entry in remaining) {
            if (!whileCurrent() || isOfflineProvider()) break
            currentCoroutineContext().ensureActive()
            try {
                playbackGateway.reportPlaybackDuration(
                    trackId = entry.trackId,
                    sourceId = entry.sourceId,
                    sourceType = entry.sourceType,
                    seconds = entry.seconds,
                    endReason = entry.endReason,
                    downloaded = entry.downloaded,
                    wifi = entry.wifi,
                    credential = credential,
                )
                reportStore.remove(entry.id, userId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch client-rejected reports drop; others retain
                onReportError(error)
                if (NeteasePlaybackReportStore.isClientRejectedReportError(error)) {
                    reportStore.remove(entry.id, userId)
                    continue
                }
                break
            }
        }
    }

    suspend fun awaitPlaybackReports() {
        playbackReportChain?.join()
    }

    private fun enqueuePlaybackReport(
        ownerId: String,
        credential: AuthCredential,
        operation: suspend (AuthCredential) -> Unit,
    ) {
        val revision = sessionScope.revision
        val previous = playbackReportChain
        val job = sessionScope.launchTracked {
            previous?.join()
            if (!sessionScope.isCurrentActive(revision) || isOfflineProvider()) return@launchTracked
            if (userIdProvider()?.toString() != ownerId || credentialProvider() != credential) return@launchTracked
            try {
                operation(credential)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch playback start telemetry is fire-and-forget
                onReportError(error)
            }
        }
        playbackReportChain = job
    }
}
