package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ModalitySupport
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
            val fromInfo = ModelInfo.from(filePath).use { info -> read(info) }
            val kv = LiteRtLmBundleReader.readKvCacheInfo(file)
            val sectionTypes = LiteRtLmBundleReader.readSectionModelTypes(file)
            val base = ModalityResolution.apply(fromInfo, sectionTypes)
                .let { b ->
                    val dynamic = when {
                        b.dynamicContext == true || kv?.dynamic == true -> true
                        b.dynamicContext == false || (kv != null && kv.cacheLengths.isNotEmpty()) -> false
                        else -> null
                    }
                    b.copy(
                        kvCacheType = kv?.summary,
                        kvCacheLengths = kv?.cacheLengths?.takeIf { it.isNotEmpty() },
                        dynamicContext = dynamic,
                        npuCompiledSections = LiteRtLmBundleReader.readNpuCompiledSections(file) ?: emptyList(),
                        webArtisanBuild = sectionTypes?.let { types -> com.edgedeck.domain.WebBuild.SECTION in types },
                    )
                }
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
            dynamicContext = field { info.isDynamicContext() },
            minRuntimeVersion = field { info.minRuntimeVersion() }?.takeIf { it.isNotBlank() },
            textInput = modalities.text,
            visionInput = modalities.vision,
            audioInput = modalities.audio,
            supportsThinking = llm?.let { field { it.supportsThinking() } },
            supportsFunctionCalling = llm?.let { field { it.supportsFunctionCalling() } },
            supportsSpeculativeDecoding = llm?.let { field { it.hasSpeculativeDecodingSupport() } },
            maxVisionTokenBudget = llm?.let { field { it.maxVisionTokenBudget() } }?.takeIf { it > 0 },
            videoInput = modalities.video,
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
 * Vision/audio support: LiteRT-LM ModelInfo.inputModalities() is primary. The bundle's section list
 * (`model_type` of each container section) is extra evidence, and the fallback when ModelInfo reports
 * no such modality although the bundle ships the encoder; the evidence text always names the source.
 * [ModelInspection.visionInput]/[ModelInspection.audioInput] are set to the same result.
 */
internal object ModalityResolution {
    const val MODEL_INFO = "LiteRT-LM ModelInfo.inputModalities()"

    fun isVisionEncoder(type: String): Boolean = type.lowercase().contains("vision_encoder")
    fun isAudioEncoder(type: String): Boolean = type.lowercase().contains("audio_encoder")
    private fun isVisionSection(type: String) = type.lowercase().contains("vision")
    private fun isAudioSection(type: String) = type.lowercase().contains("audio")

    fun apply(base: ModelInspection, sectionTypes: List<String>?): ModelInspection {
        val m = resolve(base.visionInput, base.audioInput, sectionTypes)
        return base.copy(visionInput = m.vision, audioInput = m.audio, modalities = m)
    }

    /** [sectionTypes] null = the container header could not be read. */
    fun resolve(infoVision: Boolean, infoAudio: Boolean, sectionTypes: List<String>?): ModalitySupport {
        val (vision, visionEvidence) = one("vision", infoVision, sectionTypes, { isVisionEncoder(it) }, { isVisionSection(it) })
        val (audio, audioEvidence) = one("audio", infoAudio, sectionTypes, { isAudioEncoder(it) }, { isAudioSection(it) })
        return ModalitySupport(vision, audio, visionEvidence, audioEvidence)
    }

    private fun one(
        name: String,
        fromInfo: Boolean,
        sectionTypes: List<String>?,
        isEncoder: (String) -> Boolean,
        isRelated: (String) -> Boolean,
    ): Pair<Boolean, String> {
        val related = sectionTypes.orEmpty().filter(isRelated).distinct()
        val hasEncoder = sectionTypes.orEmpty().any(isEncoder)
        val sectionsText = related.joinToString(", ")
        return when {
            fromInfo && hasEncoder -> true to "$MODEL_INFO reports $name input; bundle sections: $sectionsText"
            fromInfo -> true to "$MODEL_INFO reports $name input" +
                if (sectionTypes == null) " (bundle sections unreadable)" else " (no $name encoder section listed in the bundle)"
            hasEncoder -> true to "Bundle sections (fallback — $MODEL_INFO reports no $name input): $sectionsText"
            sectionTypes == null -> false to "$MODEL_INFO reports no $name input; bundle sections unreadable"
            else -> false to "$MODEL_INFO reports no $name input; no $name encoder section in the bundle"
        }
    }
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

    /** Maps the supported Tensor stamp to LiteRT-LM's brand; all other makers remain informational metadata. */
    fun brandFor(manufacturer: String): String =
        if (manufacturer.trim().equals("google", ignoreCase = true)) NpuBrand.GOOGLE_TENSOR.name else manufacturer.trim()
}
