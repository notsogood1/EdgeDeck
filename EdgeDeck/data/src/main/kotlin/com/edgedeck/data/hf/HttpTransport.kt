package com.edgedeck.data.hf

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A plain HTTP GET request. */
data class HttpRequest(val url: String, val headers: Map<String, String> = emptyMap())

/** An open HTTP response. Closing it releases the connection. */
interface HttpResponse : Closeable {
    val code: Int

    /** URL this response came from. */
    val url: String

    /** Header value (case-insensitive name), or null if absent. */
    fun header(name: String): String?

    /** Response body (the error body for 4xx/5xx). */
    val body: InputStream
}

/**
 * Executes one GET without following redirects (blocking; call from an IO dispatcher).
 * Network failures are thrown as [IOException].
 */
fun interface HttpTransport {
    fun execute(request: HttpRequest): HttpResponse
}

/** [HttpTransport] over [HttpURLConnection]; no cookies, no auth, no caching. */
class UrlConnectionTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
) : HttpTransport {

    override fun execute(request: HttpRequest): HttpResponse {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = "GET"
            request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val code = connection.responseCode
            val body: InputStream = if (code >= 400) {
                connection.errorStream ?: ByteArrayInputStream(ByteArray(0))
            } else {
                connection.inputStream
            }
            return UrlConnectionResponse(connection, code, request.url, body)
        } catch (e: IOException) {
            connection.disconnect()
            throw e
        }
    }

    private class UrlConnectionResponse(
        private val connection: HttpURLConnection,
        override val code: Int,
        override val url: String,
        override val body: InputStream,
    ) : HttpResponse {
        override fun header(name: String): String? = connection.getHeaderField(name)

        override fun close() {
            try {
                body.close()
            } catch (_: IOException) {
                // The connection is torn down below either way.
            } finally {
                connection.disconnect()
            }
        }
    }
}

private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

/**
 * Executes [request], following redirects manually (Hugging Face redirects file downloads to a
 * CDN on another host). The same headers (User-Agent, Range) are sent to every hop; only HTTPS
 * targets are followed.
 */
fun HttpTransport.executeFollowingRedirects(request: HttpRequest, maxRedirects: Int = 10): HttpResponse {
    var current = request
    repeat(maxRedirects + 1) {
        val response = execute(current)
        if (response.code !in REDIRECT_CODES) return response
        val location = response.header("Location")
        response.close()
        if (location.isNullOrBlank()) {
            throw IOException("HTTP ${response.code} redirect without a Location header from ${hostOf(current.url)}")
        }
        val next = URL(URL(current.url), location)
        if (next.protocol != "https") {
            throw IOException("Refusing to follow a redirect to a non-HTTPS URL (${next.protocol}://${next.host})")
        }
        current = current.copy(url = next.toString())
    }
    throw IOException("Too many redirects (more than $maxRedirects) starting at ${hostOf(request.url)}")
}

internal fun hostOf(url: String): String = runCatching { URL(url).host }.getOrNull() ?: url
