package com.edgedeck.inference

/** Versions bundled in the APK (must match gradle/libs.versions.toml). */
object RuntimeInfo {
    const val LITERT_LM_VERSION = "0.20.0"
    const val NPU_RUNTIME_VERSION = "2.4.0"
    const val NPU_DISPATCH_LIBRARY = "libLiteRtDispatch_GoogleTensor.so"

    val VENDOR_EDGETPU_PATHS = listOf(
        "/vendor/lib64/libedgetpu_litert.so",
        "/system/vendor/lib64/libedgetpu_litert.so",
    )
    val OPENCL_PATHS = listOf(
        "/vendor/lib64/libOpenCL.so",
        "/system/vendor/lib64/libOpenCL.so",
    )
}
