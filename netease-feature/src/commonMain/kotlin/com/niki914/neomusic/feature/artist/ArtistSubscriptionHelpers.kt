package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.ArtistRef

internal object ArtistSubscriptionHelpers {
    fun hasDisplayName(value: String): Boolean = value.trim().isNotEmpty()

    fun <T> mergingSubscriptions(
        fetched: List<T>,
        current: List<T>,
        writes: Map<Long, Long>,
        sinceReadVersion: Long,
        idOf: (T) -> Long,
    ): List<T> {
        val protectedIds = writes.filterValues { it > sinceReadVersion }.keys
        if (protectedIds.isEmpty()) return fetched
        val protectedItems = mutableMapOf<Long, T>()
        for (item in current) {
            val id = idOf(item)
            if (id in protectedIds && id !in protectedItems) {
                protectedItems[id] = item
            }
        }
        val result = mutableListOf<T>()
        for (item in fetched) {
            val id = idOf(item)
            if (id in protectedIds) {
                protectedItems.remove(id)?.let(result::add)
            } else {
                result.add(item)
            }
        }
        for (item in current) {
            val id = idOf(item)
            if (id in protectedItems) {
                protectedItems.remove(id)
                result.add(item)
            }
        }
        return result
    }

    fun changedArtistIds(old: List<ArtistRef>, new: List<ArtistRef>): Set<Long> {
        val previous = old.associateBy { it.id }
        val current = new.associateBy { it.id }
        return (previous.keys + current.keys).filterTo(mutableSetOf()) { previous[it] != current[it] }
    }

    fun changedAlbumIds(old: List<Album>, new: List<Album>): Set<Long> {
        val previous = old.associateBy { it.id }
        val current = new.associateBy { it.id }
        return (previous.keys + current.keys).filterTo(mutableSetOf()) { id ->
            val oldAlbum = previous[id] ?: return@filterTo true
            val newAlbum = current[id] ?: return@filterTo true
            !sameAlbum(oldAlbum, newAlbum)
        }
    }

    fun sameAlbums(lhs: List<Album>, rhs: List<Album>): Boolean {
        if (lhs.size != rhs.size) return false
        for (index in lhs.indices) {
            if (!sameAlbum(lhs[index], rhs[index])) return false
        }
        return true
    }

    fun sameAlbum(lhs: Album, rhs: Album): Boolean =
        lhs.id == rhs.id &&
            lhs.title == rhs.title &&
            lhs.artist == rhs.artist &&
            lhs.artworkUrl == rhs.artworkUrl &&
            lhs.publishTimeMs == rhs.publishTimeMs &&
            lhs.type == rhs.type &&
            lhs.trackCount == rhs.trackCount &&
            lhs.artists == rhs.artists
}
