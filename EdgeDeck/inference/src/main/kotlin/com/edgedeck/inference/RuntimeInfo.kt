package com.edgedeck.inference

import com.edgedeck.domain.QualcommNpu

/** Versions bundled in the APK (must match gradle/libs.versions.toml). */
object RuntimeInfo {
    const val LITERT_LM_VERSION = "0.20.0"
    const val NPU_RUNTIME_VERSION = "2.4.0"
    const val NPU_DISPATCH_LIBRARY = "libLiteRtDispatch_GoogleTensor.so"

    /** com.google.ai.edge.litert:litert-npu-runtime-qualcomm (always bundled). */
    const val QUALCOMM_NPU_RUNTIME_VERSION = QualcommNpu.DISPATCH_VERSION
    const val QUALCOMM_DISPATCH_LIBRARY = QualcommNpu.DISPATCH_LIBRARY
    const val QUALCOMM_COMPILER_PLUGIN_LIBRARY = QualcommNpu.COMPILER_PLUGIN_LIBRARY

    /**
     * com.qualcomm.qti:qnn-runtime version the build is pinned to (bundled by default). Whether its
     * libraries are actually present is decided by the device probe from the files, never assumed.
     */
    const val QNN_RUNTIME_VERSION = QualcommNpu.QNN_RUNTIME_VERSION
    const val QNN_HTP_LIBRARY = QualcommNpu.QNN_HTP
    const val QNN_SYSTEM_LIBRARY = QualcommNpu.QNN_SYSTEM
    const val QNN_HTP_PREPARE_LIBRARY = QualcommNpu.QNN_HTP_PREPARE

    /** Qualcomm FastRPC library the Hexagon DSP path needs (manifest uses-native-library libcdsprpc.so). */
    const val QUALCOMM_FASTRPC_PATH = QualcommNpu.VENDOR_FASTRPC_PATH

    /** Environment variable the Qualcomm dispatch / QNN HTP read to find the Hexagon skel libraries. */
    const val ADSP_LIBRARY_PATH_ENV = "ADSP_LIBRARY_PATH"

    val VENDOR_EDGETPU_PATHS = listOf(
        "/vendor/lib64/libedgetpu_litert.so",
        "/system/vendor/lib64/libedgetpu_litert.so",
    )
    val OPENCL_PATHS = listOf(
        "/vendor/lib64/libOpenCL.so",
        "/system/vendor/lib64/libOpenCL.so",
    )
}
