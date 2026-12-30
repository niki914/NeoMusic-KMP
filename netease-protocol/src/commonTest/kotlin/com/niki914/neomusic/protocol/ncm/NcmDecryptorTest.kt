package com.niki914.neomusic.protocol.ncm

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.protocol.crypto.NeteaseCrypto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NcmDecryptorTest {
    private val flacSample = "fLaC".encodeToByteArray() + ByteArray(64) { (it % 251).toByte() }
    private val mp3Sample = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64) + ByteArray(64) { 1 }

    @Test
    fun decodesMultiChunkV1AndV2CoversAndId3BoundaryFlac() = runTest {
        val multiChunk = flacSample + ByteArray(600_013) { ((it * 7 + 13) % 251).toByte() }
        val v1Ncm = makeSyntheticNcm(multiChunk, coverCapacity = 0, coverLength = 137)
        val v1Out = streamUnwrap(v1Ncm, "mp3")
        assertEquals("flac", v1Out.first.format)
        assertEquals(multiChunk.size.toLong(), v1Out.first.byteCount)
        assertContentEquals(multiChunk, v1Out.second)

        for (payloadLength in listOf(262_132, 524_276)) {
            val wrapped = prependId3v2Padding(payloadLength, flacSample)
            val ncm = makeSyntheticNcm(wrapped, coverCapacity = 32, coverLength = 16)
            val (meta, out) = streamUnwrap(ncm, "mp3")
            assertEquals("flac", meta.format, "Failed at payloadLength=$payloadLength")
            assertContentEquals(wrapped, out)
        }

        val mp3Ncm = makeSyntheticNcm(mp3Sample, coverCapacity = 16, coverLength = 8)
        val unwrappedMp3 = NcmDecryptor.unwrap(mp3Ncm, "flac")
        assertEquals("mp3", unwrappedMp3.format)
        assertContentEquals(mp3Sample, unwrappedMp3.bytes)
    }

    @Test
    fun ordinaryAudioUsesDetectedFormatAndPreservesBytes() = runTest {
        for ((expected, bytes) in listOf("flac" to flacSample, "mp3" to mp3Sample)) {
            val direct = NcmDecryptor.unwrap(bytes, "ncm")
            assertEquals(expected, direct.format)
            assertContentEquals(bytes, direct.bytes)
            val (streamMeta, streamed) = streamUnwrap(bytes, "ncm")
            assertEquals(expected, streamMeta.format)
            assertContentEquals(bytes, streamed)
        }
        assertEquals("m4a", NcmDecryptor.sniffAudioFormat(ByteArray(4) + "ftypisom".encodeToByteArray()))
        assertEquals("wav", NcmDecryptor.sniffAudioFormat("RIFF".encodeToByteArray() + ByteArray(4) + "WAVE".encodeToByteArray()))
        assertEquals("ogg", NcmDecryptor.sniffAudioFormat("OggS".encodeToByteArray() + ByteArray(4)))
        assertEquals("aac", NcmDecryptor.sniffAudioFormat(byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0, 0)))
    }

    @Test
    fun rejectsTruncatedCorruptAndServerErrorContainers() = runTest {
        val ncm = makeSyntheticNcm(flacSample, coverCapacity = 32, coverLength = 16)
        val damagedCases = listOf(0, 8, 12, 30, 64, 90).map { ncm.copyOf(it) } +
            listOf(10, 14).map { o -> ncm.copyOf().also { it[o] = (it[o].toInt() xor 0xFF).toByte() } }
        val unsupportedCases = listOf(
            ncm.copyOf(114),
            ncm.copyOf().also { it[114] = (it[114].toInt() xor 0xFF).toByte() },
        )

        for (bad in damagedCases) {
            assertEquals(DownloadFailureReason.DAMAGED_CONTAINER, assertFailsWith<DomainError.DownloadFailure> { NcmDecryptor.unwrap(bad, "ncm") }.reason)
            assertEquals(DownloadFailureReason.DAMAGED_CONTAINER, assertFailsWith<DomainError.DownloadFailure> { streamUnwrap(bad, "ncm") }.reason)
        }
        for (bad in unsupportedCases) {
            assertEquals(DownloadFailureReason.UNSUPPORTED_AUDIO, assertFailsWith<DomainError.DownloadFailure> { NcmDecryptor.unwrap(bad, "ncm") }.reason)
            assertEquals(DownloadFailureReason.UNSUPPORTED_AUDIO, assertFailsWith<DomainError.DownloadFailure> { streamUnwrap(bad, "ncm") }.reason)
        }

        val errorJson = """{"code":403}""".encodeToByteArray()
        for ((declared, expectedReason) in listOf(
            "mp3" to DownloadFailureReason.UNSUPPORTED_AUDIO,
            "flac" to DownloadFailureReason.UNSUPPORTED_AUDIO,
            "ncm" to DownloadFailureReason.DAMAGED_CONTAINER,
        )) {
            val err = assertFailsWith<DomainError.DownloadFailure> { NcmDecryptor.unwrap(errorJson, declared) }
            assertEquals(expectedReason, err.reason)
        }
    }

    @Test
    fun streamRejectsErrorBodyWithoutWritingAndHandlesFragmentedId3Header() = runTest {
        val errorJson = """{"code":403}""".encodeToByteArray()
        for ((declared, expectedReason) in listOf(
            "mp3" to DownloadFailureReason.UNSUPPORTED_AUDIO,
            "ncm" to DownloadFailureReason.DAMAGED_CONTAINER,
        )) {
            var pos = 0
            var written = 0
            val err = assertFailsWith<DomainError.DownloadFailure> {
                NcmDecryptor.unwrapStream(
                    readChunk = { buf ->
                        if (pos >= errorJson.size) return@unwrapStream -1
                        val n = minOf(buf.size, errorJson.size - pos)
                        errorJson.copyInto(buf, 0, pos, pos + n)
                        pos += n
                        n
                    },
                    writeChunk = { _, len -> written += len },
                    declaredType = declared,
                )
            }
            assertEquals(expectedReason, err.reason)
            assertEquals(0, written)
        }

        val wrapped = prependId3v2Padding(payloadLength = 0, audio = flacSample)
        val ncm = makeSyntheticNcm(wrapped, coverCapacity = 32, coverLength = 16)
        val headerEnd = 111
        val boundaries = intArrayOf(headerEnd, headerEnd + 11, headerEnd + 12, ncm.size)
        var boundaryIdx = 0
        var pos = 0
        val chunks = mutableListOf<ByteArray>()
        val meta = NcmDecryptor.unwrapStream(
            readChunk = { buf ->
                if (pos >= ncm.size) return@unwrapStream -1
                while (boundaryIdx < boundaries.size && boundaries[boundaryIdx] <= pos) boundaryIdx++
                val limit = if (boundaryIdx < boundaries.size) boundaries[boundaryIdx] else ncm.size
                val n = minOf(buf.size, limit - pos)
                ncm.copyInto(buf, 0, pos, pos + n)
                pos += n
                n
            },
            writeChunk = { buf, len -> chunks += buf.copyOf(len) },
            declaredType = "mp3",
        )
        val out = ByteArray(chunks.sumOf { it.size })
        var dst = 0
        for (c in chunks) {
            c.copyInto(out, dst)
            dst += c.size
        }
        assertEquals("flac", meta.format)
        assertContentEquals(wrapped, out)
    }

    private suspend fun streamUnwrap(input: ByteArray, declaredType: String): Pair<UnwrappedAudio, ByteArray> {
        var pos = 0
        val chunks = mutableListOf<ByteArray>()
        val meta = NcmDecryptor.unwrapStream(
            readChunk = { buf ->
                if (pos >= input.size) return@unwrapStream -1
                val n = minOf(buf.size, input.size - pos)
                input.copyInto(buf, 0, pos, pos + n)
                pos += n
                n
            },
            writeChunk = { buf, len -> chunks += buf.copyOf(len) },
            declaredType = declaredType,
        )
        val out = ByteArray(chunks.sumOf { it.size })
        var dst = 0
        for (c in chunks) {
            c.copyInto(out, dst)
            dst += c.size
        }
        return meta to out
    }

    private fun prependId3v2Padding(payloadLength: Int, audio: ByteArray): ByteArray {
        val header = byteArrayOf(
            0x49, 0x44, 0x33, 0x03, 0x00, 0x00,
            ((payloadLength ushr 21) and 0x7F).toByte(),
            ((payloadLength ushr 14) and 0x7F).toByte(),
            ((payloadLength ushr 7) and 0x7F).toByte(),
            (payloadLength and 0x7F).toByte(),
        )
        return header + ByteArray(payloadLength) + audio
    }

    private fun makeSyntheticNcm(audio: ByteArray, coverCapacity: Int, coverLength: Int): ByteArray {
        fun le32(v: Int): ByteArray = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
        val rc4Key = "NeoMusicMultiChunkKey2026".encodeToByteArray()
        val keyPlain = "neteasecloudmusic".encodeToByteArray() + rc4Key
        val xoredKey = NeteaseCrypto.aes128EcbEncrypt(keyPlain, "hzHRAmso5kInbaxW".encodeToByteArray())
            .map { (it.toInt() xor 0x64).toByte() }.toByteArray()

        val box = IntArray(256) { it }
        var prev = 0
        for (i in 0 until 256) {
            val next = (box[i] + prev + (rc4Key[i % rc4Key.size].toInt() and 0xFF)) and 255
            val tmp = box[i]; box[i] = box[next]; box[next] = tmp
            prev = next
        }
        val mask = ByteArray(256) { off ->
            val j = (off + 1) and 255
            box[(box[j] + box[(box[j] + j) and 255]) and 255].toByte()
        }
        val coverSkip = if (coverCapacity > 0) coverCapacity else coverLength
        val encAudio = ByteArray(audio.size) { i -> (audio[i].toInt() xor mask[i and 255].toInt()).toByte() }
        return "CTENFDAM".encodeToByteArray() + byteArrayOf(0x02, 0x00) + le32(xoredKey.size) + xoredKey +
            le32(0) + ByteArray(5) + le32(coverCapacity) + le32(coverLength) + ByteArray(coverSkip) + encAudio
    }
}
