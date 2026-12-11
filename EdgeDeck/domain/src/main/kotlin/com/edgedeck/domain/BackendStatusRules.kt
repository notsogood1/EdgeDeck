package com.edgedeck.domain

/**
 * Runtime telemetry for one completed generation: BenchmarkInfo returned by LiteRT-LM on an engine
 * initialized with [backend] for [modelId].
 */
data class TelemetryConfirmation(
    val modelId: String,
    val backend: BackendKind,
    val decodeTokens: Int,
    val decodeTokensPerSec: Double?,
)

/** A generation on an engine initialized with [backend] for [modelId] streamed at least one token. */
data class InferenceActivity(val modelId: String, val backend: BackendKind)

/**
 * Pure computation of the [BackendStatus] ladder from facts only.
 *
 *  - available: CPU = arm64 device; GPU = libOpenCL.so found by the device probe; NPU is only bundled
 *    for the Pixel 10 target (Google Tensor G5) and requires the Tensor dispatch and vendor libraries.
 *  - supported: ModelInfo.supportedBackends(TEXT) lists the backend; NPU additionally requires a
 *    Google Tensor G5 model target and a matching device SoC.
 *  - initialized: EngineState.Ready with exactly this backend (Engine.initialize() returned) or
 *    No with the failure message.
 *  - telemetryConfirmed: Yes only after a completed generation on an engine initialized with this
 *    backend returned BenchmarkInfo with decode tokens > 0.
 */
object BackendStatusRules {

    const val NO_PLACEMENT_NOTE =
        "LiteRT-LM does not expose per-op delegate placement, so this is the strongest confirmation available: " +
            "it shows the runtime completed a generation on the engine created for this backend, not which ops ran on which accelerator."

    const val NPU_BENCHMARK_NOT_TPU_PROOF =
        "BenchmarkInfo comes from LiteRT-LM's own timers; on its own it is not proof that the Google Tensor TPU executed the model."

    /**
     * @param activity generations that streamed >= 1 token this session.
     * @param generationErrors last generation error per backend (cleared by the engine on a later success).
     * @param tpuTelemetry Google Tensor TPU hook dumps observed this session (NPU only).
     */
    fun compute(
        device: DeviceProfile?,
        model: ModelEntry?,
        engineState: EngineState,
        telemetry: Collection<TelemetryConfirmation>,
        runtimeBenchmarkEnabled: Boolean,
        activity: Collection<InferenceActivity> = emptyList(),
        generationErrors: Map<BackendKind, String> = emptyMap(),
        tpuTelemetry: Collection<TpuTelemetry> = emptyList(),
    ): List<BackendStatus> = BackendKind.entries.map { kind ->
        BackendStatus(
            kind = kind,
            available = available(kind, device),
            supported = supported(kind, model, device),
            initialized = initialized(kind, model, engineState),
            telemetryConfirmed = telemetryConfirmed(kind, model, telemetry, runtimeBenchmarkEnabled, tpuTelemetry),
            inferenceActive = inferenceActive(kind, model, activity),
            error = error(kind, engineState, generationErrors),
        )
    }

    fun error(kind: BackendKind, state: EngineState, generationErrors: Map<BackendKind, String>): String? =
        if (state is EngineState.Failed && state.backend == kind) "Initialization failed: ${state.message}"
        else generationErrors[kind]?.let { "Generation failed: $it" }

    fun inferenceActive(kind: BackendKind, model: ModelEntry?, activity: Collection<InferenceActivity>): Evidence {
        if (model == null) return Evidence.No("No model loaded.")
        return if (activity.any { it.modelId == model.id && it.backend == kind }) {
            Evidence.Yes("A generation on an engine initialized with $kind streamed tokens for this model in this session.")
        } else {
            Evidence.No("No generation on $kind has streamed tokens for this model in this session.")
        }
    }

