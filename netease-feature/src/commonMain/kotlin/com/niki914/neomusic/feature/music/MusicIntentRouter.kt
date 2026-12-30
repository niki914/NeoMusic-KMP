package com.niki914.neomusic.feature.music

internal suspend fun NeteaseMusicStore.routeMusicIntent(
    intent: MusicIntent,
    launchIntent: (suspend () -> Unit) -> Unit,
) {
    when (intent) {
        is MusicIntent.Activate -> launchIntent {
            activateMusic(intent.session, intent.refresh, intent.preservePriorOwnerDiskState)
        }
        is MusicIntent.Invalidate -> launchIntent { invalidate(intent.preserveDiskState) }
        is MusicIntent.PurgeDiskState -> purgeDiskState(intent.ownerId)
        MusicIntent.LoadPreferences -> loadPreferences()
        is MusicIntent.SetWifiQuality -> setWifiQuality(intent.quality)
        is MusicIntent.SetCellularQuality -> setCellularQuality(intent.quality)
        is MusicIntent.ApplyNetworkPath -> applyMonitoredNetworkPath(intent.isOffline, intent.isCellular)
        is MusicIntent.Refresh -> launchIntent { refresh(intent.force) }
        is MusicIntent.LoadPlaylist -> launchIntent { loadPlaylist(intent.id, intent.force) }
        is MusicIntent.LoadMorePlaylist -> launchIntent { loadMorePlaylist(intent.id) }
        is MusicIntent.CompletePlaylist -> launchIntent { completePlaylist(intent.id) }
        is MusicIntent.LoadFavorites -> launchIntent { loadFavorites(intent.force) }
        is MusicIntent.SetLiked -> launchIntent { setLiked(intent.trackId, intent.liked, intent.track) }
        is MusicIntent.SetPlaylistSubscribed -> launchIntent {
            setPlaylistSubscribed(intent.id, intent.subscribed)
        }
        is MusicIntent.RecordPlaybackStart -> recordPlaybackStart(intent.ownerId, intent.trackId, intent.sourceId)
        is MusicIntent.RecordPlaybackDuration -> recordPlaybackDuration(
            ownerId = intent.ownerId,
            trackId = intent.trackId,
            sourceId = intent.sourceId,
            sourceType = intent.sourceType,
            seconds = intent.seconds,
            endReason = intent.endReason,
            downloaded = intent.downloaded,
        )
        is MusicIntent.SavePlaybackReportDraft -> savePlaybackReportDraft(
            ownerId = intent.ownerId,
            trackId = intent.trackId,
            sourceId = intent.sourceId,
            sourceType = intent.sourceType,
            seconds = intent.seconds,
            downloaded = intent.downloaded,
        )
        MusicIntent.ClearPlaybackReportDraft -> clearPlaybackReportDraft()
        is MusicIntent.FlushPlaybackReports -> flushPendingPlaybackReports(intent.promoteDraft)
    }
}
