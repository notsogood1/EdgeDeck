package com.edgedeck.app.feature.library.hf

import com.edgedeck.domain.SocCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSocHintsTest {
    private val pixel = SocCatalog.identify("Google", "Tensor G5")

    @Test fun tensorHintsAreReadFromFileNamesOnly() {
        assertEquals(listOf("Tensor_G5"), fileSocHints("gemma-4-E2B-it_Google_Tensor_G5.litertlm", null).map { it.label })
        assertEquals(listOf("Tensor_G6"), fileSocHints("Gemma3-1B-IT_Google_Tensor_G6.litertlm", null).map { it.label })
        assertTrue(fileSocHints("gemma-4-E2B-it.litertlm", pixel).isEmpty())
        assertTrue(fileSocHints("smart8750.litertlm", pixel).isEmpty())
    }

    @Test fun matchesOnlyWhenTheTensorTargetEqualsTheDeviceSoc() {
        assertTrue(fileSocHints("gemma-4-E2B-it_Google_Tensor_G5.litertlm", pixel).single().matchesDevice)
        assertFalse(fileSocHints("Gemma3-1B-IT_Google_Tensor_G6.litertlm", pixel).single().matchesDevice)
        assertFalse(fileSocHints("gemma-4-E2B-it_Google_Tensor_G5.litertlm", null).single().matchesDevice)
    }

    @Test fun hintLineDoesNotClaimFileVerification() {
        val hint = fileSocHints("gemma-4-E2B-it_Google_Tensor_G5.litertlm", pixel).single()
        assertEquals("Tensor_G5 · filename hint, not verified · matches this device", fileSocHintLine(hint))
    }
}
