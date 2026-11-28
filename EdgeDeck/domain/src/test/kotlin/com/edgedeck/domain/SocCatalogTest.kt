package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocCatalogTest {

    @Test fun vendorDetectionFromBuildFields() {
        assertEquals(SocVendor.QUALCOMM, SocCatalog.vendorOf("QTI", "SM8850"))
        assertEquals(SocVendor.QUALCOMM, SocCatalog.vendorOf("qti", "SM8850"))
        assertEquals(SocVendor.QUALCOMM, SocCatalog.vendorOf("Qualcomm", "SM8750"))
        assertEquals(SocVendor.QUALCOMM, SocCatalog.vendorOf("QUALCOMM", "QCS8275"))
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOf("Google", "Tensor G5"))
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOf("", "Tensor_G5"))
        assertEquals(SocVendor.MEDIATEK, SocCatalog.vendorOf("Mediatek", "MT6991"))
        assertEquals(SocVendor.SAMSUNG, SocCatalog.vendorOf("Samsung", "s5e9945"))
        assertEquals(SocVendor.OTHER, SocCatalog.vendorOf("Acme", "X1"))
        assertEquals(SocVendor.OTHER, SocCatalog.vendorOf("", ""))
        assertTrue(SocNames.isQualcomm("QTI", "SM8850"))
        assertFalse(SocNames.isQualcomm("Google", "Tensor G5"))
    }

    @Test fun normalizedIds() {
        listOf("sm8850", "SM8850", "Qualcomm_SM8850", "qualcomm sm8850", "QTI SM8850", "Snapdragon_SM8850").forEach {
            assertEquals(it, "SM8850", SocCatalog.normalizedId(it))
        }
        assertEquals("QCS8275", SocCatalog.normalizedId("Qualcomm_QCS8275"))
        assertEquals("Tensor_G5", SocCatalog.normalizedId("Tensor G5"))
        assertEquals("Tensor_G5", SocCatalog.normalizedId("Tensor_G5"))
        assertEquals("Tensor_G5", SocCatalog.normalizedId("Google_Tensor_G5"))
        assertEquals("MT6991", SocCatalog.normalizedId("mt6991"))
        assertNull(SocCatalog.normalizedId("Exynos 2600"))
        assertNull(SocCatalog.normalizedId(""))
        assertNull(SocCatalog.normalizedId(null))
    }

    @Test fun identifyGalaxyS26() {
        val soc = SocCatalog.identify("QTI", "SM8850")
        assertEquals(SocVendor.QUALCOMM, soc.vendor)
        assertEquals("SM8850", soc.id)
        assertEquals("Snapdragon 8 Elite Gen 5", soc.marketingName)
        assertEquals(HexagonVersion.V81, soc.hexagon)
        assertEquals("Hexagon V81", soc.hexagonLabel)
        assertEquals("Snapdragon 8 Elite Gen 5 (SM8850)", soc.displayName)
    }

    @Test fun hexagonGenerations() {
        assertEquals(HexagonVersion.V81, SocCatalog.identify("QTI", "SM8850").hexagon)
        assertEquals(HexagonVersion.V79, SocCatalog.identify("QTI", "SM8750").hexagon)
        assertEquals(HexagonVersion.V75, SocCatalog.identify("QTI", "SM8650").hexagon)
        assertEquals(HexagonVersion.V73, SocCatalog.identify("QTI", "SM8550").hexagon)
        assertEquals(HexagonVersion.V69, SocCatalog.identify("QTI", "SM8475").hexagon)
        assertEquals(HexagonVersion.V69, SocCatalog.identify("QTI", "SM8450").hexagon)
        assertEquals("Snapdragon 8+ Gen 1", SocCatalog.identify("QTI", "SM8475").marketingName)
        assertFalse(HexagonVersion.V69.bundledInQnnRuntime)
        assertTrue(HexagonVersion.V81.bundledInQnnRuntime)
    }

    @Test fun unknownQualcommModelKeepsRawName() {
        val soc = SocCatalog.identify("QTI", "SM9999")
        assertEquals(SocVendor.QUALCOMM, soc.vendor)
        assertNull(soc.marketingName)
        assertNull(soc.hexagon)
        assertEquals("Unknown", soc.hexagonLabel)
        assertEquals("SM9999", soc.displayName)
        val qcs = SocCatalog.identify("QTI", "QCS8275")
        assertNull(qcs.marketingName)
        assertEquals("QCS8275", qcs.displayName)
    }

    @Test fun tensorIdentity() {
        val soc = SocCatalog.identify("Google", "Tensor G5")
        assertEquals(SocVendor.GOOGLE_TENSOR, soc.vendor)
        assertEquals("Tensor_G5", soc.id)
        assertEquals("Google Tensor G5", soc.marketingName)
        assertNull(soc.hexagon)
        assertNull(soc.hexagonLabel)
    }

    @Test fun matching() {
        val names = listOf("sm8850", "SM8850", "Qualcomm_SM8850", "qualcomm sm8850")
        for (a in names) for (b in names) assertTrue("$a ~ $b", SocCatalog.matches(a, b))
        assertFalse(SocCatalog.matches("sm8750", "SM8850"))
        assertFalse(SocCatalog.matches("SM8850", "Tensor G5"))
        assertFalse(SocCatalog.matches("QCS8275", "SM8850"))
        // Tensor matching as before.
        assertTrue(SocCatalog.matches("Tensor_G5", "Tensor G5"))
        assertTrue(SocCatalog.matches("Tensor_G5", "tensor g5"))
        assertFalse(SocCatalog.matches("Tensor_G4", "Tensor G5"))
        assertFalse(SocCatalog.matches(null, "SM8850"))
        assertFalse(SocCatalog.matches("", ""))
        // SocNames delegates.
        assertTrue(SocNames.matches("Qualcomm_SM8850", "sm8850"))
        // Unrecognised forms still compare letters and digits.
        assertTrue(SocCatalog.matches("Exynos 2600", "exynos_2600"))
    }

    @Test fun vendorOfModelMetadata() {
        assertEquals(SocVendor.QUALCOMM, SocCatalog.vendorOfSocName("sm8750"))
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOfSocName("Tensor_G5"))
        assertNull(SocCatalog.vendorOfSocName("whatever"))
        assertEquals(SocVendor.QUALCOMM, SocCatalog.vendorOfBrand("QUALCOMM"))
        assertEquals(SocVendor.GOOGLE_TENSOR, SocCatalog.vendorOfBrand("GOOGLE_TENSOR"))
        assertNull(SocCatalog.vendorOfBrand("UNKNOWN"))
        assertNull(SocCatalog.vendorOfBrand(null))
    }

    @Test fun litertQualcommNpuSocs() {
        assertTrue("SM8850" in SocCatalog.LITERT_QUALCOMM_NPU_SOCS)
        assertTrue("SM8750" in SocCatalog.LITERT_QUALCOMM_NPU_SOCS)
    }

    @Test fun describeName() {
        assertEquals("\"sm8750\" (Snapdragon 8 Elite, Hexagon V79)", SocCatalog.describeName("sm8750"))
        assertEquals("\"QCS8275\" (Qualcomm, not in EdgeDeck's SoC catalog)", SocCatalog.describeName("QCS8275"))
        assertEquals("\"Tensor_G5\" (Google Tensor G5)", SocCatalog.describeName("Tensor_G5"))
        assertEquals("\"foo\"", SocCatalog.describeName("foo"))
    }

    @Test fun qualcommRuntimeLibraries() {
        assertEquals(
            listOf("libQnnHtp.so", "libQnnSystem.so", "libQnnHtpV81Stub.so", "libQnnHtpV81Skel.so"),
            QualcommNpu.requiredRuntimeLibraries(HexagonVersion.V81),
        )
        assertEquals(listOf("libQnnHtp.so", "libQnnSystem.so"), QualcommNpu.requiredRuntimeLibraries(null))
        assertEquals(
            "Qualcomm QNN runtime (libQnnHtp.so) is not bundled in this build",
            QualcommNpu.describeMissing("libQnnHtp.so"),
        )
        assertEquals(
            "LiteRT Qualcomm dispatch (libLiteRtDispatch_Qualcomm.so) is not bundled in this build",
            QualcommNpu.describeMissing("libLiteRtDispatch_Qualcomm.so"),
        )
        assertEquals(
            "Qualcomm QNN HTP V81 skel (libQnnHtpV81Skel.so) is not bundled in this build",
            QualcommNpu.describeMissing("libQnnHtpV81Skel.so"),
        )
        assertTrue("V73, V75, V79 and V81" in QualcommNpu.describeMissing("libQnnHtpV69Skel.so"))
    }

    @Test fun adspLibraryPath() {
        assertEquals(
            "/data/app/x/lib/arm64;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp",
            QualcommNpu.adspLibraryPath("/data/app/x/lib/arm64"),
        )
    }

    @Test fun deviceProfileExposesSoc() {
        assertEquals("SM8850", s26().soc.id)
        assertEquals(SocVendor.GOOGLE_TENSOR, device().soc.vendor)
    }
}

class SocCatalogVariantSuffixTest {
    @org.junit.Test fun galaxyVariantSuffixMapsToBaseChip() {
        org.junit.Assert.assertEquals("SM8850", SocCatalog.normalizedId("SM8850-AC"))
        org.junit.Assert.assertEquals("SM8750", SocCatalog.normalizedId("SM8750-AB"))
        org.junit.Assert.assertTrue(SocCatalog.matches("sm8850", "SM8850-AC"))
        org.junit.Assert.assertFalse(SocCatalog.matches("sm8750", "SM8850-AC"))
    }
}
