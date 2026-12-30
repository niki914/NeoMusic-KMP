package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class NeteasePrivilege(
    val id: Long? = null,
    val st: Int? = null,
    val pl: Int? = null,
    val fee: Int? = null,
    val cs: Boolean? = null,
)

internal data class ParsedPlaylistEnvelope(
    val playlist: Playlist,
    val trackIds: List<Long>?,
    val addedTimesMs: Map<Long, Long>,
    val tracks: List<Track>,
)

object NeteaseSongPayloadParser {
    const val MISSING_VALUE_PLACEHOLDER = "——"

    fun textOrPlaceholder(value: String?): String =
        value?.trim()?.takeIf { it.isNotEmpty() } ?: MISSING_VALUE_PLACEHOLDER

    fun realText(value: String?): String? {
        val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.takeUnless { it == MISSING_VALUE_PLACEHOLDER }
    }

    fun validCatalogId(id: Long?): Long? = id?.takeIf { it > 0L }

    fun parsePrivilege(obj: JsonObject): NeteasePrivilege = NeteasePrivilege(
        id = obj.long("id"),
        st = obj.int("st"),
        pl = obj.int("pl"),
        fee = obj.int("fee"),
        cs = obj.flexibleBool("cs"),
    )

    fun parsePrivilegeList(array: JsonArray?): List<NeteasePrivilege> =
        array?.mapNotNull { (it as? JsonObject)?.let(::parsePrivilege) }.orEmpty()

    fun privilegeMap(vararg lists: List<NeteasePrivilege>?): Map<Long, NeteasePrivilege> {
        val map = LinkedHashMap<Long, NeteasePrivilege>()
        for (list in lists) {
            if (list == null) continue
            for (item in list) {
                val id = item.id
                if (id != null && id > 0L) map[id] = item
            }
        }
        return map
    }

    fun isUnavailable(
        embedded: NeteasePrivilege?,
        external: NeteasePrivilege?,
        status: Int?,
    ): Boolean {
        val st = embedded?.st ?: external?.st ?: status ?: 0
        val cs = embedded?.cs ?: external?.cs
        return st < 0 && cs != true
    }

    fun parseMusicTrack(
        obj: JsonObject,
        privileges: Map<Long, NeteasePrivilege> = emptyMap(),
    ): Track? {
        val id = obj.long("id") ?: return null
        val name = obj.str("name") ?: ""
        val artistEntries = parseLossyArtistEntries(obj.arr("ar"))
        val albumObj = obj.obj("al")
        val durationMs = obj.double("dt") ?: 0.0
        val trackNumber = maxOf(0, obj.int("no") ?: 0)
        val cdText = obj.trimmedStr("cd") ?: obj.int("cd")?.toString()
        val discNumber = maxOf(1, cdText?.toIntOrNull() ?: 1)
        val embedded = obj.obj("privilege")?.let(::parsePrivilege)
        val status = obj.int("status")
        val unavailable = isUnavailable(embedded, privileges[id], status)
        return buildTrack(
            id = id,
            name = name,
            artistNames = artistEntries.mapNotNull { it.displayName },
            albumId = albumObj?.long("id"),
            albumName = albumObj?.str("name"),
            albumPicUrl = albumObj?.str("picUrl"),
            durationMs = durationMs,
            unavailable = unavailable,
            credits = artistEntries.mapNotNull { it.reference },
            trackNumber = trackNumber,
            discNumber = discNumber,
        )
    }

    fun parseMusicTrackList(
        array: JsonArray?,
        privileges: Map<Long, NeteasePrivilege> = emptyMap(),
    ): List<Track> = array?.mapNotNull { (it as? JsonObject)?.let { item -> parseMusicTrack(item, privileges) } }.orEmpty()

    fun parseDownloadTrack(
        obj: JsonObject,
        privileges: Map<Long, NeteasePrivilege> = emptyMap(),
    ): DownloadTrack? {
        val track = parseMusicTrack(obj, privileges) ?: return null
        val cleanArtists = track.artists?.filter { it.id > 0L }?.ifEmpty { null }
        val normalized = track.copy(
            albumId = validCatalogId(track.albumId),
            artists = cleanArtists,
            trackNumber = null,
            discNumber = null,
        )
        return DownloadTrack(
            track = normalized,
            albumArtist = normalized.artist,
            trackNumber = track.trackNumber ?: 0,
            discNumber = track.discNumber ?: 1,
            year = null,
        )
    }

