package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NeteaseAvatarClientTest {
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val gif87a = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x37, 0x61)
    private val gif89a = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)
    private val webp = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)
    private val heif = byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70, 0x68, 0x65, 0x69, 0x63)
    private val bmp = ByteArray(26).also { it[0] = 0x42; it[1] = 0x4D }
    private val tiffLe = byteArrayOf(0x49, 0x49, 0x2A, 0x00)
    private val tiffBe = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A)

    @Test
    fun rejectsHttpAndInvalidUrls() = runTest {
        var calls = 0
        val client = NeteaseAvatarClient(
            makeTestHttpClient {
                calls++
                respond(jpeg, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
            },
        )
        assertFailsWith<DomainError.InvalidResponse> { client.fetchAvatar("http://example.com/a.jpg") }
        assertFailsWith<DomainError.InvalidResponse> { client.fetchAvatar("https:///a.jpg") }
        assertFailsWith<DomainError.InvalidResponse> { client.fetchAvatar("not-a-url") }
        assertTrue(calls == 0)
    }

    @Test
    fun rejectsNon2xxAndNonImageContentType() = runTest {
        val notFound = NeteaseAvatarClient(
            makeTestHttpClient {
                respond(jpeg, HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "image/jpeg"))
            },
        )
        assertFailsWith<DomainError.InvalidResponse> { notFound.fetchAvatar("https://example.com/a.jpg") }

        val htmlMime = NeteaseAvatarClient(
            makeTestHttpClient {
                respond(jpeg, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
            },
        )
        assertFailsWith<DomainError.InvalidResponse> { htmlMime.fetchAvatar("https://example.com/a.jpg") }

        val valid = NeteaseAvatarClient(
            makeTestHttpClient {
                respond(png, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png; charset=binary"))
            },
        )
        assertContentEquals(png, valid.fetchAvatar("https://example.com/a.png"))
    }

    @Test
    fun validatesAllSupportedMagicByteSignaturesAndRejectsInvalidPayloads() {
        val avatarClient = NeteaseAvatarClient(makeTestHttpClient { respond("") })
        for (sample in listOf(jpeg, png, gif87a, gif89a, webp, heif, bmp, tiffLe, tiffBe)) {
            assertTrue(avatarClient.isSupportedImageResponse(sample, "image/jpeg"))
            assertTrue(avatarClient.isSupportedImageResponse(sample, "application/octet-stream"))
            assertTrue(avatarClient.isSupportedImageResponse(sample, null))
        }
        assertFalse(avatarClient.isSupportedImageResponse(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), "image/jpeg"))
        assertFalse(avatarClient.isSupportedImageResponse(ByteArray(25).also { it[0] = 0x42; it[1] = 0x4D }, "image/bmp"))
        assertFalse(avatarClient.isSupportedImageResponse("not an image".encodeToByteArray(), "image/png"))
        assertFalse(avatarClient.isSupportedImageResponse(jpeg, "text/html"))
    }
}
