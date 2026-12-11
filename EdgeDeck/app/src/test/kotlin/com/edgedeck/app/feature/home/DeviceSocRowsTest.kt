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

    @Test fun nonTensorDeviceShowsPixelTargetInsteadOfClaimingNpuSupport() {
        assertEquals(
            listOf("SoC name" to "Unknown (Other_Soc is not in EdgeDeck's SoC catalog)", "EdgeDeck target" to "Pixel 10 (Google Tensor G5) only"),
            deviceSocRows(profile("Other", "Other_Soc")),
        )
    }

    @Test fun pixel10() {
        assertEquals(listOf("SoC name" to "Google Tensor G5"), deviceSocRows(profile("Google", "Tensor G5")))
    }

    @Test fun uncataloguedDeviceStillShowsSupportedTarget() {
        assertEquals(
            listOf("SoC name" to "Unknown (Other_Soc is not in EdgeDeck's SoC catalog)", "EdgeDeck target" to "Pixel 10 (Google Tensor G5) only"),
            deviceSocRows(profile("Other", "Other_Soc")),
        )
    }
}
