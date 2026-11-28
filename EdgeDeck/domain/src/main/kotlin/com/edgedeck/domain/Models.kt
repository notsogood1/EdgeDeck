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
