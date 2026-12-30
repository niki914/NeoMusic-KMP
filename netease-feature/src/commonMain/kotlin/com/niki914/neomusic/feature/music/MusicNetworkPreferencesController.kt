package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.feature.infra.NetworkPathMonitor
import com.niki914.neomusic.feature.persistence.FeaturePreferenceKeys
import com.niki914.neomusic.feature.persistence.KeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class MusicNetworkPreferencesController(
    private val preferences: KeyValueStore,
    private val scope: CoroutineScope,
    networkPathMonitor: NetworkPathMonitor?,
    private val networkTypeDebounceMs: Long,
    private val stateProvider: () -> MusicState,
    private val updateState: (MusicState.() -> MusicState) -> Unit,
    private val emitEffect: (MusicEffect) -> Unit,
    private val onCameOnline: () -> Unit,
) {
    private var hasResolvedInitialNetworkType = false
    private var pendingNetworkTypeJob: Job? = null
    private var pendingNetworkIsCellular: Boolean? = null

    private val networkMonitorJob: Job? = networkPathMonitor?.let { monitor ->
        scope.launch {
            monitor.state.collect { path ->
                applyMonitoredNetworkPath(
                    isOffline = path.isOffline,
                    isCellular = if (path.isOffline) null else path.isCellular,
                )
            }
        }
    }

    fun close() {
        pendingNetworkTypeJob?.cancel()
        networkMonitorJob?.cancel()
    }

    suspend fun loadPreferences() {
        val wifi = parseQuality(preferences.getString(FeaturePreferenceKeys.QUALITY_WIFI), AudioQuality.LOSSLESS)
        val cellular = parseQuality(preferences.getString(FeaturePreferenceKeys.QUALITY_CELLULAR), AudioQuality.HIGH)
        updateState { copy(wifiQuality = wifi, cellularQuality = cellular) }
    }

    suspend fun setWifiQuality(quality: AudioQuality) {
        val previous = stateProvider().wifiQuality
        preferences.putString(FeaturePreferenceKeys.QUALITY_WIFI, quality.wireValue)
        updateState { copy(wifiQuality = quality) }
        if (!stateProvider().isCellular && quality != previous) {
            emitEffect(MusicEffect.QualityChanged(quality))
        }
    }

    suspend fun setCellularQuality(quality: AudioQuality) {
        val previous = stateProvider().cellularQuality
        preferences.putString(FeaturePreferenceKeys.QUALITY_CELLULAR, quality.wireValue)
        updateState { copy(cellularQuality = quality) }
        if (stateProvider().isCellular && quality != previous) {
            emitEffect(MusicEffect.QualityChanged(quality))
        }
    }

    fun applyMonitoredNetworkPath(isOffline: Boolean, isCellular: Boolean?) {
        updateOfflineStatus(isOffline)
        if (isOffline || isCellular == null) {
            pendingNetworkTypeJob?.cancel()
            pendingNetworkTypeJob = null
            pendingNetworkIsCellular = null
            return
        }
        updateState { copy(isImmediateCellular = isCellular) }
        if (!hasResolvedInitialNetworkType) {
            updateNetworkType(isCellular)
            return
        }
        if (isCellular == stateProvider().isCellular) {
            pendingNetworkTypeJob?.cancel()
            pendingNetworkTypeJob = null
            pendingNetworkIsCellular = null
            return
        }
        if (pendingNetworkIsCellular == isCellular && pendingNetworkTypeJob != null) return
        pendingNetworkTypeJob?.cancel()
        pendingNetworkIsCellular = isCellular
        if (networkTypeDebounceMs <= 0L) {
            updateNetworkType(isCellular)
            return
        }
        val debounceMs = networkTypeDebounceMs
        pendingNetworkTypeJob = scope.launch {
            delay(debounceMs)
            if (!stateProvider().isOffline && pendingNetworkIsCellular == isCellular) {
                updateNetworkType(isCellular)
            }
        }
    }

    private fun updateOfflineStatus(offline: Boolean) {
        if (stateProvider().isOffline == offline) return
        val cameOnline = stateProvider().isOffline && !offline
        updateState { copy(isOffline = offline) }
        if (cameOnline) onCameOnline()
    }

    private fun updateNetworkType(cellular: Boolean) {
        pendingNetworkTypeJob?.cancel()
        pendingNetworkTypeJob = null
        pendingNetworkIsCellular = null
        hasResolvedInitialNetworkType = true
        val wasCellular = stateProvider().isCellular
        updateState { copy(isImmediateCellular = cellular, isCellular = cellular) }
        if (wasCellular != cellular) {
            emitEffect(MusicEffect.NetworkQualityChanged(cellular))
        }
    }

    private companion object {
        fun parseQuality(raw: String?, default: AudioQuality): AudioQuality =
            AudioQuality.entries.firstOrNull { it.wireValue == raw } ?: default
    }
}
