package com.niki914.neomusic.feature.persistence

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtomicJsonAndFileSystemTest {

    @Test
    fun atomicJsonStoreRecoversFromGoodSnapshotAndStrictReadPreservesCorruption() =
        withTempDirectory { dir ->
            runTest {
                val fs = platformFileSystem(dir)
                val store = AtomicJsonStore(fs, "state/index.json")

                assertNull(store.readTextWithFallback())
                assertNull(store.readTextStrict())

                val validJson = """{"version":1,"items":["a","b"]}"""
                store.writeText(validJson)
                assertEquals(validJson, store.readTextWithFallback())
                assertEquals(validJson, fs.readText("state/index.json.good"))

                val corruptJson = "{broken-json"
                fs.writeTextAtomically("state/index.json", corruptJson)

                assertEquals(corruptJson, store.readTextStrict())
                assertEquals(corruptJson, fs.readText("state/index.json"))

                assertEquals(validJson, store.readTextWithFallback())
                assertEquals(validJson, fs.readText("state/index.json"))

                store.writeText(corruptJson, updateGoodSnapshot = true)
                assertEquals(validJson, fs.readText("state/index.json.good"))

                store.delete()
                assertNull(fs.stat("state/index.json"))
                assertNull(fs.stat("state/index.json.good"))
            }
        }

    @Test
    fun hardLinkRejectsExistingDestinationAndFileIdentityMatchesLinkedFiles() {
        withTempDirectory { dir ->
            val fs = platformFileSystem(dir)
            fs.writeBytesAtomically("src/audio.bin", byteArrayOf(10, 20, 30, 40))

            assertTrue(fs.hardLink("src/audio.bin", "dst/audio.bin"))
            assertFalse(fs.hardLink("src/audio.bin", "dst/audio.bin"))

            val sourceStat = fs.stat("src/audio.bin")
            val destStat = fs.stat("dst/audio.bin")
            assertNotNull(sourceStat)
            assertNotNull(destStat)
            assertTrue(sourceStat.isRegularFile)
            assertEquals(4L, sourceStat.size)
            assertNotNull(sourceStat.identity)
            assertEquals(sourceStat.identity, destStat.identity)

            fs.writeBytesAtomically("src/replacement.bin", byteArrayOf(50, 60))
            fs.atomicReplace("src/replacement.bin", "src/audio.bin")

            val replacedStat = fs.stat("src/audio.bin")
            assertNotNull(replacedStat)
            assertNotNull(replacedStat.identity)
            assertNotEquals(destStat.identity, replacedStat.identity)
            assertContentEquals(byteArrayOf(50, 60), fs.readBytes("src/audio.bin"))
            assertContentEquals(byteArrayOf(10, 20, 30, 40), fs.readBytes("dst/audio.bin"))
        }
    }

    @Test
    fun statDetectsSymlinkWithoutFollowing() {
        withTempDirectory { dir ->
            val fs = platformFileSystem(dir)
            fs.writeTextAtomically("real/file.txt", "hello")
            createSymlink(
                targetPath = fs.resolvePath("real/file.txt"),
                linkPath = "$dir/link.txt",
            )
            val linkStat = fs.stat("link.txt")
            assertNotNull(linkStat)
            assertTrue(linkStat.isSymlink)
            assertFalse(linkStat.isRegularFile)
            assertNull(fs.readBytes("link.txt"))
        }
    }

    @Test
    fun streamReadChunksReadsWholeFileInPieces() {
        withTempDirectory { dir ->
            val fs = platformFileSystem(dir)
            val expected = ByteArray(1024) { (it % 127).toByte() }
            fs.writeBytesAtomically("blob.bin", expected)

            val collected = mutableListOf<Byte>()
            var chunkCount = 0
            fs.streamReadChunks("blob.bin", chunkSize = 200) { buffer, length ->
                chunkCount += 1
                for (i in 0 until length) {
                    collected.add(buffer[i])
                }
            }
            assertEquals(6, chunkCount)
            assertContentEquals(expected, collected.toByteArray())
        }
    }

    @Test
    fun directoryOperationsAndPathSafety() {
        withTempDirectory { dir ->
            val fs = platformFileSystem(dir)
            fs.ensureDirectory("nested/sub")
            assertTrue(fs.stat("nested/sub")?.isDirectory == true)
            fs.writeTextAtomically("nested/sub/a.txt", "a")
            fs.writeTextAtomically("nested/sub/b.txt", "b")
            assertEquals(setOf("a.txt", "b.txt"), fs.listEntries("nested/sub").toSet())
            assertTrue(fs.touchModifiedTime("nested/sub/a.txt", 1_700_000_000_000L))
            assertFalse(fs.deleteFile("nested/sub/missing.txt"))
            assertTrue(fs.deleteFile("nested/sub/a.txt"))
            fs.deleteRecursively("nested")
            assertNull(fs.stat("nested"))

            assertFailsWith<IllegalArgumentException> { fs.resolvePath("") }
            assertFailsWith<IllegalArgumentException> { fs.resolvePath("   ") }
            assertFailsWith<IllegalArgumentException> { fs.resolvePath("/etc/passwd") }
            assertFailsWith<IllegalArgumentException> { fs.resolvePath("../escape") }
            assertFailsWith<IllegalArgumentException> { fs.resolvePath("a/../b") }
            assertFailsWith<IllegalArgumentException> { fs.resolvePath("bad\u0000name") }
        }
    }
}
