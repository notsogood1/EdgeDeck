package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.SocVendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DispatchLibrarySelectionTest {
    private val bundled = listOf(
        "libLiteRt.so", "liblitertlm_jni.so", "libLiteRtClGlAccelerator.so",
        "libLiteRtCompilerPlugin_google_tensor.so", "libLiteRtDispatch_GoogleTensor.so",
    )

    @Test fun onlyTensorNpuLibrariesAreExposedToLiteRt() {
        val selection = DispatchLibrarySelection.select(SocVendor.GOOGLE_TENSOR, bundled)!!
        assertEquals("libLiteRtDispatch_GoogleTensor.so", selection.dispatchLibrary)
        assertEquals(
            listOf("libLiteRtDispatch_GoogleTensor.so", "libLiteRtCompilerPlugin_google_tensor.so"),
            selection.files,
        )
        assertEquals(1, selection.files.count { it.startsWith("libLiteRtDispatch") })
    }

    @Test fun otherDevicesAndMissingDispatchHaveNoBundledNpuPath() {
        assertNull(DispatchLibrarySelection.select(SocVendor.OTHER, bundled))
        assertNull(DispatchLibrarySelection.select(null, bundled))
        assertNull(DispatchLibrarySelection.select(SocVendor.GOOGLE_TENSOR, bundled - "libLiteRtDispatch_GoogleTensor.so"))
    }

    @Test fun fallbackDescribesWhatChanged() {
        val configured = EncoderPlan(BackendKind.NPU, BackendKind.NPU, 4)
        val moved = NpuLoadLadder.fallback(configured, EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4), listOf(configured to "E1"))
        assertEquals(listOf("Vision moved to GPU", "Audio moved to CPU"), moved.changes)
        assertEquals("E1", moved.originalError)
        assertFalse(moved.textOnly)
        val textOnly = NpuLoadLadder.fallback(configured, EncoderPlan.NONE, listOf(configured to "E1", EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4) to "E2"))
        assertEquals(listOf("Images and audio off, text only"), textOnly.changes)
        assertTrue(textOnly.textOnly && textOnly.visionOff && textOnly.audioOff)
        assertEquals("E1", textOnly.originalError)
        assertEquals(2, textOnly.attempts.size)
        assertTrue(textOnly.headline.startsWith("NPU load: first attempt failed"))
    }
}
