package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.ModelInspector
import com.edgedeck.domain.NpuSocSource
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.LlmCapability
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.NpuBrand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads .litertlm metadata with LiteRT-LM ModelInfo (no engine load). ModelInfo.from() failing is
 * an inspection failure; individual getters that throw leave only that field empty.
 */
class LiteRtModelInspector : ModelInspector {

    override suspend fun inspect(filePath: String): Result<ModelInspection> = inspect(filePath, null)

    override suspend fun inspect(filePath: String, sourceName: String?): Result<ModelInspection> = withContext(Dispatchers.IO) {
        try {
            val file = File(filePath)
            if (!file.isFile) return@withContext Result.failure(IllegalArgumentException("File not found: $filePath"))
            val base = ModelInfo.from(filePath).use { info -> read(info) }
            Result.success(
                SocResolution.apply(
                    base,
                    stamp = LiteRtLmBundleReader.readBuildStamp(file),
                    fileNameHint = sourceName?.let(LiteRtLmBundleReader::socFromFileName)
                        ?: LiteRtLmBundleReader.socFromFileName(file.name),
                ),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            val msg = if (t is IllegalStateException && t.message?.startsWith("ModelInfo.") == true) t.message!!
            else "ModelInfo.from failed: ${t.message ?: t.javaClass.simpleName}"
            Result.failure(IllegalStateException(msg, t))
        }
    }

    private fun read(info: ModelInfo): ModelInspection {
        // ModelInspection.textInput is non-nullable, so an unreadable modality set fails the
        // inspection instead of being guessed (the caller records the error, verdict UNKNOWN).
        val modalities = try {
            info.inputModalities()
        } catch (e: Exception) {
            throw IllegalStateException("ModelInfo.inputModalities failed: ${e.message ?: e.javaClass.simpleName}", e)
        }
        val brand: NpuBrand? = field { info.npuBrand(Modality.TEXT) }
        val soc: String? = field { info.socName(Modality.TEXT) }
        val llm = info as? LlmCapability
        val sampler = llm?.let { field { it.defaultSamplerParams() } }
        return ModelInspection(
            modelType = field { info.modelType.name } ?: "UNKNOWN",
            supportedBackends = field { info.supportedBackends(Modality.TEXT) }.orEmpty().mapNotNull(::toKind).distinct(),
            npuBrand = brand?.takeIf { it != NpuBrand.UNKNOWN }?.name,
            npuSocName = soc?.takeIf { it.isNotBlank() },
            npuSocSource = soc?.takeIf { it.isNotBlank() }?.let { NpuSocSource.MODEL_INFO },
            maxContextTokens = field { info.maxContextTokens() }?.takeIf { it > 0 },
            minRuntimeVersion = field { info.minRuntimeVersion() }?.takeIf { it.isNotBlank() },
            textInput = modalities.text,
            visionInput = modalities.vision,
            audioInput = modalities.audio,
            supportsThinking = llm?.let { field { it.supportsThinking() } },
            defaultTemperature = sampler?.temperature,
            defaultTopK = sampler?.topK?.takeIf { it > 0 },
            defaultTopP = sampler?.topP,
        )
    }

    private fun toKind(t: BackendType): BackendKind? = when (t) {
        BackendType.CPU -> BackendKind.CPU
        BackendType.GPU -> BackendKind.GPU
        BackendType.NPU -> BackendKind.NPU
        else -> null
    }

    /** Some ModelInfo getters throw for files lacking that metadata; treat that field as unknown. */
    private inline fun <T> field(read: () -> T?): T? = try { read() } catch (_: Exception) { null }
}

/**
 * Picks the NPU target SoC: LiteRT-LM ModelInfo first, then the bundle's LiteRT build stamp
 * (TFLite metadata `LiteRtStamp`), then the file name — each recorded in [ModelInspection.npuSocSource].
 */
internal object SocResolution {
    fun apply(
        base: ModelInspection,
        stamp: LiteRtLmBundleReader.BuildStamp?,
        fileNameHint: Pair<String, String>?,
    ): ModelInspection {
        if (!base.npuSocName.isNullOrBlank()) return base
        if (stamp != null) {
            return base.copy(
                npuSocName = stamp.socModel,
                npuBrand = base.npuBrand ?: brandFor(stamp.socManufacturer),
                npuSocSource = NpuSocSource.LITERT_BUILD_STAMP,
            )
        }
        if (fileNameHint != null) {
            return base.copy(
                npuSocName = fileNameHint.second,
                npuBrand = base.npuBrand ?: brandFor(fileNameHint.first),
                npuSocSource = NpuSocSource.FILE_NAME_FALLBACK,
            )
        }
        return base
    }

    /** Maps the stamp's SoC manufacturer to LiteRT-LM's NpuBrand names; unknown makers kept verbatim. */
    fun brandFor(manufacturer: String): String = when (manufacturer.trim().lowercase()) {
        "google" -> NpuBrand.GOOGLE_TENSOR.name
        "qualcomm" -> NpuBrand.QUALCOMM.name
        "mediatek" -> NpuBrand.MEDIATEK.name
        "intel" -> NpuBrand.INTEL.name
        "samsung" -> NpuBrand.SAMSUNG.name
        else -> manufacturer.trim()
    }
}
