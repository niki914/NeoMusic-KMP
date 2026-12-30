package com.niki914.neomusic.feature.mvi

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

abstract class MviStore<Intent : Any, State : Any, Effect : Any>(
    initialState: State,
    protected val scope: CoroutineScope,
    private val ownsScope: Boolean = false,
) {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<State> = _state.asStateFlow()

    val currentState: State
        get() = _state.value

    private val _effects = MutableSharedFlow<Effect>(extraBufferCapacity = EFFECT_BUFFER_CAPACITY)
    val effects: SharedFlow<Effect> = _effects.asSharedFlow()

    private val intentChannel = Channel<Intent>(Channel.UNLIMITED)
    private val intentCollectorJob: Job = scope.launch {
        for (intent in intentChannel) {
            try {
                handleIntent(intent)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch
                onError(error)
            }
        }
    }

    fun dispatch(intent: Intent) {
        intentChannel.trySend(intent)
    }

    protected fun updateState(transform: State.() -> State) {
        _state.update(transform)
    }

    protected fun sendEffect(effect: Effect) {
        if (!_effects.tryEmit(effect)) {
            scope.launch {
                _effects.emit(effect)
            }
        }
    }

    @Throws(Exception::class)
    protected abstract suspend fun handleIntent(intent: Intent)

    protected open fun onError(error: Throwable) {}

    open fun close() {
        intentCollectorJob.cancel()
        intentChannel.close()
        if (ownsScope) {
            scope.cancel()
        }
    }

    private companion object {
        const val EFFECT_BUFFER_CAPACITY = 64
    }
}
