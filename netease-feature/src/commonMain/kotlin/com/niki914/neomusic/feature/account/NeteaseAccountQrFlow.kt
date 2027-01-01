package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.gateway.QrLoginGateway
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.QrLoginStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val QR_LIFETIME_SECONDS = 180
internal const val QR_POLL_INTERVAL_MS = 2_000L
internal const val QR_POLL_STEP_SECONDS = 2
internal const val QR_RETRY_INTERVAL_MS = 1_000L
internal const val QR_INIT_RETRY_ATTEMPTS = 6
internal const val QR_CHECK_RETRY_ATTEMPTS = 20

private const val QR_GATEWAY_UNAVAILABLE_MESSAGE = "二维码登录不可用（当前账号网关不支持）"

internal fun NeteaseAccountStore.executeStartQrLogin() {
    if (qrPollJob?.isActive == true) return
    launchFreshQrLogin()
}

internal fun NeteaseAccountStore.executeRefreshQrLogin() {
    qrPollJob?.cancel()
    qrPollJob = null
    launchFreshQrLogin()
}

internal fun NeteaseAccountStore.executeRetryQrLogin() {
    qrPollJob?.cancel()
    qrPollJob = null
    if (qrLoginGateway == null) {
        failQrLoginUnavailable()
        return
    }
    val current = qrLoginState
    val key = current.unikey
    if (key == null || current.qrUrl == null || current.remainingSeconds <= 0) {
        launchFreshQrLogin()
        return
    }
    val sessionId = uuidGenerator.nextUuid()
    qrSessionId = sessionId
    qrCompletingSessionId = null
    qrLoginState = current.copy(phase = QrLoginPhase.WAITING, retrying = false, error = null)
    syncState()
    val job = storeScope.launch(start = CoroutineStart.LAZY) {
        runQrPoll(sessionId, resumeKey = key, resumeRemaining = current.remainingSeconds)
    }
    qrPollJob = job
    job.start()
}

internal fun NeteaseAccountStore.executeCancelQrLogin() {
    qrPollJob?.cancel()
    qrPollJob = null
    qrSessionId = null
    qrCompletingSessionId = null
    qrLoginState = QrLoginState()
    syncState()
}

private fun NeteaseAccountStore.launchFreshQrLogin() {
    if (qrLoginGateway == null) {
        failQrLoginUnavailable()
        return
    }
    val sessionId = uuidGenerator.nextUuid()
    qrSessionId = sessionId
    qrCompletingSessionId = null
    qrLoginState = QrLoginState(phase = QrLoginPhase.LOADING)
    syncState()
    val job = storeScope.launch(start = CoroutineStart.LAZY) {
        runQrPoll(sessionId, resumeKey = null, resumeRemaining = 0)
    }
    qrPollJob = job
    job.start()
}

private fun NeteaseAccountStore.failQrLoginUnavailable() {
    qrPollJob = null
    qrSessionId = null
    qrCompletingSessionId = null
    qrLoginState = qrLoginState.copy(
        phase = QrLoginPhase.FAILED,
        retrying = false,
        error = QR_GATEWAY_UNAVAILABLE_MESSAGE,
    )
    syncState()
}

