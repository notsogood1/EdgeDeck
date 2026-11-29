package com.edgedeck.domain

import kotlinx.serialization.Serializable

/**
 * Library metadata for an imported .litertlm file. Stored separately from the
 * model bytes (metadata in DataStore, bytes in app-private storage).
 */
@Serializable
data class ModelEntry(
    val id: String,
    val displayName: String,
    /** Original file name reported by the document provider. */
    val sourceName: String,
    /** Absolute path of the app-private copy that LiteRT-LM loads. */
    val filePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val importedAtEpochMs: Long,
    /** Filled by inspecting the file with LiteRT-LM ModelInfo; null if inspection failed. */
    val inspection: ModelInspection? = null,
    val inspectionError: String? = null,
)

/** What LiteRT-LM's ModelInfo reports about the file. */
@Serializable
data class ModelInspection(
    val modelType: String,                     // LLM / EMBEDDING / UNKNOWN
    val supportedBackends: List<BackendKind>,  // for Modality.TEXT
    val npuBrand: String?,                     // e.g. GOOGLE_TENSOR, null if none/unknown
    val npuSocName: String?,                   // e.g. Tensor_G5
    val maxContextTokens: Int?,
    val minRuntimeVersion: String?,
    val textInput: Boolean,
    val visionInput: Boolean,
    val audioInput: Boolean,
    val supportsThinking: Boolean?,
    val defaultTemperature: Float?,
    val defaultTopK: Int?,
    val defaultTopP: Float?,
    /**
     * Where [npuSocName]/[npuBrand] came from: LiteRT-LM ModelInfo, the bundle's LiteRT build stamp
     * (TFLite metadata `LiteRtStamp`), or the file name as a marked fallback. Null = no SoC known.
     */
    val npuSocSource: NpuSocSource? = null,
    /** Vision/audio support with evidence (ModelInfo, else bundle sections). Null = not determined. */
    val modalities: ModalitySupport? = null,
    /**
     * KV-cache element type(s) read from the bundle's prefill/decode signatures (e.g. "INT8", "FLOAT16"), and the
     * cache lengths those signatures define. Fixed at conversion time; null = not readable from this file.
     */
    val kvCacheType: String? = null,
    val kvCacheLengths: List<Int>? = null,
    /**
     * True = dynamic-context export (KV cache sized at runtime: ModelInfo.isDynamicContext() or a dynamic
     * kv_cache shape signature); false = fixed KV-cache signatures (always the case for NPU bundles).
     */
    val dynamicContext: Boolean? = null,
    /**
     * `model_type` of every TFLite section that is AOT-compiled for an NPU (its operator codes contain the LiteRT
     * `DISPATCH_OP` custom op). Only these sections can run on Backend.NPU. Empty = nothing NPU-compiled;
     * null = not inspected (models imported before v0.4.2).
     */
    val npuCompiledSections: List<String>? = null,
    /**
     * True = the text decoder is a GPU Artisan section (`tf_lite_artisan_text_decoder`, backend constraint
     * `gpu_artisan`): the web build for LiteRT-LM.js / WebGPU (e.g. `gemma-4-E4B-it-gpu.litertlm`), not the standard
     * Android `tf_lite_prefill_decode` model. null = not inspected (models imported before v0.5.2).
     */
    val webArtisanBuild: Boolean? = null,
)

@Serializable
enum class NpuSocSource(val label: String) {
    MODEL_INFO("LiteRT-LM ModelInfo"),
    LITERT_BUILD_STAMP("Bundle build stamp (TFLite metadata LiteRtStamp)"),
    FILE_NAME_FALLBACK("File name (fallback — not read from the model)"),
}

