package com.niki914.neomusic.feature.infra

import com.niki914.neomusic.domain.model.DomainError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SessionTaskBag {
    private val entries = MutableStateFlow<Map<String, Job>>(emptyMap())

    fun insert(id: String, job: Job) {
        entries.update { it + (id to job) }
    }

    fun insertAll(other: SessionTaskBag) {
        val snapshot = other.entries.value
        if (snapshot.isEmpty()) return
        entries.update { current ->
            val merged = current.toMutableMap()
            for ((key, job) in snapshot) {
                if (key in merged && merged[key] !== job) {
                    var suffix = 1
                    while ("$key#$suffix" in merged) {
                        suffix += 1
                    }
                    merged["$key#$suffix"] = job
                } else {
                    merged[key] = job
                }
            }
            merged
        }
    }

    fun remove(id: String) {
        entries.update { if (id in it) it - id else it }
    }

    fun cancelAll() {
        entries.value.values.forEach { it.cancel() }
    }

    suspend fun waitForAll() {
        entries.value.values.toList().forEach { it.join() }
    }

    internal fun takeAll(): SessionTaskBag {
        val snapshot = entries.getAndUpdate { emptyMap() }
        return SessionTaskBag().also { bag ->
            bag.entries.value = snapshot
        }
    }
}

class SessionScope(
    private val scope: CoroutineScope,
) {
    private val _revisionFlow = MutableStateFlow(0L)
    val revisionFlow: StateFlow<Long> = _revisionFlow.asStateFlow()

    val revision: Long
        get() = _revisionFlow.value

    var onAuthenticationRequired: (suspend () -> Unit)? = null

    private val taskIdCounter = MutableStateFlow(0L)
    private val drainIdCounter = MutableStateFlow(0L)
    private val registered = SessionTaskBag()
    private val draining = MutableStateFlow<DrainEntry?>(null)

    fun advance(): Long = _revisionFlow.updateAndGet { it + 1L }

    fun isCurrent(expectedRevision: Long): Boolean = revision == expectedRevision

    suspend fun isCurrentActive(expectedRevision: Long): Boolean =
        revision == expectedRevision && currentCoroutineContext().isActive

    fun launchTracked(block: suspend CoroutineScope.() -> Unit): Job {
        val id = nextTaskId()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                registered.remove(id)
            }
        }
        registered.insert(id, job)
        job.invokeOnCompletion { registered.remove(id) }
        job.start()
        return job
    }

    fun <T> asyncTracked(block: suspend CoroutineScope.() -> T): Deferred<T> {
        val id = nextTaskId()
        val deferred = scope.async(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                registered.remove(id)
            }
        }
        registered.insert(id, deferred)
        deferred.invokeOnCompletion { registered.remove(id) }
        deferred.start()
        return deferred
    }

    suspend fun cancelAndDrain(
        pending: SessionTaskBag = SessionTaskBag(),
        afterCancelling: () -> Unit = {},
    ) {
        val active = registered.takeAll()
        active.cancelAll()
        pending.cancelAll()
        val drainId = drainIdCounter.updateAndGet { it + 1L }
        val currentDrain = CompletableDeferred<Unit>()
        val previous = draining.getAndUpdate { DrainEntry(drainId, currentDrain) }?.job
        try {
            previous?.join()
            afterCancelling()
            active.waitForAll()
            pending.waitForAll()
        } finally {
            currentDrain.complete(Unit)
            draining.update { if (it?.id == drainId) null else it }
        }
    }

    suspend fun reportAuthError(
        error: Throwable,
        expectedRevision: Long,
        signedIn: Boolean,
    ) {
        if (!signedIn || !isCurrentActive(expectedRevision) || error !is DomainError.AuthenticationRequired) {
            return
        }
        onAuthenticationRequired?.invoke()
    }

    fun authenticationHandler(signedIn: Boolean): suspend () -> Unit {
        val capturedRevision = revision
        return {
            reportAuthError(
                error = DomainError.AuthenticationRequired,
                expectedRevision = capturedRevision,
                signedIn = signedIn,
            )
        }
    }

    private fun nextTaskId(): String = "session-task-${taskIdCounter.updateAndGet { it + 1L }}"

    private data class DrainEntry(
        val id: Long,
        val job: Job,
    )
}
