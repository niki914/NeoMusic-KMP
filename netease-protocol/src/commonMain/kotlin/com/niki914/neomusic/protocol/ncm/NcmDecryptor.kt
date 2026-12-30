package com.niki914.neomusic.protocol.ncm

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.protocol.crypto.NeteaseCrypto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class UnwrappedAudio(
    val format: String,
    val byteCount: Long,
    val bytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean = this === other || (
        other is UnwrappedAudio && format == other.format &&
            byteCount == other.byteCount && bytes.contentEquals(other.bytes)
        )

    override fun hashCode(): Int =
        31 * (31 * format.hashCode() + byteCount.hashCode()) + (bytes?.contentHashCode() ?: 0)
}

object NcmDecryptor {
    private val NCM_MAGIC = "CTENFDAM".encodeToByteArray()
    private val CORE_KEY = "hzHRAmso5kInbaxW".encodeToByteArray()
    private val KEY_PREFIX = "neteasecloudmusic".encodeToByteArray()
    private const val CHUNK_SIZE = 256 * 1024
    private const val SNIFF_LIMIT = 64

    fun sniffAudioFormat(bytes: ByteArray): String? {
        val tagLen = id3v2TotalLength(bytes) ?: return rawMagicFormat(bytes, 0)
        if (tagLen > 0 && bytes.size > tagLen) rawMagicFormat(bytes, tagLen)?.let { return it }
        return "mp3"
    }

    fun unwrap(input: ByteArray, declaredType: String): UnwrappedAudio {
        if (!startsWith(input, NCM_MAGIC)) {
            val format = sniffAudioFormat(input) ?: throw rejectedHeader(declaredType)
            return UnwrappedAudio(format = format, byteCount = input.size.toLong(), bytes = input)
        }
        var pos = 10
        if (input.size < pos) throw damaged()
        fun readBytes(n: Int): ByteArray {
            if (n < 0 || n > input.size - pos) throw damaged()
            return input.copyOfRange(pos, pos + n).also { pos += n }
        }
        fun readU32(): Long = leUint32(readBytes(4))
        fun skip(n: Long) { if (n < 0 || n > (input.size - pos).toLong()) throw damaged(); pos += n.toInt() }

        val mask = deriveMask(readBytes(validateKeyLen(readU32())))
        skip(readU32())
        skip(5)
        skip(resolveCoverSkip(readU32(), readU32()))
        val len = input.size - pos
        if (len <= 0) throw damaged()
        val out = ByteArray(len) { i -> (input[pos + i].toInt() xor mask[i and 255].toInt()).toByte() }
        val format = sniffAudioFormat(out) ?: throw unsupported()
        return UnwrappedAudio(format = format, byteCount = len.toLong(), bytes = out)
    }

