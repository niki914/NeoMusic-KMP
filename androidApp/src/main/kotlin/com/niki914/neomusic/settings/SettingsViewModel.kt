package com.niki914.neomusic.settings

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.AccentColor
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.PlayerUiPreferences
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.PreviousTrackBehavior
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.UserProfile
import com.niki914.neomusic.feature.account.AccountIntent
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.music.MusicIntent
import com.niki914.neomusic.feature.music.MusicState
import com.niki914.neomusic.feature.music.NeteaseMusicStore
import com.niki914.neomusic.mapper.toCirroSession
import com.niki914.neomusic.mapper.toDomainAudioQuality
import com.niki914.neomusic.mapper.toUiAudioQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class SettingsUiState(
    val session: Session = Session.Unknown,
    val isLoggingOut: Boolean = false,
    val wifiQuality: AudioQuality = AudioQuality.LOSSLESS,
    val cellularQuality: AudioQuality = AudioQuality.EXHIGH,
    val isCellular: Boolean = false,
    val volumeBalance: Boolean = false,
    val previousTrackBehavior: PreviousTrackBehavior = PreviousTrackBehavior.RestartCurrent,
) {
    val playbackQuality: AudioQuality
        get() = if (isCellular) cellularQuality else wifiQuality
    val isLoggedIn: Boolean get() = session is Session.LoggedIn
    val profile: UserProfile?
        get() = (session as? Session.LoggedIn)?.profile
}

class SettingsViewModel(
    private val accountStateFlow: StateFlow<AccountState>,
    private val musicStateFlow: StateFlow<MusicState>,
    volumeBalanceFlow: StateFlow<Boolean>,
    previousTrackBehaviorFlow: StateFlow<PreviousTrackBehavior>,
    private val dispatchAccount: (AccountIntent) -> Unit,
    private val dispatchMusic: (MusicIntent) -> Unit,
    private val setVolumeBalanceRequest: (Boolean) -> Unit,
    private val setPreviousTrackBehaviorRequest: (PreviousTrackBehavior) -> Unit,
    private val setAccentColorRequest: (AccentColor) -> Unit,
    private val setDynamicColorEnabledRequest: (Boolean) -> Unit,
    private val setListGradientBlurEnabledRequest: (Boolean) -> Unit,
    private val setPreservePitchEnabledRequest: (Boolean) -> Unit,
    private val setLongPressSpeedEnabledRequest: (Boolean) -> Unit,
    scope: CoroutineScope,
) : ViewModel() {

    constructor(
        accountStore: NeteaseAccountStore,
        musicStore: NeteaseMusicStore,
        playbackPreferencesStore: PlaybackPreferencesStore,
        uiPreferences: PlayerUiPreferences,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        accountStateFlow = accountStore.state,
        musicStateFlow = musicStore.state,
        volumeBalanceFlow = playbackPreferencesStore.volumeBalance,
        previousTrackBehaviorFlow = playbackPreferencesStore.previousTrackBehavior,
        dispatchAccount = { accountStore.dispatch(it) },
        dispatchMusic = { musicStore.dispatch(it) },
        setVolumeBalanceRequest = { playbackPreferencesStore.setVolumeBalance(it) },
        setPreviousTrackBehaviorRequest = { playbackPreferencesStore.setPreviousTrackBehavior(it) },
        setAccentColorRequest = { uiPreferences.setAccentColor(it) },
        setDynamicColorEnabledRequest = { uiPreferences.setDynamicColorEnabled(it) },
        setListGradientBlurEnabledRequest = { uiPreferences.setListGradientBlurEnabled(it) },
        setPreservePitchEnabledRequest = { uiPreferences.setPreservePitchEnabled(it) },
        setLongPressSpeedEnabledRequest = { uiPreferences.setLongPressSpeedEnabled(it) },
        scope = scope,
    )

    private val _uiState = MutableStateFlow(project(accountStateFlow.value, musicStateFlow.value, volumeBalanceFlow.value, previousTrackBehaviorFlow.value))
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            combine(accountStateFlow, musicStateFlow, volumeBalanceFlow, previousTrackBehaviorFlow) { account, music, volumeBalance, previousTrack ->
                project(account, music, volumeBalance, previousTrack)
            }.collect { _uiState.value = it }
        }
    }

    fun setWifiQuality(quality: AudioQuality) =
        dispatchMusic(MusicIntent.SetWifiQuality(quality.toDomainAudioQuality()))

    fun setCellularQuality(quality: AudioQuality) =
        dispatchMusic(MusicIntent.SetCellularQuality(quality.toDomainAudioQuality()))

    fun logout() = dispatchAccount(AccountIntent.Logout)

    fun setVolumeBalance(enabled: Boolean) = setVolumeBalanceRequest(enabled)

    fun setPreviousTrackBehavior(behavior: PreviousTrackBehavior) =
        setPreviousTrackBehaviorRequest(behavior)

    fun setAccentColor(color: AccentColor) = setAccentColorRequest(color)

    fun setDynamicColorEnabled(enabled: Boolean) = setDynamicColorEnabledRequest(enabled)

    fun setListGradientBlurEnabled(enabled: Boolean) = setListGradientBlurEnabledRequest(enabled)

    fun setPreservePitchEnabled(enabled: Boolean) = setPreservePitchEnabledRequest(enabled)

    fun setLongPressSpeedEnabled(enabled: Boolean) = setLongPressSpeedEnabledRequest(enabled)

    private fun project(
        account: AccountState,
        music: MusicState,
        volumeBalance: Boolean,
        previousTrackBehavior: PreviousTrackBehavior,
    ) = SettingsUiState(
        session = account.toCirroSession(),
        isLoggingOut = account.isLoggingOut,
        wifiQuality = music.wifiQuality.toUiAudioQuality(),
        cellularQuality = music.cellularQuality.toUiAudioQuality(),
        isCellular = music.isCellular,
        volumeBalance = volumeBalance,
        previousTrackBehavior = previousTrackBehavior,
    )
}
