package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicLong

enum class PlayMode {
    SEQUENTIAL,

    REPEAT_ALL,

    REPEAT_ONE;

    fun nextLoop(): PlayMode = when (this) {
        SEQUENTIAL -> REPEAT_ALL
        REPEAT_ALL -> REPEAT_ONE
        REPEAT_ONE -> SEQUENTIAL
    }
}

@Serializable
data class QueueSource(
    val kind: CollectionKind? = null,
    val id: String = "",
    val title: String = "",
) {
    val scrobbleId: String get() = if (kind == CollectionKind.DAILY || kind == CollectionKind.ARTIST) "" else id

    val scrobbleSource: String get() = when {
        scrobbleId.isBlank() -> ""
        kind == CollectionKind.ALBUM -> "album"
        else -> "list"
    }
}

@Serializable
data class QueueEntry(
    val uid: Long,
    val song: Song,
    val source: QueueSource? = null,
    val inserted: Boolean = false,
    val seq: Int = 0,
    val recommended: Boolean = false,
)

@Serializable
data class PlaybackQueue(
    val entries: List<QueueEntry> = emptyList(),
    val currentIndex: Int = 0,
    val mode: PlayMode = PlayMode.SEQUENTIAL,

    val shuffle: Boolean = false,
    val source: QueueSource? = null,
    val infinite: Boolean = false,

    val radio: Boolean = false,
)

fun playQueueOf(
    songs: List<Song>,
    startIndex: Int,
    source: QueueSource?,
    mode: PlayMode = PlayMode.SEQUENTIAL,
    shuffle: Boolean = false,
    infinite: Boolean = false,
    radio: Boolean = false,
): PlaybackQueue {
    if (songs.isEmpty()) {
        return PlaybackQueue(mode = mode, shuffle = shuffle, infinite = infinite, radio = radio)
    }
    val entries = songs.mapIndexed { i, song ->
        QueueEntry(uid = nextEntryUid(), song = song, source = source, seq = i)
    }
    return PlaybackQueue(
        entries = if (shuffle) entries.shuffled() else entries,
        currentIndex = if (shuffle) 0 else startIndex.coerceIn(0, songs.lastIndex),
        mode = mode,
        shuffle = shuffle,
        source = source,
        infinite = infinite,
        radio = radio,
    )
}

fun PlaybackQueue.withCurrent(index: Int): PlaybackQueue =
    if (index in entries.indices) copy(currentIndex = index) else this

val PlaybackQueue.entriesFromCurrent: List<QueueEntry>
    get() = if (currentIndex in entries.indices) {
        entries.drop(currentIndex)
    } else {
        entries
    }

fun PlaybackQueue.canMoveEntry(fromUid: Long, toUid: Long): Boolean =
    canMoveEntryAt(
        entries.indexOfFirst { it.uid == fromUid },
        entries.indexOfFirst { it.uid == toUid },
    )

fun PlaybackQueue.withMovedEntry(fromUid: Long, toUid: Long): PlaybackQueue {
    val from = entries.indexOfFirst { it.uid == fromUid }
    val to = entries.indexOfFirst { it.uid == toUid }
    if (!canMoveEntryAt(from, to)) return this
    val moved = entries.toMutableList().apply { add(to, removeAt(from)) }
    return copy(entries = moved)
}

private fun PlaybackQueue.canMoveEntryAt(from: Int, to: Int): Boolean =
    currentIndex in entries.indices &&
        from in entries.indices && to in entries.indices && from != to &&
        from > currentIndex && to > currentIndex

val PlaybackQueue.insertNextIndex: Int
    get() = (currentIndex + 1).coerceAtMost(entries.size)

val PlaybackQueue.hasPendingInserts: Boolean
    get() = currentIndex in entries.indices && entries.getOrNull(currentIndex + 1)?.inserted == true

val PlaybackQueue.appendInsertIndex: Int
    get() {
        var i = currentIndex + 1
        while (i < entries.size && entries[i].inserted) i++
        return i
    }

fun PlaybackQueue.withInsert(song: Song, source: QueueSource?, at: Int): PlaybackQueue {
    val entry = QueueEntry(uid = nextEntryUid(), song = song, source = source, inserted = true)
    val list = entries.toMutableList().apply { add(at.coerceIn(0, size), entry) }
    return copy(entries = list)
}

fun PlaybackQueue.withRecommendations(songs: List<Song>, source: QueueSource): PlaybackQueue {
    val seen = entries.mapTo(mutableSetOf()) { it.song.id }
    val nextSeq = (entries.maxOfOrNull { it.seq } ?: -1) + 1
    val added = songs.filter { it.id > 0 && seen.add(it.id) }.mapIndexed { index, song ->
        QueueEntry(nextEntryUid(), song, source, seq = nextSeq + index, recommended = true)
    }
    return if (added.isEmpty()) this else copy(entries = entries + added)
}

fun PlaybackQueue.withInfinite(enabled: Boolean): PlaybackQueue =
    if (enabled) copy(infinite = true, mode = PlayMode.SEQUENTIAL)
    else copy(infinite = false, entries = entries.filterIndexed { index, entry ->
        index <= currentIndex || !entry.recommended
    })

fun PlaybackQueue.pendingRecommendationRemovalRanges(): List<IntRange> = buildList {
    var index = entries.lastIndex
    while (index > currentIndex) {
        if (!entries[index].recommended) {
            index--
            continue
        }
        val endExclusive = index + 1
        while (index > currentIndex && entries[index].recommended) index--
        add(index + 1 until endExclusive)
    }
}

fun PlaybackQueue.shuffledTail(): PlaybackQueue {
    val slots = baseSlotsAfterCurrent()
    if (slots.size < 2) return this
    val list = entries.toMutableList()
    val pool = slots.map { list[it] }.shuffled()
    slots.forEachIndexed { i, slot -> list[slot] = pool[i] }
    return copy(entries = list)
}

fun PlaybackQueue.restoredTail(): PlaybackQueue {
    val slots = baseSlotsAfterCurrent()
    if (slots.size < 2) return this
    val list = entries.toMutableList()
    val pool = slots.map { list[it] }.sortedBy { it.seq }
    slots.forEachIndexed { i, slot -> list[slot] = pool[i] }
    return copy(entries = list)
}

fun PlaybackQueue.manualNextIndex(from: Int): Int? {
    if (from + 1 < entries.size) return from + 1
    return if (mode == PlayMode.REPEAT_ALL && entries.isNotEmpty()) 0 else null
}

fun PlaybackQueue.manualPreviousIndex(from: Int): Int? {
    if (from - 1 >= 0) return from - 1
    return if (mode == PlayMode.REPEAT_ALL && entries.isNotEmpty()) entries.lastIndex else null
}

fun PlaybackQueue.sourceIdAt(index: Int): String =
    entries.getOrNull(index)?.source?.scrobbleId.orEmpty()

private fun PlaybackQueue.baseSlotsAfterCurrent(): List<Int> =
    (currentIndex + 1 until entries.size).filter { !entries[it].inserted }

private val EntryUidSeq = AtomicLong()

internal fun PlaybackQueue.reserveEntryUids() {
    val highest = entries.maxOfOrNull { it.uid } ?: return
    EntryUidSeq.updateAndGet { maxOf(it, highest) }
}

private fun nextEntryUid(): Long = EntryUidSeq.incrementAndGet()
