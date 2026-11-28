package com.edgedeck.domain

import kotlinx.serialization.Serializable

/** Media sent with a chat turn. Files live in app-private storage (filesDir/attachments). */
@Serializable
enum class AttachmentKind { IMAGE, AUDIO }

@Serializable
data class Attachment(
    val id: String,
    val kind: AttachmentKind,
    /** Absolute path of the app-private copy passed to LiteRT-LM (Content.ImageFile / Content.AudioFile). */
    val filePath: String,
    /** "image/jpeg", "image/png", "audio/wav". */
    val mimeType: String,
    val sizeBytes: Long,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val durationMs: Long? = null,
    /** Where it came from: "photo picker", "camera", "microphone", "live". */
    val source: String = "",
)

/**
 * What a model accepts, from the model file: LiteRT-LM ModelInfo.inputModalities() first, else the bundle's
 * section types (tf_lite_vision_encoder / tf_lite_audio_encoder*), each with its evidence.
 */
@Serializable
data class ModalitySupport(
    val vision: Boolean,
    val audio: Boolean,
    val visionEvidence: String,
    val audioEvidence: String,
)
