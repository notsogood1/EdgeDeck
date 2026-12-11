package com.edgedeck.domain

import com.edgedeck.domain.CompatibilityReport.Finding
import com.edgedeck.domain.CompatibilityReport.Severity

/**
 * Pure compatibility rules over what LiteRT-LM ModelInfo reported about the file ([ModelInspection])
 * and what Android reported about the device ([DeviceProfile]). It never guesses beyond those facts:
 * when a fact is missing the verdict is [Verdict.UNKNOWN].
 *
 * Rules:
 *  - no inspection -> UNKNOWN (with the inspection error)
 *  - device without arm64-v8a, model type other than LLM, no text input, or
 *    minRuntimeVersion newer than the bundled runtime -> BLOCKER (every backend INCOMPATIBLE)
 *  - model size > 90% of total RAM -> BLOCKER; > 60% -> WARNING
 *  - per backend: not listed in ModelInfo.supportedBackends(TEXT) -> INCOMPATIBLE
 *  - NPU is supported only for Pixel 10 (Google Tensor G5): other devices and other model targets are
 *    INCOMPATIBLE; missing target metadata -> UNKNOWN; a missing Tensor dispatch library -> INCOMPATIBLE;
 *    vendor EdgeTPU library not found -> WARNING.
 *  - GPU: libOpenCL.so not found at the probed paths -> WARNING
 *  - overall = best per-backend verdict (blockers force INCOMPATIBLE everywhere)
 */
class DefaultCompatibilityChecker : CompatibilityChecker {

    override fun evaluate(entry: ModelEntry, device: DeviceProfile): CompatibilityReport {
        val findings = mutableListOf<Finding>()
        var blocked = false
        var globalWarning = false

        fun blocker(msg: String) { findings += Finding(Severity.BLOCKER, msg); blocked = true }
        fun warning(msg: String) { findings += Finding(Severity.WARNING, msg); globalWarning = true }
        fun info(msg: String) { findings += Finding(Severity.INFO, msg) }

        if (ARM64 !in device.supportedAbis) {
            blocker("Device ABIs ${device.supportedAbis} do not include $ARM64; EdgeDeck ships LiteRT-LM for $ARM64 only.")
        }

        // Memory: the model file is memory-mapped/loaded by the runtime; compare with physical RAM.
        if (device.totalRamBytes > 0 && entry.sizeBytes > 0) {
            val ratio = entry.sizeBytes.toDouble() / device.totalRamBytes.toDouble()
            val pct = (ratio * 100).toInt()
            when {
                ratio > RAM_BLOCKER_RATIO ->
                    blocker("Model file (${entry.sizeBytes} bytes) is $pct% of total RAM (${device.totalRamBytes} bytes); more than 90% cannot be loaded safely.")
                ratio > RAM_WARNING_RATIO ->
                    warning("Model file (${entry.sizeBytes} bytes) is $pct% of total RAM (${device.totalRamBytes} bytes); loading may fail or be killed under memory pressure.")
            }
        } else {
            info("Model size or total RAM unknown; memory fit not evaluated.")
        }

        val inspection = entry.inspection
        if (inspection == null) {
            findings += Finding(
                Severity.WARNING,
                "LiteRT-LM ModelInfo could not inspect this file: ${entry.inspectionError ?: "not inspected"}.",
            )
            val verdict = if (blocked) Verdict.INCOMPATIBLE else Verdict.UNKNOWN
            return CompatibilityReport(
                overall = verdict,
                perBackend = BackendKind.entries.associateWith { verdict },
                findings = findings,
            )
        }

        if (!inspection.modelType.equals("LLM", ignoreCase = true)) {
            blocker("ModelInfo reports model type ${inspection.modelType}; EdgeDeck chats with LLMs only.")
        }
        if (!inspection.textInput) {
            blocker("ModelInfo reports no text input modality.")
        }
        val minRuntime = inspection.minRuntimeVersion
        if (!minRuntime.isNullOrBlank()) {
            when (val cmp = VersionCompare.compare(minRuntime, device.runtimeVersion)) {
                null -> warning("Could not compare minRuntimeVersion \"$minRuntime\" with bundled LiteRT-LM ${device.runtimeVersion}.")
                else -> if (cmp > 0) {
                    blocker("Model requires LiteRT-LM $minRuntime or newer; EdgeDeck bundles ${device.runtimeVersion}.")
                }
            }
        }

        val perBackend = BackendKind.entries.associateWith { kind ->
            val v = backendVerdict(kind, inspection, device, findings)
            when {
                blocked -> Verdict.INCOMPATIBLE
                globalWarning && v == Verdict.COMPATIBLE -> Verdict.COMPATIBLE_WITH_WARNINGS
                else -> v
            }
        }
        val overall = perBackend.values.minByOrNull { RANK.indexOf(it) } ?: Verdict.UNKNOWN
        return CompatibilityReport(overall = overall, perBackend = perBackend, findings = findings)
    }

