package com.niki914.neomusic.feature.artist

data class AlbumLibraryAdditions(
    val addedAtMs: Map<Long, Long> = emptyMap(),
    val baselineRecorded: Boolean = false,
) {
    fun stamp(id: Long, atMs: Long): AlbumLibraryAdditions = copy(
        addedAtMs = addedAtMs + (id to atMs),
    )

    fun remove(id: Long): AlbumLibraryAdditions = if (id in addedAtMs) {
        copy(addedAtMs = addedAtMs - id)
    } else {
        this
    }

    fun observe(
        previous: List<Long>,
        current: List<Long>,
        nowMs: Long,
    ): AlbumLibraryAdditions {
        val present = current.toSet()
        val updated = addedAtMs.filterKeys { it in present }.toMutableMap()
        if (baselineRecorded) {
            val known = previous.toSet()
            for (id in current) {
                if (id !in known && id !in updated) {
                    updated[id] = nowMs
                }
            }
        }
        return AlbumLibraryAdditions(
            addedAtMs = updated,
            baselineRecorded = true,
        )
    }

    fun dateMs(id: Long): Long? = addedAtMs[id]
}
