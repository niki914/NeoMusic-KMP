package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.infra.UuidGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class AccountAvatarCoordinator(
    private val scope: CoroutineScope,
    private val avatarLoader: AvatarLoaderPort?,
    private val startupAvatarPort: StartupAvatarPort?,
    private val uuidGenerator: UuidGenerator,
    initialStartupAvatar: AccountAvatarSnapshot?,
    private val onAvatarChanged: () -> Unit,
) {
    var startupAvatar: AccountAvatarSnapshot? = initialStartupAvatar
        private set

    var avatarBytes: ByteArray? = initialStartupAvatar?.imageBytes
        private set

    var avatarToken: String = if (initialStartupAvatar != null) uuidGenerator.nextUuid() else ""
        private set

    private var avatarDataUrl: String? = initialStartupAvatar?.avatarUrl
    private var avatarOwner: UserProfile? = null
    private var avatarId: String? = null
    private var avatarJob: Job? = null

    val startupAvatarBytes: ByteArray?
        get() = startupAvatar?.imageBytes

    fun applyStartupSnapshot(snapshot: AccountAvatarSnapshot, profile: UserProfile?): Boolean {
        if (profile != null && profile.avatarUrl != null && snapshot.belongsTo(profile)) {
            startupAvatar = snapshot
            avatarBytes = snapshot.imageBytes
            avatarDataUrl = snapshot.avatarUrl
            bumpToken()
            onAvatarChanged()
            return true
        }
        clearMemoryState()
        return false
    }

    fun clearMemoryState() {
        startupAvatar = null
        avatarBytes = null
        avatarDataUrl = null
        avatarOwner = null
        bumpToken()
        onAvatarChanged()
    }

    suspend fun clearStorage() {
        startupAvatarPort?.clearSnapshot()
        avatarLoader?.clearAvatarCache()
    }

    fun cancelActive(): Job? {
        val existing = avatarJob
        avatarId = null
        existing?.cancel()
        return existing
    }

    fun clearJobIfUnowned() {
        if (avatarId == null) {
            avatarJob = null
        }
    }

    fun resetJob() {
        avatarJob = null
        avatarId = null
    }

    suspend fun cancelAndJoin() {
        val existing = cancelActive()
        existing?.join()
        avatarJob = null
    }

    fun refresh(
        profile: UserProfile?,
        generation: Long,
        currentGeneration: () -> Long,
        currentProfile: () -> UserProfile?,
    ) {
        if (profile == null) return
        val hasFullAvatar = startupAvatar == null &&
            avatarBytes != null &&
            avatarDataUrl == profile.avatarUrl
        if (
            avatarOwner?.userId == profile.userId &&
            avatarOwner?.avatarUrl == profile.avatarUrl &&
            (hasFullAvatar || avatarJob != null)
        ) {
            return
        }
        val oldJob = avatarJob
        oldJob?.cancel()
        val removedAvatar = avatarOwner?.userId == profile.userId &&
            avatarOwner?.avatarUrl != null &&
            profile.avatarUrl == null
        val sameUser = avatarOwner?.userId == profile.userId ||
            startupAvatar?.belongsTo(profile) == true
        if (!sameUser || profile.avatarUrl == null) {
            startupAvatar = null
            avatarBytes = null
            avatarDataUrl = null
            bumpToken()
            onAvatarChanged()
        }
        avatarOwner = profile
        val id = uuidGenerator.nextUuid()
        avatarId = id
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                oldJob?.join()
                if (!currentCoroutineContext().isActive || avatarId != id || currentGeneration() != generation) {
                    return@launch
                }
                if (removedAvatar) {
                    clearStorage()
                }
                val url = profile.avatarUrl ?: return@launch
                var savedCached: ByteArray? = null
                val cached = avatarLoader?.cachedAvatar(url)
                if (cached != null && isValidImageData(cached)) {
                    if (!isStillCurrent(id, generation, profile, url, currentGeneration, currentProfile)) {
                        return@launch
                    }
                    savedCached = cached
                    setFullAvatar(cached, url)
                    startupAvatarPort?.saveSnapshot(cached, profile)
                }
                if (!currentCoroutineContext().isActive || avatarId != id || currentGeneration() != generation) {
                    return@launch
                }
                val loader = avatarLoader ?: return@launch
                try {
                    val data = loader.loadAvatar(url)
                    if (!isValidImageData(data)) {
                        if (savedCached == null && avatarId == id) {
                            avatarOwner = null
                        }
                        return@launch
                    }
                    if (!isStillCurrent(id, generation, profile, url, currentGeneration, currentProfile)) {
                        return@launch
                    }
                    if (savedCached == null || !data.contentEquals(savedCached)) {
                        setFullAvatar(data, url)
                        startupAvatarPort?.saveSnapshot(data, profile)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) { // githooks:ignore bare-catch avatar fetch failure must not invalidate account
                    if (savedCached == null && avatarId == id) {
                        avatarOwner = null
                    }
                }
            } finally {
                if (avatarId == id) {
                    avatarJob = null
                    avatarId = null
                }
            }
        }
        avatarJob = job
        job.start()
    }

    private fun setFullAvatar(bytes: ByteArray, url: String) {
        startupAvatar = null
        avatarBytes = bytes
        avatarDataUrl = url
        bumpToken()
        onAvatarChanged()
    }

    private fun bumpToken() {
        avatarToken = uuidGenerator.nextUuid()
    }

    private suspend fun isStillCurrent(
        id: String,
        generation: Long,
        targetProfile: UserProfile,
        url: String,
        currentGeneration: () -> Long,
        currentProfile: () -> UserProfile?,
    ): Boolean {
        val activeProfile = currentProfile()
        return currentCoroutineContext().isActive &&
            avatarId == id &&
            currentGeneration() == generation &&
            activeProfile?.userId == targetProfile.userId &&
            activeProfile.avatarUrl == url
    }

    companion object {
        private const val MAX_PREFIX_BYTES = 256
        private val INVALID_IMAGE_PREFIXES = listOf(
            "<!doctype",
            "<html",
            "<head",
            "<body",
            "<script",
            "<?xml",
            "{",
            "[",
        )

        fun isValidImageData(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            val prefixLength = minOf(MAX_PREFIX_BYTES, bytes.size)
            val prefix = bytes.decodeToString(0, prefixLength, throwOnInvalidSequence = false)
                .trim()
                .lowercase()
            return INVALID_IMAGE_PREFIXES.none { prefix.startsWith(it) }
        }
    }
}
