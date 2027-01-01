package com.niki914.neomusic.data

import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.PreviousTrackBehavior
import com.niki914.neomusic.feature.music.MusicState
import com.niki914.neomusic.mapper.toUiAudioQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class PlaybackPreferencesStore(
    private val musicState: StateFlow<MusicState>,
    scope: CoroutineScope,
) {
    val effectiveQuality: StateFlow<AudioQuality> = musicState
        .map { it.playbackQuality.toUiAudioQuality() }
        .stateIn(scope, SharingStarted.Eagerly, musicState.value.playbackQuality.toUiAudioQuality())

    private val _volumeBalance = MutableStateFlow(false)
    val volumeBalance: StateFlow<Boolean> = _volumeBalance.asStateFlow()

    private val _previousTrackBehavior = MutableStateFlow(PreviousTrackBehavior.RestartCurrent)
    val previousTrackBehavior: StateFlow<PreviousTrackBehavior> = _previousTrackBehavior.asStateFlow()

    val resolvedAudioQuality = ResolvedAudioQualityState()
    val resolved: StateFlow<Map<String, ResolvedAudioQuality>> = resolvedAudioQuality.resolved

    fun currentQuality(): AudioQuality = musicState.value.playbackQuality.toUiAudioQuality()

    fun setVolumeBalance(enabled: Boolean) {
        if (_volumeBalance.value == enabled) return
        _volumeBalance.value = enabled
    }

    fun setPreviousTrackBehavior(behavior: PreviousTrackBehavior) {
        if (_previousTrackBehavior.value == behavior) return
        _previousTrackBehavior.value = behavior
    }

    fun reportResolved(key: String, songId: Long, level: String, requestedQuality: AudioQuality? = null) =
        resolvedAudioQuality.report(key, songId, level, requestedQuality)

    fun retainResolved(keys: Set<String>) = resolvedAudioQuality.retain(keys)

    fun restorePlaybackQuality(snapshot: PlaybackSnapshot) {
        val entry = snapshot.queue.entries.getOrNull(snapshot.queue.currentIndex) ?: return
        val quality = snapshot.resolvedAudioQuality ?: return
        resolvedAudioQuality.restore("${entry.song.id}@${entry.uid}", quality)
    }
}