    fun parseHomeTrack(obj: JsonObject): Track? {
        val id = obj.long("id") ?: return null
        val artistEntries = parseLossyArtistEntries(obj.arr("artists") ?: obj.arr("ar"))
        val albumObj = obj.obj("album") ?: obj.obj("al")
        val durationMs = obj.double("duration") ?: obj.double("dt") ?: 0.0
        val title = obj.str("name") ?: ""
        val embedded = obj.obj("privilege")?.let(::parsePrivilege)
        val status = obj.int("status")
        val unavailable = isUnavailable(embedded, external = null, status = status)
        return buildTrack(
            id = id,
            name = title,
            artistNames = artistEntries.mapNotNull { it.displayName },
            albumId = albumObj?.long("id"),
            albumName = albumObj?.str("name"),
            albumPicUrl = albumObj?.str("picUrl"),
            durationMs = durationMs,
            unavailable = unavailable,
            credits = artistEntries.mapNotNull { it.reference },
            trackNumber = null,
            discNumber = null,
        )
    }

    fun parseSearchTrack(
        obj: JsonObject,
        privileges: Map<Long, NeteasePrivilege> = emptyMap(),
    ): Track? {
        val id = obj.long("id") ?: return null
        val name = obj.str("name") ?: return null
        val performers = (obj.arr("ar") ?: obj.arr("artists"))
            ?.mapNotNull { (it as? JsonObject)?.let(::parseArtistRef) }
            .orEmpty()
        val albumObj = obj.obj("al") ?: obj.obj("album")
        val durationMs = obj.double("dt") ?: obj.double("duration") ?: 0.0
        val embedded = obj.obj("privilege")?.let(::parsePrivilege)
        val status = obj.int("status")
        val unavailable = isUnavailable(embedded, privileges[id], status)
        return buildTrack(
            id = id,
            name = name,
            artistNames = performers.map { it.name },
            albumId = albumObj?.long("id"),
            albumName = albumObj?.str("name"),
            albumPicUrl = albumObj?.str("picUrl"),
            durationMs = durationMs,
            unavailable = unavailable,
            credits = performers.filter { it.id > 0L }.ifEmpty { null },
            trackNumber = null,
            discNumber = null,
        )
    }

    fun parseArtistRef(obj: JsonObject): ArtistRef? {
        val id = obj.long("id") ?: return null
        val name = obj.str("name") ?: return null
        return ArtistRef(
            id = id,
            name = name,
            artworkUrl = NeteaseArtworkUrl.artist(obj.str("img1v1Url"), obj.str("picUrl")),
        )
    }

    fun parseAlbum(obj: JsonObject): Album? {
        val id = obj.long("id") ?: return null
        val title = obj.str("name") ?: return null
        val artistsList = obj.arr("artists")
            ?.mapNotNull { (it as? JsonObject)?.let(::parseArtistRef) }
            .orEmpty()
        val singleArtist = obj.obj("artist")?.let(::parseArtistRef)
        val credits = artistsList.ifEmpty { listOfNotNull(singleArtist) }
        val publishTimeMs = obj.positiveEpochMs("publishTime")
        return Album(
            id = id,
            title = title,
            artist = credits.joinToString(" / ") { it.name },
            artworkUrl = NeteaseUrlNormalizer.httpsUrl(obj.str("picUrl")),
            publishTimeMs = publishTimeMs,
            type = obj.str("type") ?: "",
            trackCount = obj.int("size") ?: 0,
            artists = credits,
            releaseYear = AsiaShanghaiDate.releaseYear(publishTimeMs),
        )
    }

    fun parseAlbumDetailEnvelope(envelope: JsonObject): AlbumDetail {
        val album = envelope.obj("album")?.let(::parseAlbum) ?: throw DomainError.InvalidResponse()
        val privileges = privilegeMap(parsePrivilegeList(envelope.arr("privileges")))
        val tracks = parseMusicTrackList(envelope.arr("songs"), privileges)
        return AlbumDetail(album = album, tracks = tracks)
    }

