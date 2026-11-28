package com.edgedeck.data.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

sealed interface DownloadEvent {
    /** [totalBytes] null when the server did not send a length. */
    data class Progress(val bytes: Long, val totalBytes: Long?) : DownloadEvent
    data class Complete(val file: File) : DownloadEvent
}

/** How to continue after a ranged request for bytes from [requestedFrom]. */
enum class RangeOutcome { APPEND, RESTART, ALREADY_COMPLETE, RETRY_FROM_ZERO }

object ResumeRules {
    /**
     * Interprets the response to `Range: bytes=<requestedFrom>-` (or a plain GET when requestedFrom is 0).
     * 206 with a matching Content-Range appends; 200 restarts from zero (server ignored the range);
     * 416 means the partial file is already complete if it has the expected size, otherwise retry from zero.
     */
    fun interpret(requestedFrom: Long, code: Int, contentRange: String?, expectedSize: Long?): RangeOutcome = when (code) {
        206 -> if (requestedFrom > 0 && contentRange?.trim()?.startsWith("bytes $requestedFrom-") == true) {
            RangeOutcome.APPEND
        } else {
            RangeOutcome.RETRY_FROM_ZERO
        }
        416 -> if (expectedSize != null && expectedSize > 0 && requestedFrom == expectedSize) {
            RangeOutcome.ALREADY_COMPLETE
        } else {
            RangeOutcome.RETRY_FROM_ZERO
        }
        else -> RangeOutcome.RESTART
    }
}

/**
 * Downloads update APKs into [directory] (`filesDir/updates`, served by the app's FileProvider).
 * Data goes to `<name>.part` and is resumed with HTTP Range after a cancel or network error;
 * the finished file is renamed to `<name>`. Cancel by cancelling the collecting coroutine.
 */
class ApkDownloader(val directory: File, private val userAgent: String) {

    fun finalFile(fileName: String): File = File(directory, fileName)

    /** Deletes everything in [directory] except [keepFileName] and its partial file. */
    fun deleteOthers(keepFileName: String?) {
        directory.listFiles()?.forEach { f ->
            if (keepFileName == null || (f.name != keepFileName && f.name != "$keepFileName.part")) f.delete()
        }
    }

    fun download(url: String, fileName: String, expectedSize: Long?): Flow<DownloadEvent> = flow {
        require(fileName.isNotBlank() && !fileName.contains('/') && !fileName.contains("..")) { "Bad file name" }
        directory.mkdirs()
        val target = File(directory, fileName)
        if (target.isFile && (expectedSize == null || target.length() == expectedSize)) {
            emit(DownloadEvent.Progress(target.length(), target.length()))
            emit(DownloadEvent.Complete(target))
            return@flow
        }
        val part = File(directory, "$fileName.part")
        var attempt = 0
        while (true) {
            attempt++
            val from = if (part.isFile) part.length() else 0L
            val connection = open(url, from)
            try {
                val code = connection.responseCode
                if (code != 200 && code != 206 && code != 416) {
                    throw IOException("Download failed: HTTP $code")
                }
                when (ResumeRules.interpret(from, code, connection.getHeaderField("Content-Range"), expectedSize)) {
                    RangeOutcome.ALREADY_COMPLETE -> Unit
                    RangeOutcome.RETRY_FROM_ZERO -> {
                        part.delete()
                        if (attempt >= 2) throw IOException("Server returned an unexpected byte range (HTTP $code)")
                        continue
                    }
                    RangeOutcome.APPEND, RangeOutcome.RESTART -> {
                        val append = code == 206
                        val start = if (append) from else 0L
                        val length = connection.contentLengthLong.takeIf { it >= 0 }
                        val total = length?.let { start + it } ?: expectedSize
                        var written = start
                        emit(DownloadEvent.Progress(written, total))
                        connection.inputStream.use { input ->
                            FileOutputStream(part, append).use { output ->
                                val buffer = ByteArray(BUFFER)
                                var lastEmit = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                    written += n
                                    if (written - lastEmit >= EMIT_EVERY) {
                                        lastEmit = written
                                        emit(DownloadEvent.Progress(written, total))
                                    }
                                }
                                output.fd.sync()
                            }
                        }
                        if (total != null && written != total) {
                            throw IOException("Connection closed early ($written of $total bytes); tap Download to resume")
                        }
                        emit(DownloadEvent.Progress(written, total))
                    }
                }
            } finally {
                connection.disconnect()
            }
            break
        }
        if (expectedSize != null && part.length() != expectedSize) {
            part.delete()
            throw IOException("Downloaded size ${part.length()} does not match the release asset size $expectedSize")
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("Could not move the download into place")
        emit(DownloadEvent.Complete(target))
    }.flowOn(Dispatchers.IO)

    /** Opens a GET, following up to [MAX_REDIRECTS] https redirects manually so the Range header is kept. */
    private fun open(url: String, from: Long): HttpURLConnection {
        var current: URL = URI(url).toURL()
        repeat(MAX_REDIRECTS + 1) {
            if (current.protocol != "https") throw IOException("Refusing non-HTTPS download URL")
            val c = current.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.useCaches = false
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "application/octet-stream")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code in REDIRECTS) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirect without a Location header")
                current = current.toURI().resolve(location).toURL()
            } else {
                return c
            }
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val TIMEOUT_MS = 30_000
        const val BUFFER = 64 * 1024
        const val EMIT_EVERY = 256L * 1024
        const val MAX_REDIRECTS = 5
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

object Sha256 {
    fun ofFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().toHex()
    }

    fun of(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
