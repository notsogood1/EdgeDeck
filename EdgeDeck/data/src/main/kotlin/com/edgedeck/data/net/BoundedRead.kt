package com.edgedeck.data.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Thrown when a response body is larger than the caller allows. */
class ResponseTooLargeException(val limitBytes: Int) :
    IOException("The response is larger than ${limitBytes / (1 shl 20)} MiB, so it was not read.")

/**
 * Reads at most [maxBytes] from this stream, throwing [ResponseTooLargeException] instead of buffering more.
 * Network JSON responses go through this so a huge or endless body can't exhaust the app's heap
 * (code scanning alert #4, CWE-770).
 */
fun InputStream.readBounded(maxBytes: Int): ByteArray {
    require(maxBytes > 0)
    val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    val buffer = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        if (total + n > maxBytes) throw ResponseTooLargeException(maxBytes)
        out.write(buffer, 0, n)
        total += n
    }
    return out.toByteArray()
}

object ResponseLimits {
    /** Hugging Face API JSON (search results, repository details with their file lists). */
    const val HF_API_BYTES = 8 shl 20
    /** GitHub Releases API JSON for the update check. */
    const val GITHUB_API_BYTES = 4 shl 20
}
