package com.niki914.neomusic.playback

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.music.MusicIntent
import com.niki914.neomusic.feature.music.MusicState
import com.niki914.neomusic.feature.music.NeteaseMusicStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

data class PlayerLikeUiState(
    val songId: Long? = null,
    val liked: Boolean? = null,
    val busy: Boolean = false,
)

class PlayerLikeViewModel(
    private val musicState: StateFlow<MusicState>,
    private val accountState: StateFlow<AccountState>,
    private val playbackState: StateFlow<PlaybackState>,
    private val dispatchMusic: (MusicIntent) -> Unit,
    scope: CoroutineScope,
) : ViewModel() {

    constructor(
        musicStore: NeteaseMusicStore,
        accountStore: NeteaseAccountStore,
        connection: PlaybackConnection,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        musicState = musicStore.state,
        accountState = accountStore.state,
        playbackState = connection.state,
        dispatchMusic = { musicStore.dispatch(it) },
        scope = scope,
    )

    private val _state = MutableStateFlow(PlayerLikeUiState())
    val state: StateFlow<PlayerLikeUiState> = _state.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private val _authRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val authRequired: SharedFlow<Unit> = _authRequired.asSharedFlow()

    private data class PendingWrite(val songId: Long, val userId: Long, val liked: Boolean)

    private val pendingWrite = MutableStateFlow<PendingWrite?>(null)

    init {
        scope.launch {
            combine(
                playbackState.map { it.song?.id }.distinctUntilChanged(),
                musicState,
                accountState,
                pendingWrite,
            ) { songId, music, account, pending ->
                val uid = account.profile?.userId?.takeIf { it > 0L }
                val storeLiked: Boolean? = when {
                    songId == null || uid == null -> null
                    music.userId != null && music.userId != uid -> null
                    songId in music.likedIds -> true
                    music.hasCompleteLikes -> false
                    else -> null
                }
                val write = pending?.takeIf { it.songId == songId && it.userId == uid }
                if (write != null && storeLiked == write.liked) {
                    pendingWrite.value = null
                }
                val likedUnknown = songId != null && uid != null && storeLiked == null &&
                    !(songId in music.likedIds)
                PlayerLikeUiState(
                    songId = songId,
                    liked = write?.liked ?: storeLiked,
                    busy = write != null || likedUnknown,
                )
            }.collect { _state.value = it }
        }
    }

    fun toggle() {
        val before = _state.value
        val id = before.songId ?: return
        if (id <= 0L || playbackState.value.song?.id != id) return
        val account = accountState.value
        val uid = account.profile?.userId?.takeIf { it > 0L }
        if (account.validationState != AccountValidationState.VALID || uid == null) {
            if (uid == null &&
                account.validationState != AccountValidationState.VALIDATING &&
                account.validationState != AccountValidationState.UNVERIFIED
            ) {
                _authRequired.tryEmit(Unit)
            } else {
                _messages.trySend(
                    when (account.validationState) {
                        AccountValidationState.VALIDATING -> "登录状态加载中，请稍后重试"
                        AccountValidationState.UNVERIFIED -> "暂时无法确认登录状态，请恢复网络后重试"
                        else -> "请先登录网易云音乐"
                    },
                )
            }
            return
        }
        if (pendingWrite.value?.let { it.songId == id && it.userId == uid } == true) return
        val current = before.liked ?: return
        if (before.busy && pendingWrite.value == null) return
        val request = PendingWrite(id, uid, !current)
        pendingWrite.value = request
        _state.value = before.copy(liked = request.liked, busy = true)
        dispatchMusic(MusicIntent.SetLiked(trackId = id, liked = request.liked))
    }
}
