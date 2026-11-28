package com.edgedeck.data.attachments

import kotlin.math.roundToInt

/* Pure helpers behind AttachmentStore, kept free of Android so they run on the JVM in unit tests. */

/** Images are downscaled so their long edge is at most this many pixels before they are stored. */
const val MAX_IMAGE_LONG_EDGE_PX = 1536

/** JPEG quality used when re-encoding imported images. */
const val JPEG_QUALITY = 90

/** Recorded audio format: PCM16 mono 16 kHz (what the microphone recorder captures). */
const val AUDIO_SAMPLE_RATE_HZ = 16_000
const val AUDIO_CHANNELS = 1
const val AUDIO_BITS_PER_SAMPLE = 16

const val WAV_HEADER_BYTES = 44

/** Pixel size (width, height). */
data class PixelSize(val width: Int, val height: Int)

/**
 * Size an image of [width] x [height] is decoded to: unchanged when its long edge is already at most
 * [maxLongEdge], otherwise scaled uniformly so the long edge is exactly [maxLongEdge] (short edge rounded,
 * at least 1 px).
 */
fun scaledSize(width: Int, height: Int, maxLongEdge: Int = MAX_IMAGE_LONG_EDGE_PX): PixelSize {
    require(width > 0 && height > 0) { "Image size must be positive (was ${width}x$height)" }
    require(maxLongEdge > 0) { "maxLongEdge must be positive" }
    val longEdge = maxOf(width, height)
    if (longEdge <= maxLongEdge) return PixelSize(width, height)
    val scale = maxLongEdge.toDouble() / longEdge
    return if (width >= height) {
        PixelSize(maxLongEdge, (height * scale).roundToInt().coerceAtLeast(1))
    } else {
        PixelSize((width * scale).roundToInt().coerceAtLeast(1), maxLongEdge)
    }
}

/**
 * Canonical 44-byte RIFF/WAVE header for uncompressed PCM ([dataBytes] bytes of samples follow it).
 * All multi-byte fields are little-endian.
 */
fun wavHeader(
    dataBytes: Int,
    sampleRate: Int = AUDIO_SAMPLE_RATE_HZ,
    channels: Int = AUDIO_CHANNELS,
    bitsPerSample: Int = AUDIO_BITS_PER_SAMPLE,
): ByteArray {
    require(dataBytes >= 0) { "dataBytes must not be negative" }
    val blockAlign = channels * bitsPerSample / 8
    val byteRate = sampleRate * blockAlign
    val header = ByteArray(WAV_HEADER_BYTES)
    var pos = 0
    fun ascii(s: String) { s.forEach { header[pos++] = it.code.toByte() } }
    fun int32(v: Int) { for (i in 0 until 4) header[pos++] = (v ushr (8 * i)).toByte() }
    fun int16(v: Int) { for (i in 0 until 2) header[pos++] = (v ushr (8 * i)).toByte() }
    ascii("RIFF")
    int32(36 + dataBytes)        // RIFF chunk size: rest of the file after this field
    ascii("WAVE")
    ascii("fmt ")
    int32(16)                    // fmt chunk size for PCM
    int16(1)                     // audio format 1 = PCM
    int16(channels)
    int32(sampleRate)
    int32(byteRate)
    int16(blockAlign)
    int16(bitsPerSample)
    ascii("data")
    int32(dataBytes)
    return header
}

/** PCM16 samples as little-endian bytes (the WAV data chunk layout). */
fun pcm16ToLittleEndian(samples: ShortArray, count: Int = samples.size): ByteArray {
    require(count in 0..samples.size) { "count out of range" }
    val out = ByteArray(count * 2)
    for (i in 0 until count) {
        val s = samples[i].toInt()
        out[2 * i] = s.toByte()
        out[2 * i + 1] = (s shr 8).toByte()
    }
    return out
}

/** Duration in ms of [sampleCount] mono samples at [sampleRate]. */
fun pcmDurationMs(sampleCount: Int, sampleRate: Int = AUDIO_SAMPLE_RATE_HZ): Long =
    sampleCount.toLong() * 1000L / sampleRate

/** A file in the attachments directory, as seen by the cleanup. */
data class StoredFile(val path: String, val lastModifiedEpochMs: Long)

/**
 * Files to delete during cleanup: not referenced by any conversation and last modified before
 * [olderThanEpochMs] (so attachments picked in this process but not sent yet are kept).
 */
fun orphanedFiles(files: List<StoredFile>, referencedPaths: Set<String>, olderThanEpochMs: Long): List<StoredFile> =
    files.filter { it.path !in referencedPaths && it.lastModifiedEpochMs < olderThanEpochMs }
