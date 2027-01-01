package com.niki914.neomusic.android

import com.niki914.neomusic.feature.infra.NetworkPathState
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidNetworkPathControllerTest {
    @Test
    fun manualControllerStartsAtDefaultState() {
        val controller = AndroidNetworkPathController.manual()
        try {
            assertEquals(NetworkPathState(), controller.state.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun wifiCellularOfflineTransitions() {
        val controller = AndroidNetworkPathController.manual()
        try {
            controller.updateNetworkPath(isOffline = false, isCellular = false)
            assertEquals(
                NetworkPathState(isOffline = false, isCellular = false, isNonCellularUnavailable = false),
                controller.state.value,
            )

            controller.updateNetworkPath(isOffline = false, isCellular = true)
            assertEquals(
                NetworkPathState(isOffline = false, isCellular = true, isNonCellularUnavailable = true),
                controller.state.value,
            )

            controller.updateNetworkPath(isOffline = true, isCellular = false)
            assertEquals(
                NetworkPathState(isOffline = true, isCellular = false, isNonCellularUnavailable = true),
                controller.state.value,
            )
        } finally {
            controller.close()
        }
    }

    @Test
    fun closeIsIdempotent() {
        val controller = AndroidNetworkPathController.manual()
        controller.close()
        controller.close()
    }
}
