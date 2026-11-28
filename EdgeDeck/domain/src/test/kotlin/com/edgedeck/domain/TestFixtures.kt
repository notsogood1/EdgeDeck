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
) = DeviceProfile(
    manufacturer = "Google", model = "Pixel 10",
    socManufacturer = socManufacturer, socModel = socModel, sdkInt = 36,
    supportedAbis = abis, totalRamBytes = totalRam,
    npuDispatchLibraryPresent = dispatch, vendorEdgeTpuLibraryPresent = edgeTpu,
    openClLibraryPresent = openCl, runtimeVersion = runtime,
)

internal fun inspection(
    modelType: String = "LLM",
    backends: List<BackendKind> = listOf(BackendKind.CPU, BackendKind.GPU),
    npuBrand: String? = null,
    soc: String? = null,
    minRuntime: String? = null,
    text: Boolean = true,
) = ModelInspection(
    modelType = modelType, supportedBackends = backends, npuBrand = npuBrand, npuSocName = soc,
    maxContextTokens = 4096, minRuntimeVersion = minRuntime, textInput = text,
    visionInput = false, audioInput = false, supportsThinking = false,
    defaultTemperature = null, defaultTopK = null, defaultTopP = null,
)

internal fun entry(
    inspection: ModelInspection? = inspection(),
    size: Long = 1L * 1024 * 1024 * 1024,
    error: String? = null,
) = ModelEntry(
    id = "m1", displayName = "Model", sourceName = "model.litertlm", filePath = "/data/m1.litertlm",
    sizeBytes = size, sha256 = "00", importedAtEpochMs = 0L, inspection = inspection, inspectionError = error,
)
