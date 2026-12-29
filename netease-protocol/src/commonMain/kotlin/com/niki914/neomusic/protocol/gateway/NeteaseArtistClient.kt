package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PageResult
import com.niki914.neomusic.domain.model.PaginationRunner
import com.niki914.neomusic.protocol.parser.NeteaseArtworkUrl
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.parser.arr
import com.niki914.neomusic.protocol.parser.bool
import com.niki914.neomusic.protocol.parser.fetchAlbumDetailEnvelope
import com.niki914.neomusic.protocol.parser.long
import com.niki914.neomusic.protocol.parser.obj
import com.niki914.neomusic.protocol.parser.str
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class NeteaseArtistClient(
    private val client: NeteaseHttpClient,
) {
    suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail {
        val response = client.eapiRaw(
            path = "/api/v1/artist/$id",
            fields = emptyMap(),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val artistObj = response.obj("artist") ?: throw DomainError.InvalidResponse()
        val artist = NeteaseSongPayloadParser.parseArtistRef(artistObj) ?: throw DomainError.InvalidResponse()
        val privileges = NeteaseSongPayloadParser.privilegeMap(
            NeteaseSongPayloadParser.parsePrivilegeList(response.arr("privileges")),
        )
        val tracks = NeteaseSongPayloadParser.parseMusicTrackList(response.arr("hotSongs"), privileges)
        return ArtistDetail(
            artist = artist,
            biography = artistObj.str("briefDesc").orEmpty(),
            tracks = tracks,
        )
    }

    suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? {
        val response = client.eapiRaw(
            path = "/api/artist/head/info/get",
            fields = mapOf("id" to JsonPrimitive(id)),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val artistObj = response.obj("data")?.obj("artist") ?: throw DomainError.InvalidResponse()
        val returnedId = artistObj.long("id") ?: throw DomainError.InvalidResponse()
        if (returnedId != id) throw DomainError.InvalidResponse()
        return NeteaseArtworkUrl.artist(artistObj.str("avatar"), picUrl = null)
    }

    suspend fun artistBiography(id: Long, credential: AuthCredential?): String {
        val response = client.eapiRaw(
            path = "/api/artist/introduction",
            fields = mapOf("id" to JsonPrimitive(id)),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val sections = mutableListOf<String>()
        response.str("briefDesc")?.takeIf { it.isNotEmpty() }?.let(sections::add)
        response.arr("introduction")?.forEach { elem ->
            val obj = elem as? JsonObject ?: return@forEach
            val ti = obj.str("ti") ?: return@forEach
            val txt = obj.str("txt") ?: return@forEach
            val combined = "$ti\n$txt"
            if (combined.isNotEmpty()) sections.add(combined)
        }
        return sections.joinToString("\n\n")
    }

    suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> =
        PaginationRunner.collect(id = { it.id }) { offset ->
            val page = client.eapiRaw(
                path = "/api/artist/albums/$id",
                fields = mapOf(
                    "limit" to JsonPrimitive(100),
                    "offset" to JsonPrimitive(offset),
                    "total" to JsonPrimitive(true),
                ),
                credential = credential,
                profile = EapiProfile.ACCOUNT,
                retryTls = true,
            )
            val rawAlbums = page.arr("hotAlbums") ?: throw DomainError.InvalidResponse()
            val more = page.bool("more") ?: throw DomainError.InvalidResponse()
            val albums = rawAlbums.mapNotNull { (it as? JsonObject)?.let(NeteaseSongPayloadParser::parseAlbum) }
            PageResult(items = albums, hasMore = more, advance = albums.size)
        }

    suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> {
        val response = client.eapiRaw(
            path = "/api/discovery/simiArtist",
            fields = mapOf("artistid" to JsonPrimitive(id)),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val artists = response.arr("artists") ?: throw DomainError.InvalidResponse()
        return artists.mapNotNull { (it as? JsonObject)?.let(NeteaseSongPayloadParser::parseArtistRef) }
    }

    suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail =
        client.fetchAlbumDetailEnvelope(id, credential)

    suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> =
        PaginationRunner.collect(id = { it.id }) { offset ->
            val page = client.eapiRaw(
                path = "/api/artist/sublist",
                fields = mapOf(
                    "limit" to JsonPrimitive(100),
                    "offset" to JsonPrimitive(offset),
                    "total" to JsonPrimitive(true),
                ),
                credential = credential,
                profile = EapiProfile.ACCOUNT,
                retryTls = true,
            )
            val raw = page.arr("data") ?: throw DomainError.InvalidResponse()
            val hasMore = page.bool("hasMore") ?: throw DomainError.InvalidResponse()
            val items = raw.mapNotNull { (it as? JsonObject)?.let(NeteaseSongPayloadParser::parseArtistRef) }
            PageResult(items = items, hasMore = hasMore, advance = items.size)
        }

    suspend fun subscribedAlbums(credential: AuthCredential): List<Album> =
        PaginationRunner.collect(id = { it.id }) { offset ->
            val page = client.eapiRaw(
                path = "/api/album/sublist",
                fields = mapOf(
                    "limit" to JsonPrimitive(100),
                    "offset" to JsonPrimitive(offset),
                    "total" to JsonPrimitive(true),
                ),
                credential = credential,
                profile = EapiProfile.ACCOUNT,
                retryTls = true,
            )
            val raw = page.arr("data") ?: throw DomainError.InvalidResponse()
            val hasMore = page.bool("hasMore") ?: throw DomainError.InvalidResponse()
            val items = raw.mapNotNull { (it as? JsonObject)?.let(NeteaseSongPayloadParser::parseAlbum) }
            PageResult(items = items, hasMore = hasMore, advance = items.size)
        }
}
