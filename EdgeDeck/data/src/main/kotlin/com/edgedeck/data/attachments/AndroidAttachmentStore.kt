package com.edgedeck.data.attachments

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.ConversationRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * [AttachmentStore] writing to `<filesDir>/attachments`. Images are decoded with [ImageDecoder] (which applies
 * EXIF orientation), downscaled and re-encoded as JPEG q[JPEG_QUALITY]; audio is written as 44-byte-header WAV.
 */
class AndroidAttachmentStore(
    private val contentResolver: ContentResolver,
    filesDir: File,
    private val conversations: ConversationRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) : AttachmentStore {

    private val directory = File(filesDir, AttachmentStore.DIRECTORY)
    /** Files written after this instant may belong to unsent (pending) attachments; cleanup keeps them. */
    private val createdAt = clock()

    override suspend fun importImage(uri: String, source: String): Attachment = withContext(io) {
        encodeImage(ImageDecoder.createSource(contentResolver, Uri.parse(uri)), source)
    }

    override suspend fun importCameraCapture(file: File, source: String): Attachment = withContext(io) {
        try {
            if (!file.isFile || file.length() == 0L) throw IOException("The camera did not write a photo.")
            encodeImage(ImageDecoder.createSource(file), source)
        } finally {
            file.delete()
        }
    }

    override suspend fun saveAudio(samples: ShortArray, durationMs: Long, source: String): Attachment =
        saveAudio(pcm16ToLittleEndian(samples), durationMs, source)

    override suspend fun saveAudio(pcm16le: ByteArray, durationMs: Long, source: String): Attachment = withContext(io) {
        if (pcm16le.isEmpty()) throw IOException("No audio was recorded.")
        val id = UUID.randomUUID().toString()
        val target = File(ensureDirectory(), "$id.wav")
        writeAtomically(target) { out ->
            out.write(wavHeader(pcm16le.size))
            out.write(pcm16le)
        }
        Attachment(
            id = id,
            kind = AttachmentKind.AUDIO,
            filePath = target.absolutePath,
            mimeType = "audio/wav",
            sizeBytes = target.length(),
            durationMs = durationMs,
            source = source,
        )
    }

    override suspend fun delete(attachment: Attachment) {
        withContext(io) {
            val file = File(attachment.filePath)
            // Only ever delete inside our own directory.
            if (file.parentFile?.canonicalPath == directory.canonicalPath) file.delete()
        }
    }

    override suspend fun cleanupUnreferenced(): Int = withContext(io) {
        val files = directory.listFiles()?.filter { it.isFile } ?: return@withContext 0
        if (files.isEmpty()) return@withContext 0
        val referenced = conversations.conversations.first()
            .flatMap { c -> c.messages.flatMap { m -> m.attachments.map { it.filePath } } }
            .toSet()
        val stored = files.map { StoredFile(it.absolutePath, it.lastModified()) }
        orphanedFiles(stored, referenced, createdAt).count { File(it.path).delete() }
    }

    private fun encodeImage(source: ImageDecoder.Source, origin: String): Attachment {
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val target = scaledSize(info.size.width, info.size.height)
            decoder.setTargetSize(target.width, target.height)
            // Software bitmap so it can be composited and compressed.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val opaque = if (decoded.hasAlpha()) flattenOnWhite(decoded) else decoded
        try {
            val id = UUID.randomUUID().toString()
            val target = File(ensureDirectory(), "$id.jpg")
            writeAtomically(target) { out ->
                if (!opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    throw IOException("Could not encode the image as JPEG.")
                }
            }
            return Attachment(
                id = id,
                kind = AttachmentKind.IMAGE,
                filePath = target.absolutePath,
                mimeType = "image/jpeg",
                sizeBytes = target.length(),
                widthPx = opaque.width,
                heightPx = opaque.height,
                source = origin,
            )
        } finally {
            if (opaque !== decoded) opaque.recycle()
            decoded.recycle()
        }
    }

    /** JPEG has no alpha: transparent pixels are composited over white instead of turning black. */
    private fun flattenOnWhite(bitmap: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return out
    }

    private fun ensureDirectory(): File {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create ${directory.path}")
        return directory
    }

    private fun writeAtomically(target: File, write: (java.io.OutputStream) -> Unit) {
        val part = File(target.parentFile, target.name + ".part")
        try {
            part.outputStream().buffered().use { write(it) }
            if (!part.renameTo(target)) throw IOException("Could not move ${part.name} into place.")
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }
}
