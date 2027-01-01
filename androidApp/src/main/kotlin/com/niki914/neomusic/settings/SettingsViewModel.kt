package com.niki914.neomusic.settings

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.model.AudioQuality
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
    private val dispatchAccount: (AccountIntent) -> Unit,
    private val dispatchMusic: (MusicIntent) -> Unit,
    private val setVolumeBalanceRequest: (Boolean) -> Unit,
    scope: CoroutineScope,
) : ViewModel() {

    constructor(
        accountStore: NeteaseAccountStore,
        musicStore: NeteaseMusicStore,
        playbackPreferencesStore: PlaybackPreferencesStore,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        accountStateFlow = accountStore.state,
        musicStateFlow = musicStore.state,
        volumeBalanceFlow = playbackPreferencesStore.volumeBalance,
        dispatchAccount = { accountStore.dispatch(it) },
        dispatchMusic = { musicStore.dispatch(it) },
        setVolumeBalanceRequest = { playbackPreferencesStore.setVolumeBalance(it) },
        scope = scope,
    )

    private val _uiState = MutableStateFlow(project(accountStateFlow.value, musicStateFlow.value, volumeBalanceFlow.value))
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            combine(accountStateFlow, musicStateFlow, volumeBalanceFlow) { account, music, volumeBalance ->
                project(account, music, volumeBalance)
            }.collect { _uiState.value = it }
        }
    }

    fun setWifiQuality(quality: AudioQuality) =
        dispatchMusic(MusicIntent.SetWifiQuality(quality.toDomainAudioQuality()))

    fun setCellularQuality(quality: AudioQuality) =
        dispatchMusic(MusicIntent.SetCellularQuality(quality.toDomainAudioQuality()))

    fun logout() = dispatchAccount(AccountIntent.Logout)

    fun setVolumeBalance(enabled: Boolean) = setVolumeBalanceRequest(enabled)

    private fun project(
        account: AccountState,
        music: MusicState,
        volumeBalance: Boolean,
    ) = SettingsUiState(
        session = account.toCirroSession(),
        isLoggingOut = account.isLoggingOut,
        wifiQuality = music.wifiQuality.toUiAudioQuality(),
        cellularQuality = music.cellularQuality.toUiAudioQuality(),
        isCellular = music.isCellular,
        volumeBalance = volumeBalance,
    )
}
