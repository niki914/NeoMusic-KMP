package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.protocol.crypto.EapiCodec
import com.niki914.neomusic.protocol.transport.TEST_CRED
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.content.ByteArrayContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NeteaseArtistAndSearchClientTest {
    private fun decryptOffset(body: ByteArrayContent): Int {
        val raw = body.bytes().decodeToString().removePrefix("params=")
        val payload = Json.parseToJsonElement(EapiCodec.decryptPayload(raw).split(EapiCodec.DELIMITER)[1]).jsonObject
        return payload["offset"]!!.jsonPrimitive.int
    }

    @Test
    fun artistEndpointsSupportDetailPortraitValidationBiographyAndPagination() = runTest {
        val client = makeTestHttpClient { req ->
            when (req.url.encodedPath) {
                "/eapi/v1/artist/10" -> respond("""{"code":200,"artist":{"id":10,"name":"Artist 10","picUrl":"http://p1.music.126.net/a.jpg","briefDesc":"Bio"},"hotSongs":[{"id":1,"name":"Hot","ar":[{"id":10,"name":"Artist 10"}],"al":{"id":20,"name":"Al"},"dt":180000}],"privileges":[{"id":1,"st":-100,"cs":false}]}""")
                "/eapi/artist/head/info/get" -> respond("""{"code":200,"data":{"artist":{"id":10,"avatar":"http://p1.music.126.net/5639395138885805.jpg"}}}""")
                "/eapi/artist/introduction" -> respond("""{"code":200,"briefDesc":"Intro","introduction":[{"ti":"Career","txt":"Details"}]}""")
                "/eapi/artist/albums/10" -> {
                    val offset = decryptOffset(req.body as ByteArrayContent)
                    if (offset == 0) {
                        respond("""{"code":200,"hotAlbums":[{"id":100,"name":"A1","publishTime":1672502400000,"size":10,"artists":[{"id":10,"name":"Artist 10"}]}],"more":true}""")
                    } else {
                        respond("""{"code":200,"hotAlbums":[{"id":101,"name":"A2","publishTime":1672502400000,"size":5,"artist":{"id":10,"name":"Artist 10"}}],"more":false}""")
                    }
                }
                "/eapi/discovery/simiArtist" -> respond("""{"code":200,"artists":[{"id":20,"name":"Simi"}]}""")
                "/eapi/v1/album/100" -> respond("""{"code":200,"album":{"id":100,"name":"A1","publishTime":1672502400000,"size":1,"artists":[{"id":10,"name":"Artist 10"}]},"songs":[{"id":1,"name":"Track","ar":[{"id":10,"name":"Artist 10"}],"al":{"id":100,"name":"A1"},"dt":120000}]}""")
                "/eapi/artist/sublist" -> respond("""{"code":200,"data":[{"id":10,"name":"SubA"}],"hasMore":false}""")
                "/eapi/album/sublist" -> respond("""{"code":200,"data":[{"id":100,"name":"SubAl","publishTime":1672502400000,"size":2,"artist":{"id":10,"name":"A"}}],"hasMore":false}""")
                else -> respond("""{"code":500}""")
            }
        }
        val artist = NeteaseArtistClient(client)
        val detail = artist.artistDetail(10L, null)
        assertEquals("Artist 10", detail.artist.name)
        assertEquals("Bio", detail.biography)
        assertTrue(detail.tracks.single().unavailable)
        assertEquals(
            "https://p1.music.126.net/VnZiScyynLG7atLIZ2YPkw==/18686200114669622.jpg",
            artist.artistPortraitUrl(10L, null),
        )
        assertFailsWith<DomainError.InvalidResponse> { artist.artistPortraitUrl(999L, null) }
        assertEquals("Intro\n\nCareer\nDetails", artist.artistBiography(10L, null))
        assertEquals(listOf(100L, 101L), artist.artistAlbums(10L, null).map { it.id })
        assertEquals(listOf(20L), artist.similarArtists(10L, null).map { it.id })
        assertEquals(2023, artist.albumDetail(100L, null).album.releaseYear)
        assertEquals(listOf(10L), artist.subscribedArtists(TEST_CRED).map { it.id })
        assertEquals(listOf(100L), artist.subscribedAlbums(TEST_CRED).map { it.id })
    }

    @Test
    fun artistAlbumsAdvanceByRawCountWhenEntryMalformed() = runTest {
        val client = makeTestHttpClient { req ->
            val offset = decryptOffset(req.body as ByteArrayContent)
            if (offset == 0) {
                respond("""{"code":200,"hotAlbums":[{"id":100,"name":"A1","publishTime":1672502400000,"size":10,"artists":[{"id":10,"name":"Artist 10"}]},{}],"more":true}""")
            } else {
                assertEquals(2, offset)
                respond("""{"code":200,"hotAlbums":[{"id":103,"name":"A3","publishTime":1672502400000,"size":5,"artist":{"id":10,"name":"Artist 10"}}],"more":false}""")
            }
        }
        val artist = NeteaseArtistClient(client)
        assertEquals(listOf(100L, 103L), artist.artistAlbums(10L, null).map { it.id })
    }

    @Test
    fun searchCategoriesPlaylistsAndCombinedOrTypedSearchWithEnrichment() = runTest {
        var authEvents = 0
        val client = makeTestHttpClient { req ->
            when (req.url.encodedPath) {
                "/eapi/playlist/catalogue" -> respond("""{"code":200,"sub":[{"name":"Pop","category":1,"hot":false},{"name":"ACG","category":2,"hot":true},{"name":"Rock","category":0,"hot":false},{"name":"ACG","category":0,"hot":false}]}""")
                "/eapi/playlist/list" -> respond("""{"code":200,"playlists":[{"id":1,"name":"P1","creator":{"nickname":"C1"},"coverImgUrl":"http://p1.music.126.net/p.jpg"},{"id":1,"name":"Dup","creator":{"nickname":"C1"}}],"more":true}""")
                "/eapi/search/get" -> respond("""{"code":200,"result":{"order":["playList","song"],"song":{"more":true,"songs":[{"id":5,"name":"NoArt","ar":[{"id":1,"name":"A"}],"al":{"id":2,"name":"B"},"dt":0}]},"playList":{"more":false,"playLists":[{"id":9,"name":"List9","creator":{"nickname":"U"}}]}}}""")
                "/eapi/v3/song/detail" -> respond("""{"code":200,"songs":[{"id":5,"name":"NoArt","ar":[{"id":1,"name":"A"}],"al":{"id":2,"name":"B","picUrl":"http://p1.music.126.net/art.jpg"},"dt":200000}]}""")
                else -> respond("""{"code":500}""")
            }
        }
        val search = NeteaseSearchClient(client, onAuthenticationRequired = { authEvents++ })
        assertEquals(listOf("ACG", "Rock", "Pop"), search.searchCategories(null).map { it.name })
        val byCat = search.playlistsByCategory("ACG", offset = 0, limit = 50, credential = null)
        assertEquals(listOf(1L), byCat.groups.single().items.map { it.resourceId })
        assertEquals(2, byCat.nextOffset)
        assertTrue(byCat.hasMore)

        val combined = search.search("q", SearchKind.COMBINED, offset = 0, credential = TEST_CRED)
        assertEquals(listOf(SearchKind.PLAYLIST, SearchKind.SONG), combined.groups.map { it.kind })
        assertEquals("https://p1.music.126.net/art.jpg", combined.groups[1].items.single().artworkUrl)
        assertEquals(200.0, combined.groups[1].items.single().track?.durationSeconds)
        assertFalse(combined.hasMore)
        assertEquals(0, authEvents)

        val typedClient = makeTestHttpClient { req ->
            if (req.url.encodedPath == "/eapi/search/get") {
                respond("""{"code":200,"result":{"songs":[{"id":5,"name":"S","ar":[{"id":1,"name":"A"}],"al":{"id":2,"name":"B"},"dt":0}],"songCount":40}}""")
            } else {
                respond("""{"code":301}""")
            }
        }
        val typed = NeteaseSearchClient(typedClient, onAuthenticationRequired = { authEvents++ })
            .search("q", SearchKind.SONG, offset = 0, credential = TEST_CRED)
        assertEquals(1, typed.nextOffset)
        assertTrue(typed.hasMore)
        assertEquals(1, authEvents)
    }

    @Test
    fun searchSuggestionsToleratePartialFailureAndSurfaceDualFailurePriority() = runTest {
        var authEvents = 0
        val partialClient = makeTestHttpClient { req ->
            when (req.url.encodedPath) {
                "/weapi/search/suggest/keyword" -> respond("""{"code":301}""")
                "/eapi/search/suggest/multimatch" -> respond("""{"code":200,"result":{"orders":["artist","album"],"artist":[{"id":1,"name":"A1"},{"id":2,"name":"A2"}],"album":[{"id":3,"name":"Al1"},{"id":4,"name":"Al2"}]}}""")
                else -> respond("""{"code":500}""")
            }
        }
        val partial = NeteaseSearchClient(partialClient, onAuthenticationRequired = { authEvents++ })
            .searchSuggestions("test", TEST_CRED)
        assertTrue(partial.keywords.isEmpty())
        assertEquals(3, partial.resources.size)
        assertEquals(1, authEvents)

        val dualAuthClient = makeTestHttpClient { req ->
            if (req.url.encodedPath == "/weapi/search/suggest/keyword") respond("""{"code":500}""")
            else respond("""{"code":301}""")
        }
        assertFailsWith<DomainError.AuthenticationRequired> {
            NeteaseSearchClient(dualAuthClient).searchSuggestions("test", TEST_CRED)
        }

        val dualOtherClient = makeTestHttpClient { req ->
            if (req.url.encodedPath == "/weapi/search/suggest/keyword") respond("""{"code":500}""")
            else respond("""{"code":503}""")
        }
        val serverErr = assertFailsWith<DomainError.Server> {
            NeteaseSearchClient(dualOtherClient).searchSuggestions("test", TEST_CRED)
        }
        assertEquals(500, serverErr.code)
    }
}
