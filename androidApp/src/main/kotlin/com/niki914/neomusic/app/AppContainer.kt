package com.niki914.neomusic.app

import android.content.Context
import com.niki914.neomusic.android.AndroidCredentialStore
import com.niki914.neomusic.android.NeoMusicAndroidRuntime
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.PlaybackStore
import com.niki914.neomusic.data.PlayQueueStore
import com.niki914.neomusic.playback.KmpInfiniteContinuationSource
import com.niki914.neomusic.playback.KmpPlaybackReportBridge
import com.niki914.neomusic.playback.KmpSongStreamResolver
import com.niki914.neomusic.playback.PlaybackAudioCache
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.SleepTimer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer private constructor(context: Context) {

    private val appContext = context.applicationContext

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val credentialStore: AndroidCredentialStore = AndroidCredentialStore.create(appContext)

    val runtime: NeoMusicAndroidRuntime = NeoMusicAndroidRuntime.create(
        appContext,
        credentialStore = credentialStore,
    )

    val playbackStore: PlaybackStore = PlaybackStore(appContext, appScope)

    val queueStore: PlayQueueStore = PlayQueueStore(playbackStore::save)

    val preferencesStore: PlaybackPreferencesStore =
        PlaybackPreferencesStore(runtime.musicStore.state, appScope)

    internal val audioCache: PlaybackAudioCache = PlaybackAudioCache(
        appContext,
        appScope,
        ownerProvider = { runtime.accountStore.state.value.profile?.userId ?: 0L },
        preferences = preferencesStore,
        streamResolver = KmpSongStreamResolver(runtime.musicStore),
    )

    val sleepTimer: SleepTimer = SleepTimer(android.os.SystemClock::elapsedRealtime)

    val reportBridge: KmpPlaybackReportBridge = KmpPlaybackReportBridge(runtime.musicStore)

    val infiniteSource: KmpInfiniteContinuationSource =
        KmpInfiniteContinuationSource(runtime, credentialStore)

    val playbackConnection: PlaybackConnection = PlaybackConnection(
        appContext,
        appScope,
        queueStore,
        playbackStore,
        preferencesStore,
        infiniteSource,
        runtime.accountStore,
    )

    init {
        appScope.launch {
            try {
                runtime.accountStore.restore()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) { // githooks:ignore monitor-lock
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
