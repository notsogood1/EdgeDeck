package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocCatalogTest {
    @Test fun deviceDetectionOnlyNamesTheTensorFamily() {
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOf("Google", "Tensor G5"))
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOf("", "Tensor_G5"))
        assertEquals(SocVendor.OTHER, SocCatalog.vendorOf("Other", "X1"))
        assertEquals(SocVendor.OTHER, SocCatalog.vendorOf("", ""))
    }

    @Test fun normalizedIdsRecognizeTensorSpellingsOnly() {
        listOf("Tensor G5", "Tensor_G5", "Google_Tensor_G5", "google tensor g5").forEach {
            assertEquals("Tensor_G5", SocCatalog.normalizedId(it))
        }
        assertNull(SocCatalog.normalizedId("Exynos 2600"))
        assertNull(SocCatalog.normalizedId(""))
        assertNull(SocCatalog.normalizedId(null))
    }

    @Test fun tensorIdentityAndUnknownDeviceMetadata() {
        val tensor = SocCatalog.identify("Google", "Tensor G5")
        assertEquals(SocVendor.GOOGLE_TENSOR, tensor.vendor)
        assertEquals("Tensor_G5", tensor.id)
        assertEquals("Google Tensor G5", tensor.marketingName)
        assertEquals("Google Tensor G5 (Tensor_G5)", tensor.displayName)

        val other = SocCatalog.identify("Other", "X1")
        assertEquals(SocVendor.OTHER, other.vendor)
        assertEquals("X1", other.id)
        assertNull(other.marketingName)
        assertEquals("X1", other.displayName)
    }

    @Test fun matchingAndModelMetadata() {
        assertTrue(SocCatalog.matches("Tensor_G5", "Tensor G5"))
        assertTrue(SocCatalog.matches("Tensor_G5", "tensor g5"))
        assertFalse(SocCatalog.matches("Tensor_G4", "Tensor G5"))
        assertFalse(SocCatalog.matches(null, "Tensor_G5"))
        assertFalse(SocCatalog.matches("", ""))
        assertTrue(SocCatalog.matches("Other chipset 7", "other_chipset_7"))

        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOfSocName("Tensor_G5"))
        assertNull(SocCatalog.vendorOfSocName("unknown target"))
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOfBrand("GOOGLE_TENSOR"))
        assertEquals(SocVendor.OTHER, SocCatalog.vendorOfBrand("OTHER_VENDOR"))
        assertNull(SocCatalog.vendorOfBrand("UNKNOWN"))
        assertNull(SocCatalog.vendorOfBrand(null))
    }

    @Test fun describeNameAndDeviceProfile() {
        assertEquals("\"Tensor_G5\" (Google Tensor G5)", SocCatalog.describeName("Tensor_G5"))
        assertEquals("\"unknown target\"", SocCatalog.describeName("unknown target"))
        assertEquals("Tensor_G5", device().soc.id)
        assertEquals(SocVendor.GOOGLE_TENSOR, device().soc.vendor)
    }
}
