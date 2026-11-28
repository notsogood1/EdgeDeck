package com.edgedeck.app.feature.home

import com.edgedeck.domain.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSocRowsTest {
    private fun profile(maker: String, model: String) = DeviceProfile(
        manufacturer = "x", model = "y", socManufacturer = maker, socModel = model, sdkInt = 36,
        supportedAbis = listOf("arm64-v8a"), totalRamBytes = 0L, npuDispatchLibraryPresent = false,
        vendorEdgeTpuLibraryPresent = null, openClLibraryPresent = null, runtimeVersion = "0.20.0",
    )

    @Test fun galaxyS26() {
        assertEquals(
            listOf("SoC name" to "Snapdragon 8 Elite Gen 5", "NPU" to "Hexagon V81"),
            deviceSocRows(profile("QTI", "SM8850")),
        )
    }

    @Test fun pixel10() {
        assertEquals(listOf("SoC name" to "Google Tensor G5"), deviceSocRows(profile("Google", "Tensor G5")))
    }

    @Test fun uncataloguedQualcomm() {
        assertEquals(
            listOf("SoC name" to "Unknown (SM9999 is not in EdgeDeck's SoC catalog)", "NPU" to "Hexagon generation unknown"),
            deviceSocRows(profile("QTI", "SM9999")),
        )
    }
}
