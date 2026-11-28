package com.edgedeck.app.feature.settings

import com.edgedeck.domain.AppSettings

/** Backend.CPU(numOfThreads): null = runtime default ("Auto"). */
val CpuThreadOptions: List<Int?> = listOf(null) + (1..8).toList()

/** EngineConfig.maxNumTokens: null = model default. */
val MaxNumTokenOptions: List<Int?> = listOf(null, 1024, 2048, 4096, 8192, 16384, 32768)

/** ConversationConfig.maxOutputToken: null = runtime default. */
val MaxOutputTokenOptions: List<Int?> = listOf(null, 128, 256, 512, 1024, 2048, 4096, 8192)

/** com.google.ai.edge.litertlm.LogSeverity entries (checked against the 0.18.1 classes; unchanged names expected in 0.20.0). */
val NativeLogSeverities: List<String> = listOf("VERBOSE", "DEBUG", "INFO", "WARNING", "ERROR", "FATAL", "INFINITY")

fun threadsLabel(value: Int?): String = value?.toString() ?: "Auto"
fun maxTokensLabel(value: Int?): String = value?.toString() ?: "Model default"
fun maxOutputLabel(value: Int?): String = value?.toString() ?: "Runtime default"
fun severityLabel(value: String): String = if (value == "INFINITY") "INFINITY (silent)" else value

/** Parses a whole-number field; blank or invalid -> null (caller keeps the old value). */
fun parseIntField(text: String): Int? = text.trim().toIntOrNull()

/** Keeps values inside the ranges LiteRT-LM accepts. */
fun AppSettings.normalized(): AppSettings = copy(
    cpuThreads = cpuThreads?.coerceIn(1, 8),
    nativeLogSeverity = nativeLogSeverity.takeIf { it in NativeLogSeverities } ?: "ERROR",
    defaultParams = defaultParams.validated(),
)