private suspend fun NeteaseAccountStore.runQrPoll(
    sessionId: String,
    resumeKey: String?,
    resumeRemaining: Int,
) {
    try {
        val gateway = qrLoginGateway
        if (gateway == null) {
            if (qrSessionId == sessionId) failQrLoginUnavailable()
            return
        }
        var remaining = resumeRemaining
        val key: String
        if (resumeKey != null) {
            key = resumeKey
        } else {
            val created = createQrKeyWithRetry(sessionId, gateway) ?: return
            key = created
            val url = try {
                gateway.buildQrUrl(created)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch QR URL build failure maps to FAILED state
                updateQrLogin(sessionId) {
                    QrLoginState(
                        phase = QrLoginPhase.FAILED,
                        unikey = created,
                        qrUrl = null,
                        remainingSeconds = QR_LIFETIME_SECONDS,
                        error = AccountSessionCoordinator.formatErrorMessage(error),
                    )
                }
                return
            }
            remaining = QR_LIFETIME_SECONDS
            if (!updateQrLogin(sessionId) {
                QrLoginState(
                    phase = QrLoginPhase.WAITING,
                    unikey = created,
                    qrUrl = url,
                    remainingSeconds = remaining,
                )
            }) return
        }
        while (remaining > 0) {
            if (qrSessionId != sessionId) return
            qrDelayMillis(QR_POLL_INTERVAL_MS)
            if (!currentCoroutineContext().isActive || qrSessionId != sessionId) return
            val status = checkQrStatusWithRetry(sessionId, gateway, key) ?: return
            remaining = (remaining - QR_POLL_STEP_SECONDS).coerceAtLeast(0)
            when (status) {
                QrLoginStatus.Waiting -> {
                    if (!updateQrLogin(sessionId) {
                        it.copy(phase = QrLoginPhase.WAITING, remainingSeconds = remaining, retrying = false, error = null)
                    }) return
                }
                is QrLoginStatus.Scanned -> {
                    if (!updateQrLogin(sessionId) {
                        it.copy(
                            phase = QrLoginPhase.SCANNED,
                            remainingSeconds = remaining,
                            retrying = false,
                            error = null,
                            scannedNickname = status.nickname,
                            scannedAvatarUrl = status.avatarUrl,
                        )
                    }) return
                }
                QrLoginStatus.Expired -> {
                    updateQrLogin(sessionId) {
                        it.copy(phase = QrLoginPhase.EXPIRED, remainingSeconds = 0, retrying = false, error = null)
                    }
                    return
                }
                is QrLoginStatus.Confirmed -> {
                    if (!updateQrLogin(sessionId) {
                        it.copy(phase = QrLoginPhase.CONFIRMING, remainingSeconds = remaining, retrying = false, error = null)
                    }) return
                    qrCompletingSessionId = sessionId
                    try {
                        executeCompleteLogin(status.credential)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) { // githooks:ignore bare-catch login failure maps to FAILED state, effect already emitted by executeCompleteLogin
                        updateQrLogin(sessionId) {
                            it.copy(
                                phase = QrLoginPhase.FAILED,
                                retrying = false,
                                error = AccountSessionCoordinator.formatErrorMessage(error),
                            )
                        }
                        return
                    } finally {
                        if (qrCompletingSessionId == sessionId) qrCompletingSessionId = null
                    }
                    updateQrLogin(sessionId) {
                        it.copy(phase = QrLoginPhase.CONFIRMED, retrying = false, error = null)
                    }
                    return
                }
            }
        }
        updateQrLogin(sessionId) {
            it.copy(phase = QrLoginPhase.EXPIRED, remainingSeconds = 0, retrying = false, error = null)
        }
    } catch (error: CancellationException) {
        throw error
    } finally {
        if (qrSessionId == sessionId) qrPollJob = null
    }
}

private suspend fun NeteaseAccountStore.createQrKeyWithRetry(
    sessionId: String,
    gateway: QrLoginGateway,
): String? {
    var attempt = 0
    while (true) {
        try {
            return gateway.createQrKey()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch transient QR key failures retry below, others map to FAILED
            attempt += 1
            if (!isTransientQrError(error) || attempt >= QR_INIT_RETRY_ATTEMPTS) {
                failQrLogin(sessionId, error)
                return null
            }
            if (!updateQrLogin(sessionId) { it.copy(retrying = true) }) return null
            qrDelayMillis(QR_RETRY_INTERVAL_MS)
            if (qrSessionId != sessionId) return null
        }
    }
}

private suspend fun NeteaseAccountStore.checkQrStatusWithRetry(
    sessionId: String,
    gateway: QrLoginGateway,
    key: String,
): QrLoginStatus? {
    var attempt = 0
    while (true) {
        try {
            val status = gateway.checkQrStatus(key)
            if (qrLoginState.retrying) {
                updateQrLogin(sessionId) { it.copy(retrying = false) }
            }
            return status
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch transient QR check failures retry below, others map to FAILED
            attempt += 1
            if (!isTransientQrError(error) || attempt >= QR_CHECK_RETRY_ATTEMPTS) {
                failQrLogin(sessionId, error)
                return null
            }
            if (!updateQrLogin(sessionId) { it.copy(retrying = true) }) return null
            qrDelayMillis(QR_RETRY_INTERVAL_MS)
            if (qrSessionId != sessionId) return null
        }
    }
}

private fun NeteaseAccountStore.failQrLogin(sessionId: String, error: Throwable) {
    updateQrLogin(sessionId) {
        it.copy(
            phase = QrLoginPhase.FAILED,
            retrying = false,
            error = AccountSessionCoordinator.formatErrorMessage(error),
        )
    }
}

private fun NeteaseAccountStore.updateQrLogin(
    sessionId: String,
    transform: (QrLoginState) -> QrLoginState,
): Boolean {
    if (qrSessionId != sessionId) return false
    qrLoginState = transform(qrLoginState)
    syncState()
    return true
}

private fun isTransientQrError(error: Throwable): Boolean = when (error) {
    is DomainError.Network -> true
    is DomainError.EmptyResponse -> true
    is DomainError.Http -> error.statusCode >= 500 || error.statusCode == 408
    else -> false
}
