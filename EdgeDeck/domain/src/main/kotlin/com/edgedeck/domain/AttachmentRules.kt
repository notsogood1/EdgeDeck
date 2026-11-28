package com.edgedeck.domain

/**
 * What a single chat turn may carry. Image count is bounded by EngineConfig.maxNumImages
 * ([AppSettings.maxNumImages]); MIME types are the ones EdgeDeck stores and LiteRT-LM decodes.
 */
object AttachmentRules {
    val IMAGE_MIME_TYPES: Set<String> = setOf("image/jpeg", "image/png", "image/webp")
    val AUDIO_MIME_TYPES: Set<String> = setOf("audio/wav")

    /** Normalized MIME type ("IMAGE/JPEG; q=1" -> "image/jpeg"). */
    fun normalizeMime(mime: String): String = mime.substringBefore(';').trim().lowercase()

    /** The kind a MIME type maps to, or null when EdgeDeck does not accept it. */
    fun kindForMime(mime: String): AttachmentKind? = when (normalizeMime(mime)) {
        in IMAGE_MIME_TYPES -> AttachmentKind.IMAGE
        in AUDIO_MIME_TYPES -> AttachmentKind.AUDIO
        else -> null
    }

    fun isAllowedMime(mime: String): Boolean = kindForMime(mime) != null

    /** True when one more [kind] attachment fits next to [current] under [maxNumImages]. */
    fun canAdd(current: List<Attachment>, kind: AttachmentKind, maxNumImages: Int): Boolean = when (kind) {
        AttachmentKind.IMAGE -> current.count { it.kind == AttachmentKind.IMAGE } < maxNumImages.coerceAtLeast(0)
        AttachmentKind.AUDIO -> true
    }

    /**
     * Problems with sending [attachments] in one turn (empty = OK).
     * [modalities] null = the model's support is unknown, so no modality check is made here (the engine
     * still refuses media it was not initialized for).
     */
    fun violations(
        attachments: List<Attachment>,
        maxNumImages: Int,
        modalities: ModalitySupport? = null,
    ): List<String> = buildList {
        attachments.forEach { a ->
            val kind = kindForMime(a.mimeType)
            when {
                kind == null -> add("Unsupported file type ${a.mimeType}. Allowed: ${(IMAGE_MIME_TYPES + AUDIO_MIME_TYPES).joinToString()}.")
                kind != a.kind -> add("${a.mimeType} does not match attachment kind ${a.kind}.")
            }
        }
        val images = attachments.count { it.kind == AttachmentKind.IMAGE }
        val audio = attachments.count { it.kind == AttachmentKind.AUDIO }
        if (images > maxNumImages.coerceAtLeast(0)) add("$images images attached; at most $maxNumImages per message.")
        if (modalities != null) {
            if (images > 0 && !modalities.vision) add("This model does not accept images (${modalities.visionEvidence}).")
            if (audio > 0 && !modalities.audio) add("This model does not accept audio (${modalities.audioEvidence}).")
        }
    }
}
