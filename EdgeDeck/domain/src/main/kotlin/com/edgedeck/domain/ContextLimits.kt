package com.edgedeck.domain

/**
 * Context-window (EngineConfig.maxNumTokens) limits per model.
 *
 * Fixed-KV bundles (all NPU bundles, and statically exported CPU/GPU bundles: kv_cache_* inputs of a set length)
 * cannot hold more tokens than their largest cache. Dynamic-context bundles (typical for CPU/GPU) size the KV cache
 * at runtime from EngineConfig.maxNumTokens, capped only by the model's trained context (ModelInfo.maxContextTokens).
 */
object ContextLimits {

    enum class LimitSource(val label: String) {
        KV_CACHE_SIGNATURE("fixed KV-cache length in the model file"),
        MODEL_INFO("model's trained context, LiteRT-LM ModelInfo.maxContextTokens"),
    }

    data class Limit(val maxTokens: Int, val source: LimitSource)

    /** What the engine will actually request. [clampedFrom] is set when the user's value exceeded the model limit. */
    data class Decision(val maxNumTokens: Int?, val limit: Limit?, val clampedFrom: Int?) {
        val note: String?
            get() = when {
                clampedFrom != null && limit != null ->
                    "Context $clampedFrom exceeds this model's maximum ${limit.maxTokens} (${limit.source.label}); using ${limit.maxTokens}."
                maxNumTokens != null && limit == null ->
                    "This model's maximum context is not readable from its file; requesting $maxNumTokens — the runtime may reject it."
                else -> null
            }
    }

    fun limitOf(inspection: ModelInspection?): Limit? {
        inspection ?: return null
        val trained = inspection.maxContextTokens?.takeIf { it > 0 }?.let { Limit(it, LimitSource.MODEL_INFO) }
        if (inspection.dynamicContext == true) return trained
        inspection.kvCacheLengths?.filter { it > 0 }?.maxOrNull()?.let { return Limit(it, LimitSource.KV_CACHE_SIGNATURE) }
        return trained
    }

    fun decide(requested: Int?, inspection: ModelInspection?): Decision {
        val limit = limitOf(inspection)
        val want = requested?.takeIf { it > 0 } ?: return Decision(null, limit, null)
        return if (limit != null && want > limit.maxTokens) Decision(limit.maxTokens, limit, want) else Decision(want, limit, null)
    }

    /** Above this, the KV cache alone typically needs several GB of RAM. */
    const val LARGE_CONTEXT_WARNING_TOKENS = 32_768
}
