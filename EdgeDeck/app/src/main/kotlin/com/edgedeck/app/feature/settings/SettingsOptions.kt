package com.edgedeck.app.feature.settings

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind

/** Backend.CPU(numOfThreads): null = runtime default ("Auto"). */
val CpuThreadOptions: List<Int?> = listOf(null) + (1..8).toList()

/** EngineConfig.maxNumTokens: null = model default. */
val MaxNumTokenOptions: List<Int?> = listOf(null, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072)

/** ConversationConfig.maxOutputToken: null = runtime default. */
val MaxOutputTokenOptions: List<Int?> = listOf(null, 128, 256, 512, 1024, 2048, 4096, 8192)

/** com.google.ai.edge.litertlm.LogSeverity entries (checked against the 0.18.1 classes; unchanged names expected in 0.20.0). */
val NativeLogSeverities: List<String> = listOf("VERBOSE", "DEBUG", "INFO", "WARNING", "ERROR", "FATAL", "INFINITY")

/** EngineConfig.visionBackend choices, LiteRT-LM's default (GPU) first. */
val VisionBackendOptions: List<BackendKind> = listOf(BackendKind.GPU, BackendKind.CPU, BackendKind.NPU)

/** EngineConfig.activationDataType choices; null = runtime default. */
val ActivationPrecisionOptions: List<String?> = listOf(null, "FLOAT16", "FLOAT32", "INT16", "INT8")

fun activationPrecisionLabel(value: String?): String = value ?: "Runtime default"

/** EngineConfig.audioBackend choices: CPU (default) or NPU. No GPU: it broke conversations (issue #14). */
val AudioBackendOptions: List<BackendKind> = listOf(BackendKind.CPU, BackendKind.NPU)

/** EngineConfig.maxNumImages range offered in Settings. */
val MaxImagesOptions: List<Int> = (1..8).toList()

fun threadsLabel(value: Int?): String = value?.toString() ?: "Auto"
fun maxTokensLabel(value: Int?): String = when {
    value == null -> "Model default"
    value >= 1024 && value % 1024 == 0 -> "${value / 1024}K"
    else -> value.toString()
}
fun maxOutputLabel(value: Int?): String = value?.toString() ?: "Runtime default"
fun severityLabel(value: String): String = if (value == "INFINITY") "INFINITY (silent)" else value

/** Parses a whole-number field; blank or invalid -> null (caller keeps the old value). */
fun parseIntField(text: String): Int? = text.trim().toIntOrNull()

/** Keeps values inside the ranges LiteRT-LM accepts. */
fun AppSettings.normalized(): AppSettings = copy(
    cpuThreads = cpuThreads?.coerceIn(1, 8),
    maxNumImages = maxNumImages.coerceIn(1, 8),
    nativeLogSeverity = nativeLogSeverity.takeIf { it in NativeLogSeverities } ?: "ERROR",
    defaultParams = defaultParams.validated(),
)

/** Settings → Unload model in the background (minutes); null = never. */
val BackgroundUnloadOptions: List<Int?> = listOf(null, 1, 5, 10, 30, 60)

fun backgroundUnloadLabel(value: Int?): String = when (value) {
    null -> "Never"
    1 -> "After 1 min"
    else -> "After $value min"
}