    fun available(kind: BackendKind, device: DeviceProfile?): Evidence {
        if (device == null) return Evidence.Unknown("Device facts not read yet.")
        val arm64 = "arm64-v8a" in device.supportedAbis
        return when (kind) {
            BackendKind.CPU ->
                if (arm64) Evidence.Yes("CPU backend runs on any arm64-v8a device (ABIs: ${device.supportedAbis.joinToString()}).")
                else Evidence.No("Device ABIs ${device.supportedAbis} lack arm64-v8a, the only ABI EdgeDeck ships.")
            BackendKind.GPU -> when (device.openClLibraryPresent) {
                true -> Evidence.Yes("libOpenCL.so found on the vendor partition (LiteRT-LM's GPU backend uses OpenCL).")
                false -> Evidence.No("libOpenCL.so not found at the probed vendor paths.")
                null -> Evidence.Unknown("Could not determine whether libOpenCL.so is present.")
            }
            BackendKind.NPU -> npuAvailable(device)
        }
    }

    private fun npuAvailable(device: DeviceProfile): Evidence {
        val vendor = SocCatalog.vendorOf(device.socManufacturer, device.socModel)
        if (vendor != SocVendor.GOOGLE_TENSOR || !SocCatalog.matches("Tensor_G5", device.socModel)) {
            return Evidence.No(
                "EdgeDeck currently targets the Pixel 10 (Google Tensor G5) only; NPU runtime support is not bundled " +
                    "for ${device.socManufacturer} ${device.socModel}.",
            )
        }
        return tensorNpuAvailable(device)
    }

    private fun tensorNpuAvailable(device: DeviceProfile): Evidence {
        val socText = "SOC_MANUFACTURER=\"${device.socManufacturer}\", SOC_MODEL=\"${device.socModel}\""
        val tensor = SocNames.isGoogleTensor(device.socManufacturer, device.socModel)
        val missing = buildList {
            if (!tensor) add("SoC is not reported as Google Tensor ($socText)")
            if (!device.npuDispatchLibraryPresent) add("libLiteRtDispatch_GoogleTensor.so missing from the app's native library dir")
            if (device.vendorEdgeTpuLibraryPresent == false) add("vendor libedgetpu_litert.so not found")
        }
        return when {
            missing.isNotEmpty() -> Evidence.No(missing.joinToString("; ") + ".")
            device.vendorEdgeTpuLibraryPresent == null ->
                Evidence.Unknown("Google Tensor SoC ($socText) and dispatch library present; vendor libedgetpu_litert.so could not be checked.")
            else -> Evidence.Yes("Google Tensor SoC ($socText), dispatch library in APK, vendor libedgetpu_litert.so present.")
        }
    }

    fun supported(kind: BackendKind, model: ModelEntry?, device: DeviceProfile?): Evidence {
        if (model == null) return Evidence.Unknown("No model loaded.")
        val inspection = model.inspection
            ?: return Evidence.Unknown("Model not inspected: ${model.inspectionError ?: "no ModelInfo data"}.")
        if (kind !in inspection.supportedBackends) {
            return Evidence.No("ModelInfo.supportedBackends(TEXT) = ${inspection.supportedBackends}; $kind not listed.")
        }
        if (kind != BackendKind.NPU) return Evidence.Yes("ModelInfo.supportedBackends(TEXT) lists $kind.")
        if (device == null) return Evidence.Unknown("Model lists NPU; device SoC not read yet.")
        if (SocCatalog.vendorOf(device.socManufacturer, device.socModel) != SocVendor.GOOGLE_TENSOR ||
            !SocCatalog.matches("Tensor_G5", device.socModel)
        ) {
            return Evidence.No("EdgeDeck's current NPU target is Pixel 10 (Google Tensor G5); this device is ${deviceVendorText(device)}.")
        }
        val soc = inspection.npuSocName
        val from = inspection.npuSocSource?.let { " (target SoC from ${it.label})" } ?: ""
        return when {
            soc.isNullOrBlank() -> Evidence.Unknown(
                "Model lists NPU but no target SoC was found (not in ModelInfo, no LiteRtStamp build stamp, no SoC in the file name).",
            )
            !SocCatalog.matches("Tensor_G5", soc) -> Evidence.No(
                "EdgeDeck's NPU target is Google Tensor G5; model target is ${SocCatalog.describeName(soc)}$from.",
            )
            SocNames.matches(soc, device.socModel) ->
                Evidence.Yes("Model lists NPU, compiled for ${SocCatalog.describeName(soc)}$from; device SOC_MODEL is \"${device.socModel}\".")
            else -> Evidence.No(
                "Model target is ${SocCatalog.describeName(soc)}$from but device SOC_MODEL is \"${device.socModel}\"; EdgeDeck targets Pixel 10 (Google Tensor G5).",
            )
        }
    }

