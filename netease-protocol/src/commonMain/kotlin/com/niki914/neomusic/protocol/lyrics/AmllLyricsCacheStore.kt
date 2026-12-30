package com.niki914.neomusic.protocol.lyrics

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface AmllLyricsCacheStore {
    @Throws(Exception::class)
    suspend fun loadHit(trackId: Long): ByteArray?
    @Throws(Exception::class)
    suspend fun saveHit(trackId: Long, bytes: ByteArray)
    @Throws(Exception::class)
    suspend fun loadMisses(): Map<Long, Long>
    @Throws(Exception::class)
    suspend fun saveMisses(misses: Map<Long, Long>)
}

object NoOpAmllLyricsCacheStore : AmllLyricsCacheStore {
    override suspend fun loadHit(trackId: Long): ByteArray? = null
    override suspend fun saveHit(trackId: Long, bytes: ByteArray) = Unit
    override suspend fun loadMisses(): Map<Long, Long> = emptyMap()
    override suspend fun saveMisses(misses: Map<Long, Long>) = Unit
}

class InMemoryAmllLyricsCacheStore : AmllLyricsCacheStore {
    private val mutex = Mutex()
    private val hits = HashMap<Long, ByteArray>()
    private var misses: Map<Long, Long> = emptyMap()

    override suspend fun loadHit(trackId: Long): ByteArray? = mutex.withLock {
        hits[trackId]?.copyOf()
    }

    override suspend fun saveHit(trackId: Long, bytes: ByteArray) {
        val copy = bytes.copyOf()
        mutex.withLock {
            hits[trackId] = copy
        }
    }

    override suspend fun loadMisses(): Map<Long, Long> = mutex.withLock {
        LinkedHashMap(misses)
    }

    override suspend fun saveMisses(misses: Map<Long, Long>) {
        val copy = LinkedHashMap(misses)
        mutex.withLock {
            this.misses = copy
        }
    }
}
