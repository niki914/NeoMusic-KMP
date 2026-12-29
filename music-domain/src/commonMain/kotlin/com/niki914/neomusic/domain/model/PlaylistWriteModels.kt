package com.niki914.neomusic.domain.model

sealed class PlaylistWriteFailure(message: String) : DomainError(message) {
    class Message(val detail: String) : PlaylistWriteFailure(detail)
    data object CreationUnconfirmed : PlaylistWriteFailure("Playlist creation could not be confirmed")
}

sealed interface TrackChange {
    data class Prepend(val trackIds: List<Long>) : TrackChange
    data class Remove(val trackIds: Set<Long>) : TrackChange
    data class Edit(val original: List<Long>, val desired: List<Long>) : TrackChange

    fun order(fromCurrent: List<Long>): List<Long> = when (this) {
        is Prepend -> {
            val seen = fromCurrent.toMutableSet()
            trackIds.filter { seen.add(it) } + fromCurrent
        }
        is Remove -> fromCurrent.filterNot { it in trackIds }
        is Edit -> if (fromCurrent == desired) desired
        else if (original == fromCurrent) desired
        else throw PlaylistWriteFailure.Message("Playlist track order has changed")
    }
}

sealed interface PlaylistChange {
    val diagnosticKind: String

    data class ConfirmCreation(val isPublic: Boolean) : PlaylistChange {
        override val diagnosticKind = "confirm_creation"
    }
    data class Name(val value: String) : PlaylistChange {
        override val diagnosticKind = "name"
    }
    data class Description(val value: String) : PlaylistChange {
        override val diagnosticKind = "description"
    }
    data class Cover(val data: ByteArray) : PlaylistChange {
        override val diagnosticKind = "cover"
        override fun equals(other: Any?) = this === other || (other is Cover && data.contentEquals(other.data))
        override fun hashCode() = data.contentHashCode()
    }
    data object Publish : PlaylistChange {
        override val diagnosticKind = "publish"
    }
    data class Tracks(val change: TrackChange) : PlaylistChange {
        override val diagnosticKind = "tracks"
    }
    data object Delete : PlaylistChange {
        override val diagnosticKind = "delete"
    }
}
