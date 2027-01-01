package com.niki914.neomusic.android

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.RestoredPlaybackIdentity
import com.niki914.neomusic.feature.persistence.FileIdentity
import com.niki914.neomusic.feature.persistence.FileStat
import com.niki914.neomusic.feature.persistence.NeoMusicFeatureDatabase
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.configureFeatureDatabase
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import javax.crypto.KeyGenerator

// WHY: Host unit tests use a JVM PlatformFileSystem because production AndroidFileSystem relies on android.system.Os.
private class JvmTestFileSystem(override val baseDir: String) : PlatformFileSystem {

    override fun resolvePath(relativePath: String): String {
        require(relativePath.isNotBlank()) { "relativePath must not be blank" }
        require(!relativePath.startsWith("/")) { "relativePath must be relative: $relativePath" }
        require(relativePath.split('/').none { it == ".." }) { "relativePath must not escape baseDir: $relativePath" }
        return File(baseDir, relativePath).path
    }

    override fun stat(relativePath: String): FileStat? {
        val path = File(resolvePath(relativePath)).toPath()
        val attrs = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        } catch (_: IOException) {
            return null
        }
        val identity = try {
            val unixAttrs = Files.readAttributes(path, "unix:dev,ino", LinkOption.NOFOLLOW_LINKS)
            val dev = (unixAttrs["dev"] as? Number)?.toLong()
            val ino = (unixAttrs["ino"] as? Number)?.toLong()
            if (dev != null && ino != null) FileIdentity(device = dev, inode = ino) else null
        } catch (_: Exception) {
            null
        }
        return FileStat(
            size = attrs.size(),
            modifiedAtMs = attrs.lastModifiedTime().toMillis(),
            isRegularFile = attrs.isRegularFile,
            isDirectory = attrs.isDirectory,
            isSymlink = attrs.isSymbolicLink,
            identity = identity,
        )
    }

    override fun readBytes(relativePath: String): ByteArray? {
        val path = File(resolvePath(relativePath)).toPath()
        return try {
            if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) Files.readAllBytes(path) else null
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    override fun readText(relativePath: String): String? = readBytes(relativePath)?.decodeToString()

    override fun writeBytesAtomically(relativePath: String, bytes: ByteArray) {
        val target = File(resolvePath(relativePath))
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".${target.name}.tmp-${UUID.randomUUID()}")
        try {
            FileOutputStream(temp).use { it.write(bytes) }
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    override fun writeTextAtomically(relativePath: String, text: String) {
        writeBytesAtomically(relativePath, text.encodeToByteArray())
    }

    override fun deleteFile(relativePath: String): Boolean =
        Files.deleteIfExists(File(resolvePath(relativePath)).toPath())

    override fun deleteRecursively(relativePath: String) {
        deleteEntryRecursively(File(resolvePath(relativePath)))
    }

    private fun deleteEntryRecursively(entry: File) {
        val path = entry.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (!Files.isSymbolicLink(path) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.newDirectoryStream(path).use { stream ->
                for (child in stream) {
                    deleteEntryRecursively(child.toFile())
                }
            }
        }
        Files.deleteIfExists(path)
    }

    override fun ensureDirectory(relativePath: String) {
        Files.createDirectories(File(resolvePath(relativePath)).toPath())
    }

    override fun listEntries(relativePath: String): List<String> {
        val path = File(resolvePath(relativePath)).toPath()
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        return try {
            Files.newDirectoryStream(path).use { stream -> stream.map { it.fileName.toString() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun touchModifiedTime(relativePath: String, epochMillis: Long): Boolean {
        val file = File(resolvePath(relativePath))
        if (!file.exists()) return false
        return file.setLastModified(epochMillis)
    }

    override fun hardLink(sourceRelativePath: String, destinationRelativePath: String): Boolean {
        val source = File(resolvePath(sourceRelativePath)).toPath()
        val destination = File(resolvePath(destinationRelativePath))
        destination.parentFile?.mkdirs()
        return try {
            Files.createLink(destination.toPath(), source)
            true
        } catch (_: FileAlreadyExistsException) {
            false
        }
    }

    override fun atomicReplace(sourceRelativePath: String, destinationRelativePath: String) {
        val source = File(resolvePath(sourceRelativePath)).toPath()
        val destination = File(resolvePath(destinationRelativePath))
        destination.parentFile?.mkdirs()
        try {
            Files.move(
                source,
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun streamReadChunks(
        relativePath: String,
        chunkSize: Int,
        onChunk: (buffer: ByteArray, length: Int) -> Unit,
    ) {
        require(chunkSize > 0) { "chunkSize must be positive" }
        FileInputStream(File(resolvePath(relativePath))).use { input ->
            val buffer = ByteArray(chunkSize)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                onChunk(buffer, read)
            }
        }
    }
}

// WHY: Host unit tests only have stub android.jar; Unsafe allocation avoids stub constructors while overriding only getDatabasePath for Room.
private fun allocateStubWrapper(): ContextWrapper {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val theUnsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val allocateInstance = unsafeClass.getMethod("allocateInstance", Class::class.java)
    return allocateInstance.invoke(theUnsafe.get(null), ContextWrapper::class.java) as ContextWrapper
}

private class StubContext : ContextWrapper(allocateStubWrapper()) {
    override fun getDatabasePath(name: String): File = File(name)
}

// WHY: BundledSQLiteDriver loads the desktop native lib extracted into build/tmp/sqlite-native by extractSqliteNative.

private fun stubContext(): Context {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val theUnsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val allocateInstance = unsafeClass.getMethod("allocateInstance", Class::class.java)
    return allocateInstance.invoke(theUnsafe.get(null), StubContext::class.java) as Context
}

class NeoMusicAndroidRuntimeColdStartTest {
    private var tempRoot: File? = null

    @After
    fun tearDown() {
        tempRoot?.deleteRecursively()
        tempRoot = null
    }

    private fun profileEngine(): HttpClientEngine = MockEngine { request ->
        if (request.url.encodedPath.contains("account/get")) {
            respond("""{"code":200,"profile":{"userId":42,"nickname":"Niki"}}""")
        } else {
            respond("""{"code":200}""")
        }
    }

    private fun notFoundEngine(): HttpClientEngine = MockEngine {
        respond("", HttpStatusCode.NotFound)
    }

    @Test
    fun coldStartRestoresSessionAcrossRuntimeInstances() = runBlocking {
        val root = Files.createTempDirectory("neomusic-android-cold-start").toFile()
        tempRoot = root
        val paths = NeoMusicAndroidPaths.under(root.absolutePath)
        val sessionFile = File(paths.rootDir, "session.enc")
        val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val dbPath = File(paths.rootDir, paths.databaseName).absolutePath

        // WHY: Android Room requires a Context eagerly; stubContext() overrides only getDatabasePath.
        fun openDatabase(): NeoMusicFeatureDatabase {
            val builder = Room.databaseBuilder<NeoMusicFeatureDatabase>(stubContext(), dbPath)
                .setDriver(BundledSQLiteDriver())
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            return configureFeatureDatabase(builder)
        }

        fun openRuntime(): NeoMusicAndroidRuntime = NeoMusicAndroidRuntime.createForTesting(
            paths = paths,
            database = openDatabase(),
            credentialStore = AndroidCredentialStore(
                storageFile = sessionFile,
                cipher = AesGcmSessionCipher(secretKey),
            ),
            neteaseEngine = profileEngine(),
            amllEngine = notFoundEngine(),
            fileSystemFactory = { dir -> JvmTestFileSystem(dir) },
        )

        val first = openRuntime()
        try {
            first.accountStore.completeLogin(AuthCredential("music-u-token", "csrf-token"))
            assertEquals(
                AccountValidationState.VALID,
                first.accountStore.state.value.validationState,
            )
            assertTrue("encrypted session must persist to disk", sessionFile.exists())
        } finally {
            first.close()
        }
        first.close()

        val second = openRuntime()
        try {
            second.accountStore.restore()
            val state = second.accountStore.state.value
            assertTrue(state.hasRestored)
            assertEquals(AccountValidationState.VALID, state.validationState)
            assertNotNull(state.profile)
            assertEquals(42L, state.profile?.userId)
            assertEquals("Niki", state.profile?.nickname)
            assertEquals(
                RestoredPlaybackIdentity.SignedIn("42"),
                state.restoredPlaybackIdentity,
            )
        } finally {
            second.close()
        }
        second.close()
    }
}
