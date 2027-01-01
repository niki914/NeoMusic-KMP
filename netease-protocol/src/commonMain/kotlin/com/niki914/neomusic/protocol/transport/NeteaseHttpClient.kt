// githooks:ignore-file file-token-limit
package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.crypto.EapiCodec
import com.niki914.neomusic.protocol.crypto.NeteaseCrypto
import com.niki914.neomusic.protocol.crypto.SortedJson
import com.niki914.neomusic.protocol.crypto.WeapiCodec
import com.niki914.neomusic.protocol.crypto.toHexString
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLParserException
import io.ktor.http.Url
import io.ktor.http.content.ByteArrayContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

enum class EapiProfile { ACCOUNT, CLIENT_LOG, PLAYBACK, SEARCH, RECOMMEND }

interface DeviceIdProvider {
    fun deviceId(): String
}

class InMemoryDeviceIdProvider(
    private val randomHex: (Int) -> String = { NeteaseCrypto.randomBytes(it).toHexString(uppercase = false) },
) : DeviceIdProvider {
    private val cached: String by lazy { randomHex(26).uppercase() }
    override fun deviceId(): String = cached
}

internal data class PreparedHttpRequest(
    val url: Url,
    val headers: Map<String, String>,
    val body: String,
    val credential: AuthCredential?,
    val snapshot: CookieSnapshot,
)

internal data class WeapiRawResponse(
    val envelope: JsonObject,
    val setCookieHeaders: List<String>,
    val finalUrl: Url,
)

data class RawHttpResponse(
    val statusCode: Int,
    val contentType: String?,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RawHttpResponse) return false
        return statusCode == other.statusCode &&
            contentType == other.contentType &&
            body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + (contentType?.hashCode() ?: 0)
        result = 31 * result + body.contentHashCode()
        return result
    }
}

