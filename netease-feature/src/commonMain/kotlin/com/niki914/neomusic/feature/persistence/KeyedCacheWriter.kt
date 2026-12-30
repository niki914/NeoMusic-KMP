package com.niki914.neomusic.feature.persistence

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

class KeyedCacheWriter(
    private val cache: PageCacheStore,
    private val scope: CoroutineScope,
    private val onFailure: (Throwable) -> Unit = {},
) {
    private data class EntryKey(
        val cacheScope: String,
        val key: String,
    )

    private class PendingWrite(
        val id: Long,
        val job: Job,
    )

    private val writes = MutableStateFlow<Map<EntryKey, PendingWrite>>(emptyMap())
    private val nextId = MutableStateFlow(0L)

    fun enqueue(
        cacheScope: String,
        key: String,
        payload: ByteArray,
        isCurrent: () -> Boolean = { true },
    ) {
        val entry = EntryKey(cacheScope, key)
        val id = nextId.updateAndGet { it + 1L }
        var previous: Job? = null
        // WHY: LAZY launch ensures the map entry is stored before finally can run on unconfined dispatchers.
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                previous?.join()
                if (!isCurrent()) return@launch
                cache.saveRaw(cacheScope, key, payload)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) { // githooks:ignore bare-catch cache write failure is reported through callback
                if (isCurrent()) onFailure(e)
            } finally {
                writes.update { current ->
                    if (current[entry]?.id == id) current - entry else current
                }
            }
        }
        val replaced = writes.getAndUpdate { current ->
            current + (entry to PendingWrite(id = id, job = job))
        }[entry]?.job
        previous = replaced
        replaced?.cancel()
        job.start()
    }

    fun takePending(): List<Job> {
        val snapshot = writes.getAndUpdate { emptyMap() }
        return snapshot.values.map { it.job }
    }

    suspend fun flush() {
        val pending = writes.value.values.map { it.job }
        for (job in pending) {
            job.join()
        }
    }
}