    internal fun parsePlaylistObject(
        obj: JsonObject,
        topPrivileges: JsonArray? = null,
    ): ParsedPlaylistEnvelope? {
        val id = obj.long("id") ?: return null
        val creator = obj.obj("creator")
        val specialType = obj.int("specialType")
        val playlist = Playlist(
            id = id,
            title = obj.str("name") ?: "",
            creator = creator?.str("nickname") ?: "",
            creatorId = creator?.long("userId") ?: 0L,
            artworkUrl = NeteaseUrlNormalizer.httpsUrl(obj.str("coverImgUrl")),
            trackCount = obj.int("trackCount") ?: 0,
            isFavorites = specialType == 5,
            isSubscribed = obj.bool("subscribed"),
            createTimeMs = obj.epochMs("createTime"),
            updateTimeMs = obj.epochMs("updateTime"),
            description = obj.str("description"),
            updateFrequency = obj.str("updateFrequency"),
            privacy = obj.int("privacy"),
            specialType = specialType,
            coverId = obj.long("coverImgId"),
        )
        val rawTrackIds = obj.arr("trackIds")
        val trackIds = rawTrackIds?.let { ArrayList<Long>(it.size) }
        val addedTimesMs = LinkedHashMap<Long, Long>()
        if (rawTrackIds != null) {
            for (element in rawTrackIds) {
                val entry = element as? JsonObject ?: continue
                val tid = entry.long("id") ?: continue
                trackIds?.add(tid)
                val at = entry.epochMs("at")
                if (at != null && at > 0L) addedTimesMs[tid] = at
            }
        }
        val mergedPrivileges = privilegeMap(
            parsePrivilegeList(topPrivileges),
            parsePrivilegeList(obj.arr("privileges")),
        )
        val tracks = parseMusicTrackList(obj.arr("tracks"), mergedPrivileges)
        return ParsedPlaylistEnvelope(
            playlist = playlist,
            trackIds = trackIds,
            addedTimesMs = addedTimesMs,
            tracks = tracks,
        )
    }

    private data class LossyArtistEntry(val id: Long?, val displayName: String?) {
        val reference: ArtistRef?
            get() {
                val validId = id?.takeIf { it > 0L } ?: return null
                val name = displayName ?: return null
                return ArtistRef(id = validId, name = name)
            }
    }

    private fun parseLossyArtistEntries(array: JsonArray?): List<LossyArtistEntry> =
        array?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            LossyArtistEntry(id = obj.long("id"), displayName = obj.trimmedStr("name"))
        }.orEmpty()

    private fun buildTrack(
        id: Long,
        name: String,
        artistNames: List<String>,
        albumId: Long?,
        albumName: String?,
        albumPicUrl: String?,
        durationMs: Double,
        unavailable: Boolean,
        credits: List<ArtistRef>?,
        trackNumber: Int?,
        discNumber: Int?,
    ): Track {
        val validArtists = artistNames.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        val validCredits = credits?.filter { it.id > 0L }?.ifEmpty { null }
        return Track(
            id = id,
            title = textOrPlaceholder(name),
            artist = if (validArtists.isEmpty()) MISSING_VALUE_PLACEHOLDER else validArtists.joinToString(" / "),
            album = textOrPlaceholder(albumName),
            artworkUrl = NeteaseUrlNormalizer.httpsUrl(albumPicUrl),
            durationSeconds = durationMs / 1_000.0,
            unavailable = unavailable,
            artists = validCredits,
            albumId = validCatalogId(albumId),
            trackNumber = trackNumber,
            discNumber = discNumber,
        )
    }

    private fun JsonObject.epochMs(key: String): Long? =
        long(key) ?: double(key)?.takeIf { it.isFinite() }?.toLong()

    private fun JsonObject.positiveEpochMs(key: String): Long? =
        epochMs(key)?.takeIf { it > 0L }
}

internal fun songDetailRequestFields(ids: List<Long>): Map<String, JsonPrimitive> {
    val entries = ids.joinToString(prefix = "[", postfix = "]", separator = ",") { "{\"id\":$it}" }
    return mapOf("c" to JsonPrimitive(entries))
}

internal suspend fun NeteaseHttpClient.fetchSongsByIdsRaw(
    ids: List<Long>,
    credential: AuthCredential?,
): JsonObject {
    currentCoroutineContext().ensureActive()
    val fields = songDetailRequestFields(ids)
    return try {
        eapiRaw(
            path = "/api/v3/song/detail",
            fields = fields,
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
    } catch (_: DomainError.EmptyResponse) {
        weapiRaw(
            path = "/api/v3/song/detail",
            fields = fields,
            credential = credential,
            retryEmptyResponse = true,
            retryTls = true,
        )
    }
}

internal suspend fun NeteaseHttpClient.fetchSongsByIds(
    ids: List<Long>,
    credential: AuthCredential?,
): List<Track> {
    val response = fetchSongsByIdsRaw(ids, credential)
    val privileges = NeteaseSongPayloadParser.privilegeMap(
        NeteaseSongPayloadParser.parsePrivilegeList(response.arr("privileges")),
    )
    return NeteaseSongPayloadParser.parseMusicTrackList(response.arr("songs"), privileges)
}

internal suspend fun NeteaseHttpClient.fetchAlbumDetailEnvelope(
    id: Long,
    credential: AuthCredential?,
): AlbumDetail {
    val response = eapiRaw(
        path = "/api/v1/album/$id",
        fields = emptyMap(),
        credential = credential,
        profile = EapiProfile.ACCOUNT,
        retryTls = true,
    )
    return NeteaseSongPayloadParser.parseAlbumDetailEnvelope(response)
}
