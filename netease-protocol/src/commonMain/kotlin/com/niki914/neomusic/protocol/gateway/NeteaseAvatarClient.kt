package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.parser.NeteaseUrlNormalizer
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class NeteaseAvatarClient(
    private val client: NeteaseHttpClient,
) {
    suspend fun fetchAvatar(url: String): ByteArray {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) ||
            NeteaseUrlNormalizer.hostOf(trimmed) == null
        ) {
            throw DomainError.InvalidResponse()
        }
        currentCoroutineContext().ensureActive()
        val response = client.rawGet(trimmed)
        currentCoroutineContext().ensureActive()
        if (response.statusCode !in 200..299 ||
            !isSupportedImageResponse(response.body, response.contentType)
        ) {
            throw DomainError.InvalidResponse()
        }
        return response.body
    }

    fun isSupportedImageResponse(bytes: ByteArray, contentType: String?): Boolean =
        Companion.isSupportedImageResponse(bytes, contentType)

    companion object {
        fun isSupportedImageResponse(bytes: ByteArray, contentType: String?): Boolean {
            if (bytes.size < 4) return false
            val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (mime.isNotEmpty() && !mime.startsWith("image/") && mime != "application/octet-stream") {
                return false
            }
            val b0 = bytes.unsignedAt(0)
            val b1 = bytes.unsignedAt(1)
            val b2 = bytes.unsignedAt(2)
            val b3 = bytes.unsignedAt(3)
            if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
            if (bytes.size >= 8 &&
                b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 &&
                bytes.unsignedAt(4) == 0x0D && bytes.unsignedAt(5) == 0x0A &&
                bytes.unsignedAt(6) == 0x1A && bytes.unsignedAt(7) == 0x0A
            ) {
                return true
            }
            if (bytes.size >= 6 &&
                b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38 &&
                (bytes.unsignedAt(4) == 0x37 || bytes.unsignedAt(4) == 0x39) &&
                bytes.unsignedAt(5) == 0x61
            ) {
                return true
            }
            if (bytes.size >= 12 &&
                b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
                bytes.unsignedAt(8) == 0x57 && bytes.unsignedAt(9) == 0x45 &&
                bytes.unsignedAt(10) == 0x42 && bytes.unsignedAt(11) == 0x50
            ) {
                return true
            }
            if (bytes.size >= 12 &&
                bytes.unsignedAt(4) == 0x66 && bytes.unsignedAt(5) == 0x74 &&
                bytes.unsignedAt(6) == 0x79 && bytes.unsignedAt(7) == 0x70
            ) {
                return true
            }
            if (b0 == 0x42 && b1 == 0x4D && bytes.size >= 26) return true
            if ((b0 == 0x49 && b1 == 0x49 && b2 == 0x2A && b3 == 0x00) ||
                (b0 == 0x4D && b1 == 0x4D && b2 == 0x00 && b3 == 0x2A)
            ) {
                return true
            }
            return false
        }

        private fun ByteArray.unsignedAt(index: Int): Int = this[index].toInt() and 0xFF
    }
}
