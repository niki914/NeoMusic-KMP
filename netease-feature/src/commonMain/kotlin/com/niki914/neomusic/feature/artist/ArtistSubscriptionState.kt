package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.feature.infra.FeatureClock

internal class ArtistSubscriptionState(
    private val catalogGateway: CatalogGateway,
    private val persistence: ArtistPagePersistence,
    private val clock: FeatureClock,
    private val portraitQueue: ArtistPortraitQueue,
    private val refreshedAtMs: MutableMap<String, Long>,
    private val cacheArtwork: (List<String>, Long) -> Unit,
    private val publishState: () -> Unit,
    private val checkCurrent: suspend (Long) -> Unit,
) {
    var subscribedArtists = mutableListOf<ArtistRef>()
    var subscribedAlbums = mutableListOf<Album>()
    val unhydratedSubscribedArtistIds = mutableSetOf<Long>()
    val unhydratedSubscribedAlbumIds = mutableSetOf<Long>()
    var albumAdditions = AlbumLibraryAdditions()

    private var subscribedArtistPortraitIndex: Map<Long, String>? = null
    private var albumCreditPortraitIndex: Map<Long, String>? = null

    var writeVersion = 0L
    val confirmedArtistWrites = mutableMapOf<Long, Long>()
    val confirmedAlbumWrites = mutableMapOf<Long, Long>()

    fun clear() {
        subscribedArtists.clear()
        subscribedAlbums.clear()
        subscribedArtistPortraitIndex = null
        albumCreditPortraitIndex = null
        unhydratedSubscribedArtistIds.clear()
        unhydratedSubscribedAlbumIds.clear()
        albumAdditions = AlbumLibraryAdditions()
        writeVersion = 0L
        confirmedArtistWrites.clear()
        confirmedAlbumWrites.clear()
    }

    fun restore(dto: ArtistSubscriptionsDto) {
        val restoredArtists = dto.artists.map { it.toDomain() }
        val restoredAlbums = dto.albums.map { it.toDomain() }
        val validArtists = restoredArtists.filter { ArtistSubscriptionHelpers.hasDisplayName(it.name) }
        val validAlbums = restoredAlbums.filter { ArtistSubscriptionHelpers.hasDisplayName(it.title) }
        subscribedArtists = validArtists.toMutableList()
        subscribedAlbums = validAlbums.toMutableList()
        invalidatePortraitIndexes()
        albumAdditions = dto.albumAdditions?.toDomain() ?: AlbumLibraryAdditions(baselineRecorded = true)
        refreshedAtMs.putAll(dto.refreshedAtMs)
        if (validArtists.size != restoredArtists.size) {
            refreshedAtMs.remove(NeteaseArtistStore.SUBSCRIPTIONS_ARTISTS_KEY)
        }
        if (validAlbums.size != restoredAlbums.size || validAlbums.any { it.artists == null }) {
            refreshedAtMs.remove(NeteaseArtistStore.SUBSCRIPTIONS_ALBUMS_KEY)
        }
    }

    fun invalidatePortraitIndexes() {
        subscribedArtistPortraitIndex = null
        albumCreditPortraitIndex = null
    }

    fun knownSubscribedArtistPortrait(artistId: Long): String? {
        val index = subscribedArtistPortraitIndex ?: buildMap {
            for (artist in subscribedArtists) {
                val url = artist.artworkUrl ?: continue
                if (ArtistPortraitDownloader.isArtistPortrait(url) && artist.id !in this) {
                    put(artist.id, url)
                }
            }
        }.also { subscribedArtistPortraitIndex = it }
        return index[artistId]
    }

    fun knownAlbumCreditPortrait(artistId: Long): String? {
        val index = albumCreditPortraitIndex ?: buildMap {
            for (album in subscribedAlbums) {
                for (artist in album.artists.orEmpty()) {
                    val url = artist.artworkUrl ?: continue
                    if (ArtistPortraitDownloader.isArtistPortrait(url) && artist.id !in this) {
                        put(artist.id, url)
                    }
                }
            }
        }.also { albumCreditPortraitIndex = it }
        return index[artistId]
    }

    suspend fun applyArtistRefresh(activeCredential: AuthCredential, token: Long): ArtistEffect? {
        val readVersion = writeVersion
        val fetched = catalogGateway.subscribedArtists(activeCredential)
        checkCurrent(token)
        val merged = ArtistSubscriptionHelpers.mergingSubscriptions(
            fetched = fetched,
            current = subscribedArtists,
            writes = confirmedArtistWrites,
            sinceReadVersion = readVersion,
            idOf = { it.id },
        )
        val ids = ArtistSubscriptionHelpers.changedArtistIds(subscribedArtists, merged)
        val changed = subscribedArtists != merged
        if (changed) {
            subscribedArtists = merged.toMutableList()
            subscribedArtistPortraitIndex = null
        }
        unhydratedSubscribedArtistIds.removeAll(merged.mapTo(mutableSetOf()) { it.id })
        if (changed || ids.isNotEmpty()) publishState()
        portraitQueue.recordKnownPortraits(merged, token)
        cacheArtwork(merged.take(SUBSCRIPTION_PREFETCH_COUNT).mapNotNull { it.artworkUrl }, token)
        return if (changed) ArtistEffect.SubscribedArtistsUpdated(ids) else null
    }

    suspend fun applyAlbumRefresh(activeCredential: AuthCredential, token: Long): ArtistEffect? {
        val readVersion = writeVersion
        val fetched = catalogGateway.subscribedAlbums(activeCredential)
        checkCurrent(token)
        val merged = ArtistSubscriptionHelpers.mergingSubscriptions(
            fetched = fetched,
            current = subscribedAlbums,
            writes = confirmedAlbumWrites,
            sinceReadVersion = readVersion,
            idOf = { it.id },
        )
        val ids = ArtistSubscriptionHelpers.changedAlbumIds(subscribedAlbums, merged)
        albumAdditions = albumAdditions.observe(
            previous = subscribedAlbums.map { it.id },
            current = merged.map { it.id },
            nowMs = clock.nowEpochMillis(),
        )
        val changed = !ArtistSubscriptionHelpers.sameAlbums(subscribedAlbums, merged)
        if (changed) {
            subscribedAlbums = merged.toMutableList()
            albumCreditPortraitIndex = null
        }
        unhydratedSubscribedAlbumIds.removeAll(merged.mapTo(mutableSetOf()) { it.id })
        if (changed || ids.isNotEmpty()) publishState()
        cacheArtwork(merged.take(SUBSCRIPTION_PREFETCH_COUNT).mapNotNull { it.artworkUrl }, token)
        return if (changed) ArtistEffect.SubscribedAlbumsUpdated(ids) else null
    }

    suspend fun handleArtistOutcome(
        id: Long,
        subscribed: Boolean,
        activeCredential: AuthCredential,
        token: Long,
        readVersion: Long,
        writeFailure: Throwable?,
        memoryLookup: (Long) -> ArtistRef?,
    ): ArtistEffect {
        if (writeFailure != null) {
            val fetched = catalogGateway.subscribedArtists(activeCredential)
            checkCurrent(token)
            if (fetched.any { it.id == id } != subscribed) throw writeFailure
            val merged = ArtistSubscriptionHelpers.mergingSubscriptions(
                fetched = fetched,
                current = subscribedArtists,
                writes = confirmedArtistWrites,
                sinceReadVersion = readVersion,
                idOf = { it.id },
            )
            val ids = ArtistSubscriptionHelpers.changedArtistIds(subscribedArtists, merged)
            writeVersion += 1L
            confirmedArtistWrites[id] = writeVersion
            subscribedArtists = merged.toMutableList()
            subscribedArtistPortraitIndex = null
            unhydratedSubscribedArtistIds.removeAll(merged.mapTo(mutableSetOf()) { it.id })
            if (!subscribed) unhydratedSubscribedArtistIds.remove(id)
            publishState()
            portraitQueue.recordKnownPortraits(merged, token)
            return ArtistEffect.SubscribedArtistsUpdated(ids)
        }
        if (subscribed) {
            if (subscribedArtists.none { it.id == id }) {
                val resolved = persistence.resolveArtistMetadata(
                    id, activeCredential, catalogGateway, memoryLookup, checkCurrent, token,
                )
                if (resolved != null) {
                    val previous = subscribedArtists.toList()
                    val updated = previous.toMutableList().apply { if (none { it.id == id }) add(0, resolved) }
                    unhydratedSubscribedArtistIds.remove(id)
                    writeVersion += 1L
                    confirmedArtistWrites[id] = writeVersion
                    subscribedArtists = updated
                    subscribedArtistPortraitIndex = null
                    publishState()
                    portraitQueue.recordKnownPortraits(updated, token)
                    resolved.artworkUrl?.let { cacheArtwork(listOf(it), token) }
                    return ArtistEffect.SubscribedArtistsUpdated(ArtistSubscriptionHelpers.changedArtistIds(previous, updated) + id)
                }
                unhydratedSubscribedArtistIds.add(id)
                refreshedAtMs.remove(NeteaseArtistStore.SUBSCRIPTIONS_ARTISTS_KEY)
                publishState()
                return ArtistEffect.SubscribedArtistsUpdated(setOf(id))
            }
            unhydratedSubscribedArtistIds.remove(id)
            writeVersion += 1L
            confirmedArtistWrites[id] = writeVersion
            publishState()
            return ArtistEffect.SubscribedArtistsUpdated(setOf(id))
        }
        val previous = subscribedArtists.toList()
        val updated = previous.filterNot { it.id == id }.toMutableList()
        unhydratedSubscribedArtistIds.remove(id)
        writeVersion += 1L
        confirmedArtistWrites[id] = writeVersion
        subscribedArtists = updated
        subscribedArtistPortraitIndex = null
        publishState()
        portraitQueue.recordKnownPortraits(updated, token)
        return ArtistEffect.SubscribedArtistsUpdated(ArtistSubscriptionHelpers.changedArtistIds(previous, updated) + id)
    }

    suspend fun handleAlbumOutcome(
        id: Long,
        subscribed: Boolean,
        activeCredential: AuthCredential,
        token: Long,
        readVersion: Long,
        writeFailure: Throwable?,
        memoryLookup: (Long) -> Album?,
    ): ArtistEffect {
        val now = clock.nowEpochMillis()
        if (writeFailure != null) {
            val fetched = catalogGateway.subscribedAlbums(activeCredential)
            checkCurrent(token)
            if (fetched.any { it.id == id } != subscribed) throw writeFailure
            val merged = ArtistSubscriptionHelpers.mergingSubscriptions(
                fetched = fetched,
                current = subscribedAlbums,
                writes = confirmedAlbumWrites,
                sinceReadVersion = readVersion,
                idOf = { it.id },
            )
            if (subscribed) albumAdditions = albumAdditions.stamp(id, now)
            albumAdditions = albumAdditions.observe(subscribedAlbums.map { it.id }, merged.map { it.id }, now)
            val ids = ArtistSubscriptionHelpers.changedAlbumIds(subscribedAlbums, merged)
            writeVersion += 1L
            confirmedAlbumWrites[id] = writeVersion
            subscribedAlbums = merged.toMutableList()
            albumCreditPortraitIndex = null
            unhydratedSubscribedAlbumIds.removeAll(merged.mapTo(mutableSetOf()) { it.id })
            if (!subscribed) unhydratedSubscribedAlbumIds.remove(id)
            publishState()
            return ArtistEffect.SubscribedAlbumsUpdated(ids)
        }
        if (subscribed) {
            if (subscribedAlbums.none { it.id == id }) {
                val resolved = persistence.resolveAlbumMetadata(
                    id, activeCredential, catalogGateway, memoryLookup, checkCurrent, token,
                )
                if (resolved != null) {
                    val previous = subscribedAlbums.toList()
                    val updated = previous.toMutableList().apply { if (none { it.id == id }) add(0, resolved) }
                    unhydratedSubscribedAlbumIds.remove(id)
                    albumAdditions = albumAdditions.stamp(id, now)
                    writeVersion += 1L
                    confirmedAlbumWrites[id] = writeVersion
                    subscribedAlbums = updated
                    albumCreditPortraitIndex = null
                    publishState()
                    resolved.artworkUrl?.let { cacheArtwork(listOf(it), token) }
                    return ArtistEffect.SubscribedAlbumsUpdated(ArtistSubscriptionHelpers.changedAlbumIds(previous, updated) + id)
                }
                unhydratedSubscribedAlbumIds.add(id)
                albumAdditions = albumAdditions.stamp(id, now)
                refreshedAtMs.remove(NeteaseArtistStore.SUBSCRIPTIONS_ALBUMS_KEY)
                publishState()
                return ArtistEffect.SubscribedAlbumsUpdated(setOf(id))
            }
            unhydratedSubscribedAlbumIds.remove(id)
            albumAdditions = albumAdditions.stamp(id, now)
            writeVersion += 1L
            confirmedAlbumWrites[id] = writeVersion
            publishState()
            return ArtistEffect.SubscribedAlbumsUpdated(setOf(id))
        }
        val previous = subscribedAlbums.toList()
        val updated = previous.filterNot { it.id == id }.toMutableList()
        unhydratedSubscribedAlbumIds.remove(id)
        albumAdditions = albumAdditions.remove(id)
        writeVersion += 1L
        confirmedAlbumWrites[id] = writeVersion
        subscribedAlbums = updated
        albumCreditPortraitIndex = null
        publishState()
        return ArtistEffect.SubscribedAlbumsUpdated(ArtistSubscriptionHelpers.changedAlbumIds(previous, updated) + id)
    }

    companion object {
        const val SUBSCRIPTION_PREFETCH_COUNT = 6
    }
}
