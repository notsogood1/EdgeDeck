package com.edgedeck.data.update

import com.edgedeck.data.net.readBounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Minimal GitHub Releases client on [HttpURLConnection]. Unauthenticated; called only on explicit
 * user action (or the user-enabled launch check). Sends no identifiers beyond the User-Agent.
 */
class GitHubReleaseClient(
    private val repository: String,
    private val userAgent: String,
    private val apiBase: String = "https://api.github.com",
) {
    init {
        require(REPO.matches(repository)) { "Invalid GitHub repository \"$repository\" (expected owner/name)" }
    }

    /** `/releases/latest` (excludes drafts and pre-releases), or `/releases?per_page=20` when [includePrereleases]. */
    suspend fun fetch(includePrereleases: Boolean): ReleaseFetchResult = withContext(Dispatchers.IO) {
        val path = if (includePrereleases) "releases?per_page=20" else "releases/latest"
        val url = URI("$apiBase/repos/$repository/$path").toURL()
        val connection = try {
            url.openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return@withContext ReleaseFetchResult.NetworkError(e.describe())
        }
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", userAgent)
            val code = connection.responseCode
            val headers = connection.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key.lowercase() }
                .mapValues { it.value.firstOrNull().orEmpty() }
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { it.readBounded(com.edgedeck.data.net.ResponseLimits.GITHUB_API_BYTES).decodeToString() }.orEmpty()
            GitHubResponses.interpret(code, headers, body, listEndpoint = includePrereleases)
        } catch (e: IOException) {
            ReleaseFetchResult.NetworkError(e.describe())
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000
        val REPO = Regex("""^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$""")
    }
}

internal fun Throwable.describe(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName
