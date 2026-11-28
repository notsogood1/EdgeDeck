package com.edgedeck.app.feature.home

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.SocVendor
import com.edgedeck.domain.Verdict

sealed interface DeviceInfo {
    data object Loading : DeviceInfo
    data class Loaded(val profile: DeviceProfile) : DeviceInfo
    data class Failed(val message: String) : DeviceInfo
}

/** Compatibility verdict for the backend currently picked in the load controls. */
data class BackendVerdict(
    val backend: BackendKind,
    /** null when no verdict could be computed (device facts missing or the check failed). */
    val verdict: Verdict?,
    val findings: List<CompatibilityReport.Finding>,
    val unavailableReason: String? = null,
)

data class HomeUiState(
    val engine: EngineState,
    /** Display name of the model referenced by [engine] (Loading/Ready/Failed), if in the library. */
    val engineModelName: String?,
    val models: List<ModelEntry>,
    val activeModel: ModelEntry?,
    /** Model the load button acts on. */
    val selectedModel: ModelEntry?,
    val selectedBackend: BackendKind,
    val verdict: BackendVerdict?,
    /** Why the load button is disabled, or null if loading is allowed. */
    val loadBlockedReason: String?,
    val canUnload: Boolean,
    val backendStatus: List<BackendStatus>,
    val libraryCount: Int,
    val libraryTotalBytes: Long,
    val lastGeneration: PerformanceRecord?,
    val device: DeviceInfo,
) {
    val canLoad: Boolean get() = loadBlockedReason == null
}

data class HomeSelection(val modelId: String? = null, val backend: BackendKind? = null)

fun Verdict.label(): String = when (this) {
    Verdict.COMPATIBLE -> "Compatible"
    Verdict.COMPATIBLE_WITH_WARNINGS -> "Compatible with warnings"
    Verdict.INCOMPATIBLE -> "Incompatible"
    Verdict.UNKNOWN -> "Unknown"
}

fun EngineState.headline(): String = when (this) {
    EngineState.Idle -> "Idle: no model loaded"
    is EngineState.Loading -> "Loading on $backend"
    is EngineState.Ready -> "Ready on $backend"
    is EngineState.Failed -> "Failed on $backend"
}

/** Pure mapping from observed inputs to the Home screen state. */
fun buildHomeState(
    engine: EngineState,
    backendStatus: List<BackendStatus>,
    activeModel: ModelEntry?,
    models: List<ModelEntry>,
    settings: AppSettings,
    records: List<PerformanceRecord>,
    device: DeviceInfo,
    selection: HomeSelection,
    evaluate: (ModelEntry, DeviceProfile) -> CompatibilityReport,
): HomeUiState {
    val engineModelId = when (engine) {
        EngineState.Idle -> null
        is EngineState.Loading -> engine.modelId
        is EngineState.Ready -> engine.modelId
        is EngineState.Failed -> engine.modelId
    }
    val selectedModel = listOfNotNull(selection.modelId, activeModel?.id, engineModelId)
        .firstNotNullOfOrNull { id -> models.firstOrNull { it.id == id } }
        ?: models.firstOrNull()
    val backend = selection.backend ?: settings.preferredBackend
    val verdict = selectedModel?.let { computeVerdict(it, backend, device, evaluate) }
    val blocked = when {
        models.isEmpty() -> "No models imported yet."
        selectedModel == null -> "Select a model."
        engine is EngineState.Loading -> "A model is loading."
        engine is EngineState.Ready && engine.modelId == selectedModel.id && engine.backend == backend ->
            "Already loaded on $backend."
        verdict?.verdict == Verdict.INCOMPATIBLE ->
            "Compatibility check: $backend is incompatible with this model on this device."
        else -> null
    }
    return HomeUiState(
        engine = engine,
        engineModelName = engineModelId?.let { id -> models.firstOrNull { it.id == id }?.displayName },
        models = models,
        activeModel = activeModel,
        selectedModel = selectedModel,
        selectedBackend = backend,
        verdict = verdict,
        loadBlockedReason = blocked,
        canUnload = engine is EngineState.Ready || engine is EngineState.Failed,
        backendStatus = backendStatus,
        libraryCount = models.size,
        libraryTotalBytes = models.sumOf { it.sizeBytes },
        lastGeneration = lastGenerationRecord(records),
        device = device,
    )
}

fun lastGenerationRecord(records: List<PerformanceRecord>): PerformanceRecord? =
    records.filter { it.kind == PerformanceRecord.Kind.GENERATION && it.generation != null }
        .maxByOrNull { it.epochMs }

private fun computeVerdict(
    model: ModelEntry,
    backend: BackendKind,
    device: DeviceInfo,
    evaluate: (ModelEntry, DeviceProfile) -> CompatibilityReport,
): BackendVerdict = when (device) {
    DeviceInfo.Loading -> BackendVerdict(backend, null, emptyList(), "Reading device facts")
    is DeviceInfo.Failed -> BackendVerdict(backend, null, emptyList(), "Device facts unavailable: ${device.message}")
    is DeviceInfo.Loaded -> runCatching { evaluate(model, device.profile) }.fold(
        onSuccess = { report ->
            BackendVerdict(
                backend = backend,
                verdict = report.perBackend[backend] ?: Verdict.UNKNOWN,
                findings = report.findings,
            )
        },
        onFailure = { t ->
            BackendVerdict(backend, null, emptyList(), "Compatibility check failed: ${t.message ?: t::class.java.simpleName}")
        },
    )
}

/**
 * Extra device-card rows from the SoC catalog: marketing name (or "Unknown" with the raw id when the
 * SoC is not catalogued) and, on Qualcomm, the Hexagon NPU generation ("Unknown" if not catalogued).
 */
fun deviceSocRows(profile: DeviceProfile): List<Pair<String, String>> {
    val soc = profile.soc
    return buildList {
        add("SoC name" to (soc.marketingName ?: "Unknown (${soc.id.ifBlank { "SOC_MODEL not reported" }} is not in EdgeDeck's SoC catalog)"))
        if (soc.vendor == SocVendor.QUALCOMM) add("NPU" to (soc.hexagon?.label ?: "Hexagon generation unknown"))
    }
}
