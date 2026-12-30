package com.niki914.neomusic.feature.mvi

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MviStoreTest {

    private sealed interface CounterIntent {
        data class Add(val delta: Int) : CounterIntent
        data class Emit(val message: String) : CounterIntent
        data object Fail : CounterIntent
        data object CancelSelf : CounterIntent
    }

    private data class CounterState(val count: Int = 0)

    private data class CounterEffect(val message: String)

    private class CounterStore(
        scope: CoroutineScope,
        ownsScope: Boolean = false,
    ) : MviStore<CounterIntent, CounterState, CounterEffect>(
        initialState = CounterState(),
        scope = scope,
        ownsScope = ownsScope,
    ) {
        val recordedErrors = mutableListOf<Throwable>()
        var cancelledInHandler = false
        val lastProcessed = CompletableDeferred<Unit>()

        override suspend fun handleIntent(intent: CounterIntent) {
            when (intent) {
                is CounterIntent.Add -> updateState { copy(count = count + intent.delta) }
                is CounterIntent.Emit -> sendEffect(CounterEffect(intent.message))
                CounterIntent.Fail -> throw IllegalStateException("boom")
                CounterIntent.CancelSelf -> {
                    cancelledInHandler = true
                    throw CancellationException("handler cancelled")
                }
            }
            if (intent == CounterIntent.Add(99)) {
                lastProcessed.complete(Unit)
            }
        }

        override fun onError(error: Throwable) {
            recordedErrors.add(error)
        }
    }

    @Test
    fun updatesStateSequentiallyAndExposesCurrentState() = runTest {
        val store = CounterStore(this)
        store.dispatch(CounterIntent.Add(2))
        store.dispatch(CounterIntent.Add(5))
        advanceUntilIdle()

        assertEquals(7, store.currentState.count)
        assertEquals(7, store.state.value.count)
        store.close()
    }

    @Test
    fun emitsEffectsToActiveCollectors() = runTest {
        val store = CounterStore(this)
        val collected = async { store.effects.take(2).toList() }
        runCurrent()

        store.dispatch(CounterIntent.Emit("first"))
        store.dispatch(CounterIntent.Emit("second"))
        advanceUntilIdle()

        assertEquals(listOf(CounterEffect("first"), CounterEffect("second")), collected.await())
        store.close()
    }

    @Test
    fun recoversFromIntentErrorsAndKeepsLoopAlive() = runTest {
        val store = CounterStore(this)
        store.dispatch(CounterIntent.Add(1))
        store.dispatch(CounterIntent.Fail)
        store.dispatch(CounterIntent.Add(99))
        advanceUntilIdle()

        assertEquals(1, store.recordedErrors.size)
        assertEquals("boom", store.recordedErrors.single().message)
        assertEquals(100, store.currentState.count)
        assertTrue(store.lastProcessed.isCompleted)
        store.close()
    }

    @Test
    fun rethrowsCancellationExceptionAndStopsCollector() = runTest {
        val store = CounterStore(this)
        store.dispatch(CounterIntent.CancelSelf)
        store.dispatch(CounterIntent.Add(10))
        advanceUntilIdle()

        assertTrue(store.cancelledInHandler)
        assertTrue(store.recordedErrors.isEmpty())
        assertEquals(0, store.currentState.count)
        store.close()
    }

    @Test
    fun closeStopsIntentProcessingWithoutCancellingExternalScope() = runTest {
        val externalJob = SupervisorJob()
        val externalScope = CoroutineScope(coroutineContext + externalJob)
        val store = CounterStore(externalScope, ownsScope = false)

        store.dispatch(CounterIntent.Add(3))
        advanceUntilIdle()
        store.close()
        store.dispatch(CounterIntent.Add(4))
        advanceUntilIdle()

        assertEquals(3, store.currentState.count)
        assertTrue(externalJob.isActive)
        externalJob.cancel()
    }

    @Test
    fun closeCancelsOwnedScope() = runTest {
        val ownedJob = SupervisorJob()
        val ownedScope = CoroutineScope(coroutineContext + ownedJob)
        val store = CounterStore(ownedScope, ownsScope = true)

        assertEquals(0, store.state.first().count)
        store.close()

        assertFalse(ownedJob.isActive)
        assertTrue(ownedJob.isCancelled)
    }

    @Test
    fun closePreventsLateDispatchFromCrashing() = runTest {
        val store = CounterStore(this)
        store.close()
        store.dispatch(CounterIntent.Add(1))
        advanceUntilIdle()

        assertEquals(0, store.currentState.count)
        assertTrue(coroutineContext[Job]?.isActive == true)
    }
}
