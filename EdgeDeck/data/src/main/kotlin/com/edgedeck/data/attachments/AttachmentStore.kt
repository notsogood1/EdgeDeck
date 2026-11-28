package com.edgedeck.data.attachments

import com.edgedeck.domain.Attachment
import java.io.File

/**
 * App-private copies of chat media (`filesDir/attachments`). Every import produces a file LiteRT-LM can
 * read directly (JPEG for images, PCM16 WAV for audio); the returned [Attachment] carries its absolute path.
 */
interface AttachmentStore {
    /**
     * Decodes the image at [uri] (a content:// uri string, e.g. from the photo picker), applies EXIF
     * orientation, downscales it so the long edge is at most [MAX_IMAGE_LONG_EDGE_PX] and stores it as JPEG.
     */
    suspend fun importImage(uri: String, source: String = SOURCE_PHOTO_PICKER): Attachment

    /** Same as [importImage] for a camera capture written to [file]; [file] is deleted afterwards. */
    suspend fun importCameraCapture(file: File, source: String = SOURCE_CAMERA): Attachment

    /** Stores PCM16 mono 16 kHz [samples] as a WAV file. */
    suspend fun saveAudio(samples: ShortArray, durationMs: Long, source: String = SOURCE_MICROPHONE): Attachment

    /** Stores PCM16 little-endian mono 16 kHz [pcm16le] bytes as a WAV file. */
    suspend fun saveAudio(pcm16le: ByteArray, durationMs: Long, source: String = SOURCE_MICROPHONE): Attachment

    /** Deletes the attachment's file (no-op if it is already gone). */
    suspend fun delete(attachment: Attachment)

    /**
     * Deletes files in the attachments directory that no conversation references and that were written
     * before this store was created. Returns the number of files deleted.
     */
    suspend fun cleanupUnreferenced(): Int

    companion object {
        const val SOURCE_PHOTO_PICKER = "photo picker"
        const val SOURCE_CAMERA = "camera"
        const val SOURCE_MICROPHONE = "microphone"
        const val DIRECTORY = "attachments"
    }
}
