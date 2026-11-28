package com.edgedeck.app.feature.settings

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.GenerationParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsOptionsTest {
    @Test fun labels() {
        assertEquals("Auto", threadsLabel(null))
        assertEquals("4", threadsLabel(4))
        assertEquals("Model default", maxTokensLabel(null))
        assertEquals("128K", maxTokensLabel(131072))
        assertEquals("64K", maxTokensLabel(65536))
        assertEquals("1000", maxTokensLabel(1000))
        assertEquals("Runtime default", maxOutputLabel(null))
        assertEquals("INFINITY (silent)", severityLabel("INFINITY"))
    }

    @Test fun parse() {
        assertEquals(42, parseIntField(" 42 "))
        assertNull(parseIntField(""))
        assertNull(parseIntField("4.2"))
    }

    @Test fun normalizedClampsToRuntimeRanges() {
        val s = AppSettings(
            cpuThreads = 64,
            nativeLogSeverity = "LOUD",
            defaultParams = GenerationParams(temperature = 5.0, topK = 0, topP = 2.0, maxOutputTokens = 0),
        ).normalized()
        assertEquals(8, s.cpuThreads)
        assertEquals("ERROR", s.nativeLogSeverity)
        assertEquals(2.0, s.defaultParams.temperature, 0.0)
        assertEquals(1, s.defaultParams.topK)
        assertEquals(1.0, s.defaultParams.topP, 0.0)
        assertEquals(1, s.defaultParams.maxOutputTokens)
    }

    @Test fun optionsMatchLiteRtLm() {
        assertEquals(listOf(null, 1, 2, 3, 4, 5, 6, 7, 8), CpuThreadOptions)
        assertEquals(7, NativeLogSeverities.size)
    }

    @Test fun maxImagesIsClampedAndBackendOptionsListDefaultsFirst() {
        assertEquals(8, AppSettings(maxNumImages = 20).normalized().maxNumImages)
        assertEquals(1, AppSettings(maxNumImages = 0).normalized().maxNumImages)
        assertEquals(com.edgedeck.domain.BackendKind.GPU, VisionBackendOptions.first())
        assertEquals(com.edgedeck.domain.BackendKind.CPU, AudioBackendOptions.first())
        assertEquals((1..8).toList(), MaxImagesOptions)
    }
}
