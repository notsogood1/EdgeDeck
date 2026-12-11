package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    @Test fun semanticCompare() {
        assertEquals(0, VersionCompare.compare("0.18.1", "0.18.1"))
        assertEquals(0, VersionCompare.compare("1.2", "1.2.0"))
        assertTrue(VersionCompare.compare("0.18.10", "0.18.9")!! > 0) // numeric, not lexicographic
        assertTrue(VersionCompare.compare("0.9.0", "0.18.1")!! < 0)
        assertTrue(VersionCompare.compare("v1.0.0", "0.18.1")!! > 0)
        assertEquals(0, VersionCompare.compare("0.18.1-rc2", "0.18.1"))
        assertNull(VersionCompare.compare("abc", "0.18.1"))
        assertNull(VersionCompare.compare("", "0.18.1"))
    }

    @Test fun parse() {
        assertEquals(listOf(0, 18, 1), VersionCompare.parse("0.18.1"))
        assertEquals(listOf(2, 3), VersionCompare.parse("2.3-beta.4"))
        assertNull(VersionCompare.parse("x1"))
    }

    @Test fun socNormalization() {
        assertEquals("tensorg5", SocNames.normalize("Tensor_G5"))
        assertEquals("tensorg5", SocNames.normalize("Tensor G5"))
        assertTrue(SocNames.matches("Tensor_G5", "tensor g5"))
        assertFalse(SocNames.matches("Tensor_G5", "Tensor G4"))
        assertFalse(SocNames.matches(null, "Tensor G5"))
        assertFalse(SocNames.matches("", ""))
    }

    @Test fun tensorDetection() {
        assertTrue(SocNames.isGoogleTensor("Google", "Tensor G5"))
        assertTrue(SocNames.isGoogleTensor("", "Tensor_G5"))
        assertFalse(SocNames.isGoogleTensor("Other", "Other_Soc"))
    }
}
