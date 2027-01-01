package com.niki914.neomusic.login

import com.niki914.neomusic.feature.account.AccountIntent
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.QrLoginPhase
import com.niki914.neomusic.feature.account.QrLoginState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QrLoginViewModelTest {

    private class Harness {
        val accountState = MutableStateFlow(AccountState())
        val dispatched = mutableListOf<AccountIntent>()

        fun viewModel(scope: CoroutineScope) = QrLoginViewModel(
            accountStateFlow = accountState,
            dispatchAccount = { dispatched += it },
            scope = scope,
        )
    }

    private fun qrState(phase: QrLoginPhase) = AccountState(
        qrLogin = QrLoginState(
            phase = phase,
            qrUrl = "https://music.163.com/login?code=key",
            remainingSeconds = 120,
            retrying = phase == QrLoginPhase.WAITING,
            scannedNickname = "Neo",
            scannedAvatarUrl = "https://img/avatar.jpg",
            error = if (phase == QrLoginPhase.FAILED) "网络错误" else null,
        ),
    )

    @Test
    fun waitingProjection() = runTest {
        val harness = Harness().apply { accountState.value = qrState(QrLoginPhase.WAITING) }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val state = viewModel.uiState.value
        assertEquals(QrLoginUiPhase.WAITING, state.phase)
        assertEquals("https://music.163.com/login?code=key", state.qrUrl)
        assertEquals(120, state.remainingSeconds)
        assertTrue(state.retrying)
        assertFalse(state.isConfirmed)
    }

    @Test
    fun scannedProjection() = runTest {
        val harness = Harness().apply { accountState.value = qrState(QrLoginPhase.SCANNED) }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val state = viewModel.uiState.value
        assertEquals(QrLoginUiPhase.SCANNED, state.phase)
        assertEquals("Neo", state.scannedNickname)
        assertEquals("https://img/avatar.jpg", state.scannedAvatarUrl)
    }

    @Test
    fun expiredProjection() = runTest {
        val harness = Harness().apply { accountState.value = qrState(QrLoginPhase.EXPIRED) }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        assertEquals(QrLoginUiPhase.EXPIRED, viewModel.uiState.value.phase)
    }

    @Test
    fun confirmedProjection() = runTest {
        val harness = Harness().apply { accountState.value = qrState(QrLoginPhase.CONFIRMED) }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        assertEquals(QrLoginUiPhase.CONFIRMED, viewModel.uiState.value.phase)
        assertTrue(viewModel.uiState.value.isConfirmed)
    }

    @Test
    fun failedProjection() = runTest {
        val harness = Harness().apply { accountState.value = qrState(QrLoginPhase.FAILED) }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val state = viewModel.uiState.value
        assertEquals(QrLoginUiPhase.FAILED, state.phase)
        assertEquals("网络错误", state.error)
        assertFalse(state.isConfirmed)
    }

    @Test
    fun intentForwarding() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.start()
        viewModel.refresh()
        viewModel.retry()
        viewModel.cancel()

        assertEquals(
            listOf(
                AccountIntent.StartQrLogin,
                AccountIntent.RefreshQrLogin,
                AccountIntent.RetryQrLogin,
                AccountIntent.CancelQrLogin,
            ),
            harness.dispatched,
        )
    }

    @Test
    fun onForegroundRetriesOnlyWhenFailed() = runTest {
        val harness = Harness().apply { accountState.value = qrState(QrLoginPhase.WAITING) }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.onForeground()
        assertTrue(harness.dispatched.isEmpty())

        harness.accountState.value = qrState(QrLoginPhase.FAILED)
        viewModel.onForeground()
        assertEquals(listOf(AccountIntent.RetryQrLogin), harness.dispatched)
    }
}
