package com.edgedeck.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class KvCacheInfoTest {

    private fun fixture(name: String) = File(requireNotNull(javaClass.classLoader?.getResource("fixtures/$name")).toURI())

    @Test fun fixturesWithoutKvInputsYieldNull() {
        assertNull(LiteRtLmBundleReader.readKvCacheInfo(fixture("stamp_tensor_g5.litertlm")))
        assertNull(LiteRtLmBundleReader.readKvCacheInfo(fixture("sections_multimodal.litertlm")))
    }

    @Test fun tensorTypeNames() {
        assertEquals("FLOAT32", LiteRtLmBundleReader.tensorTypeName(0))
        assertEquals("FLOAT16", LiteRtLmBundleReader.tensorTypeName(1))
        assertEquals("INT8", LiteRtLmBundleReader.tensorTypeName(9))
        assertEquals("INT4", LiteRtLmBundleReader.tensorTypeName(17))
        assertEquals("TYPE_99", LiteRtLmBundleReader.tensorTypeName(99))
    }

    @Test fun summaryOrdersByCount() {
        val info = LiteRtLmBundleReader.KvCacheInfo(mapOf("FLOAT16" to 2, "INT8" to 28), listOf(640, 4096), 0)
        assertEquals("INT8 / FLOAT16", info.summary)
    }

    // Pure name mapping only: LiteRT-LM 0.20.0 classes are Java 25 bytecode and don't load on the JDK 21 test JVM.
    @Test fun activationPrecisionMapping() {
        assertNull(activationTypeName(null))
        assertNull(activationTypeName("bogus"))
        assertEquals("FLOAT16", activationTypeName("FLOAT16"))
        assertEquals("INT8", activationTypeName(" int8 "))
    }

    /** Runs only where the official Tensor_G5 bundle is present: its KV cache is INT8 (checked with litert-lm-builder). */
    @Test fun officialTensorG5BundleKvCacheIsInt8() {
        val path = System.getenv("EDGEDECK_G5_BUNDLE")
            ?: "${System.getProperty("user.home")}/edgedeck/inspect/gemma-4-E2B-it_Google_Tensor_G5.litertlm"
        val file = File(path)
        assumeTrue("official bundle not present", file.isFile)
        val info = LiteRtLmBundleReader.readKvCacheInfo(file)
        assertEquals("INT8", info?.summary)
        assertTrue(info!!.cacheLengths.containsAll(listOf(640, 1024, 1536, 4096)))
    }
}
