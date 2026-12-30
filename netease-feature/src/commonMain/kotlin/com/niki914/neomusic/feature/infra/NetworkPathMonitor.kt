package com.niki914.neomusic.feature.infra

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class NetworkPathState(
    val isOffline: Boolean = false,
    val isCellular: Boolean = false,
    val isNonCellularUnavailable: Boolean = false,
)

interface NetworkPathMonitor {
    val state: StateFlow<NetworkPathState>
}

class MutableNetworkPathMonitor(
    initialState: NetworkPathState = NetworkPathState(),
) : NetworkPathMonitor {
    private val _state = MutableStateFlow(initialState)
    override val state: StateFlow<NetworkPathState> = _state.asStateFlow()

    fun update(newState: NetworkPathState) {
        _state.value = newState
    }

    fun update(transform: (NetworkPathState) -> NetworkPathState) {
        _state.update(transform)
    }
}