class NeteaseHttpClient(
    engine: HttpClientEngine? = null,
    private val deviceIdProvider: DeviceIdProvider = InMemoryDeviceIdProvider(),
    private val clockMillis: () -> Long = ::currentTimeMillis,
    private val delayMillis: suspend (Long) -> Unit = { delay(it) },
    private val randomHex: (Int) -> String = { NeteaseCrypto.randomBytes(it).toHexString(uppercase = false) },
) : AutoCloseable {
    private val ownsEngine = engine == null
    private val resolvedEngine: HttpClientEngine = engine ?: createNeteaseHttpEngine()
    private val httpClient = HttpClient(resolvedEngine) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = TIMEOUT_MS; connectTimeoutMillis = TIMEOUT_MS; socketTimeoutMillis = TIMEOUT_MS
        }
    }
    internal val sessionCookieJar = SessionCookieJar(clockMillis)
    val deviceId: String get() = deviceIdProvider.deviceId()

    override fun close() {
        httpClient.close()
        if (ownsEngine) {
            resolvedEngine.close()
        }
    }

    suspend fun eapiRaw(
        path: String,
        fields: Map<String, JsonElement> = emptyMap(),
        credential: AuthCredential? = null,
        profile: EapiProfile = EapiProfile.ACCOUNT,
        retryTls: Boolean = (profile == EapiProfile.PLAYBACK),
    ): JsonObject {
        currentCoroutineContext().ensureActive()
        val raw = validatedBytes(prepareEapiRequest(path, fields, credential, profile), retryTls || profile == EapiProfile.PLAYBACK)
        val bytes = if (profile == EapiProfile.RECOMMEND) EapiCodec.decryptRecommendResponse(raw) else raw
        return parseAndValidateEnvelope(bytes, requiresAuthFor301 = true)
    }

    suspend fun weapiRaw(
        path: String,
        fields: Map<String, JsonElement> = emptyMap(),
        credential: AuthCredential? = null,
        retryEmptyResponse: Boolean = true,
        retryTls: Boolean = false,
    ): JsonObject {
        val attempts = if (retryEmptyResponse) 3 else 1
        for (attempt in 0 until attempts) {
            currentCoroutineContext().ensureActive()
            val prepared = prepareWeapiRequest(path, fields, credential)
            try {
                return parseAndValidateEnvelope(validatedBytes(prepared, retryTls), requiresAuthFor301 = false)
            } catch (e: DomainError.EmptyResponse) {
                if (attempt + 1 >= attempts) throw e
                delayMillis(180L * (attempt + 1))
            }
        }
        throw DomainError.InvalidResponse()
    }

    internal suspend fun weapiRawWithHeaders(
        path: String,
        fields: Map<String, JsonElement> = emptyMap(),
        credential: AuthCredential? = null,
        retryEmptyResponse: Boolean = true,
        retryTls: Boolean = false,
    ): WeapiRawResponse {
        val attempts = if (retryEmptyResponse) 3 else 1
        for (attempt in 0 until attempts) {
            currentCoroutineContext().ensureActive()
            val prepared = prepareWeapiRequest(path, fields, credential)
            try {
                val raw = validatedRaw(prepared, retryTls)
                val envelope = parseJsonObject(raw.bytes) ?: throw DomainError.InvalidResponse()
                envelope.strictInt("code") ?: throw DomainError.InvalidResponse()
                return WeapiRawResponse(envelope, raw.setCookieHeaders, raw.finalUrl)
            } catch (e: DomainError.EmptyResponse) {
                if (attempt + 1 >= attempts) throw e
                delayMillis(180L * (attempt + 1))
            }
        }
        throw DomainError.InvalidResponse()
    }

    suspend fun rawPost(url: String, headers: Map<String, String>, body: ByteArray, contentType: String): ByteArray {
        currentCoroutineContext().ensureActive()
        val target = parseRequestUrl(url)
        val response = executePost(target, headers, ByteArrayContent(body, ContentType.parse(contentType)))
        currentCoroutineContext().ensureActive()
        val status = response.status.value
        if (status == 401) throw DomainError.AuthenticationRequired
        if (status !in 200..299) throw DomainError.Http(status)
        return response.readRawBytes()
    }

    suspend fun rawGet(url: String, headers: Map<String, String> = emptyMap()): RawHttpResponse {
        currentCoroutineContext().ensureActive()
        val target = parseRequestUrl(url)
        val response = executeRequest(HttpMethod.Get, target, headers, null)
        currentCoroutineContext().ensureActive()
        return RawHttpResponse(
            statusCode = response.status.value,
            contentType = response.headers[HttpHeaders.ContentType],
            body = response.readRawBytes(),
        )
    }

    private fun parseRequestUrl(url: String): Url = try {
        Url(url)
    } catch (e: URLParserException) {
        throw DomainError.RequestEncoding("Invalid URL: $url", e)
    } catch (e: IllegalArgumentException) {
        throw DomainError.RequestEncoding("Invalid URL: $url", e)
    }

    suspend fun clearSessionCookies(credential: AuthCredential) = sessionCookieJar.clear(credential)

    internal suspend fun prepareEapiRequest(
        path: String,
        fields: Map<String, JsonElement> = emptyMap(),
        credential: AuthCredential? = null,
        profile: EapiProfile = EapiProfile.ACCOUNT,
    ): PreparedHttpRequest {
        if (!path.startsWith("/api/") || path.length <= 5) throw DomainError.RequestEncoding("Invalid EAPI path: $path")
        val domain = if (profile == EapiProfile.CLIENT_LOG) "https://clientlog.music.163.com" else "https://interface.music.163.com"
        val url = Url(domain + "/eapi/" + path.removePrefix("/api/"))
        val snapshot = sessionCookieJar.snapshot(credential, url)
        val sessionCookie = snapshot.cookie
        val tsMs = clockMillis()
        val tsSec = tsMs / 1000L
        val usesDesktop = profile == EapiProfile.ACCOUNT || profile == EapiProfile.CLIENT_LOG
        val devId = deviceId
        val header = linkedMapOf<String, String>()
        val cookies: LinkedHashMap<String, String>
        val userAgent: String

        when (profile) {
            EapiProfile.RECOMMEND -> {
                header.putAll(mapOf(
                    "os" to "android", "osver" to "14", "appver" to "9.6.05", "channel" to "netease",
                    "versioncode" to "9006005", "mobilename" to "Pixel 8", "buildver" to "260923162310",
                    "resolution" to "2268x1080", "deviceId" to devId, "__csrf" to (credential?.csrfToken ?: ""),
                    "requestId" to "${tsMs}_${Random.nextInt(1000, 10000)}",
                ))
                if (credential != null) header["MUSIC_U"] = credential.token
                cookies = LinkedHashMap(header)
                cookies["sDeviceId"] = devId
                cookies["WNMCID"] = "${devId.take(6).lowercase()}.$tsMs.01.0"
                cookies["WEVNSM"] = "1.0.0"
                cookies["_ntes_nuid"] = devId.take(32)
                if (sessionCookie == null) cookies["NMTID"] = "00O" + randomHex(19)
                userAgent = RECOMMEND_UA
            }
            EapiProfile.ACCOUNT, EapiProfile.CLIENT_LOG -> {
                header.putAll(mapOf(
                    "os" to (if (profile == EapiProfile.CLIENT_LOG) "osx" else "pc"),
                    "appver" to DESKTOP_APP_VER, "osver" to DESKTOP_OS_VER, "channel" to "netease",
                    "versioncode" to "140", "mobilename" to "", "resolution" to "1920x1080",
                    "deviceId" to devId, "buildver" to tsSec.toString(),
                    "__csrf" to (credential?.csrfToken ?: ""),
                    "requestId" to "${tsMs}_${Random.nextInt(1000, 10000)}",
                ))
                if (credential != null) header["MUSIC_U"] = credential.token
                cookies = LinkedHashMap(header)
                userAgent = DESKTOP_UA
            }
            EapiProfile.PLAYBACK, EapiProfile.SEARCH -> {
                header.putAll(mapOf(
                    "os" to "ios", "appver" to IOS_APP_VER, "osver" to IOS_OS_VER,
                    "buildver" to tsSec.toString(), "channel" to "distribution",
                    "__csrf" to (credential?.csrfToken ?: ""), "requestId" to "${tsMs}_0000",
                ))
                if (credential != null) header["MUSIC_U"] = credential.token
                cookies = linkedMapOf("os" to "ios", "appver" to IOS_APP_VER, "__remember_me" to "true")
                if (credential != null) {
                    cookies["MUSIC_U"] = credential.token
                    credential.csrfToken?.let { cookies["__csrf"] = it }
                }
                userAgent = IOS_UA
            }
        }
        sessionCookie?.let { header[it.name] = it.value }
        val payload = LinkedHashMap(fields)
        val headerObj = JsonObject(header.mapValues { JsonPrimitive(it.value) })
        payload["header"] = if (profile == EapiProfile.RECOMMEND) JsonPrimitive(SortedJson.encodeToString(headerObj)) else headerObj
        payload["e_r"] = JsonPrimitive(profile == EapiProfile.RECOMMEND)
        val headers = linkedMapOf(
            HttpHeaders.UserAgent to userAgent,
            HttpHeaders.Cookie to buildCookieHeader(cookies, sessionCookie),
        )
        if (usesDesktop) headers[HttpHeaders.Referrer] = "https://music.163.com/"
        return PreparedHttpRequest(url, headers, EapiCodec.encodePayload(path, JsonObject(payload)), credential, snapshot)
    }

    internal suspend fun prepareWeapiRequest(
        path: String,
        fields: Map<String, JsonElement> = emptyMap(),
        credential: AuthCredential? = null,
    ): PreparedHttpRequest {
        if (!path.startsWith("/api/") || path.length <= 5) throw DomainError.RequestEncoding("Invalid WEAPI path: $path")
        val url = Url("https://music.163.com/weapi/" + path.removePrefix("/api/"))
        val snapshot = sessionCookieJar.snapshot(credential, url)
        val sessionCookie = snapshot.cookie
        val payload = LinkedHashMap(fields).apply { put("csrf_token", JsonPrimitive(credential?.csrfToken ?: "")) }
        val tsMs = clockMillis()
        val devId = deviceId
        val cookies = linkedMapOf(
            "__csrf" to (credential?.csrfToken ?: ""), "os" to "pc", "appver" to DESKTOP_APP_VER,
            "osver" to DESKTOP_OS_VER, "channel" to "netease", "deviceId" to devId,
            "__remember_me" to "true", "ntes_kaola_ad" to "1", "_ntes_nuid" to devId,
            "_ntes_nnid" to "$devId,$tsMs", "WEVNSM" to "1.0.0",
            "WNMCID" to "${devId.take(6).lowercase()}.$tsMs.01.0",
        )
        if (credential != null) cookies["MUSIC_U"] = credential.token
        if (sessionCookie == null) cookies["NMTID"] = "00O" + randomHex(19)
        val headers = linkedMapOf(
            HttpHeaders.Origin to "https://music.163.com", HttpHeaders.Referrer to "https://music.163.com",
            HttpHeaders.UserAgent to WEB_UA, HttpHeaders.Cookie to buildCookieHeader(cookies, sessionCookie),
        )
        return PreparedHttpRequest(url, headers, WeapiCodec.encodePayload(JsonObject(payload)), credential, snapshot)
    }

    private data class ValidatedRaw(
        val bytes: ByteArray,
        val setCookieHeaders: List<String>,
        val finalUrl: Url,
    )

    private suspend fun validatedBytes(prepared: PreparedHttpRequest, retryTls: Boolean): ByteArray =
        validatedRaw(prepared, retryTls).bytes

    private suspend fun validatedRaw(prepared: PreparedHttpRequest, retryTls: Boolean): ValidatedRaw {
        val (response, finalUrl) = postWithRedirectsAndTlsRetry(prepared, retryTls)
        currentCoroutineContext().ensureActive()
        val setCookieHeaders = splitSetCookieHeaders(response.headers.getAll(HttpHeaders.SetCookie).orEmpty())
        if (sameOrigin(prepared.url, finalUrl)) {
            sessionCookieJar.accept(prepared.credential, prepared.snapshot.generation, finalUrl, setCookieHeaders)
        }
        val status = response.status.value
        if (status !in 200..299) throw if (status == 401) DomainError.AuthenticationRequired else DomainError.Http(status)
        val bytes = response.readRawBytes()
        if (bytes.isEmpty()) throw DomainError.EmptyResponse(status)
        return ValidatedRaw(bytes, setCookieHeaders, finalUrl)
    }

    private suspend fun postWithRedirectsAndTlsRetry(prepared: PreparedHttpRequest, retryTls: Boolean): Pair<HttpResponse, Url> {
        currentCoroutineContext().ensureActive()
        return try {
            followRedirects(prepared)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // githooks:ignore bare-catch Ktor engines throw platform-specific network exceptions; CancellationException is rethrown above
            currentCoroutineContext().ensureActive()
            if (retryTls && isTlsConnectionError(e)) {
                currentCoroutineContext().ensureActive()
                followRedirects(prepared)
            } else throw e
        }
    }

    private suspend fun followRedirects(prepared: PreparedHttpRequest): Pair<HttpResponse, Url> {
        var method = HttpMethod.Post
        var content: ByteArrayContent? = ByteArrayContent(prepared.body.encodeToByteArray(), ContentType.Application.FormUrlEncoded)
        var currentHeaders = prepared.headers
        var currentUrl = prepared.url
        val enforceSameOrigin = prepared.credential != null || prepared.snapshot.cookie != null
        for (hop in 0..MAX_REDIRECTS) {
            val response = executeRequest(method, currentUrl, currentHeaders, content)
            val status = response.status.value
            val location = response.headers[HttpHeaders.Location]
            if (status !in REDIRECT_STATUSES || location.isNullOrBlank() || hop == MAX_REDIRECTS) {
                return response to currentUrl
            }
            val nextUrl = resolveRedirectUrl(currentUrl, location) ?: return response to currentUrl
            val leavingOrigin = !sameOrigin(currentUrl, nextUrl)
            if (enforceSameOrigin && !allowsRedirect(currentUrl, nextUrl, prepared.credential, prepared.snapshot.cookie)) {
                return response to currentUrl
            }
            val switchesToGet = status in GET_REDIRECT_STATUSES
            if (leavingOrigin) {
                if (method == HttpMethod.Post && !switchesToGet) {
                    return response to currentUrl
                }
                currentHeaders = currentHeaders.filterKeys { it.lowercase() !in STRIPPED_CROSS_ORIGIN_HEADERS }
            }
            if (switchesToGet) {
                method = HttpMethod.Get
                content = null
            }
            currentUrl = nextUrl
        }
        throw DomainError.InvalidResponse()
    }

    internal suspend fun allowsRedirect(origin: Url, target: Url, credential: AuthCredential?, auxCookie: StoredCookie?): Boolean =
        sameOrigin(origin, target) && (auxCookie == null || sessionCookieJar.matches(credential, target, auxCookie))

    private suspend fun executePost(url: Url, headers: Map<String, String>, content: ByteArrayContent): HttpResponse =
        executeRequest(HttpMethod.Post, url, headers, content)

    private suspend fun executeRequest(
        method: HttpMethod,
        url: Url,
        headers: Map<String, String>,
        content: ByteArrayContent?,
    ): HttpResponse = try {
        httpClient.request(url) {
            this.method = method
            headers.forEach { (k, v) -> header(k, v) }
            if (content != null) setBody(content)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) { // githooks:ignore bare-catch Ktor engines throw platform-specific network exceptions; CancellationException is rethrown above
        currentCoroutineContext().ensureActive()
        throw classifyNetworkError(e)
    }

    companion object {
        private const val TIMEOUT_MS = 20_000L
        private const val MAX_REDIRECTS = 5
        private const val IOS_APP_VER = "9.0.90"
        private const val IOS_OS_VER = "18.0"
        private const val DESKTOP_APP_VER = "3.1.17.204416"
        private const val DESKTOP_OS_VER = "Microsoft-Windows-10-Professional-build-19045-64bit"
        private const val DESKTOP_UA = "NeteaseMusic $IOS_APP_VER/5038 (iPhone; iOS 16.2; zh_CN)"
        private const val IOS_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148"
        private const val RECOMMEND_UA = "NeteaseMusic/9.6.05.260923162310(9006005);Dalvik/2.1.0 (Linux; U; Android 14; Pixel 8 Build/AP2A)"
        private const val WEB_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val GET_REDIRECT_STATUSES = setOf(301, 302, 303)
        private val STRIPPED_CROSS_ORIGIN_HEADERS = setOf(
            HttpHeaders.Cookie.lowercase(),
            HttpHeaders.Origin.lowercase(),
            HttpHeaders.Referrer.lowercase(),
        )

        fun decodingFallbackError(bytes: ByteArray, statusCode: Int = 200, requiresAuthFor301: Boolean = true): DomainError =
            buildDecodingFallbackError(bytes, statusCode, requiresAuthFor301)

        internal fun isBusinessMessage(message: String): Boolean = isBusinessMessageText(message)
    }
}
