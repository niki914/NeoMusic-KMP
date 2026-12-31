package com.niki914.neomusic.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.niki914.neomusic.feature.infra.MutableNetworkPathMonitor
import com.niki914.neomusic.feature.infra.NetworkPathMonitor
import com.niki914.neomusic.feature.infra.NetworkPathState
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean

class AndroidNetworkPathController private constructor(
    private val connectivityManager: ConnectivityManager?,
    private val delegate: MutableNetworkPathMonitor,
) : NetworkPathMonitor, AutoCloseable {
    private val closed = AtomicBoolean(false)

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateFromSystem()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            // WHY: Re-read activeNetwork instead of trusting callback args; handover callbacks can arrive out of order.
            updateFromSystem()
        }

        override fun onLost(network: Network) {
            updateFromSystem()
        }
    }

    constructor(
        context: Context?,
        delegate: MutableNetworkPathMonitor = MutableNetworkPathMonitor(),
    ) : this(
        connectivityManager = context?.applicationContext
            ?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager,
        delegate = delegate,
    ) {
        updateFromSystem()
        try {
            connectivityManager?.registerDefaultNetworkCallback(callback)
        } catch (_: SecurityException) {
            // WHY: ACCESS_NETWORK_STATE may be missing; manual start state still applies and updates stay available via updateNetworkPath.
        }
    }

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

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            connectivityManager?.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
        } catch (_: SecurityException) {
        }
    }

    private fun updateFromSystem() {
        val manager = connectivityManager ?: return
        val network = manager.activeNetwork
        if (network == null) {
            delegate.update(OFFLINE_STATE)
            return
        }
        val capabilities = manager.getNetworkCapabilities(network)
        delegate.update(
            if (capabilities != null) stateFromCapabilities(capabilities) else OFFLINE_STATE,
        )
    }

    private fun stateFromCapabilities(capabilities: NetworkCapabilities): NetworkPathState {
        val isCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        return NetworkPathState(
            isOffline = false,
            isCellular = isCellular,
            isNonCellularUnavailable = isCellular,
        )
    }

    companion object {
        private val OFFLINE_STATE = NetworkPathState(
            isOffline = true,
            isCellular = false,
            isNonCellularUnavailable = true,
        )

        fun manual(
            delegate: MutableNetworkPathMonitor = MutableNetworkPathMonitor(),
        ): AndroidNetworkPathController = AndroidNetworkPathController(
            connectivityManager = null,
            delegate = delegate,
        )
    }
}
