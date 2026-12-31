package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.domain.model.DownloadSource
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.parser.NeteaseUrlNormalizer
import com.niki914.neomusic.protocol.parser.arr
import com.niki914.neomusic.protocol.parser.double
import com.niki914.neomusic.protocol.parser.fetchAlbumDetailEnvelope
import com.niki914.neomusic.protocol.parser.fetchSongsByIdsRaw
import com.niki914.neomusic.protocol.parser.isPresentNonNull
import com.niki914.neomusic.protocol.parser.long
import com.niki914.neomusic.protocol.parser.obj
import com.niki914.neomusic.protocol.parser.str
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class NeteasePlaybackGateway(
    private val client: NeteaseHttpClient,
    private val onAuthenticationRequired: (suspend () -> Unit)? = null,
    private val clockMillis: () -> Long = ::currentTimeMillis,
) : PlaybackGateway {

    override suspend fun stream(
        id: Long,
        quality: AudioQuality,
        credential: AuthCredential,
    ): PlaybackStream {
        for (candidate in quality.fallbacks) {
            val response = client.eapiRaw(
                path = "/api/song/enhance/player/url/v1",
                fields = mapOf(
                    "ids" to JsonPrimitive("[$id]"),
                    "level" to JsonPrimitive(candidate.wireValue),
                    "encodeType" to JsonPrimitive("flac"),
                ),
                credential = credential,
                profile = EapiProfile.PLAYBACK,
                retryTls = true,
            )
            val data = response.arr("data") ?: throw DomainError.InvalidResponse()
            val item = data.firstNotNullOfOrNull { element ->
                (element as? JsonObject)?.takeIf { it.long("id") == id }
            } ?: continue
            if (item["freeTrialInfo"].isPresentNonNull()) continue
            val url = NeteaseUrlNormalizer.httpsUrl(item.str("url")) ?: continue
            val checksum = item.str("md5")?.lowercase()?.takeIf(::isValidMd5Hex)
            val resolvedQuality = AudioQuality.resolveServerLevel(
                rawLevel = item.str("level"),
                fileExtension = item.str("type"),
                requested = candidate,
            )
            val expiSeconds = maxOf(0.0, (item.double("expi") ?: DEFAULT_EXPI_SECONDS) - EXPIRY_MARGIN_SECONDS)
            val expiresAtMs = clockMillis() + (expiSeconds * 1_000.0).toLong()
            val byteCount = item.long("size")?.takeIf { it > 0L }
            return PlaybackStream(
                url = url,
                expiresAtMs = expiresAtMs,
                quality = resolvedQuality,
                fileExtension = item.str("type"),
                byteCount = byteCount,
                checksum = checksum,
            )
        }
        throw DomainError.Unavailable()
    }

    override suspend fun accompanimentStream(
        id: Long,
        quality: AudioQuality,
        credential: AuthCredential,
    ): PlaybackStream? {
        val response = client.eapiRaw(
            path = "/api/song/enhance/player/url/v1",
            fields = mapOf(
                "ids" to JsonPrimitive("[$id]"),
                "level" to JsonPrimitive(quality.wireValue),
                "encodeType" to JsonPrimitive("flac"),
                "accompany" to JsonPrimitive("1"),
            ),
            credential = credential,
            profile = EapiProfile.PLAYBACK,
            retryTls = true,
        )
        val data = response.arr("data") ?: return null
        val item = data.firstNotNullOfOrNull { element ->
            (element as? JsonObject)?.takeIf { it.long("id") == id }
        } ?: return null
        val accompanyPrimitive = item["accompany"] as? JsonPrimitive
        val isAccompany = when {
            accompanyPrimitive == null -> false
            accompanyPrimitive.content.equals("true", ignoreCase = true) -> true
            accompanyPrimitive.content == "1" -> true
            else -> false
        }
        if (!isAccompany) return null
        if (item["freeTrialInfo"].isPresentNonNull()) return null
        val url = NeteaseUrlNormalizer.httpsUrl(item.str("url")) ?: return null
        val checksum = item.str("md5")?.lowercase()?.takeIf(::isValidMd5Hex)
        val resolvedQuality = AudioQuality.resolveServerLevel(
            rawLevel = item.str("level"),
            fileExtension = item.str("type"),
            requested = quality,
        )
        val expiSeconds = maxOf(0.0, (item.double("expi") ?: DEFAULT_EXPI_SECONDS) - EXPIRY_MARGIN_SECONDS)
        val expiresAtMs = clockMillis() + (expiSeconds * 1_000.0).toLong()
        val byteCount = item.long("size")?.takeIf { it > 0L }
        return PlaybackStream(
            url = url,
            expiresAtMs = expiresAtMs,
            quality = resolvedQuality,
            fileExtension = item.str("type"),
            byteCount = byteCount,
            checksum = checksum,
            isAccompaniment = true,
        )
    }

    override suspend fun downloadSource(
        id: Long,
        quality: AudioQuality,
        credential: AuthCredential,
    ): DownloadSource {
        for (candidate in quality.fallbacks) {
            currentCoroutineContext().ensureActive()
            val response = client.eapiRaw(
                path = "/api/song/enhance/download/url/v1",
                fields = mapOf(
                    "id" to JsonPrimitive(id),
                    "level" to JsonPrimitive(candidate.wireValue),
                ),
                credential = credential,
                profile = EapiProfile.ACCOUNT,
                retryTls = true,
            )
            val item = response.obj("data") ?: continue
            if (item.long("id") != id) continue
            if (item["freeTrialInfo"].isPresentNonNull()) continue
            val url = NeteaseUrlNormalizer.httpsUrl(item.str("url")) ?: continue
            if (NeteaseUrlNormalizer.hostOf(url) == null) continue
            if (NeteaseUrlNormalizer.hasAuthorityCredentials(url)) continue
            val type = item.str("type")?.lowercase() ?: continue
            if (type !in ALLOWED_DOWNLOAD_TYPES) continue
            val resolvedQuality = AudioQuality.resolveServerLevel(
                rawLevel = item.str("level"),
                fileExtension = type,
                requested = candidate,
            )
            val size = item.long("size")?.takeIf { it > 0L }
            return DownloadSource(url = url, type = type, quality = resolvedQuality, size = size)
        }
        throw DomainError.DownloadFailure(DownloadFailureReason.UNAVAILABLE)
    }

    override suspend fun downloadTracks(
        ids: List<Long>,
        credential: AuthCredential,
    ): List<DownloadTrack> {
        val unique = HashSet<Long>()
        val ordered = ArrayList<Long>(ids.size)
        for (id in ids) {
            if (unique.add(id)) ordered.add(id)
        }
        val batches = ordered.chunked(BATCH_SIZE)
        val tracksById = LinkedHashMap<Long, DownloadTrack>(ordered.size)

        suspend fun fetchBatch(slice: List<Long>): List<DownloadTrack> {
            currentCoroutineContext().ensureActive()
            val response = client.fetchSongsByIdsRaw(slice, credential)
            val privileges = NeteaseSongPayloadParser.privilegeMap(
                NeteaseSongPayloadParser.parsePrivilegeList(response.arr("privileges")),
            )
            return response.arr("songs")?.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val parsed = NeteaseSongPayloadParser.parseDownloadTrack(obj, privileges)
                    ?: return@mapNotNull null
                parsed.takeIf { it.track.id in unique }
            }.orEmpty()
        }

        if (batches.size <= 1) {
            for (batch in batches) {
                for (item in fetchBatch(batch)) tracksById[item.track.id] = item
            }
        } else {
            val semaphore = Semaphore(MAX_CONCURRENCY)
            val collected = coroutineScope {
                batches.map { batch ->
                    async { semaphore.withPermit { fetchBatch(batch) } }
                }.awaitAll()
            }
            for (group in collected) {
                for (item in group) tracksById[item.track.id] = item
            }
        }

        val albumIds = tracksById.values
            .mapNotNull { it.track.albumId }
            .filter { it > 0L }
            .toSet()
            .sorted()

        val albums = fetchAlbums(albumIds, credential)
        val trackIndexByAlbum = HashMap<Long, Map<Long, Int>>()
        for (id in tracksById.keys.toList()) {
            val current = tracksById[id] ?: continue
            val albumId = current.track.albumId ?: continue
            val albumDetail = albums[albumId] ?: continue
            val albumArtist = albumDetail.album.artist.ifEmpty { current.albumArtist }
            var trackNumber = current.trackNumber
            if (trackNumber == 0) {
                val positions = trackIndexByAlbum.getOrPut(albumId) {
                    val map = HashMap<Long, Int>(albumDetail.tracks.size)
                    for ((index, track) in albumDetail.tracks.withIndex()) {
                        if (!map.containsKey(track.id)) map[track.id] = index + 1
                    }
                    map
                }
                positions[id]?.let { trackNumber = it }
            }
            tracksById[id] = current.copy(
                albumArtist = albumArtist,
                year = albumDetail.album.releaseYear,
                trackNumber = trackNumber,
            )
        }
        return ordered.mapNotNull { tracksById[it] }
    }

    override suspend fun reportPlaybackStart(
        trackId: Long,
        sourceId: Long?,
        credential: AuthCredential,
    ) {
        if (trackId <= 0L) return
        val resolvedSource = maxOf(0L, sourceId ?: 0L)
        val logsJson = buildJsonArray {
            add(
                buildJsonObject {
                    put("action", "startplay")
                    putJsonObject("json") {
                        put("id", trackId.toString())
                        put("type", "song")
                        put("mainsite", "1")
                        put("mainsiteWeb", "1")
                        put("content", "id=$resolvedSource")
                    }
                },
            )
        }.toString()
        client.eapiRaw(
            path = "/api/feedback/weblog",
            fields = mapOf("logs" to JsonPrimitive(logsJson)),
            credential = credential,
            profile = EapiProfile.CLIENT_LOG,
            retryTls = true,
        )
    }

    override suspend fun reportPlaybackDuration(
        trackId: Long,
        sourceId: Long?,
        sourceType: PlaybackReportSource,
        seconds: Int,
        endReason: PlaybackReportEndReason,
        downloaded: Boolean,
        wifi: Boolean,
        credential: AuthCredential,
    ) {
        if (trackId <= 0L || seconds <= 0) return
        val resolvedSource = maxOf(0L, sourceId ?: 0L)
        val endValue = when (endReason) {
            PlaybackReportEndReason.PLAY_END -> "playend"
            PlaybackReportEndReason.UI -> "ui"
            PlaybackReportEndReason.INTERRUPT -> "interrupt"
        }
        val sourceValue = when (sourceType) {
            PlaybackReportSource.LIST -> "list"
            PlaybackReportSource.ALBUM -> "album"
        }
        val logsJson = buildJsonArray {
            add(
                buildJsonObject {
                    put("action", "play")
                    putJsonObject("json") {
                        put("download", if (downloaded) 1 else 0)
                        put("end", endValue)
                        put("id", trackId.toString())
                        put("time", seconds.toString())
                        put("type", "song")
                        put("wifi", if (wifi) 1 else 0)
                        put("source", sourceValue)
                        put("mainsite", "1")
                        put("mainsiteWeb", "1")
                        put("content", "id=$resolvedSource")
                        if (resolvedSource > 0L) put("sourceId", resolvedSource.toString())
                    }
                },
            )
        }.toString()
        client.eapiRaw(
            path = "/api/feedback/weblog",
            fields = mapOf("logs" to JsonPrimitive(logsJson)),
            credential = credential,
            profile = EapiProfile.CLIENT_LOG,
            retryTls = true,
        )
    }

    private suspend fun fetchAlbums(
        albumIds: List<Long>,
        credential: AuthCredential,
    ): Map<Long, AlbumDetail> {
        if (albumIds.isEmpty()) return emptyMap()
        val semaphore = Semaphore(MAX_CONCURRENCY)
        val pairs = coroutineScope {
            albumIds.map { albumId ->
                async {
                    semaphore.withPermit {
                        val detail = try {
                            client.fetchAlbumDetailEnvelope(albumId, credential)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: DomainError) {
                            currentCoroutineContext().ensureActive()
                            if (e is DomainError.AuthenticationRequired) {
                                onAuthenticationRequired?.invoke()
                            }
                            null
                        }
                        albumId to detail
                    }
                }
            }.awaitAll()
        }
        val result = HashMap<Long, AlbumDetail>(pairs.size)
        for ((albumId, detail) in pairs) {
            if (detail != null) result[albumId] = detail
        }
        return result
    }

    private fun isValidMd5Hex(value: String): Boolean =
        value.length == 32 && value.all { ch -> ch in '0'..'9' || ch in 'a'..'f' }

    private companion object {
        const val BATCH_SIZE = 100
        const val MAX_CONCURRENCY = 3
        const val DEFAULT_EXPI_SECONDS = 300.0
        const val EXPIRY_MARGIN_SECONDS = 30.0
        val ALLOWED_DOWNLOAD_TYPES = setOf("ncm", "mp3", "flac")
    }
}
