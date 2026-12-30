package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.gateway.CredentialStore
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class AccountTestSignal {
    private val deferred = CompletableDeferred<Unit>()
    fun open() {
        deferred.complete(Unit)
    }

    suspend fun await() {
        deferred.await()
    }
}

internal class AccountTestRequest<T> {
    val started = AccountTestSignal()
    val cancelled = AccountTestSignal()
    private val result = CompletableDeferred<Result<T>>()

    fun finish(value: T) {
        result.complete(Result.success(value))
    }

    fun fail(error: Throwable) {
        result.complete(Result.failure(error))
    }

    suspend fun awaitValue(allowFinishOnCancel: Boolean = false): T {
        started.open()
        return if (allowFinishOnCancel) {
            try {
                result.await().getOrThrow()
            } catch (error: CancellationException) {
                cancelled.open()
                withContext(NonCancellable) {
                    result.await().getOrThrow()
                }
            }
        } else {
            try {
                result.await().getOrThrow()
            } catch (error: CancellationException) {
                cancelled.open()
                throw error
            }
        }
    }
}

internal class AccountTestStorage : CredentialStore {
    var saved: SavedSession? = null
    var reads = 0
    val writes = mutableListOf<SavedSession>()
    var deletions = 0
    var cacheClears = 0
    var avatarSnapshot: AccountAvatarSnapshot? = null
    val snapshotWrites = mutableListOf<AccountAvatarSnapshot>()
    val avatarEvents = mutableListOf<String>()
    val clearedCookies = mutableListOf<String>()
    var readError: Throwable? = null
    var saveError: Throwable? = null
    var deleteError: Throwable? = null
    var validationError: Throwable? = null
    var clearCookiesError: Throwable? = null
    var beforeRead: (suspend () -> Unit)? = null
    var beforeSave: (suspend (SavedSession) -> Unit)? = null
    var beforeSnapshotSave: (suspend (AccountAvatarSnapshot) -> Unit)? = null
    var afterSnapshotSave: ((AccountAvatarSnapshot) -> Unit)? = null

    override suspend fun read(): SavedSession? {
        reads += 1
        beforeRead?.invoke()
        readError?.let { throw it }
        return saved
    }

    override suspend fun save(session: SavedSession) {
        writes += session
        beforeSave?.invoke(session)
        saveError?.let { throw it }
        saved = session
    }

    override suspend fun delete() {
        deletions += 1
        deleteError?.let { throw it }
        saved = null
    }

    fun clearAvatars() {
        cacheClears += 1
        avatarSnapshot = null
        avatarEvents += "cleared"
    }

    suspend fun saveAvatar(bytes: ByteArray, profile: UserProfile) {
        val snapshot = AccountAvatarSnapshot(profile.userId, profile.avatarUrl, bytes)
        beforeSnapshotSave?.invoke(snapshot)
        avatarSnapshot = snapshot
        snapshotWrites += snapshot
        avatarEvents += "saved:${profile.userId}"
        afterSnapshotSave?.invoke(snapshot)
    }
}

internal open class FakeSessionStore : SessionStorePort {
    var currentSession: SavedSession? = null
    var activeUserId: Long? = null
    val activations = mutableListOf<Pair<SavedSession?, Boolean>>()
    var authHandler: (suspend () -> Unit)? = null

    override suspend fun activate(session: SavedSession?, refresh: Boolean) {
        currentSession = session
        activeUserId = session?.profile?.userId
        activations += session to refresh
    }

    override fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) {
        authHandler = handler
    }
}

internal class FakeRefreshableSessionPort : FakeSessionStore(), RefreshableSessionPort {
    var loginRefreshes = 0

    override suspend fun refreshAfterLogin() {
        loginRefreshes += 1
    }
}

internal class FakeDownloadSessionPort : FakeSessionStore(), DownloadSessionPort {
    var restoreCalls = 0
    val nonCellularUpdates = mutableListOf<Boolean>()

    override suspend fun restore() {
        restoreCalls += 1
    }

