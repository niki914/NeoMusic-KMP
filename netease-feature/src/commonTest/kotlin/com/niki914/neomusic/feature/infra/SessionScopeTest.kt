package com.niki914.neomusic.feature.infra

import com.niki914.neomusic.domain.model.DomainError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SessionScopeTest {

    @Test
    fun advanceIncrementsRevisionMonotonically() = runTest {
        val session = SessionScope(this)
        assertEquals(0L, session.revision)
        assertEquals(0L, session.revisionFlow.value)
        assertTrue(session.isCurrent(0L))

        val next = session.advance()
        assertEquals(1L, next)
        assertEquals(1L, session.revisionFlow.value)
        assertFalse(session.isCurrent(0L))
        assertTrue(session.isCurrent(1L))

        assertEquals(2L, session.advance())
    }

    @Test
    fun cancelAndDrainCancelsTrackedAndPendingJobsAndRunsCallback() = runTest {
        val session = SessionScope(this)
        val trackedStarted = CompletableDeferred<Unit>()
        var trackedCancelled = false
        val trackedJob = session.launchTracked {
            trackedStarted.complete(Unit)
            try {
                awaitCancellation()
            } catch (error: CancellationException) {
                trackedCancelled = true
                throw error
            }
        }

        val pendingStarted = CompletableDeferred<Unit>()
        var pendingCancelled = false
        val pendingJob = launch {
            pendingStarted.complete(Unit)
            try {
                awaitCancellation()
            } catch (error: CancellationException) {
                pendingCancelled = true
                throw error
            }
        }
        val pendingBag = SessionTaskBag().apply {
            insert("pending-1", pendingJob)
        }

        trackedStarted.await()
        pendingStarted.await()

        var callbackRan = false
        session.cancelAndDrain(pending = pendingBag) {
            callbackRan = true
        }

        assertTrue(callbackRan)
        assertTrue(trackedCancelled)
        assertTrue(pendingCancelled)
        assertTrue(trackedJob.isCompleted)
        assertTrue(pendingJob.isCompleted)
    }

    @Test
    fun cancelAndDrainChainsSequentiallyBehindPreviousDrain() = runTest {
        val session = SessionScope(this)
        val events = mutableListOf<String>()
        val firstJobStarted = CompletableDeferred<Unit>()
        val allowFirstJobExit = CompletableDeferred<Unit>()

        session.launchTracked {
            firstJobStarted.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    allowFirstJobExit.await()
                    events.add("first-job-finished")
                }
            }
        }
        firstJobStarted.await()

        val firstDrain = launch {
            session.cancelAndDrain {
                events.add("first-after-cancel")
            }
        }
        runCurrent()

        val secondDrain = launch {
            session.cancelAndDrain {
                events.add("second-after-cancel")
            }
        }
        runCurrent()

        assertEquals(listOf("first-after-cancel"), events)

        allowFirstJobExit.complete(Unit)
        advanceUntilIdle()
        firstDrain.join()
        secondDrain.join()

        assertEquals(
            listOf("first-after-cancel", "first-job-finished", "second-after-cancel"),
            events,
        )
    }

    @Test
    fun reportAuthErrorGatesOnSignedInRevisionAndErrorType() = runTest {
        val session = SessionScope(this)
        var triggerCount = 0
        session.onAuthenticationRequired = { triggerCount += 1 }

        val revision = session.revision
        session.reportAuthError(DomainError.AuthenticationRequired, revision, signedIn = false)
        assertEquals(0, triggerCount)

        session.reportAuthError(DomainError.Unavailable("down"), revision, signedIn = true)
        assertEquals(0, triggerCount)

        session.reportAuthError(DomainError.AuthenticationRequired, revision, signedIn = true)
        assertEquals(1, triggerCount)

        val staleHandler = session.authenticationHandler(signedIn = true)
        session.advance()
        staleHandler()
        assertEquals(1, triggerCount)

        val freshHandler = session.authenticationHandler(signedIn = true)
        freshHandler()
        assertEquals(2, triggerCount)

        val signedOutHandler = session.authenticationHandler(signedIn = false)
        signedOutHandler()
        assertEquals(2, triggerCount)
    }

    @Test
    fun asyncTrackedResolvesValueAndSupportsCancellation() = runTest {
        val session = SessionScope(this)
        val deferred = session.asyncTracked { 42 }
        assertEquals(42, deferred.await())

        val started = CompletableDeferred<Unit>()
        val hanging = session.asyncTracked {
            started.complete(Unit)
            awaitCancellation()
        }
        started.await()
        session.cancelAndDrain()
        assertTrue(hanging.isCancelled)
    }
}
