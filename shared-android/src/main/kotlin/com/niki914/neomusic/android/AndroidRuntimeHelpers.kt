package com.niki914.neomusic.android

import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.account.AccountAvatarSnapshot
import com.niki914.neomusic.feature.account.StartupAvatarPort
import com.niki914.neomusic.feature.cache.AvatarSnapshot
import com.niki914.neomusic.feature.cache.AvatarSnapshotStore
import com.niki914.neomusic.protocol.transport.DeviceIdProvider
import com.niki914.neomusic.protocol.transport.InMemoryDeviceIdProvider

internal class StaticDeviceIdProvider(
    private val value: String,
) : DeviceIdProvider {
    override fun deviceId(): String = value
}

internal fun resolveAndroidDeviceIdProvider(deviceId: String?): DeviceIdProvider =
    deviceId?.trim()?.takeIf { it.isNotEmpty() }?.let(::StaticDeviceIdProvider)
        ?: InMemoryDeviceIdProvider()

internal class SnapshotBackedStartupAvatarPort(
    private val store: AvatarSnapshotStore,
) : StartupAvatarPort {
    override suspend fun loadSnapshot(): AccountAvatarSnapshot? {
        val loaded = store.load() ?: return null
        return AccountAvatarSnapshot(loaded.userId, loaded.avatarUrl, loaded.imageBytes)
    }

    override suspend fun saveSnapshot(imageBytes: ByteArray, profile: UserProfile) {
        store.save(AvatarSnapshot(profile.userId, profile.avatarUrl, imageBytes))
    }

    override suspend fun clearSnapshot() {
        store.clear()
    }
}
