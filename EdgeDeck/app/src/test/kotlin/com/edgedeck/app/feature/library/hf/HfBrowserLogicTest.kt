package com.edgedeck.app.feature.library.hf

import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfFilenameHints
import com.edgedeck.domain.HfModelDetails
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.HfModelSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class HfBrowserLogicTest {

    @Test fun `filename hints come from the file name only`() {
        assertEquals(listOf("Tensor_G5"), HfFilenameHints.hintsFor("gemma-4-E2B-it_Google_Tensor_G5.litertlm"))
        assertEquals(listOf("Tensor_G6"), HfFilenameHints.hintsFor("Gemma3-1B-IT_q8_ekv1280_Google_Tensor_G6.litertlm"))
        assertEquals(listOf("NPU"), HfFilenameHints.hintsFor("gemma-4-E2B-it_NPU_Uncompiled.litertlm"))
        assertEquals(listOf("GPU"), HfFilenameHints.hintsFor("gemma-4-E2B-it-gpu.litertlm"))
        assertEquals(listOf("Web"), HfFilenameHints.hintsFor("gemma-4-E2B-it-web.litertlm"))
        assertEquals(listOf("Qualcomm"), HfFilenameHints.hintsFor("gemma-4-E2B-it_Qualcomm_QCS8275.litertlm"))
        assertEquals(listOf("Qualcomm"), HfFilenameHints.hintsFor("Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm"))
        assertEquals(listOf("MediaTek"), HfFilenameHints.hintsFor("Gemma3-1B-IT_q4_ekv1280_mt6991.litertlm"))
        assertEquals(listOf("Intel"), HfFilenameHints.hintsFor("gemma-4-E2B-it_intel_LNL.litertlm"))
        assertEquals(emptyList<String>(), HfFilenameHints.hintsFor("gemma-4-E2B-it.litertlm"))
        assertEquals(emptyList<String>(), HfFilenameHints.hintsFor("gemma3-1b-it-int4.litertlm"))
        // Words that merely contain the letters do not count.
        assertEquals(emptyList<String>(), HfFilenameHints.hintsFor("webinar-gpuless-model.litertlm"))
    }

    @Test fun `author filter is parsed out of the query`() {
        assertEquals(HfQuery("gemma 4", "litert-community"), parseHfQuery("  author:litert-community gemma   4 "))
        assertEquals(HfQuery("gemma", null), parseHfQuery("gemma"))
        assertEquals(HfQuery("", "google"), parseHfQuery("AUTHOR:google"))
        assertEquals(HfQuery("x", null), parseHfQuery("author: x"))
        assertEquals(HfQuery("", null), parseHfQuery(""))
    }

    @Test fun `counts are compact and unknown is a dash`() {
        assertEquals("—", formatCompactCount(null))
        assertEquals("0", formatCompactCount(0))
        assertEquals("950", formatCompactCount(950))
        assertEquals("1k", formatCompactCount(1_000))
        assertEquals("12.3k", formatCompactCount(12_345))
        assertEquals("563k", formatCompactCount(563_000))
        assertEquals("1.59M", formatCompactCount(1_586_284))
        assertEquals("100M", formatCompactCount(100_000_000))
    }

    @Test fun `dates format in the given zone and unknown is a dash`() {
        assertEquals("Nov 20, 2026", formatHfDate(1_795_157_194_000L, ZoneOffset.UTC))
        assertEquals("—", formatHfDate(null))
    }

    private val summary = HfModelSummary("a/b", "a", 1, 2, null, null, listOf("x.litertlm", "y.litertlm"))

    @Test fun `files line shows count first and size once loaded`() {
        assertEquals("2 .litertlm files · size loading…", filesLine(summary, null))
        assertEquals("2 .litertlm files · size unavailable", filesLine(summary, DetailsLoad.Failed("offline")))
        val details = HfModelDetails(
            "a/b", "a", 1, 2, null, null, null,
            listOf(HfModelFile("x.litertlm", 1_500_000_000, "s"), HfModelFile("y.litertlm", 500_000_000, "t")),
        )
        assertEquals("2 .litertlm files · 2.00 GB total", filesLine(summary, DetailsLoad.Loaded(details)))
        val partial = details.copy(files = listOf(HfModelFile("x.litertlm", null, null)))
        assertEquals("1 .litertlm file · size unavailable", filesLine(summary, DetailsLoad.Loaded(partial)))
        assertEquals("No .litertlm files", filesLine(summary.copy(litertlmFiles = emptyList()), null))
    }

    @Test fun `running and cancellable states`() {
        assertTrue(HfDownloadProgress.Downloading(1, 2, null).isRunning())
        assertTrue(HfDownloadProgress.Downloading(1, 2, null).isCancellable())
        assertTrue(HfDownloadProgress.Verifying.isRunning())
        assertFalse(HfDownloadProgress.Verifying.isCancellable())
        assertFalse(HfDownloadProgress.Paused(1, 2).isRunning())
        assertFalse(HfDownloadProgress.Failed("x", true).isRunning())
    }

    @Test fun `unknown speed is a dash, never zero`() {
        val text = HfDownloadProgress.Downloading(500_000, 1_000_000, null).statusText()
        assertTrue(text, text.endsWith("speed —"))
        assertEquals(0.5f, HfDownloadProgress.Downloading(500_000, 1_000_000, null).fraction()!!, 0.0001f)
        assertNull(HfDownloadProgress.Verifying.fraction())
    }
}
