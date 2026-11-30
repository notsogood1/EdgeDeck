package com.edgedeck.data.hf

import com.edgedeck.data.net.readBounded
import com.edgedeck.data.library.describe
import com.edgedeck.domain.HfModelDetails
import com.edgedeck.domain.HfModelSummary
import com.edgedeck.domain.HfSort
import com.edgedeck.domain.HuggingFaceCatalog
import com.edgedeck.domain.HuggingFaceException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException

/**
 * Public, unauthenticated Hugging Face Hub API client (no token, no cookies, no telemetry).
 * Sends only a plain `User-Agent: EdgeDeck/<version>`.
 */
class HuggingFaceClient(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = HF_BASE_URL,
) : HuggingFaceCatalog {

    override suspend fun search(query: String, sort: HfSort, author: String?): List<HfModelSummary> {
        val url = searchUrl(baseUrl, query, sort.apiValue, author)
        return getJson(url, subject = "the model search") { parseSearch(it) }
    }

    override suspend fun details(repoId: String): HfModelDetails {
        val url = try {
            detailsUrl(baseUrl, repoId)
        } catch (e: IllegalArgumentException) {
            throw HuggingFaceException(e.describe(), e)
        }
        return getJson(url, subject = repoId) { parseDetails(it) }
    }

    private suspend fun <T> getJson(url: String, subject: String, parse: (String) -> T): T = withContext(ioDispatcher) {
        val text = try {
            transport.executeFollowingRedirects(
                HttpRequest(url, mapOf("User-Agent" to userAgent, "Accept" to "application/json")),
            ).use { response ->
                if (response.code != 200) throw HuggingFaceException(httpErrorMessage(response, subject))
                response.body.readBounded(com.edgedeck.data.net.ResponseLimits.HF_API_BYTES).decodeToString()
            }
        } catch (e: IOException) {
            throw HuggingFaceException(networkErrorMessage(e, hostOf(url)), e)
        }
        try {
            parse(text)
        } catch (e: SerializationException) {
            throw HuggingFaceException("Unexpected response from Hugging Face for $subject: ${e.describe()}", e)
        } catch (e: IllegalArgumentException) {
            throw HuggingFaceException("Unexpected response from Hugging Face for $subject: ${e.describe()}", e)
        }
    }
}
