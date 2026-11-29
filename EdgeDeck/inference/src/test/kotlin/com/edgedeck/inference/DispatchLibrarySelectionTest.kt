package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.SocVendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DispatchLibrarySelectionTest {
    // As in the v0.4.3 APK's lib/arm64-v8a.
    private val apk = listOf(
        "libLiteRt.so", "liblitertlm_jni.so", "libLiteRtClGlAccelerator.so",
        "libLiteRtCompilerPlugin_google_tensor.so", "libLiteRtCompilerPlugin_Qualcomm.so",
        "libLiteRtDispatch_GoogleTensor.so", "libLiteRtDispatch_Qualcomm.so",
        "libQnnHtp.so", "libQnnHtpPrepare.so", "libQnnHtpV79Skel.so", "libQnnHtpV79Stub.so", "libQnnSystem.so",
    )

    @Test fun tensorSeesOnlyGoogleTensorDispatch() {
        val s = DispatchLibrarySelection.select(SocVendor.GOOGLE_TENSOR, apk)!!
        assertEquals("libLiteRtDispatch_GoogleTensor.so", s.dispatchLibrary)
        assertEquals(listOf("libLiteRtDispatch_GoogleTensor.so", "libLiteRtCompilerPlugin_google_tensor.so"), s.files)
        assertFalse(s.files.any { "Qualcomm" in it || it.startsWith("libQnn") })
    }

    @Test fun snapdragonSeesOnlyQualcommDispatchAndQnn() {
        val s = DispatchLibrarySelection.select(SocVendor.QUALCOMM, apk)!!
        assertEquals("libLiteRtDispatch_Qualcomm.so", s.dispatchLibrary)
        assertEquals(1, s.files.count { it.startsWith("libLiteRtDispatch") })
        assertTrue("libQnnHtp.so" in s.files && "libLiteRtCompilerPlugin_Qualcomm.so" in s.files)
        assertFalse(s.files.any { "GoogleTensor" in it || "google_tensor" in it })
    }

    @Test fun otherSocsAndMissingLibrariesGetNothing() {
        assertNull(DispatchLibrarySelection.select(SocVendor.MEDIATEK, apk))
        assertNull(DispatchLibrarySelection.select(null, apk))
        assertNull(DispatchLibrarySelection.select(SocVendor.GOOGLE_TENSOR, apk - "libLiteRtDispatch_GoogleTensor.so"))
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
