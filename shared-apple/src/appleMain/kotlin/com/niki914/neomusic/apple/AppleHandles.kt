package com.niki914.neomusic.apple

import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.cache.OnlineAudioCacheStore
import com.niki914.neomusic.feature.download.DownloadTransportEvent
import com.niki914.neomusic.feature.persistence.NeoMusicFeatureDatabase
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.protocol.lyrics.AmllLyricsClient
import com.niki914.neomusic.protocol.transport.DeviceIdProvider
import com.niki914.neomusic.protocol.transport.InMemoryDeviceIdProvider
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal class StaticDeviceIdProvider(
    private val value: String,
) : DeviceIdProvider {
    override fun deviceId(): String = value
}

internal fun resolveDeviceIdProvider(deviceId: String?): DeviceIdProvider =
    deviceId?.trim()?.takeIf { it.isNotEmpty() }?.let(::StaticDeviceIdProvider)
        ?: InMemoryDeviceIdProvider()

@OptIn(ExperimentalAtomicApi::class)
class ApplePageCacheFacade internal constructor(
    val database: NeoMusicFeatureDatabase,
    val store: RoomPageCacheStore,
) {
    private val closed = AtomicBoolean(false)

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        database.close()
    }
}

@OptIn(ExperimentalAtomicApi::class)
class AppleOnlineAudioCacheHandle internal constructor(
    val store: OnlineAudioCacheStore,
    private val scope: CoroutineScope,
    private val ownedDatabase: NeoMusicFeatureDatabase? = null,
) {
    private val closed = AtomicBoolean(false)

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        store.close()
        scope.cancel()
        ownedDatabase?.close()
    }
}

@OptIn(ExperimentalAtomicApi::class)
class AppleAmllLyricsHandle internal constructor(
    val cacheStore: AppleAmllLyricsCacheStore,
    private val client: AmllLyricsClient,
    private val engine: HttpClientEngine,
) {
    private val closed = AtomicBoolean(false)

    @Throws(Exception::class)
    suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean = false): LyricDocument? =
        client.fetchWordTimedLyrics(trackId, cachedOnly)

    @Throws(Exception::class)
    suspend fun resetTransientCooldown() {
        client.resetTransientCooldown()
    }

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        client.close()
        engine.close()
    }
}

@OptIn(ExperimentalAtomicApi::class)
class AppleAccountGatewayHandle internal constructor(
    private val httpClient: NeteaseHttpClient,
    val gateway: AccountGateway,
    private val engine: HttpClientEngine,
) {
    private val closed = AtomicBoolean(false)

    val deviceId: String
        get() = httpClient.deviceId

    @Throws(Exception::class)
    suspend fun profile(credential: AuthCredential): UserProfile =
        gateway.profile(credential)

    @Throws(Exception::class)
    suspend fun clearSessionCookies(credential: AuthCredential) {
        gateway.clearSessionCookies(credential)
    }

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        httpClient.close()
        engine.close()
    }
}

class AppleDownloadEventEmitter(
    capacity: Int = Channel.UNLIMITED,
) {
    private val channel = Channel<DownloadTransportEvent>(capacity = capacity)

    val events: Flow<DownloadTransportEvent> = channel.receiveAsFlow()

    fun tryEmit(event: DownloadTransportEvent): Boolean = channel.trySend(event).isSuccess

    @Throws(Exception::class)
    suspend fun emit(event: DownloadTransportEvent) {
        channel.send(event)
    }

    companion object {
        const val DEFAULT_BUFFER_CAPACITY: Int = 128
    }
}
