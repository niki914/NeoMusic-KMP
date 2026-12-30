package com.niki914.neomusic.apple

import com.niki914.neomusic.feature.infra.MutableNetworkPathMonitor
import com.niki914.neomusic.feature.infra.NetworkPathMonitor
import com.niki914.neomusic.feature.infra.NetworkPathState
import kotlinx.coroutines.flow.StateFlow

class AppleNetworkPathController(
    private val delegate: MutableNetworkPathMonitor = MutableNetworkPathMonitor(),
) : NetworkPathMonitor {
    override val state: StateFlow<NetworkPathState>
        get() = delegate.state

    val currentState: NetworkPathState
        get() = delegate.state.value

    fun updateNetworkPath(
        isOffline: Boolean,
        isCellular: Boolean,
        isNonCellularUnavailable: Boolean = isOffline || isCellular,
    ) {
        delegate.update(
            NetworkPathState(
                isOffline = isOffline,
                isCellular = isCellular,
                isNonCellularUnavailable = isNonCellularUnavailable,
            ),
        )
    }
}
