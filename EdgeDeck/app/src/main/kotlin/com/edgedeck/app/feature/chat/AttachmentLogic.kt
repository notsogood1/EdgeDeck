package com.edgedeck.app.feature.chat

import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelInspection
import java.util.Locale
import kotlin.math.sqrt

/* Pure attachment logic for the chat input (no Android/Compose), unit-tested directly. */

/** Longest microphone clip, in ms. */
const val MAX_RECORDING_MS = 30_000L

/** Range of Settings > Max images per turn (EngineConfig.maxNumImages). */
val MaxImagesRange = 1..8

/** Whether a model accepts one input modality, and the evidence for that answer. */
data class ModalityAvailability(
    val supported: Boolean,
    val evidence: String,
    /** Why the model's encoder is not available in the loaded engine (e.g. NPU fallback to text only); null = available. */
    val offForLoad: String? = null,
) {
    /** The model has the encoder and the loaded engine has it enabled. */
    val usable: Boolean get() = supported && offForLoad == null
}

/** What the loaded model accepts besides text. */
data class AttachmentSupport(
    val modelId: String,
    val vision: ModalityAvailability,
    val audio: ModalityAvailability,
    /** False when the model has not been inspected, so nothing is known about its inputs. */
    val inspected: Boolean = true,
) {
    fun supports(kind: AttachmentKind): Boolean = when (kind) {
        AttachmentKind.IMAGE -> vision.usable
        AttachmentKind.AUDIO -> audio.usable
    }
}

/** Support of the model that is Ready, or null when nothing is loaded. */
fun resolveAttachmentSupport(engine: EngineState, library: List<ModelEntry>?): AttachmentSupport? {
    val ready = engine as? EngineState.Ready ?: return null
    val entry = library?.firstOrNull { it.id == ready.modelId }
    return resolveAttachmentSupport(ready.modelId, entry?.inspection).forLoadedEngine(ready)
}

/**
 * Marks a modality the model has but the loaded engine did not enable (EngineState.Ready.visionBackend /
 * audioBackend null), e.g. after the NPU fallback to text only. Those buttons stay visible but disabled.
 */
fun AttachmentSupport.forLoadedEngine(ready: EngineState.Ready): AttachmentSupport {
    val f = ready.encoderFallback ?: return this
    fun reason(what: String) =
        "$what off for this load: the first NPU attempt failed and the model loaded with ${f.summary.lowercase()}. " +
            "Reload the model to try again."

    return copy(
        vision = if (vision.supported && ready.visionBackend == null) vision.copy(offForLoad = reason("Images")) else vision,
        audio = if (audio.supported && ready.audioBackend == null) audio.copy(offForLoad = reason("Audio")) else audio,
    )
}

/**
 * Prefers [ModelInspection.modalities] (ModelInfo input modalities, else bundle sections, each with evidence);
 * falls back to the ModelInfo flags [ModelInspection.visionInput] / [ModelInspection.audioInput].
 */
fun resolveAttachmentSupport(modelId: String, inspection: ModelInspection?): AttachmentSupport {
    if (inspection == null) {
        val why = "The model has not been inspected (no LiteRT-LM ModelInfo), so its inputs are unknown."
        return AttachmentSupport(modelId, ModalityAvailability(false, why), ModalityAvailability(false, why), inspected = false)
    }
    val m = inspection.modalities
    return if (m != null) {
        AttachmentSupport(
            modelId,
            ModalityAvailability(m.vision, m.visionEvidence),
            ModalityAvailability(m.audio, m.audioEvidence),
        )
    } else {
        AttachmentSupport(
            modelId,
            ModalityAvailability(inspection.visionInput, "LiteRT-LM ModelInfo vision input: ${yesNo(inspection.visionInput)}"),
            ModalityAvailability(inspection.audioInput, "LiteRT-LM ModelInfo audio input: ${yesNo(inspection.audioInput)}"),
        )
    }
}

private fun yesNo(b: Boolean) = if (b) "yes" else "no"

/** Which attachment buttons the input bar shows, plus notes explaining hidden ones. */
data class AttachmentButtons(
    val photo: Boolean,
    val camera: Boolean,
    val mic: Boolean,
    val notes: List<String>,
    /** Shown but disabled because the loaded engine has the encoder off (see [ModalityAvailability.offForLoad]). */
    val photoEnabled: Boolean = photo,
    val cameraEnabled: Boolean = camera,
    val micEnabled: Boolean = mic,
) {
    val any: Boolean get() = photo || camera || mic

    companion object {
        val None = AttachmentButtons(photo = false, camera = false, mic = false, notes = emptyList())
    }
}

