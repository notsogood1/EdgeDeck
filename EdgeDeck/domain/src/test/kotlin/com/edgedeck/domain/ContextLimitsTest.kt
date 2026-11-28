package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextLimitsTest {
    private fun insp(kv: List<Int>? = null, maxCtx: Int? = null, dynamic: Boolean? = null) = ModelInspection(
        modelType = "LLM", supportedBackends = listOf(BackendKind.CPU), npuBrand = null, npuSocName = null,
        maxContextTokens = maxCtx, minRuntimeVersion = null, textInput = true, visionInput = false, audioInput = false,
        supportsThinking = null, defaultTemperature = null, defaultTopK = null, defaultTopP = null, kvCacheLengths = kv,
        dynamicContext = dynamic,
    )

    @Test fun kvSignatureLimitWinsAndClamps() {
        val d = ContextLimits.decide(131_072, insp(kv = listOf(640, 1024, 1536, 4096), maxCtx = 32_768))
        assertEquals(4096, d.maxNumTokens)
        assertEquals(131_072, d.clampedFrom)
        assertEquals(ContextLimits.LimitSource.KV_CACHE_SIGNATURE, d.limit?.source)
        assertTrue(d.note!!.contains("4096"))
    }

    @Test fun modelInfoLimitUsedWithoutKvSignatures() {
        val d = ContextLimits.decide(65_536, insp(maxCtx = 32_768))
        assertEquals(32_768, d.maxNumTokens)
        assertEquals(ContextLimits.LimitSource.MODEL_INFO, d.limit?.source)
    }

    @Test fun withinLimitPassesThrough() {
        val d = ContextLimits.decide(8192, insp(maxCtx = 131_072))
        assertEquals(8192, d.maxNumTokens); assertNull(d.clampedFrom); assertNull(d.note)
    }

    @Test fun unknownLimitPassesRequestWithNote() {
        val d = ContextLimits.decide(131_072, insp())
        assertEquals(131_072, d.maxNumTokens); assertNull(d.limit); assertTrue(d.note!!.contains("not readable"))
    }

    @Test fun defaultStaysDefault() {
        val d = ContextLimits.decide(null, insp(kv = listOf(4096)))
        assertNull(d.maxNumTokens); assertNull(d.note)
    }

    @Test fun dynamicContextIgnoresKvLengthsAndUsesTrainedMax() {
        val d = ContextLimits.decide(131_072, insp(kv = listOf(4096), maxCtx = 131_072, dynamic = true))
        assertEquals(131_072, d.maxNumTokens); assertNull(d.clampedFrom)
        val e = ContextLimits.decide(131_072, insp(maxCtx = 32_768, dynamic = true))
        assertEquals(32_768, e.maxNumTokens); assertEquals(ContextLimits.LimitSource.MODEL_INFO, e.limit?.source)
    }

    @Test fun dynamicWithoutTrainedMaxAllowsRequest() {
        val d = ContextLimits.decide(131_072, insp(dynamic = true))
        assertEquals(131_072, d.maxNumTokens); assertNull(d.limit)
    }

    @Test fun npuPassesNoContextAndExplainsWhy() {
        val d = ContextLimits.decide(131_072, insp(kv = listOf(640, 1024, 1536, 4096), maxCtx = 32_768), BackendKind.NPU)
        assertEquals(null, d.maxNumTokens)
        assertEquals(null, d.clampedFrom)
        assertTrue(d.note!!.startsWith("NPU: the model's built-in context sizes are used (up to 4096 tokens)"))
        // Even with no user value, NPU never passes one.
        assertEquals(null, ContextLimits.decide(null, insp(maxCtx = 32_768), BackendKind.NPU).maxNumTokens)
        // CPU/GPU unchanged.
        assertEquals(4096, ContextLimits.decide(131_072, insp(kv = listOf(4096)), BackendKind.GPU).maxNumTokens)
        assertEquals(8192, ContextLimits.decide(8192, insp(maxCtx = 32_768, dynamic = true), BackendKind.CPU).maxNumTokens)
    }

    @Test fun tunableOnlyOnCpuAndGpu() {
        assertTrue(BackendKind.CPU.usesTunableContextAndPrecision())
        assertTrue(BackendKind.GPU.usesTunableContextAndPrecision())
        assertEquals(false, BackendKind.NPU.usesTunableContextAndPrecision())
    }
}