    override fun updateNonCellularPath(unavailable: Boolean) {
        nonCellularUpdates += unavailable
    }
}

internal class FakeMusicSessionPort : FakeSessionStore(), MusicSessionPort {
    override var currentUserId: Long? = null
    val musicActivations = mutableListOf<Triple<SavedSession?, Boolean, Boolean>>()
    val purgedOwners = mutableListOf<Long>()
    var purgeError: Throwable? = null
    var flushCalls = 0
    var flushHook: (suspend (() -> Boolean) -> Unit)? = null
    var loginRefreshes = 0

    override suspend fun activate(session: SavedSession?, refresh: Boolean) {
        activateMusic(session, refresh, preservePriorOwnerDiskState = false)
    }

    override suspend fun activateMusic(
        session: SavedSession?,
        refresh: Boolean,
        preservePriorOwnerDiskState: Boolean,
    ) {
        currentSession = session
        activeUserId = session?.profile?.userId
        currentUserId = session?.profile?.userId
        musicActivations += Triple(session, refresh, preservePriorOwnerDiskState)
    }

    override suspend fun purgeDiskState(ownerId: Long) {
        purgedOwners += ownerId
        purgeError?.let { throw it }
    }

    override suspend fun flushPendingPlaybackReportsBeforeLogout(whileCurrent: () -> Boolean) {
        flushCalls += 1
        flushHook?.invoke(whileCurrent)
    }

    override suspend fun refreshAfterLogin() {
        loginRefreshes += 1
    }
}

internal class FakeAvatarLoader(
    private val cached: suspend (String) -> ByteArray? = { null },
    private val loader: suspend (String) -> ByteArray = { ByteArray(0) },
    private val onClear: () -> Unit = {},
) : AvatarLoaderPort {
    override suspend fun cachedAvatar(url: String): ByteArray? = cached(url)
    override suspend fun loadAvatar(url: String): ByteArray = loader(url)
    override suspend fun clearAvatarCache() = onClear()
}

internal class FakeStartupAvatarPort(
    private val storage: AccountTestStorage,
) : StartupAvatarPort {
    override suspend fun loadSnapshot(): AccountAvatarSnapshot? = storage.avatarSnapshot

    override suspend fun saveSnapshot(imageBytes: ByteArray, profile: UserProfile) {
        storage.saveAvatar(imageBytes, profile)
    }

    override suspend fun clearSnapshot() {
        storage.avatarSnapshot = null
    }
}

internal class FakeAccountGateway(
    private val storage: AccountTestStorage,
    private val validate: suspend (AuthCredential) -> UserProfile,
) : AccountGateway {
    override suspend fun profile(credential: AuthCredential): UserProfile = validate(credential)
    override suspend fun clearSessionCookies(credential: AuthCredential) {
        storage.clearCookiesError?.let { throw it }
        storage.clearedCookies += credential.token
    }
}

internal fun makeTestAccount(
    scope: CoroutineScope,
    storage: AccountTestStorage,
    validate: suspend (AuthCredential) -> UserProfile,
    cached: suspend (String) -> ByteArray? = { null },
    avatar: suspend (String) -> ByteArray = { ByteArray(0) },
    startupAvatar: AccountAvatarSnapshot? = null,
    music: MusicSessionPort? = null,
    home: RefreshableSessionPort? = null,
    artists: RefreshableSessionPort? = null,
    downloads: DownloadSessionPort? = null,
    search: SessionStorePort? = null,
    startupAvatarPort: StartupAvatarPort? = FakeStartupAvatarPort(storage),
): NeteaseAccountStore = NeteaseAccountStore(
    accountGateway = FakeAccountGateway(storage, validate),
    credentialStore = storage,
    scope = scope,
    music = music,
    home = home,
    artists = artists,
    downloads = downloads,
    search = search,
    avatarLoader = FakeAvatarLoader(cached = cached, loader = avatar, onClear = { storage.clearAvatars() }),
    startupAvatarPort = startupAvatarPort,
    initialStartupAvatar = startupAvatar,
)
