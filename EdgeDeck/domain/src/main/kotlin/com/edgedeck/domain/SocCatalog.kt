package com.edgedeck.domain

/** SoC vendor families EdgeDeck distinguishes. Detection is from Build.SOC_* (device) or model metadata. */
enum class SocVendor(val label: String) {
    GOOGLE_TENSOR("Google Tensor"),
    QUALCOMM("Qualcomm Snapdragon"),
    MEDIATEK("MediaTek"),
    SAMSUNG("Samsung Exynos"),
    INTEL("Intel"),
    OTHER("Other"),
}

/**
 * Qualcomm Hexagon NPU (HTP) generations relevant to LiteRT. [bundledInQnnRuntime] says whether
 * EdgeDeck's QNN runtime 2.52.0 packaging keeps that generation's Stub/Skel libraries (the app
 * build keeps V73, V75, V79 and V81 and excludes V69). Actual presence is checked on the device.
 */
enum class HexagonVersion(val number: Int, val bundledInQnnRuntime: Boolean) {
    V69(69, false),
    V73(73, true),
    V75(75, true),
    V79(79, true),
    V81(81, true);

    val label: String get() = "Hexagon V$number"
}

/**
 * What EdgeDeck knows about one SoC.
 *
 * @property id normalized identifier ("SM8850", "QCS8275", "Tensor_G5"); the trimmed raw model
 *   name when the model string is not in a recognised form.
 * @property marketingName null when the SoC is not in [SocCatalog] (show the raw name instead).
 * @property hexagon Qualcomm only; null when unknown or not Qualcomm.
 */
data class SocInfo(
    val vendor: SocVendor,
    val rawManufacturer: String,
    val rawModel: String,
    val id: String,
    val marketingName: String?,
    val hexagon: HexagonVersion?,
) {
    /** "Snapdragon 8 Elite Gen 5 (SM8850)", or the raw id when not catalogued. */
    val displayName: String get() = marketingName?.let { "$it ($id)" } ?: id.ifBlank { "Unknown SoC" }

    /** "Hexagon V81", "Unknown" for a Qualcomm SoC outside the catalog, null for non-Qualcomm. */
    val hexagonLabel: String?
        get() = when {
            vendor != SocVendor.QUALCOMM -> null
            hexagon != null -> hexagon.label
            else -> "Unknown"
        }
}

/**
 * Pure SoC catalog: vendor detection, normalized ids, marketing names, Hexagon generations and
 * the LiteRT Qualcomm NPU facts EdgeDeck relies on:
 *  - LiteRT lists SM8850, SM8750, SM8650, SM8550, SM8475 and SM8450 as Qualcomm NPU SoCs.
 *  - LiteRT-LM NPU bundles are AOT-compiled per SoC (Hexagon generation); on-device compilation
 *    in LiteRT CompiledModel does not apply to LiteRT-LM LLM bundles. Compatibility is decided only
 *    from the model's target SoC versus the device's SoC.
 */
object SocCatalog {

    private data class QualcommEntry(val marketingName: String, val hexagon: HexagonVersion)

    private val QUALCOMM = mapOf(
        "SM8850" to QualcommEntry("Snapdragon 8 Elite Gen 5", HexagonVersion.V81),
        "SM8750" to QualcommEntry("Snapdragon 8 Elite", HexagonVersion.V79),
        "SM8650" to QualcommEntry("Snapdragon 8 Gen 3", HexagonVersion.V75),
        "SM8550" to QualcommEntry("Snapdragon 8 Gen 2", HexagonVersion.V73),
        "SM8475" to QualcommEntry("Snapdragon 8+ Gen 1", HexagonVersion.V69),
        "SM8450" to QualcommEntry("Snapdragon 8 Gen 1", HexagonVersion.V69),
    )

    /** Qualcomm SoCs Google lists for the LiteRT Qualcomm NPU accelerator. */
    val LITERT_QUALCOMM_NPU_SOCS: List<String> = listOf("SM8850", "SM8750", "SM8650", "SM8550", "SM8475", "SM8450")

    private val qualcommId = Regex("^(sm|qcs|qcm|sdm)(\\d{3,4})(?:a[a-z])?$")  // "-AC"/"-AB" variant suffix (e.g. "for Galaxy") = base chip
    private val tensorId = Regex("^(?:google)?tensorg(\\d+)$")
    private val mediatekId = Regex("^(?:mediatek)?(mt\\d{4})$")
    private val qualcommPrefixes = listOf("qualcomm", "qti", "snapdragon")

