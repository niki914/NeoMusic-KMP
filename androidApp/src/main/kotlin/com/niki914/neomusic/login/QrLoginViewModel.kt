package com.niki914.neomusic.login

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.feature.account.AccountIntent
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.account.QrLoginPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class QrLoginUiPhase { LOADING, WAITING, SCANNED, CONFIRMING, CONFIRMED, EXPIRED, FAILED }

data class QrLoginUiState(
    val phase: QrLoginUiPhase = QrLoginUiPhase.LOADING,
    val qrUrl: String? = null,
    val remainingSeconds: Int = 0,
    val retrying: Boolean = false,
    val scannedNickname: String? = null,
    val scannedAvatarUrl: String? = null,
    val error: String? = null,
) {
    val isConfirmed: Boolean get() = phase == QrLoginUiPhase.CONFIRMED
}

class QrLoginViewModel(
    accountStateFlow: StateFlow<AccountState>,
    private val dispatchAccount: (AccountIntent) -> Unit,
    scope: CoroutineScope,
) : ViewModel() {

    constructor(
        accountStore: NeteaseAccountStore,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        accountStateFlow = accountStore.state,
        dispatchAccount = { accountStore.dispatch(it) },
        scope = scope,
    )

    val uiState: StateFlow<QrLoginUiState> = accountStateFlow
        .map { it.toQrLoginUiState() }
        .stateIn(scope, SharingStarted.Eagerly, accountStateFlow.value.toQrLoginUiState())

    fun start() = dispatchAccount(AccountIntent.StartQrLogin)

    fun refresh() = dispatchAccount(AccountIntent.RefreshQrLogin)

    fun retry() = dispatchAccount(AccountIntent.RetryQrLogin)

    fun cancel() = dispatchAccount(AccountIntent.CancelQrLogin)

    fun onForeground() {
        if (uiState.value.phase == QrLoginUiPhase.FAILED) retry()
    }

    private fun AccountState.toQrLoginUiState(): QrLoginUiState {
        val qr = qrLogin
        val phase = when (qr.phase) {
            QrLoginPhase.IDLE, QrLoginPhase.LOADING -> QrLoginUiPhase.LOADING
            QrLoginPhase.WAITING -> QrLoginUiPhase.WAITING
            QrLoginPhase.SCANNED -> QrLoginUiPhase.SCANNED
            QrLoginPhase.CONFIRMING -> QrLoginUiPhase.CONFIRMING
            QrLoginPhase.CONFIRMED -> QrLoginUiPhase.CONFIRMED
            QrLoginPhase.EXPIRED -> QrLoginUiPhase.EXPIRED
            QrLoginPhase.FAILED -> QrLoginUiPhase.FAILED
        }
        return QrLoginUiState(
            phase = phase,
            qrUrl = qr.qrUrl,
            remainingSeconds = qr.remainingSeconds,
            retrying = qr.retrying,
            scannedNickname = qr.scannedNickname,
            scannedAvatarUrl = qr.scannedAvatarUrl,
            error = qr.error,
        )
    }
}
