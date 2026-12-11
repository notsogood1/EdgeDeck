package com.edgedeck.domain

/** Hardware families used for compatibility messaging; NPU support is currently limited to Pixel 10. */
enum class SocVendor(val label: String) {
    GOOGLE_TENSOR("Google Tensor"),
    OTHER("Other hardware"),
}

/**
 * Minimal SoC metadata for the supported Tensor target. Other devices keep their raw SoC identifier only;
 * this is enough to explain that their NPU runtime is not part of the current build.
 */
data class SocInfo(
    val vendor: SocVendor,
    val rawManufacturer: String,
    val rawModel: String,
    val id: String,
    val marketingName: String?,
) {
    /** "Google Tensor G5 (Tensor_G5)", or the raw id when it is not a supported Tensor target. */
    val displayName: String get() = marketingName?.let { "$it ($id)" } ?: id.ifBlank { "Unknown SoC" }
}

/**
 * Small set of SoC helpers required to identify the Pixel 10 NPU target. The app deliberately does not
 * ship vendor-specific dispatch, catalog, or marketing data for other phone platforms.
 */
object SocCatalog {
    private val tensorId = Regex("^(?:google)?tensorg(\\d+)$")

    /** Normalize Tensor spellings ("Tensor G5", "Google_Tensor_G5") to "Tensor_G5". */
    fun normalizedId(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val normalized = SocNames.normalize(name)
        return tensorId.matchEntire(normalized)?.let { "Tensor_G${it.groupValues[1]}" }
    }

    /** A model SoC name is recognized only when it explicitly identifies Google Tensor. */
    fun vendorOfSocName(name: String?): SocVendor? =
        normalizedId(name)?.let { SocVendor.GOOGLE_TENSOR }

    /** The Tensor vendor is recognized; other declared brands are not supported by this build. */
    fun vendorOfBrand(brand: String?): SocVendor? = when (brand?.trim()?.uppercase()) {
        null, "", "UNKNOWN" -> null
        "GOOGLE_TENSOR", "GOOGLE" -> SocVendor.GOOGLE_TENSOR
        else -> SocVendor.OTHER
    }

    /** Device vendor from Android's SOC fields; all non-Tensor platforms are intentionally grouped as unsupported. */
    fun vendorOf(socManufacturer: String, socModel: String): SocVendor =
        if (SocNames.isGoogleTensor(socManufacturer, socModel)) SocVendor.GOOGLE_TENSOR else SocVendor.OTHER

    /** Full device SoC description from Android's SOC fields. */
    fun identify(socManufacturer: String, socModel: String): SocInfo {
        val id = normalizedId(socModel) ?: socModel.trim()
        val vendor = vendorOf(socManufacturer, socModel)
        val marketing = if (vendor == SocVendor.GOOGLE_TENSOR && id.startsWith("Tensor_G")) {
            "Google Tensor " + id.removePrefix("Tensor_")
        } else {
            null
        }
        return SocInfo(vendor, socManufacturer, socModel, id, marketing)
    }

    /** Catalog info for the supported model target; unknown vendors remain raw strings in compatibility output. */
    fun identifyName(name: String): SocInfo? {
        if (vendorOfSocName(name) != SocVendor.GOOGLE_TENSOR) return null
        return identify("Google", normalizedId(name) ?: name)
    }

    /**
     * True if two nonblank SoC names match. Tensor spellings use their normalized identifier;
     * unknown names compare after punctuation/case normalization without implying runtime support.
     */
    fun matches(modelSoc: String?, deviceSoc: String?): Boolean {
        if (modelSoc.isNullOrBlank() || deviceSoc.isNullOrBlank()) return false
        val modelId = normalizedId(modelSoc)
        val deviceId = normalizedId(deviceSoc)
        if (modelId != null && deviceId != null) return modelId == deviceId
        return SocNames.normalize(modelSoc) == SocNames.normalize(deviceSoc)
    }

    /** Pretty-print a supported Tensor target; otherwise quote the raw model metadata. */
    fun describeName(name: String): String {
        val info = identifyName(name)
        return if (info?.marketingName != null) "\"$name\" (${info.marketingName})" else "\"$name\""
    }
}