/** Facts about the phone that matter for compatibility. */
data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val socManufacturer: String,   // Build.SOC_MANUFACTURER
    val socModel: String,          // Build.SOC_MODEL
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val totalRamBytes: Long,
    val npuDispatchLibraryPresent: Boolean,  // libLiteRtDispatch_GoogleTensor.so in nativeLibraryDir
    val vendorEdgeTpuLibraryPresent: Boolean?, // null = could not determine
    val openClLibraryPresent: Boolean?,
    val runtimeVersion: String,    // LiteRT-LM version bundled in the APK
    /**
     * Vendor-neutral NPU runtime facts read by the device probe (dispatch library, vendor runtime
     * libraries such as Qualcomm QNN, vendor driver). Null = not read (older callers/tests).
     * The Google Tensor checks keep using [npuDispatchLibraryPresent] / [vendorEdgeTpuLibraryPresent].
     */
    val npuRuntime: NpuRuntimeFacts? = null,
) {
    /** SoC vendor, normalized id, marketing name and Hexagon generation from the Build.SOC_* fields. */
    val soc: SocInfo get() = SocCatalog.identify(socManufacturer, socModel)
}

/**
 * Files the NPU path needs for the device's SoC vendor, as found by the device probe.
 *
 * @property dispatchLibrary LiteRT dispatch library name expected in the app's native library dir
 *   (libLiteRtDispatch_GoogleTensor.so / libLiteRtDispatch_Qualcomm.so).
 * @property requiredRuntimeLibraries vendor runtime libraries the dispatch library loads from the
 *   native library dir (Qualcomm: QNN HTP, QNN System and the Hexagon Stub/Skel); empty when none.
 * @property missingRuntimeLibraries the subset of [requiredRuntimeLibraries] not found.
 * @property vendorDriverLibrary vendor-partition library the NPU path uses (Qualcomm FastRPC
 *   /vendor/lib64/libcdsprpc.so, Tensor libedgetpu_litert.so); null when none is checked.
 * @property vendorDriverPresent null = could not be checked (e.g. SecurityException).
 */
data class NpuRuntimeFacts(
    val vendor: SocVendor,
    val dispatchLibrary: String,
    val dispatchLibraryPresent: Boolean,
    val requiredRuntimeLibraries: List<String> = emptyList(),
    val missingRuntimeLibraries: List<String> = emptyList(),
    val vendorDriverLibrary: String? = null,
    val vendorDriverPresent: Boolean? = null,
) {
    /** True only when vendor runtime libraries are required and all of them were found. */
    val runtimeLibrariesPresent: Boolean
        get() = requiredRuntimeLibraries.isNotEmpty() && missingRuntimeLibraries.isEmpty()
}

enum class Verdict { COMPATIBLE, COMPATIBLE_WITH_WARNINGS, INCOMPATIBLE, UNKNOWN }

data class CompatibilityReport(
    val overall: Verdict,
    val perBackend: Map<BackendKind, Verdict>,
    val findings: List<Finding>,
) {
    data class Finding(val severity: Severity, val message: String)
    enum class Severity { INFO, WARNING, BLOCKER }
}

/** Import progress emitted by the library repository. */
sealed interface ImportState {
    data class Copying(val bytesCopied: Long, val totalBytes: Long?) : ImportState
    data object Verifying : ImportState
    data object Inspecting : ImportState
    data class Done(val entry: ModelEntry) : ImportState
    data class Failed(val message: String) : ImportState
    data object Cancelled : ImportState
}

/** User-facing facts about web (GPU Artisan) builds, shared by the compatibility check, Library and HF browser. */
object WebBuild {
    const val SECTION = "tf_lite_artisan_text_decoder"

    const val GPU_WARNING =
        "GPU: this is the web build (LiteRT-LM.js / WebGPU): its text decoder is a GPU Artisan section " +
            "($SECTION), which the model card designates for Web. On a Pixel 10 with LiteRT-LM 0.20.0 it produced " +
            "garbled replies (issue #13). On Android use the standard file without -gpu / -web " +
            "(e.g. gemma-4-E4B-it.litertlm), which runs on GPU and CPU."

    const val NO_STANDARD_DECODER =
        "has no standard tf_lite_prefill_decode section (web GPU Artisan build); only the GPU path can try to load it."

    /** e.g. "gemma-4-E4B-it-gpu.litertlm" -> "gemma-4-E4B-it.litertlm"; null if the name has no -gpu/-web suffix. */
    fun androidFileFor(fileName: String): String? {
        val name = fileName.substringAfterLast('/')
        val m = Regex("""^(.+?)[-_](gpu|web)\.litertlm$""", RegexOption.IGNORE_CASE).find(name) ?: return null
        return m.groupValues[1] + ".litertlm"
    }
}
