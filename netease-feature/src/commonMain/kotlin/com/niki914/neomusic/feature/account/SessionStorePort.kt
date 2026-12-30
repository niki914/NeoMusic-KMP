package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile

interface SessionStorePort {
    @Throws(Exception::class)
    suspend fun activate(session: SavedSession?, refresh: Boolean = true)
    fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?)
}

interface MusicSessionPort : SessionStorePort {
    val currentUserId: Long?

    @Throws(Exception::class)
    suspend fun activateMusic(
        session: SavedSession?,
        refresh: Boolean = true,
        preservePriorOwnerDiskState: Boolean = false,
    )

    @Throws(Exception::class)
    suspend fun purgeDiskState(ownerId: Long)
    @Throws(Exception::class)
    suspend fun flushPendingPlaybackReportsBeforeLogout(whileCurrent: () -> Boolean)
    @Throws(Exception::class)
    suspend fun refreshAfterLogin()
}

interface DownloadSessionPort : SessionStorePort {
    @Throws(Exception::class)
    suspend fun restore()
    fun updateNonCellularPath(unavailable: Boolean)
}

interface RefreshableSessionPort : SessionStorePort {
    @Throws(Exception::class)
    suspend fun refreshAfterLogin()
}

data class AccountAvatarSnapshot(
    val userId: Long,
    val avatarUrl: String?,
    val imageBytes: ByteArray,
) {
    fun belongsTo(profile: UserProfile): Boolean = userId == profile.userId

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is AccountAvatarSnapshot &&
                userId == other.userId &&
                avatarUrl == other.avatarUrl &&
                imageBytes.contentEquals(other.imageBytes)
            )

    override fun hashCode(): Int {
        var result = userId.hashCode()
        result = 31 * result + (avatarUrl?.hashCode() ?: 0)
        result = 31 * result + imageBytes.contentHashCode()
        return result
    }
}

interface AvatarLoaderPort {
    @Throws(Exception::class)
    suspend fun cachedAvatar(url: String): ByteArray?
    @Throws(Exception::class)
    suspend fun loadAvatar(url: String): ByteArray
    @Throws(Exception::class)
    suspend fun clearAvatarCache()
}

interface StartupAvatarPort {
    @Throws(Exception::class)
    suspend fun loadSnapshot(): AccountAvatarSnapshot?
    @Throws(Exception::class)
    suspend fun saveSnapshot(imageBytes: ByteArray, profile: UserProfile)
    @Throws(Exception::class)
    suspend fun clearSnapshot()
}

object NoOpStartupAvatarPort : StartupAvatarPort {
    override suspend fun loadSnapshot(): AccountAvatarSnapshot? = null
    override suspend fun saveSnapshot(imageBytes: ByteArray, profile: UserProfile) = Unit
    override suspend fun clearSnapshot() = Unit
}