    /**
     * Normalized SoC id for names such as "sm8850", "SM8850", "Qualcomm_SM8850", "qualcomm sm8850"
     * (-> "SM8850"), "QCS8275", "Tensor G5"/"Tensor_G5"/"Google_Tensor_G5" (-> "Tensor_G5") and
     * "MT6991"; null when the name is not in one of these forms.
     */
    fun normalizedId(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val n = SocNames.normalize(name)
        tensorId.matchEntire(n)?.let { return "Tensor_G${it.groupValues[1]}" }
        var q = n
        for (p in qualcommPrefixes) if (q.startsWith(p)) { q = q.removePrefix(p); break }
        qualcommId.matchEntire(q)?.let { return it.groupValues[1].uppercase() + it.groupValues[2] }
        mediatekId.matchEntire(n)?.let { return it.groupValues[1].uppercase() }
        return null
    }

    /** Vendor implied by a SoC name alone (model metadata or file name); null when not recognisable. */
    fun vendorOfSocName(name: String?): SocVendor? {
        val id = normalizedId(name) ?: return null
        return when {
            id.startsWith("Tensor_") -> SocVendor.GOOGLE_TENSOR
            id.startsWith("MT") -> SocVendor.MEDIATEK
            else -> SocVendor.QUALCOMM
        }
    }

    /** Vendor for a LiteRT-LM NpuBrand name ("GOOGLE_TENSOR", "QUALCOMM", ...); null for null/blank/UNKNOWN. */
    fun vendorOfBrand(brand: String?): SocVendor? = when (brand?.trim()?.uppercase()) {
        null, "", "UNKNOWN" -> null
        "GOOGLE_TENSOR", "GOOGLE" -> SocVendor.GOOGLE_TENSOR
        "QUALCOMM" -> SocVendor.QUALCOMM
        "MEDIATEK" -> SocVendor.MEDIATEK
        "SAMSUNG" -> SocVendor.SAMSUNG
        "INTEL" -> SocVendor.INTEL
        else -> SocVendor.OTHER
    }

    /** Device vendor from Build.SOC_MANUFACTURER / Build.SOC_MODEL (manufacturer checked case-insensitively). */
    fun vendorOf(socManufacturer: String, socModel: String): SocVendor {
        if (SocNames.isGoogleTensor(socManufacturer, socModel)) return SocVendor.GOOGLE_TENSOR
        val maker = SocNames.normalize(socManufacturer)
        return when {
            maker == "qti" || maker.startsWith("qualcomm") -> SocVendor.QUALCOMM
            maker.startsWith("mediatek") -> SocVendor.MEDIATEK
            maker.startsWith("samsung") -> SocVendor.SAMSUNG
            maker.startsWith("intel") -> SocVendor.INTEL
            maker.isEmpty() -> vendorOfSocName(socModel)?.takeIf { it != SocVendor.GOOGLE_TENSOR } ?: SocVendor.OTHER
            else -> SocVendor.OTHER
        }
    }

    /** Full device SoC description from Build.SOC_MANUFACTURER / Build.SOC_MODEL. */
    fun identify(socManufacturer: String, socModel: String): SocInfo {
        val vendor = vendorOf(socManufacturer, socModel)
        val id = normalizedId(socModel) ?: socModel.trim()
        val qualcomm = if (vendor == SocVendor.QUALCOMM) QUALCOMM[id] else null
        val marketing = when {
            qualcomm != null -> qualcomm.marketingName
            vendor == SocVendor.GOOGLE_TENSOR && id.startsWith("Tensor_G") -> "Google Tensor " + id.removePrefix("Tensor_")
            else -> null
        }
        return SocInfo(vendor, socManufacturer, socModel, id, marketing, qualcomm?.hexagon)
    }

    /** Catalog info for a SoC name from model metadata or a file name (vendor inferred from the name). */
    fun identifyName(name: String): SocInfo? {
        val vendor = vendorOfSocName(name) ?: return null
        val maker = when (vendor) {
            SocVendor.GOOGLE_TENSOR -> "Google"
            SocVendor.QUALCOMM -> "Qualcomm"
            SocVendor.MEDIATEK -> "MediaTek"
            else -> ""
        }
        return identify(maker, normalizedId(name) ?: name)
    }

    /** Hexagon generation for a Qualcomm SoC name in the catalog, else null. */
    fun hexagonOf(name: String?): HexagonVersion? = normalizedId(name)?.let { QUALCOMM[it]?.hexagon }

    /** Marketing name for a catalogued Qualcomm SoC name, else null. */
    fun qualcommMarketingName(name: String?): String? = normalizedId(name)?.let { QUALCOMM[it]?.marketingName }

