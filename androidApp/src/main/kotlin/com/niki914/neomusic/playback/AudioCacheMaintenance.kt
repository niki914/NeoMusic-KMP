package com.niki914.neomusic.playback

internal class AudioCacheMaintenance {
    private val active = mutableMapOf<String, Int>()

    @Synchronized // githooks:ignore monitor-lock
    fun acquire(key: String) {
        active[key] = (active[key] ?: 0) + 1
    }

    @Synchronized // githooks:ignore monitor-lock
    fun release(key: String) {
        val count = active[key] ?: return
        if (count == 1) active.remove(key) else active[key] = count - 1
    }

    @Synchronized // githooks:ignore monitor-lock
    fun clearUnused(keys: Set<String>, remove: (String) -> Unit) {
        keys.filterNot { it in active }.forEach(remove)
    }
}
