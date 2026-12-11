package com.edgedeck.domain

internal fun device(
    socManufacturer: String = "Google",
    socModel: String = "Tensor G5",
    abis: List<String> = listOf("arm64-v8a"),
    totalRam: Long = 12L * 1024 * 1024 * 1024,
    dispatch: Boolean = true,
    edgeTpu: Boolean? = true,
    openCl: Boolean? = true,
    runtime: String = "0.18.1",
    manufacturer: String = "Google",
    model: String = "Pixel 10",
) = DeviceProfile(
    manufacturer = manufacturer, model = model,
    socManufacturer = socManufacturer, socModel = socModel, sdkInt = 36,
    supportedAbis = abis, totalRamBytes = totalRam,
    npuDispatchLibraryPresent = dispatch, vendorEdgeTpuLibraryPresent = edgeTpu,
    openClLibraryPresent = openCl, runtimeVersion = runtime,
)

/** A non-Tensor device profile for the current Pixel 10-only NPU support boundary. */
internal fun unsupportedDevice(socModel: String = "Other_Soc", openCl: Boolean? = true) = device(
    socManufacturer = "Other", socModel = socModel, dispatch = false, edgeTpu = false, openCl = openCl,
    manufacturer = "Other", model = "Android device",
)

internal fun inspection(
    modelType: String = "LLM",
    backends: List<BackendKind> = listOf(BackendKind.CPU, BackendKind.GPU),
    npuBrand: String? = null,
    soc: String? = null,
    minRuntime: String? = null,
    text: Boolean = true,
    socSource: NpuSocSource? = null,
) = ModelInspection(
    modelType = modelType, supportedBackends = backends, npuBrand = npuBrand, npuSocName = soc,
    maxContextTokens = 4096, minRuntimeVersion = minRuntime, textInput = text,
    visionInput = false, audioInput = false, supportsThinking = false,
    defaultTemperature = null, defaultTopK = null, defaultTopP = null, npuSocSource = socSource,
)

internal fun entry(
    inspection: ModelInspection? = inspection(),
    size: Long = 1L * 1024 * 1024 * 1024,
    error: String? = null,
) = ModelEntry(
    id = "m1", displayName = "Model", sourceName = "model.litertlm", filePath = "/data/m1.litertlm",
    sizeBytes = size, sha256 = "00", importedAtEpochMs = 0L, inspection = inspection, inspectionError = error,
)