    /**
     * True if a model compiled for [modelSoc] targets [deviceSoc]: equal normalized ids when both
     * are recognised ("Qualcomm_SM8850" == "sm8850", "Tensor_G5" == "Tensor G5"), otherwise the
     * letters-and-digits comparison of [SocNames.normalize]. Blank names never match.
     */
    fun matches(modelSoc: String?, deviceSoc: String?): Boolean {
        if (modelSoc.isNullOrBlank() || deviceSoc.isNullOrBlank()) return false
        val a = normalizedId(modelSoc)
        val b = normalizedId(deviceSoc)
        if (a != null && b != null) return a == b
        return SocNames.normalize(modelSoc) == SocNames.normalize(deviceSoc)
    }

    /** "SM8750 (Snapdragon 8 Elite, Hexagon V79)" for catalogued Qualcomm names, else the name quoted as given. */
    fun describeName(name: String): String {
        val info = identifyName(name)
        val details = when {
            info == null -> null
            info.vendor == SocVendor.QUALCOMM && info.marketingName != null ->
                "${info.marketingName}, ${info.hexagon?.label ?: "Hexagon generation unknown"}"
            info.vendor == SocVendor.QUALCOMM -> "Qualcomm, not in EdgeDeck's SoC catalog"
            else -> info.marketingName
        }
        return if (details != null) "\"$name\" ($details)" else "\"$name\""
    }
}

/**
 * Qualcomm NPU runtime pieces for LiteRT's Qualcomm dispatch (pure names; the probe checks files).
 * The dispatch library (litert-npu-runtime-qualcomm) dlopens the QNN HTP backend and QNN System
 * library; the HTP backend loads the Stub for the device's Hexagon generation on the CPU side and
 * the DSP loads the matching Skel through ADSP_LIBRARY_PATH.
 */
object QualcommNpu {
    const val DISPATCH_LIBRARY = "libLiteRtDispatch_Qualcomm.so"
    const val COMPILER_PLUGIN_LIBRARY = "libLiteRtCompilerPlugin_Qualcomm.so"
    const val QNN_HTP = "libQnnHtp.so"
    const val QNN_SYSTEM = "libQnnSystem.so"
    const val QNN_HTP_PREPARE = "libQnnHtpPrepare.so"
    const val VENDOR_FASTRPC_PATH = "/vendor/lib64/libcdsprpc.so"
    const val DISPATCH_VERSION = "2.4.0"
    const val QNN_RUNTIME_VERSION = "2.52.0"

    /** System DSP library dirs appended after the app's native library dir in ADSP_LIBRARY_PATH. */
    val ADSP_SYSTEM_DIRS: List<String> = listOf("/vendor/dsp/cdsp", "/vendor/lib/rfsa/adsp", "/system/lib/rfsa/adsp", "/dsp")

    fun stubLibrary(h: HexagonVersion): String = "libQnnHtpV${h.number}Stub.so"
    fun skelLibrary(h: HexagonVersion): String = "libQnnHtpV${h.number}Skel.so"

    /** Semicolon-separated ADSP_LIBRARY_PATH: the app's native library dir first, then the system DSP dirs. */
    fun adspLibraryPath(nativeLibraryDir: String): String = (listOf(nativeLibraryDir) + ADSP_SYSTEM_DIRS).joinToString(";")

    /**
     * QNN libraries that must be in the app's native library dir, beyond the dispatch library.
     * Without a known [hexagon] the Stub/Skel cannot be chosen and are not listed.
     */
    fun requiredRuntimeLibraries(hexagon: HexagonVersion?): List<String> = buildList {
        add(QNN_HTP)
        add(QNN_SYSTEM)
        if (hexagon != null) {
            add(stubLibrary(hexagon))
            add(skelLibrary(hexagon))
        }
    }

    /** User-facing sentence for a missing library name. */
    fun describeMissing(library: String): String {
        val gen = Regex("^libQnnHtpV(\\d+)(Stub|Skel)\\.so$").matchEntire(library)
        return when {
            library == DISPATCH_LIBRARY -> "LiteRT Qualcomm dispatch ($library) is not bundled in this build"
            library == QNN_HTP || library == QNN_SYSTEM -> "Qualcomm QNN runtime ($library) is not bundled in this build"
            gen != null -> {
                val n = gen.groupValues[1].toInt()
                val bundled = HexagonVersion.entries.firstOrNull { it.number == n }?.bundledInQnnRuntime == true
                val part = if (gen.groupValues[2] == "Skel") "skel" else "stub"
                "Qualcomm QNN HTP V$n $part ($library) is not bundled in this build" +
                    if (bundled) "" else " (EdgeDeck's QNN runtime packaging keeps only Hexagon V73, V75, V79 and V81)"
            }
            else -> "$library is not bundled in this build"
        }
    }
}
