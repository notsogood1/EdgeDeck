package com.edgedeck.app.ui.components

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.SocVendor
import org.junit.Assert.assertEquals
import org.junit.Test

class BackendVendorLabelTest {
    @Test fun npuLabelFollowsDeviceVendor() {
        assertEquals("TPU / NPU (Tensor)", backendDisplayName(BackendKind.NPU, SocVendor.GOOGLE_TENSOR))
        assertEquals("NPU (not supported)", backendDisplayName(BackendKind.NPU, SocVendor.OTHER))
        // Vendor not yet known: original Tensor wording.
        assertEquals("TPU / NPU (Tensor)", backendDisplayName(BackendKind.NPU, null))
    }

    @Test fun cpuAndGpuLabelsAreVendorNeutral() {
        assertEquals("GPU", backendDisplayName(BackendKind.GPU, SocVendor.GOOGLE_TENSOR))
        assertEquals("GPU", backendDisplayName(BackendKind.GPU, null))
        assertEquals("CPU", backendDisplayName(BackendKind.CPU, SocVendor.OTHER))
    }
}
