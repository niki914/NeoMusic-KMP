package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.TrackChange
import com.niki914.neomusic.protocol.parser.flexibleLong
import com.niki914.neomusic.protocol.parser.long
import com.niki914.neomusic.protocol.parser.obj
import com.niki914.neomusic.protocol.parser.str
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.currentTimeMillis
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonPrimitive

class NeteasePlaylistWriteGateway(
    private val client: NeteaseHttpClient,
    private val libraryClient: NeteaseLibraryClient = NeteaseLibraryClient(client),
    private val clockMillis: () -> Long = ::currentTimeMillis,
) : PlaylistWriteGateway {

    override suspend fun createPlaylist(name: String, isPublic: Boolean, credential: AuthCredential): Long {
        val response = client.weapiRaw(
            path = "/api/playlist/create",
            fields = mapOf(
                "name" to JsonPrimitive(name),
                "privacy" to JsonPrimitive(if (isPublic) 0 else 10),
                "type" to JsonPrimitive("NORMAL"),
            ),
            credential = credential,
            retryEmptyResponse = false,
        )
        val id = response.obj("playlist")?.long("id") ?: response.long("id")
        if (id == null || id <= 0L) throw DomainError.InvalidResponse()
        return id
    }

    override suspend fun writePlaylist(
        change: PlaylistChange,
        id: Long,
        ownerId: Long,
        credential: AuthCredential,
        cachedDetail: PlaylistDetail?,
        prefetchedTracks: List<Track>,
    ): PlaylistDetail? {
        suspend fun readDetail(): PlaylistDetail {
            val value = libraryClient.playlistDetail(id, credential, trackLimit = 0)
            if (value.playlist.id != id || !value.playlist.isManageable(ownerId)) {
                throw PlaylistWriteFailure.Message("只能编辑自己的普通歌单。")
            }
            return value
        }

        val before = readDetail()
        var expectedOrder: List<Long>? = null
        var coverId: Long? = null

        when (change) {
            is PlaylistChange.ConfirmCreation -> {
                val expectedPrivacy = if (change.isPublic) 0 else 10
                if (before.playlist.privacy != expectedPrivacy) {
                    throw PlaylistWriteFailure.Message("歌单已创建，但公开范围未能确认。请到网易云音乐核对。")
                }
                return before
            }
            is PlaylistChange.Name -> {
                if (before.playlist.title != change.value) {
                    client.weapiRaw(
                        path = "/api/playlist/update/name",
                        fields = mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(change.value)),
                        credential = credential,
                        retryEmptyResponse = false,
                    )
                }
            }
            is PlaylistChange.Description -> {
                if ((before.playlist.description ?: "") != change.value) {
                    client.weapiRaw(
                        path = "/api/playlist/desc/update",
                        fields = mapOf("id" to JsonPrimitive(id), "desc" to JsonPrimitive(change.value)),
                        credential = credential,
                        retryEmptyResponse = false,
                    )
                }
            }
            PlaylistChange.Publish -> {
                val privacy = before.playlist.privacy
                if (privacy != 10 && privacy != 0) throw DomainError.InvalidResponse()
                if (privacy == 10) {
                    client.weapiRaw(
                        path = "/api/playlist/update/privacy",
                        fields = mapOf("id" to JsonPrimitive(id), "privacy" to JsonPrimitive(0)),
                        credential = credential,
                        retryEmptyResponse = false,
                    )
                }
            }
            is PlaylistChange.Cover -> {
                val imageId = uploadPlaylistCover(change.data, credential)
                client.weapiRaw(
                    path = "/api/playlist/cover/update",
                    fields = mapOf("id" to JsonPrimitive(id), "coverImgId" to JsonPrimitive(imageId)),
                    credential = credential,
                    retryEmptyResponse = false,
                )
                coverId = imageId
            }
            PlaylistChange.Delete -> {
                client.weapiRaw(
                    path = "/api/playlist/remove",
                    fields = mapOf("ids" to JsonPrimitive("[$id]")),
                    credential = credential,
                    retryEmptyResponse = false,
                )
                return null
            }
            is PlaylistChange.Tracks -> {
                expectedOrder = applyTrackChange(id, before, change.change, credential, ::readDetail)
            }
        }

        return reconcileAfterWrite(
            change = change,
            id = id,
            before = before,
            expectedOrder = expectedOrder,
            coverId = coverId,
            credential = credential,
            cachedDetail = cachedDetail,
            prefetchedTracks = prefetchedTracks,
        )
    }

    override suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) {
        client.weapiRaw(
            path = if (subscribed) "/api/playlist/subscribe" else "/api/playlist/unsubscribe",
            fields = mapOf("id" to JsonPrimitive(id)),
            credential = credential,
            retryEmptyResponse = false,
        )
    }

    override suspend fun setLiked(id: Long, liked: Boolean, credential: AuthCredential) {
        client.eapiRaw(
            path = "/api/radio/like",
            fields = mapOf(
                "alg" to JsonPrimitive("itembased"),
                "trackId" to JsonPrimitive(id),
                "like" to JsonPrimitive(liked),
                "time" to JsonPrimitive("3"),
            ),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = false,
        )
    }

    override suspend fun setLikedInPlaylist(
        playlistId: Long,
        trackId: Long,
        liked: Boolean,
        credential: AuthCredential,
    ) {
        client.weapiRaw(
            path = "/api/playlist/manipulate/tracks",
            fields = mapOf(
                "pid" to JsonPrimitive(playlistId),
                "trackIds" to JsonPrimitive("[$trackId]"),
                "op" to JsonPrimitive(if (liked) "add" else "del"),
                "imme" to JsonPrimitive("true"),
            ),
            credential = credential,
            retryEmptyResponse = false,
        )
    }

    override suspend fun setArtistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) {
        client.weapiRaw(
            path = if (subscribed) "/api/artist/sub" else "/api/artist/unsub",
            fields = mapOf(
                "artistId" to JsonPrimitive(id),
                "artistIds" to JsonPrimitive("[$id]"),
            ),
            credential = credential,
            retryEmptyResponse = false,
        )
    }

    override suspend fun setAlbumSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) {
        client.weapiRaw(
            path = if (subscribed) "/api/album/sub" else "/api/album/unsub",
            fields = mapOf("id" to JsonPrimitive(id)),
            credential = credential,
            retryEmptyResponse = false,
        )
    }

    private suspend fun applyTrackChange(
        playlistId: Long,
        before: PlaylistDetail,
        trackChange: TrackChange,
        credential: AuthCredential,
        readDetail: suspend () -> PlaylistDetail,
    ): List<Long> {
        val original = before.orderedTrackIds
        val hasUniqueOriginal = original.toSet().size == original.size
        val requiresUniqueOrder = trackChange is TrackChange.Edit
        if (original.size != before.playlist.trackCount || (requiresUniqueOrder && !hasUniqueOriginal)) {
            throw PlaylistWriteFailure.Message("网易云返回的曲目列表不完整，请刷新后再编辑。")
        }
        val desired = trackChange.order(original)
        var expectedOrder = desired
        if (desired == original) return expectedOrder

        val wanted = desired.toSet()
        val known = original.toSet()
        val seenRemoving = HashSet<Long>()
        val removing = original.filter { it !in wanted && seenRemoving.add(it) }
        val adding = desired.filter { it !in known }

        suspend fun writeTracks(ids: List<Long>, operation: String) {
            val encoded = ids.joinToString(prefix = "[", postfix = "]", separator = ",")
            client.weapiRaw(
                path = "/api/playlist/manipulate/tracks",
                fields = mapOf(
                    "pid" to JsonPrimitive(playlistId),
                    "trackIds" to JsonPrimitive(encoded),
                    "op" to JsonPrimitive(operation),
                    "imme" to JsonPrimitive("true"),
                ),
                credential = credential,
                retryEmptyResponse = false,
            )
        }

        var intermediate = original
        try {
            if (removing.isNotEmpty()) {
                writeTracks(removing, "del")
                intermediate = original.filter { it in wanted }
            }
            if (adding.isNotEmpty()) {
                writeTracks(adding, "add")
                intermediate = adding + intermediate
            }
            val needsOrderVerification = (trackChange is TrackChange.Edit) || (intermediate != desired)
            if (needsOrderVerification) {
                val current = if (adding.isEmpty() && removing.isEmpty()) {
                    original
                } else {
                    readOrderOrNull(readDetail) ?: intermediate
                }
                if (current != desired) {
                    if (desired.toSet().size == desired.size) {
                        writeTracks(desired, "update")
                    } else {
                        expectedOrder = current
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DomainError) {
            currentCoroutineContext().ensureActive()
            if (intermediate == original) throw e
            throw DomainError.PartialTrackWrite(
                originalTrackIds = original,
                intermediateTrackIds = intermediate,
                targetTrackIds = desired,
                cause = e,
            )
        }
        return expectedOrder
    }

    private suspend fun reconcileAfterWrite(
        change: PlaylistChange,
        id: Long,
        before: PlaylistDetail,
        expectedOrder: List<Long>?,
        coverId: Long?,
        credential: AuthCredential,
        cachedDetail: PlaylistDetail?,
        prefetchedTracks: List<Track>,
    ): PlaylistDetail {
        val targetLimit = maxOf(PlaylistDetail.INITIAL_PAGE_SIZE, cachedDetail?.nextOffset ?: 0)
        val allPrefetched = cachedDetail?.tracks.orEmpty() + prefetchedTracks
        val fetched = try {
            libraryClient.playlistDetail(id, credential, trackLimit = targetLimit, prefetched = allPrefetched)
        } catch (e: CancellationException) {
            throw e
        } catch (_: DomainError) {
            null
        }

        val nowMs = clockMillis()
        val basePlaylist = fetched?.playlist ?: before.playlist
        val playlist = when (change) {
            is PlaylistChange.Name -> basePlaylist.copy(title = change.value, updateTimeMs = nowMs)
            is PlaylistChange.Description -> basePlaylist.copy(description = change.value, updateTimeMs = nowMs)
            PlaylistChange.Publish -> basePlaylist.copy(privacy = 0, updateTimeMs = nowMs)
            is PlaylistChange.Cover -> basePlaylist.copy(coverId = coverId ?: basePlaylist.coverId, updateTimeMs = nowMs)
            is PlaylistChange.Tracks -> if (expectedOrder != null) {
                basePlaylist.copy(trackCount = expectedOrder.size, updateTimeMs = nowMs)
            } else {
                basePlaylist
            }
            is PlaylistChange.ConfirmCreation, PlaylistChange.Delete -> basePlaylist
        }

        val finalOrder = expectedOrder ?: fetched?.orderedTrackIds ?: before.orderedTrackIds
        val songsById = LinkedHashMap<Long, Track>()
        for (track in allPrefetched) songsById[track.id] = track
        for (track in before.tracks) songsById[track.id] = track
        for (track in fetched?.tracks.orEmpty()) {
            if (track.unavailable && songsById[track.id]?.unavailable == false) continue
            songsById[track.id] = track
        }

        val pageIds = finalOrder.take(minOf(finalOrder.size, targetLimit))
        val loadedIds = HashSet<Long>(songsById.keys)
        if (fetched != null) {
            loadedIds.addAll(fetched.orderedTrackIds.take(fetched.nextOffset))
        }
        if (cachedDetail != null) {
            loadedIds.addAll(cachedDetail.orderedTrackIds.take(cachedDetail.nextOffset))
        }

        if (fetched != null) {
            val seenMissing = HashSet<Long>()
            val unresolvedIds = pageIds.filter {
                songsById[it] == null && it !in loadedIds && seenMissing.add(it)
            }
            for (batch in unresolvedIds.chunked(TRACK_BATCH_SIZE)) {
                val resolved = try {
                    libraryClient.tracks(batch, credential)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: DomainError) {
                    null
                }
                if (resolved != null) {
                    for (track in resolved) {
                        songsById[track.id] = track
                        loadedIds.add(track.id)
                    }
                }
            }
        }

        val orderedTracks = pageIds.mapNotNull { songsById[it] }
        val loadedInPage = pageIds.count { it in loadedIds }
        val initialPageCount = minOf(PlaylistDetail.INITIAL_PAGE_SIZE, finalOrder.size)
        val loadedCount = if (loadedInPage == pageIds.size) {
            val fetchedOffset = if (fetched?.orderedTrackIds == finalOrder) fetched.nextOffset else 0
            maxOf(pageIds.size, fetchedOffset)
        } else {
            minOf(loadedInPage, maxOf(0, initialPageCount - 1))
        }

        val addedTimes = LinkedHashMap<Long, Long>()
        cachedDetail?.addedTimesMs?.let(addedTimes::putAll)
        addedTimes.putAll(before.addedTimesMs)
        fetched?.addedTimesMs?.let(addedTimes::putAll)

        return PlaylistDetail(
            playlist = playlist,
            tracks = orderedTracks,
            addedTimesMs = addedTimes,
            trackIds = finalOrder,
            loadedTrackCount = loadedCount,
        )
    }

    private suspend fun readOrderOrNull(readDetail: suspend () -> PlaylistDetail): List<Long>? = try {
        readDetail().orderedTrackIds
    } catch (e: CancellationException) {
        throw e
    } catch (_: DomainError) {
        null
    }

    private suspend fun uploadPlaylistCover(data: ByteArray, credential: AuthCredential): Long {
        val allocation = client.weapiRaw(
            path = "/api/nos/token/alloc",
            fields = mapOf(
                "bucket" to JsonPrimitive("yyimgs"),
                "ext" to JsonPrimitive("jpg"),
                "filename" to JsonPrimitive("cover.jpg"),
                "local" to JsonPrimitive(false),
                "nos_product" to JsonPrimitive(0),
                "type" to JsonPrimitive("other"),
                "return_body" to JsonPrimitive("{\"code\":200,\"size\":\"\$(ObjectSize)\"}"),
            ),
            credential = credential,
            retryEmptyResponse = true,
        )
        val result = allocation.obj("result") ?: throw DomainError.InvalidResponse()
        val objectKey = result.str("objectKey") ?: throw DomainError.InvalidResponse()
        val token = result.str("token") ?: throw DomainError.InvalidResponse()
        val docId = result.str("docIdStr")?.trim()?.toLongOrNull()
            ?: result.flexibleLong("docId")
            ?: throw DomainError.InvalidResponse()

        val segments = objectKey.trimStart('/').split('/').filter { it.isNotEmpty() }
        val uploadUrl = URLBuilder("https://nosup-hz1.127.net/yyimgs").apply {
            appendPathSegments(segments, encodeSlash = false)
            parameters.append("offset", "0")
            parameters.append("complete", "true")
            parameters.append("version", "1.0")
        }.buildString()

        try {
            client.rawPost(
                url = uploadUrl,
                headers = mapOf("x-nos-token" to token),
                body = data,
                contentType = "image/jpeg",
            )
        } catch (_: DomainError.AuthenticationRequired) {
            throw DomainError.InvalidResponse()
        } catch (_: DomainError.Http) {
            throw DomainError.InvalidResponse()
        }
        return docId
    }

    private companion object {
        const val TRACK_BATCH_SIZE = 100
    }
}
