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
    npuRuntime: NpuRuntimeFacts? = null,
    manufacturer: String = "Google",
    model: String = "Pixel 10",
) = DeviceProfile(
    manufacturer = manufacturer, model = model,
    socManufacturer = socManufacturer, socModel = socModel, sdkInt = 36,
    supportedAbis = abis, totalRamBytes = totalRam,
    npuDispatchLibraryPresent = dispatch, vendorEdgeTpuLibraryPresent = edgeTpu,
    openClLibraryPresent = openCl, runtimeVersion = runtime, npuRuntime = npuRuntime,
)

/** Qualcomm NPU runtime facts for an SM8850 (Hexagon V81) device; [missing] lists absent library names. */
internal fun qualcommFacts(
    dispatch: Boolean = true,
    missing: List<String> = emptyList(),
    hexagon: HexagonVersion? = HexagonVersion.V81,
    fastRpc: Boolean? = true,
) = NpuRuntimeFacts(
    vendor = SocVendor.QUALCOMM,
    dispatchLibrary = QualcommNpu.DISPATCH_LIBRARY,
    dispatchLibraryPresent = dispatch,
    requiredRuntimeLibraries = QualcommNpu.requiredRuntimeLibraries(hexagon),
    missingRuntimeLibraries = missing,
    vendorDriverLibrary = QualcommNpu.VENDOR_FASTRPC_PATH,
    vendorDriverPresent = fastRpc,
)

/** All QNN libraries an SM8850 needs, i.e. a build without the optional QNN runtime. */
internal val QNN_V81_LIBS = QualcommNpu.requiredRuntimeLibraries(HexagonVersion.V81)

/** US Galaxy S26: Snapdragon 8 Elite Gen 5 for Galaxy (SM8850). Tensor dispatch is bundled in every build. */
internal fun s26(
    npuRuntime: NpuRuntimeFacts? = qualcommFacts(),
    openCl: Boolean? = true,
    socModel: String = "SM8850",
) = device(
    socManufacturer = "QTI", socModel = socModel, dispatch = true, edgeTpu = false, openCl = openCl,
    npuRuntime = npuRuntime, manufacturer = "samsung", model = "Galaxy S26",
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