    internal fun deviceVendorText(device: DeviceProfile): String {
        val soc = device.soc
        return "${soc.vendor.label} (SOC_MANUFACTURER \"${device.socManufacturer}\", SOC_MODEL \"${device.socModel}\"" +
            (soc.marketingName?.let { ", $it" } ?: "") + ")"
    }

    fun initialized(kind: BackendKind, model: ModelEntry?, state: EngineState): Evidence = when (state) {
        is EngineState.Ready ->
            if (state.backend == kind && (model == null || model.id == state.modelId)) {
                Evidence.Yes("Engine.initialize() returned with Backend.$kind requested (wall ${state.loadWallMs} ms).")
            } else {
                Evidence.No("Engine is initialized with ${state.backend}, not $kind.")
            }
        is EngineState.Failed ->
            if (state.backend == kind) Evidence.No("Initialization with $kind failed: ${state.message}")
            else Evidence.No("Not initialized with $kind (last attempt used ${state.backend} and failed).")
        is EngineState.Loading ->
            if (state.backend == kind) Evidence.Unknown("Initializing with $kind…")
            else Evidence.No("Engine is initializing with ${state.backend}, not $kind.")
        EngineState.Idle -> Evidence.No("No engine loaded.")
    }

    /**
     * @param tpuTelemetry Google Tensor TPU hook dumps; for NPU the latest one with tile time or energy
     *   for this model is quoted in the Yes text. It is supporting detail, not an extra ladder level.
     */
    fun telemetryConfirmed(
        kind: BackendKind,
        model: ModelEntry?,
        telemetry: Collection<TelemetryConfirmation>,
        runtimeBenchmarkEnabled: Boolean,
        tpuTelemetry: Collection<TpuTelemetry> = emptyList(),
    ): Evidence {
        val hit = model?.let { m -> telemetry.lastOrNull { it.modelId == m.id && it.backend == kind && it.decodeTokens > 0 } }
        if (hit != null) {
            val rate = hit.decodeTokensPerSec?.let { String.format(java.util.Locale.ROOT, " at %.2f tok/s", it) } ?: ""
            val npuNote = if (kind == BackendKind.NPU) " ${npuHookNote(model, tpuTelemetry)}" else ""
            return Evidence.Yes("Runtime BenchmarkInfo reported ${hit.decodeTokens} decode tokens$rate on an engine initialized with $kind. $NO_PLACEMENT_NOTE$npuNote")
        }
        if (!runtimeBenchmarkEnabled) {
            return Evidence.Unknown("Runtime benchmark is disabled in Settings, so LiteRT-LM returns no telemetry. $NO_PLACEMENT_NOTE")
        }
        return Evidence.No("No completed generation on $kind has returned runtime BenchmarkInfo yet. $NO_PLACEMENT_NOTE")
    }

    /** TPU hook metrics for [model] if observed, otherwise the "BenchmarkInfo is not TPU proof" caveat. */
    private fun npuHookNote(model: ModelEntry, tpuTelemetry: Collection<TpuTelemetry>): String {
        val tpu = tpuTelemetry.lastOrNull { it.modelId == model.id && (it.tileTimeUs != null || it.energyUj != null) }
            ?: return "$NPU_BENCHMARK_NOT_TPU_PROOF No Google Tensor TPU hook metrics were observed."
        val parts = listOfNotNull(
            tpu.tileTimeUs?.let { String.format(java.util.Locale.ROOT, "average TPU tile time %.1f us", it) },
            tpu.energyUj?.let { String.format(java.util.Locale.ROOT, "average TPU energy %.3f uJ per inference", it) },
        ).joinToString(", ")
        return "The Google Tensor dispatch telemetry hooks reported $parts."
    }
}
