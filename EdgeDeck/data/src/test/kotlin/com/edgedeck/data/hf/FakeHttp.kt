package com.edgedeck.data.hf

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** Scripted response served by [FakeTransport]. */
class FakeResponse(
    override val code: Int,
    private val headers: Map<String, String> = emptyMap(),
    private val bytes: ByteArray = ByteArray(0),
    /** If set, the body throws this after delivering [bytes]. */
    private val failAfterBody: IOException? = null,
    /** Called after each body read with the total number of bytes delivered so far. */
    private val onRead: (Long) -> Unit = {},
) : HttpResponse {
    override var url: String = ""
    var closed = false
        private set

    override fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    override val body: InputStream by lazy {
        val data = ByteArrayInputStream(bytes)
        var delivered = 0L
        object : InputStream() {
            override fun read(): Int = data.read().also { if (it < 0) failAfterBody?.let { e -> throw e } }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = data.read(b, off, len)
                if (n < 0) failAfterBody?.let { throw it }
                if (n > 0) {
                    delivered += n
                    onRead(delivered)
                }
                return n
            }
        }
    }

    override fun close() {
        closed = true
    }
}

/** Records requests and answers each with [handler]. */
class FakeTransport(private val handler: (HttpRequest, Int) -> FakeResponse) : HttpTransport {
    val requests = mutableListOf<HttpRequest>()

    override fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return handler(request, requests.size - 1).also { it.url = request.url }
    }
}