    private fun backendVerdict(
        kind: BackendKind,
        inspection: ModelInspection,
        device: DeviceProfile,
        findings: MutableList<Finding>,
    ): Verdict {
        if (kind !in inspection.supportedBackends) {
            findings += Finding(Severity.INFO, "$kind: not listed in the model's supported backends ${inspection.supportedBackends}.")
            return Verdict.INCOMPATIBLE
        }
        if (inspection.webArtisanBuild == true) {
            if (kind != BackendKind.GPU) {
                findings += Finding(Severity.BLOCKER, "$kind: this file ${WebBuild.NO_STANDARD_DECODER}")
                return Verdict.INCOMPATIBLE
            }
            findings += Finding(Severity.WARNING, WebBuild.GPU_WARNING)
            return Verdict.COMPATIBLE_WITH_WARNINGS
        }
        return when (kind) {
            BackendKind.CPU -> Verdict.COMPATIBLE
            BackendKind.GPU -> when (device.openClLibraryPresent) {
                true -> Verdict.COMPATIBLE
                false -> {
                    findings += Finding(Severity.WARNING, "GPU: libOpenCL.so was not found at the probed vendor paths; GPU initialization may fail.")
                    Verdict.COMPATIBLE_WITH_WARNINGS
                }
                null -> {
                    findings += Finding(Severity.INFO, "GPU: presence of libOpenCL.so could not be determined.")
                    Verdict.COMPATIBLE
                }
            }
            BackendKind.NPU -> npuVerdict(inspection, device, findings)
        }
    }

    private fun npuVerdict(inspection: ModelInspection, device: DeviceProfile, findings: MutableList<Finding>): Verdict {
        val deviceVendor = SocCatalog.vendorOf(device.socManufacturer, device.socModel)
        if (deviceVendor != SocVendor.GOOGLE_TENSOR || !SocCatalog.matches("Tensor_G5", device.socModel)) {
            findings += Finding(
                Severity.BLOCKER,
                "NPU: the current target is Pixel 10 (Google Tensor G5); this build does not include NPU support for " +
                    "${BackendStatusRules.deviceVendorText(device)}.",
            )
            return Verdict.INCOMPATIBLE
        }
        val brand = inspection.npuBrand
        if (brand != null && !brand.equals("GOOGLE_TENSOR", ignoreCase = true) && !brand.equals("UNKNOWN", ignoreCase = true)) {
            val socPart = inspection.npuSocName?.takeIf { it.isNotBlank() }?.let { " (SoC ${SocCatalog.describeName(it)})" } ?: ""
            findings += Finding(
                Severity.BLOCKER,
                "NPU: model was compiled for NPU brand $brand$socPart, not Google Tensor; this device is " +
                    "${BackendStatusRules.deviceVendorText(device)}.",
            )
            return Verdict.INCOMPATIBLE
        }
        val soc = inspection.npuSocName
        if (soc.isNullOrBlank()) {
            findings += Finding(Severity.WARNING, "NPU: model lists NPU but reports no target SoC name; cannot confirm it was compiled for Tensor_G5.")
            return Verdict.UNKNOWN
        }
        if (!SocCatalog.matches("Tensor_G5", soc) || !SocCatalog.matches(soc, device.socModel)) {
            findings += Finding(
                Severity.BLOCKER,
                "NPU: this build targets Google Tensor G5; model target is ${SocCatalog.describeName(soc)} and device SOC_MODEL is " +
                    "\"${device.socModel}\" (manufacturer \"${device.socManufacturer}\").",
            )
            return Verdict.INCOMPATIBLE
        }
        if (!device.npuDispatchLibraryPresent) {
            findings += Finding(Severity.BLOCKER, "NPU: libLiteRtDispatch_GoogleTensor.so is missing from the app's native library directory.")
            return Verdict.INCOMPATIBLE
        }
        return when (device.vendorEdgeTpuLibraryPresent) {
            false -> {
                findings += Finding(Severity.WARNING, "NPU: vendor libedgetpu_litert.so was not found at the probed paths; NPU initialization may fail.")
                Verdict.COMPATIBLE_WITH_WARNINGS
            }
            null -> {
                findings += Finding(Severity.INFO, "NPU: presence of vendor libedgetpu_litert.so could not be determined.")
                Verdict.COMPATIBLE
            }
            true -> {
                findings += Finding(Severity.INFO, "NPU: model SoC \"$soc\" matches the Tensor G5 device target.")
                Verdict.COMPATIBLE
            }
        }
    }

    private companion object {
        const val ARM64 = "arm64-v8a"
        const val RAM_WARNING_RATIO = 0.60
        const val RAM_BLOCKER_RATIO = 0.90
        /** Best first. */
        val RANK = listOf(Verdict.COMPATIBLE, Verdict.COMPATIBLE_WITH_WARNINGS, Verdict.UNKNOWN, Verdict.INCOMPATIBLE)
    }
}
