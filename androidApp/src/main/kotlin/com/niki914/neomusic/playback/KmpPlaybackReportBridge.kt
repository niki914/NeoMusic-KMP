package com.niki914.neomusic.playback

import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.feature.music.MusicIntent
import com.niki914.neomusic.feature.music.NeteaseMusicStore

class KmpPlaybackReportBridge(private val musicStore: NeteaseMusicStore) {

    internal fun onStarted(snapshot: ListeningSnapshot) {
        musicStore.dispatch(
            MusicIntent.RecordPlaybackStart(
                ownerId = snapshot.track.userId.toString(),
                trackId = snapshot.track.songId,
                sourceId = snapshot.track.sourceId.toLongOrNull()?.takeIf { it > 0L },
            ),
        )
    }

    internal fun onFinished(snapshot: ListeningSnapshot, end: ListeningEnd, errorCode: Int) {
        val seconds = (snapshot.realTimeMs / 1000L).toInt()
        if (seconds > 0) {
            musicStore.dispatch(
                MusicIntent.RecordPlaybackDuration(
                    ownerId = snapshot.track.userId.toString(),
                    trackId = snapshot.track.songId,
                    sourceId = snapshot.track.sourceId.toLongOrNull()?.takeIf { it > 0L },
                    sourceType = reportSource(snapshot),
                    seconds = seconds,
                    endReason = when (end) {
                        ListeningEnd.Natural -> PlaybackReportEndReason.PLAY_END
                        ListeningEnd.User -> PlaybackReportEndReason.UI
                        ListeningEnd.Interrupted, ListeningEnd.Error -> PlaybackReportEndReason.INTERRUPT
                    },
                    downloaded = false,
                ),
            )
        }
        musicStore.dispatch(MusicIntent.ClearPlaybackReportDraft)
    }

    internal fun onCheckpoint(snapshot: ListeningSnapshot?) {
        if (snapshot == null) {
            musicStore.dispatch(MusicIntent.ClearPlaybackReportDraft)
            return
        }
        val seconds = (snapshot.realTimeMs / 1000L).toInt()
        if (seconds > 0) {
            musicStore.dispatch(
                MusicIntent.SavePlaybackReportDraft(
                    ownerId = snapshot.track.userId.toString(),
                    trackId = snapshot.track.songId,
                    sourceId = snapshot.track.sourceId.toLongOrNull()?.takeIf { it > 0L },
                    sourceType = reportSource(snapshot),
                    seconds = seconds,
                    downloaded = false,
                ),
            )
        }
    }

    private fun reportSource(snapshot: ListeningSnapshot): PlaybackReportSource =
        if (snapshot.track.source == "album") PlaybackReportSource.ALBUM else PlaybackReportSource.LIST
}