    suspend fun unwrapStream(
        readChunk: suspend (ByteArray) -> Int,
        writeChunk: suspend (ByteArray, Int) -> Unit,
        declaredType: String,
        onCompleteSniff: (suspend () -> ByteArray?)? = null,
    ): UnwrappedAudio {
        currentCoroutineContext().ensureActive()
        val reader = ChunkReader(readChunk)
        val prefix = reader.readUpTo(SNIFF_LIMIT)
        val tracker = FormatTracker()
        val buf = ByteArray(CHUNK_SIZE)
        if (!startsWith(prefix, NCM_MAGIC)) {
            if (prefix.isEmpty() || (id3v2TotalLength(prefix) == null && rawMagicFormat(prefix, 0) == null)) {
                throw rejectedHeader(declaredType)
            }
            tracker.observe(prefix, prefix.size, 0L)
            writeChunk(prefix, prefix.size)
            var total = prefix.size.toLong()
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = reader.readInto(buf)
                if (n <= 0) break
                tracker.observe(buf, n, total)
                writeChunk(buf, n)
                total += n
            }
            return UnwrappedAudio(tracker.finalize(onCompleteSniff) ?: throw rejectedHeader(declaredType), total)
        }
        if (prefix.size < 10) throw damaged()
        reader.unread(prefix, 10)
        val mask = deriveMask(reader.readExact(validateKeyLen(leUint32(reader.readExact(4)))))
        reader.skip(leUint32(reader.readExact(4)))
        reader.skip(5)
        reader.skip(resolveCoverSkip(leUint32(reader.readExact(4)), leUint32(reader.readExact(4))))
        var offset = 0
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = reader.readInto(buf)
            if (n <= 0) break
            for (i in 0 until n) buf[i] = (buf[i].toInt() xor mask[(offset + i) and 255].toInt()).toByte()
            tracker.observe(buf, n, total)
            if (tracker.failedEarly) throw unsupported()
            writeChunk(buf, n)
            total += n
            offset = (offset + n) and 255
        }
        if (total <= 0L) throw damaged()
        currentCoroutineContext().ensureActive()
        return UnwrappedAudio(tracker.finalize(onCompleteSniff) ?: throw unsupported(), total)
    }

    private fun validateKeyLen(len: Long): Int =
        if (len in 1L..4096L && len % 16L == 0L) len.toInt() else throw damaged()

    private fun deriveMask(encrypted: ByteArray): ByteArray {
        for (i in encrypted.indices) encrypted[i] = (encrypted[i].toInt() xor 0x64).toByte()
        val plain = try { NeteaseCrypto.aes128EcbDecrypt(encrypted, CORE_KEY) } catch (_: DomainError) { throw damaged() }
        if (plain.size <= KEY_PREFIX.size || !startsWith(plain, KEY_PREFIX)) throw damaged()
        val keyLen = plain.size - KEY_PREFIX.size
        val box = IntArray(256) { it }
        var prev = 0
        for (i in 0 until 256) {
            val next = (box[i] + prev + (plain[KEY_PREFIX.size + i % keyLen].toInt() and 0xFF)) and 255
            val tmp = box[i]; box[i] = box[next]; box[next] = tmp
            prev = next
        }
        return ByteArray(256) { o -> val j = (o + 1) and 255; val bj = box[j]; box[(bj + box[(bj + j) and 255]) and 255].toByte() }
    }

    private fun resolveCoverSkip(cap: Long, len: Long): Long = when {
        cap > 0L -> if (len in 0L..cap) cap else throw damaged()
        len > 0L -> len
        else -> 0L
    }

    private fun id3v2TotalLength(b: ByteArray): Int? {
        if (b.size < 3 || !matchAscii(b, 0, "ID3")) return null
        if (b.size < 10) return 0
        val b3 = b[3].toInt() and 0xFF; val b4 = b[4].toInt() and 0xFF; val b5 = b[5].toInt() and 0xFF
        val b6 = b[6].toInt() and 0xFF; val b7 = b[7].toInt() and 0xFF
        val b8 = b[8].toInt() and 0xFF; val b9 = b[9].toInt() and 0xFF
        if (b3 >= 0xFF || b4 >= 0xFF || ((b6 or b7 or b8 or b9) and 0x80) != 0) return 0
        val payload = (b6 shl 21) or (b7 shl 14) or (b8 shl 7) or b9
        return 10 + payload + if ((b5 and 0x10) != 0) 10 else 0
    }

    private fun rawMagicFormat(b: ByteArray, start: Int, len: Int = b.size): String? {
        if (start >= len) return null
        if (len - start >= 8 && matchAscii(b, start + 4, "ftyp")) return "m4a"
        var i = start; var pad = 0
        while (b[i] == 0.toByte() && pad < 64 && len - i > 4) { i++; pad++ }
        val rem = len - i
        if (rem >= 4 && matchAscii(b, i, "fLaC")) return "flac"
        if (rem >= 8 && matchAscii(b, i + 4, "ftyp")) return "m4a"
        if (rem >= 12 && matchAscii(b, i, "RIFF") && matchAscii(b, i + 8, "WAVE")) return "wav"
        if (rem >= 4 && matchAscii(b, i, "OggS")) return "ogg"
        if (rem >= 2 && (b[i].toInt() and 0xFF) == 0xFF) {
            val b1 = b[i + 1].toInt() and 0xFF
            if ((b1 and 0xE0) == 0xE0) {
                if (((b1 ushr 1) and 0x03) == 0) return if ((b1 and 0xF6) == 0xF0) "aac" else null
                if (((b1 ushr 3) and 0x03) != 0x01) return "mp3"
            }
        }
        return null
    }

    private fun matchAscii(b: ByteArray, off: Int, s: String): Boolean {
        if (off + s.length > b.size) return false
        for (i in s.indices) if (b[off + i] != s[i].code.toByte()) return false
        return true
    }

    private fun leUint32(b: ByteArray): Long =
        (b[0].toLong() and 0xFFL) or ((b[1].toLong() and 0xFFL) shl 8) or
            ((b[2].toLong() and 0xFFL) shl 16) or ((b[3].toLong() and 0xFFL) shl 24)

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean =
        data.size >= prefix.size && prefix.indices.all { data[it] == prefix[it] }

    private fun rejectedHeader(declared: String): DomainError = if (declared.lowercase() == "ncm") damaged() else unsupported()
    private fun damaged(): DomainError = DomainError.DownloadFailure(DownloadFailureReason.DAMAGED_CONTAINER)
    private fun unsupported(): DomainError = DomainError.DownloadFailure(DownloadFailureReason.UNSUPPORTED_AUDIO)

    private class FormatTracker {
        private val initial = ByteArray(SNIFF_LIMIT)
        private val afterId3 = ByteArray(SNIFF_LIMIT)
        private var initialCount = 0
        private var afterId3Count = 0
        private var id3TagLen: Int? = null
        private var detected: String? = null
        var failedEarly = false; private set

        fun observe(chunk: ByteArray, len: Int, offset: Long) {
            if (initialCount < SNIFF_LIMIT) {
                val copy = minOf(SNIFF_LIMIT - initialCount, len)
                chunk.copyInto(initial, initialCount, 0, copy)
                initialCount += copy
                if (id3TagLen == null && detected == null && initialCount >= 12) {
                    val tag = id3v2TotalLength(initial)
                    if (tag != null) {
                        id3TagLen = tag
                        if (tag in 1 until initialCount) {
                            val n = minOf(SNIFF_LIMIT, initialCount - tag)
                            initial.copyInto(afterId3, 0, tag, tag + n)
                            afterId3Count = n
                        }
                    } else detected = rawMagicFormat(initial, 0, initialCount)
                        ?: if (initialCount >= SNIFF_LIMIT) { failedEarly = true; null } else null
                }
            }
            val tag = id3TagLen ?: return
            if (tag <= 0 || afterId3Count >= SNIFF_LIMIT) return
            val wStart = tag.toLong(); val wEnd = wStart + SNIFF_LIMIT; val cEnd = offset + len
            if (cEnd > wStart && offset < wEnd) {
                val from = maxOf(offset, wStart); val to = minOf(cEnd, wEnd)
                val dst = (from - wStart).toInt(); val n = (to - from).toInt()
                chunk.copyInto(afterId3, dst, (from - offset).toInt(), (from - offset).toInt() + n)
                afterId3Count = maxOf(afterId3Count, dst + n)
            }
        }

        suspend fun finalize(onCompleteSniff: (suspend () -> ByteArray?)?): String? {
            if (detected != null && id3TagLen == null) return detected
            id3TagLen?.let { tag ->
                if (tag > 0 && afterId3Count > 0) rawMagicFormat(afterId3, 0, afterId3Count)?.let { return it }
                onCompleteSniff?.invoke()?.let { sniffAudioFormat(it)?.let { f -> return f } }
                return "mp3"
            }
            if (initialCount > 0) sniffAudioFormat(initial.copyOf(initialCount))?.let { return it }
            return onCompleteSniff?.invoke()?.let { sniffAudioFormat(it) }
        }
    }

    private class ChunkReader(private val readChunk: suspend (ByteArray) -> Int) {
        private var pending = ByteArray(0)
        private var pos = 0

        fun unread(data: ByteArray, from: Int) { if (from < data.size) { pending = data; pos = from } }

        suspend fun readInto(dst: ByteArray): Int {
            val avail = pending.size - pos
            if (avail > 0) {
                val n = minOf(avail, dst.size)
                pending.copyInto(dst, 0, pos, pos + n)
                pos += n
                if (pos == pending.size) { pending = ByteArray(0); pos = 0 }
                return n
            }
            return readChunk(dst)
        }

        suspend fun readUpTo(max: Int): ByteArray {
            val out = ByteArray(max); var total = 0
            while (total < max) {
                val tmp = ByteArray(max - total); val n = readInto(tmp)
                if (n <= 0) break
                tmp.copyInto(out, total, 0, n); total += n
            }
            return if (total == max) out else out.copyOf(total)
        }

        suspend fun readExact(count: Int): ByteArray = readUpTo(count).also { if (it.size != count) throw damaged() }

        suspend fun skip(count: Long) {
            if (count < 0L) throw damaged()
            var rem = count
            val scratch = ByteArray(minOf(count, CHUNK_SIZE.toLong()).toInt().coerceAtLeast(1))
            while (rem > 0L) {
                val avail = pending.size - pos
                if (avail > 0) {
                    val drop = minOf(avail.toLong(), rem).toInt()
                    pos += drop; rem -= drop
                    if (pos == pending.size) { pending = ByteArray(0); pos = 0 }
                    continue
                }
                val want = minOf(scratch.size.toLong(), rem).toInt()
                val buf = if (want == scratch.size) scratch else ByteArray(want)
                val n = readChunk(buf)
                if (n <= 0) throw damaged()
                if (n > want) { unread(buf, want); rem -= want } else rem -= n
            }
        }
    }
}
