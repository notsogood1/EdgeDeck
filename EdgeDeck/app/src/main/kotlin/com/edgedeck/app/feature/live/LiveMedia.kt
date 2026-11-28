package com.edgedeck.app.feature.live

import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One camera frame already encoded as JPEG (long edge ≤ [MAX_IMAGE_EDGE_PX]). */
class CapturedFrame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    /** Monotonic time (ms) when the frame was taken; used to refuse stale frames. */
    val capturedAtMs: Long,
)

/** Latest camera frame provider (CameraX ImageAnalysis in the app, a fake in tests). */
fun interface FrameSource {
    /** The newest frame, or null if there is none (camera off, not started, too old). */
    suspend fun capture(): CapturedFrame?
}

/** Writes the media of a live turn to app-private storage and describes it as an [Attachment]. */
interface LiveMediaStore {
    suspend fun saveAudio(pcm: ShortArray, sampleRate: Int): Attachment
    suspend fun saveImage(frame: CapturedFrame): Attachment
}

const val MAX_IMAGE_EDGE_PX = 1024
const val LIVE_SAMPLE_RATE = 16_000
const val ATTACHMENT_SOURCE_LIVE = "live"

/** Size that fits [width]×[height] inside [maxEdge] on its long edge (never upscales). */
fun fitWithin(width: Int, height: Int, maxEdge: Int = MAX_IMAGE_EDGE_PX): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return width to height
    val long = maxOf(width, height)
    if (long <= maxEdge) return width to height
    val scale = maxEdge.toDouble() / long
    return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
}

/** A complete RIFF/WAVE file: 44-byte header + little-endian PCM16 mono samples. */
fun wavBytes(pcm: ShortArray, sampleRate: Int, channels: Int = 1): ByteArray {
    val bitsPerSample = 16
    val dataSize = pcm.size * 2
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val out = ByteArray(44 + dataSize)
    fun ascii(at: Int, s: String) = s.forEachIndexed { k, ch -> out[at + k] = ch.code.toByte() }
    fun le32(at: Int, v: Int) {
        out[at] = (v and 0xFF).toByte()
        out[at + 1] = (v shr 8 and 0xFF).toByte()
        out[at + 2] = (v shr 16 and 0xFF).toByte()
        out[at + 3] = (v shr 24 and 0xFF).toByte()
    }
    fun le16(at: Int, v: Int) {
        out[at] = (v and 0xFF).toByte()
        out[at + 1] = (v shr 8 and 0xFF).toByte()
    }
    ascii(0, "RIFF")
    le32(4, 36 + dataSize)
    ascii(8, "WAVE")
    ascii(12, "fmt ")
    le32(16, 16)
    le16(20, 1) // PCM
    le16(22, channels)
    le32(24, sampleRate)
    le32(28, byteRate)
    le16(32, channels * bitsPerSample / 8)
    le16(34, bitsPerSample)
    ascii(36, "data")
    le32(40, dataSize)
    var o = 44
    for (s in pcm) {
        val v = s.toInt()
        out[o++] = (v and 0xFF).toByte()
        out[o++] = (v shr 8 and 0xFF).toByte()
    }
    return out
}

/**
 * Files go to `<filesDir>/attachments/` (the location the domain's [Attachment] documents), named
 * `live-<uuid>.wav|.jpg`. Plain java.io, so it is testable on the JVM with a temp dir.
 */
class FileLiveMediaStore(
    private val filesDir: File,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : LiveMediaStore {

    private fun dir(): File = File(filesDir, "attachments").apply { mkdirs() }

    override suspend fun saveAudio(pcm: ShortArray, sampleRate: Int): Attachment = withContext(Dispatchers.IO) {
        val id = newId()
        val file = File(dir(), "live-$id.wav")
        file.writeBytes(wavBytes(pcm, sampleRate))
        Attachment(
            id = id,
            kind = AttachmentKind.AUDIO,
            filePath = file.absolutePath,
            mimeType = "audio/wav",
            sizeBytes = file.length(),
            durationMs = pcm.size * 1000L / sampleRate,
            source = ATTACHMENT_SOURCE_LIVE,
        )
    }

    override suspend fun saveImage(frame: CapturedFrame): Attachment = withContext(Dispatchers.IO) {
        val id = newId()
        val file = File(dir(), "live-$id.jpg")
        file.writeBytes(frame.jpeg)
        Attachment(
            id = id,
            kind = AttachmentKind.IMAGE,
            filePath = file.absolutePath,
            mimeType = "image/jpeg",
            sizeBytes = file.length(),
            widthPx = frame.width,
            heightPx = frame.height,
            source = ATTACHMENT_SOURCE_LIVE,
        )
    }
}
