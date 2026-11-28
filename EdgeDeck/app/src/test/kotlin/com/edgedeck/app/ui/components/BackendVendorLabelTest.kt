package com.edgedeck.app.ui.components

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.SocVendor
import org.junit.Assert.assertEquals
import org.junit.Test

class BackendVendorLabelTest {
    @Test fun npuLabelFollowsDeviceVendor() {
        assertEquals("TPU / NPU (Tensor)", backendDisplayName(BackendKind.NPU, SocVendor.GOOGLE_TENSOR))
        assertEquals("NPU (Hexagon)", backendDisplayName(BackendKind.NPU, SocVendor.QUALCOMM))
        assertEquals("NPU", backendDisplayName(BackendKind.NPU, SocVendor.MEDIATEK))
        assertEquals("NPU", backendDisplayName(BackendKind.NPU, SocVendor.OTHER))
        // Vendor not yet known: original Tensor wording.
        assertEquals("TPU / NPU (Tensor)", backendDisplayName(BackendKind.NPU, null))
    }

    @Test fun gpuLabelNamesAdrenoOnlyOnQualcomm() {
        assertEquals("GPU (Adreno, OpenCL)", backendDisplayName(BackendKind.GPU, SocVendor.QUALCOMM))
        assertEquals("GPU", backendDisplayName(BackendKind.GPU, SocVendor.GOOGLE_TENSOR))
        assertEquals("GPU", backendDisplayName(BackendKind.GPU, null))
        assertEquals("CPU", backendDisplayName(BackendKind.CPU, SocVendor.QUALCOMM))
    }
}
