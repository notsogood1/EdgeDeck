package com.edgedeck.app.feature.library.hf

import com.edgedeck.domain.SocCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSocHintsTest {
    private val s26 = SocCatalog.identify("QTI", "SM8850")
    private val pixel = SocCatalog.identify("Google", "Tensor G5")

    @Test fun qualcommHintsFromFileNames() {
        assertEquals(listOf("Snapdragon SM8850"), fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm", null).map { it.label })
        assertEquals(listOf("Snapdragon SM8750"), fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm", null).map { it.label })
        assertEquals(listOf("Snapdragon SM8650"), fileSocHints("x_SM8650.litertlm", null).map { it.label })
        assertEquals(listOf("Qualcomm QCS8275"), fileSocHints("gemma-4-E2B-it_Qualcomm_QCS8275.litertlm", null).map { it.label })
        assertEquals(listOf("Snapdragon SM8850"), fileSocHints("m_Qualcomm_SM8850.litertlm", null).map { it.label })
        assertEquals(emptyList<FileSocHint>(), fileSocHints("gemma-4-E2B-it.litertlm", s26))
        assertEquals(emptyList<FileSocHint>(), fileSocHints("smart8750.litertlm", s26))
    }

    @Test fun matchesDeviceOnlyForTheSameSoc() {
        assertTrue(fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm", s26).single().matchesDevice)
        assertFalse(fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm", s26).single().matchesDevice)
        assertFalse(fileSocHints("gemma-4-E2B-it_Qualcomm_QCS8275.litertlm", s26).single().matchesDevice)
        assertFalse(fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm", pixel).single().matchesDevice)
        assertFalse(fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm", null).single().matchesDevice)
        assertTrue(fileSocHints("gemma-4-E2B-it_Google_Tensor_G5.litertlm", pixel).single().matchesDevice)
        assertFalse(fileSocHints("gemma-4-E2B-it_Google_Tensor_G5.litertlm", s26).single().matchesDevice)
    }

    @Test fun hintLineSaysNotVerified() {
        val match = fileSocHints("Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm", s26).single()
        assertEquals(
            "Snapdragon SM8850 (Snapdragon 8 Elite Gen 5) · filename hint, not verified · matches this device",
            fileSocHintLine(match),
        )
        val other = fileSocHints("gemma-4-E2B-it_Qualcomm_QCS8275.litertlm", s26).single()
        assertEquals("Qualcomm QCS8275 · filename hint, not verified", fileSocHintLine(other))
    }
}
