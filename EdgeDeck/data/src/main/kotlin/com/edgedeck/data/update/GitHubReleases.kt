package com.edgedeck.data.update

import com.edgedeck.domain.ReleaseAsset
import com.edgedeck.domain.ReleaseInfo
import com.edgedeck.domain.UpdateRules
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Subset of the GitHub REST "release" object (API version 2022-11-28). Field names verified against api.github.com. */
@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val id: Long,
    val name: String,
    val size: Long = 0,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    @SerialName("content_type") val contentType: String? = null,
    val state: String? = null,
    /** "sha256:<hex>"; absent on older responses. */
    val digest: String? = null,
)

@Serializable
internal data class GitHubErrorDto(val message: String? = null)

object GitHubReleaseParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = false; coerceInputValues = true }

    /** Parses one release object (`/releases/latest`). Throws [IllegalArgumentException] on malformed JSON. */
    fun parseRelease(text: String): ReleaseInfo = json.decodeFromString(GitHubReleaseDto.serializer(), text).toDomain()

    /** Parses a release array (`/releases`). Throws [IllegalArgumentException] on malformed JSON. */
    fun parseReleaseList(text: String): List<ReleaseInfo> =
        json.decodeFromString(ListSerializer(GitHubReleaseDto.serializer()), text).map { it.toDomain() }

    /** The `message` field of a GitHub error body, or null. */
    fun parseErrorMessage(text: String): String? =
        runCatching { json.decodeFromString(GitHubErrorDto.serializer(), text).message }.getOrNull()
            ?.takeIf { it.isNotBlank() }

    private fun GitHubReleaseDto.toDomain() = ReleaseInfo(
        tagName = tagName,
        name = name,
        body = body.orEmpty(),
        prerelease = prerelease,
        draft = draft,
        htmlUrl = htmlUrl,
        publishedAt = publishedAt,
        assets = assets.map { a ->
            ReleaseAsset(
                id = a.id,
                name = a.name,
                sizeBytes = a.size,
                downloadUrl = a.browserDownloadUrl,
                contentType = a.contentType,
                state = a.state,
                digest = a.digest,
            )
        },
    )
}

/** Outcome of one GitHub releases request. */
sealed interface ReleaseFetchResult {
    data class Releases(val releases: List<ReleaseInfo>) : ReleaseFetchResult
    /** 404: no release, or the repository is private / does not exist. */
    data object NotFound : ReleaseFetchResult
    /** Unauthenticated API quota exhausted; [resetEpochSeconds] from `x-ratelimit-reset` when sent. */
    data class RateLimited(val resetEpochSeconds: Long?, val retryAfterSeconds: Long?) : ReleaseFetchResult
    data class HttpError(val code: Int, val message: String) : ReleaseFetchResult
    data class NetworkError(val message: String) : ReleaseFetchResult
    data class Malformed(val message: String) : ReleaseFetchResult
}

object GitHubResponses {
    /**
     * Maps an HTTP response to a [ReleaseFetchResult]. [headers] keys must be lower-case.
     * [listEndpoint] selects array (`/releases`) vs single object (`/releases/latest`) parsing.
     */
    fun interpret(code: Int, headers: Map<String, String>, body: String, listEndpoint: Boolean): ReleaseFetchResult {
        val remaining = headers["x-ratelimit-remaining"]?.trim()?.toLongOrNull()
        val reset = headers["x-ratelimit-reset"]?.trim()?.toLongOrNull()
        val retryAfter = headers["retry-after"]?.trim()?.toLongOrNull()
        return when {
            code == 200 -> try {
                if (listEndpoint) {
                    val list = GitHubReleaseParser.parseReleaseList(body)
                    if (list.isEmpty()) ReleaseFetchResult.NotFound else ReleaseFetchResult.Releases(list)
                } else {
                    ReleaseFetchResult.Releases(listOf(GitHubReleaseParser.parseRelease(body)))
                }
            } catch (e: IllegalArgumentException) {
                ReleaseFetchResult.Malformed("GitHub returned a response EdgeDeck could not parse: ${e.message ?: "invalid JSON"}")
            }
            code == 404 -> ReleaseFetchResult.NotFound
            (code == 403 || code == 429) && (remaining == 0L || retryAfter != null) ->
                ReleaseFetchResult.RateLimited(reset, retryAfter)
            else -> ReleaseFetchResult.HttpError(
                code,
                GitHubReleaseParser.parseErrorMessage(body) ?: "HTTP $code",
            )
        }
    }

    /** User-facing text for a non-success result (null for [ReleaseFetchResult.Releases]). */
    fun describe(result: ReleaseFetchResult): String? = when (result) {
        is ReleaseFetchResult.Releases -> null
        ReleaseFetchResult.NotFound -> UpdateRules.NO_RELEASE_MESSAGE
        is ReleaseFetchResult.RateLimited ->
            "GitHub API rate limit reached (60 requests per hour per IP address without sign-in)."
        is ReleaseFetchResult.HttpError -> "GitHub returned HTTP ${result.code}: ${result.message}"
        is ReleaseFetchResult.NetworkError -> "Could not reach GitHub: ${result.message}"
        is ReleaseFetchResult.Malformed -> result.message
    }
}