/**
 * Buttons follow the loaded model's modalities: photo + camera need vision, mic needs audio. Camera is also
 * hidden when the device has none. Without a loaded model nothing is shown (sending is blocked anyway).
 */
fun attachmentButtons(support: AttachmentSupport?, hasCamera: Boolean = true): AttachmentButtons {
    if (support == null) return AttachmentButtons.None
    if (!support.inspected) {
        return AttachmentButtons(false, false, false, listOf("Images and audio are off: ${support.vision.evidence}"))
    }
    val notes = buildList {
        if (!support.vision.supported) add("This model has no vision encoder, so images are off. Evidence: ${support.vision.evidence}")
        if (!support.audio.supported) add("This model has no audio encoder, so audio is off. Evidence: ${support.audio.evidence}")
        support.vision.offForLoad?.let { add(it) }
        support.audio.offForLoad?.let { if (it != support.vision.offForLoad) add(it) }
    }
    return AttachmentButtons(
        photo = support.vision.supported,
        camera = support.vision.supported && hasCamera,
        mic = support.audio.supported,
        notes = notes.distinct(),
        photoEnabled = support.vision.usable,
        cameraEnabled = support.vision.usable && hasCamera,
        micEnabled = support.audio.usable,
    )
}

fun imageCount(attachments: List<Attachment>): Int = attachments.count { it.kind == AttachmentKind.IMAGE }

/** Images that can still be added to a message that already has [pending]. */
fun remainingImageSlots(pending: List<Attachment>, maxImages: Int): Int =
    (maxImages.coerceIn(MaxImagesRange) - imageCount(pending)).coerceAtLeast(0)

/** First [slots] of [items] and how many were dropped. */
fun <T> limitToSlots(items: List<T>, slots: Int): Pair<List<T>, Int> {
    val kept = items.take(slots.coerceAtLeast(0))
    return kept to (items.size - kept.size)
}

/** Result of adding imported attachments to the pending list. [rejected] files should be deleted. */
data class PendingAdd(val pending: List<Attachment>, val rejected: List<Attachment>)

/** Appends [incoming], dropping images beyond [maxImages] (audio is not limited). */
fun addPending(pending: List<Attachment>, incoming: List<Attachment>, maxImages: Int): PendingAdd {
    var slots = remainingImageSlots(pending, maxImages)
    val accepted = mutableListOf<Attachment>()
    val rejected = mutableListOf<Attachment>()
    for (a in incoming) {
        if (a.kind == AttachmentKind.IMAGE) {
            if (slots > 0) { accepted += a; slots-- } else rejected += a
        } else {
            accepted += a
        }
    }
    return PendingAdd(pending + accepted, rejected)
}

/** Kinds among [pending] that the loaded model cannot take (e.g. after switching to a text-only model). */
fun unsupportedKinds(pending: List<Attachment>, support: AttachmentSupport?): Set<AttachmentKind> =
    pending.map { it.kind }.filterTo(mutableSetOf()) { support == null || !support.supports(it) }

fun maxImagesMessage(maxImages: Int, dropped: Int): String =
    "Up to $maxImages image${if (maxImages == 1) "" else "s"} per message (Settings, Max images per turn); " +
        "$dropped not added."

/** Conversation title when the first message has attachments but no text. */
fun attachmentTitle(attachments: List<Attachment>): String {
    val images = imageCount(attachments)
    val clips = attachments.size - images
    return listOfNotNull(
        images.takeIf { it > 0 }?.let { if (it == 1) "Photo" else "$it photos" },
        clips.takeIf { it > 0 }?.let { if (it == 1) "Audio clip" else "$it audio clips" },
    ).joinToString(" + ").ifEmpty { "New chat" }
}

/** "m:ss" for clip lengths and the recording timer. */
fun formatClipDuration(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000)
    return String.format(Locale.ROOT, "%d:%02d", totalSec / 60, totalSec % 60)
}

/** RMS level of PCM16 samples, 0..1 (full scale = 1). For the recording meter only. */
fun pcmLevel(samples: ShortArray, count: Int = samples.size): Float {
    if (count <= 0) return 0f
    var sum = 0.0
    for (i in 0 until count) {
        val v = samples[i] / 32768.0
        sum += v * v
    }
    return sqrt(sum / count).toFloat().coerceIn(0f, 1f)
}

/** State of the microphone recorder in the input bar. */
sealed interface RecordingUi {
    data object Idle : RecordingUi
    data class Recording(val elapsedMs: Long, val level: Float) : RecordingUi
    data object Saving : RecordingUi
}
