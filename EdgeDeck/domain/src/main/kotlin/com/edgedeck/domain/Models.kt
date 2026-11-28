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
)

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
