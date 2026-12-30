package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.persistence.AtomicJsonStore
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.dto.AvatarSnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

data class AvatarSnapshot(
    val userId: Long,
    val avatarUrl: String?,
    val imageBytes: ByteArray,
) {
    fun belongsTo(profile: UserProfile): Boolean = userId == profile.userId

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AvatarSnapshot) return false
        return userId == other.userId &&
            avatarUrl == other.avatarUrl &&
            imageBytes.contentEquals(other.imageBytes)
    }

    override fun hashCode(): Int {
        var result = userId.hashCode()
        result = 31 * result + (avatarUrl?.hashCode() ?: 0)
        result = 31 * result + imageBytes.contentHashCode()
        return result
    }
}

class AvatarSnapshotStore(
    private val fs: PlatformFileSystem,
) {
    private val store = AtomicJsonStore(fs, FILE_NAME)

    @Throws(Exception::class)
    suspend fun load(): AvatarSnapshot? {
        val raw = store.readTextWithFallback() ?: return null
        if (raw.encodeToByteArray().size > MAXIMUM_FILE_BYTES) return null
        val dto = try {
            FeatureJson.decodeFromString<AvatarSnapshotDto>(raw)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val bytes = dto.decodeImageBytesOrNull() ?: return null
        if (bytes.isEmpty()) return null
        return AvatarSnapshot(
            userId = dto.userId,
            avatarUrl = dto.avatarUrl,
            imageBytes = bytes,
        )
    }

    @Throws(Exception::class)
    suspend fun save(snapshot: AvatarSnapshot): Boolean {
        if (snapshot.imageBytes.isEmpty()) return false
        val dto = AvatarSnapshotDto.fromImageBytes(
            userId = snapshot.userId,
            avatarUrl = snapshot.avatarUrl,
            imageBytes = snapshot.imageBytes,
        )
        val encoded = FeatureJson.encodeToString(dto)
        if (encoded.encodeToByteArray().size > MAXIMUM_FILE_BYTES) return false
        store.writeText(encoded)
        return true
    }

    @Throws(Exception::class)
    suspend fun clear() {
        store.delete()
    }

    companion object {
        const val MAXIMUM_PIXEL_SIZE: Int = 192
        const val MAXIMUM_FILE_BYTES: Int = 256 * 1024
        const val FILE_NAME: String = "avatar-snapshot.json"
    }
}
