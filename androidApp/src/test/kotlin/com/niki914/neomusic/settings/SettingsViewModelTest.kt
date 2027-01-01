package com.niki914.neomusic.settings

import com.niki914.neomusic.data.AccentColor
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.PreviousTrackBehavior
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AudioQuality as DomainAudioQuality
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.account.AccountIntent
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.music.MusicIntent
import com.niki914.neomusic.feature.music.MusicState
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
class SettingsViewModelTest {

    private class Harness {
        val accountState = MutableStateFlow(AccountState())
        val musicState = MutableStateFlow(MusicState())
        val volumeBalance = MutableStateFlow(false)
        val previousTrackBehavior = MutableStateFlow(PreviousTrackBehavior.RestartCurrent)
        val dispatchedAccount = mutableListOf<AccountIntent>()
        val dispatchedMusic = mutableListOf<MusicIntent>()
        val volumeBalanceCalls = mutableListOf<Boolean>()
        val previousTrackCalls = mutableListOf<PreviousTrackBehavior>()
        val accentColorCalls = mutableListOf<AccentColor>()
        val dynamicColorCalls = mutableListOf<Boolean>()
        val listGradientBlurCalls = mutableListOf<Boolean>()
        val preservePitchCalls = mutableListOf<Boolean>()
        val longPressSpeedCalls = mutableListOf<Boolean>()

        fun viewModel(scope: CoroutineScope) = SettingsViewModel(
            accountStateFlow = accountState,
            musicStateFlow = musicState,
            volumeBalanceFlow = volumeBalance,
            previousTrackBehaviorFlow = previousTrackBehavior,
            dispatchAccount = { dispatchedAccount += it },
            dispatchMusic = { dispatchedMusic += it },
            setVolumeBalanceRequest = { volumeBalanceCalls += it },
            setPreviousTrackBehaviorRequest = { previousTrackCalls += it },
            setAccentColorRequest = { accentColorCalls += it },
            setDynamicColorEnabledRequest = { dynamicColorCalls += it },
            setListGradientBlurEnabledRequest = { listGradientBlurCalls += it },
            setPreservePitchEnabledRequest = { preservePitchCalls += it },
            setLongPressSpeedEnabledRequest = { longPressSpeedCalls += it },
            scope = scope,
        )
    }

    @Test
    fun wifiQualityForwarding() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.setWifiQuality(AudioQuality.STANDARD)
        viewModel.setWifiQuality(AudioQuality.EXHIGH)
        viewModel.setWifiQuality(AudioQuality.LOSSLESS)
        viewModel.setWifiQuality(AudioQuality.HIRES)

        assertEquals(
            listOf(
                MusicIntent.SetWifiQuality(DomainAudioQuality.STANDARD),
                MusicIntent.SetWifiQuality(DomainAudioQuality.HIGH),
                MusicIntent.SetWifiQuality(DomainAudioQuality.LOSSLESS),
                MusicIntent.SetWifiQuality(DomainAudioQuality.HI_RES),
            ),
            harness.dispatchedMusic,
        )
    }

    @Test
    fun cellularQualityForwarding() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.setCellularQuality(AudioQuality.EXHIGH)
        viewModel.setCellularQuality(AudioQuality.HIRES)

        assertEquals(
            listOf(
                MusicIntent.SetCellularQuality(DomainAudioQuality.HIGH),
                MusicIntent.SetCellularQuality(DomainAudioQuality.HI_RES),
            ),
            harness.dispatchedMusic,
        )
    }

    @Test
    fun qualityProjection() = runTest {
        val harness = Harness().apply {
            musicState.value = MusicState(
                wifiQuality = DomainAudioQuality.LOSSLESS,
                cellularQuality = DomainAudioQuality.HIGH,
                isCellular = true,
            )
        }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val state = viewModel.uiState.value
        assertEquals(AudioQuality.LOSSLESS, state.wifiQuality)
        assertEquals(AudioQuality.EXHIGH, state.cellularQuality)
        assertTrue(state.isCellular)
        assertEquals(AudioQuality.EXHIGH, state.playbackQuality)
    }

    @Test
    fun sessionAndLogoutForwarding() = runTest {
        val harness = Harness().apply {
            accountState.value = AccountState(
                profile = UserProfile(userId = 42L, nickname = "Neo"),
                validationState = AccountValidationState.VALID,
                isLoggingOut = true,
            )
        }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val state = viewModel.uiState.value
        assertTrue(state.session is Session.LoggedIn)
        assertEquals("Neo", state.profile?.nickname)
        assertTrue(state.isLoggedIn)
        assertTrue(state.isLoggingOut)

        viewModel.logout()
        assertEquals(listOf(AccountIntent.Logout), harness.dispatchedAccount)
    }

    @Test
    fun playbackPreferenceProjectionAndForwarding() = runTest {
        val harness = Harness().apply {
            volumeBalance.value = true
            previousTrackBehavior.value = PreviousTrackBehavior.PreviousTrack
        }
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        assertTrue(viewModel.uiState.value.volumeBalance)
        assertEquals(PreviousTrackBehavior.PreviousTrack, viewModel.uiState.value.previousTrackBehavior)

        viewModel.setVolumeBalance(false)
        viewModel.setPreviousTrackBehavior(PreviousTrackBehavior.RestartCurrent)
        assertEquals(listOf(false), harness.volumeBalanceCalls)
        assertEquals(listOf(PreviousTrackBehavior.RestartCurrent), harness.previousTrackCalls)
    }

    @Test
    fun uiPreferencePersistenceForwarding() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.setAccentColor(AccentColor.Pink)
        viewModel.setDynamicColorEnabled(true)
        viewModel.setListGradientBlurEnabled(false)
        viewModel.setPreservePitchEnabled(false)
        viewModel.setLongPressSpeedEnabled(false)

        assertEquals(listOf(AccentColor.Pink), harness.accentColorCalls)
        assertEquals(listOf(true), harness.dynamicColorCalls)
        assertEquals(listOf(false), harness.listGradientBlurCalls)
        assertEquals(listOf(false), harness.preservePitchCalls)
        assertEquals(listOf(false), harness.longPressSpeedCalls)
        assertFalse(harness.accentColorCalls.isEmpty())
    }
}
