package com.edgedeck.data.hf

import com.edgedeck.data.library.describe
import com.edgedeck.domain.HF_GATED_MESSAGE
import com.edgedeck.domain.HfModelDetails
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.HfModelSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant

/*
 * Hugging Face Hub API shapes, as served by https://huggingface.co/api/models (field names
 * checked against live responses; captured samples live in data/src/test/resources/hf).
 *
 *   search  (full=true): [{ id, author, gated: false|"auto"|"manual", lastModified, likes,
 *                           downloads, sha, siblings: [{ rfilename }] }]
 *   details (blobs=true): { ...same..., siblings: [{ rfilename, size, lfs: { sha256, size } }] }
 */

internal const val HF_BASE_URL = "https://huggingface.co"
internal const val LITERTLM_EXTENSION = ".litertlm"
internal const val SEARCH_LIMIT = 30

/** Lenient parser for Hub responses: unknown fields ignored, nulls for non-null fields coerced to defaults. */
internal val HfJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

@Serializable
internal data class ApiModel(
    val id: String,
    val author: String? = null,
    val downloads: Long? = null,
    val likes: Long? = null,
    val lastModified: String? = null,
    /** `false`, or the gating mode as a string (`"auto"`, `"manual"`). */
    val gated: JsonElement? = null,
    val sha: String? = null,
    val siblings: List<ApiSibling> = emptyList(),
)

@Serializable
internal data class ApiSibling(
    val rfilename: String,
    val size: Long? = null,
    val lfs: ApiLfs? = null,
)

@Serializable
internal data class ApiLfs(
    val sha256: String? = null,
    val size: Long? = null,
)

internal fun parseSearch(json: String): List<HfModelSummary> =
    HfJson.decodeFromString(ListSerializer(ApiModel.serializer()), json).map { it.toSummary() }

internal fun parseDetails(json: String): HfModelDetails =
    HfJson.decodeFromString(ApiModel.serializer(), json).toDetails()

internal fun ApiModel.toSummary() = HfModelSummary(
    id = id,
    author = author ?: id.substringBefore('/', missingDelimiterValue = "").ifEmpty { null },
    downloads = downloads,
    likes = likes,
    lastModifiedEpochMs = parseInstant(lastModified),
    gatedMode = gatedMode(gated),
    litertlmFiles = siblings.map { it.rfilename }.filter { it.isLitertlm() },
)

internal fun ApiModel.toDetails() = HfModelDetails(
    id = id,
    author = author ?: id.substringBefore('/', missingDelimiterValue = "").ifEmpty { null },
    downloads = downloads,
    likes = likes,
    lastModifiedEpochMs = parseInstant(lastModified),
    gatedMode = gatedMode(gated),
    sha = sha,
    files = siblings.filter { it.rfilename.isLitertlm() }.map { s ->
        HfModelFile(
            path = s.rfilename,
            sizeBytes = s.lfs?.size ?: s.size,
            sha256 = s.lfs?.sha256?.trim()?.lowercase()?.takeIf { SHA256_HEX.matches(it) },
        )
    },
)

private val SHA256_HEX = Regex("^[0-9a-f]{64}$")

private fun String.isLitertlm() = endsWith(LITERTLM_EXTENSION, ignoreCase = true)

/** null = not gated. `true` (older API form) is reported as "gated". */
internal fun gatedMode(element: JsonElement?): String? {
    if (element == null || element is JsonNull) return null
    val primitive = element as? JsonPrimitive ?: return "gated"
    primitive.booleanOrNull?.let { return if (it) "gated" else null }
    return primitive.contentOrNull?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "false" }
}

private fun parseInstant(value: String?): Long? =
    value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

// ---- URLs -----------------------------------------------------------------------------------

private val REPO_ID = Regex("""^[A-Za-z0-9][A-Za-z0-9._\-]*/[A-Za-z0-9][A-Za-z0-9._\-]*$""")

internal fun requireRepoId(repoId: String): String {
    if (!REPO_ID.matches(repoId)) throw IllegalArgumentException("\"$repoId\" is not a Hugging Face repository id (author/name).")
    return repoId
}

/** Percent-encodes each `/`-separated segment (spaces as %20). */
internal fun encodePath(path: String): String =
    path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

internal fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

internal fun searchUrl(baseUrl: String, query: String, sortApiValue: String, author: String?): String = buildString {
    append(baseUrl).append("/api/models?")
    val q = query.trim()
    if (q.isNotEmpty()) append("search=").append(encodeQuery(q)).append('&')
    val a = author?.trim().orEmpty()
    if (a.isNotEmpty()) append("author=").append(encodeQuery(a)).append('&')
    append("filter=litert-lm&sort=").append(encodeQuery(sortApiValue))
    append("&direction=-1&limit=").append(SEARCH_LIMIT).append("&full=true")
}

internal fun detailsUrl(baseUrl: String, repoId: String): String =
    "$baseUrl/api/models/${encodePath(requireRepoId(repoId))}?blobs=true"

/** Download URL of [path] at the repository's main revision. */
internal fun resolveUrl(baseUrl: String, repoId: String, path: String): String =
    "$baseUrl/${encodePath(requireRepoId(repoId))}/resolve/main/${encodePath(path)}"

// ---- Error messages -------------------------------------------------------------------------

/** User-facing message for a non-success HTTP response; reads at most 4 KiB of the body. */
internal fun httpErrorMessage(response: HttpResponse, subject: String): String {
    if (response.header("X-Error-Code").equals("GatedRepo", ignoreCase = true)) {
        return "$subject is $HF_GATED_MESSAGE (HTTP ${response.code})."
    }
    val headerMessage = response.header("X-Error-Message")?.takeIf { it.isNotBlank() }
    val bodyMessage = if (headerMessage == null) readErrorBody(response) else null
    val detail = headerMessage ?: bodyMessage ?: "no error message was returned"
    return "HTTP ${response.code} from ${hostOf(response.url)} for $subject: $detail"
}

private fun readErrorBody(response: HttpResponse): String? {
    val text = try {
        val bytes = response.body.readNBytesCompat(4096)
        bytes.decodeToString().trim()
    } catch (_: IOException) {
        return null
    }
    if (text.isEmpty()) return null
    val fromJson = runCatching {
        val obj = HfJson.parseToJsonElement(text) as? JsonObject
        (obj?.get("error") as? JsonPrimitive)?.contentOrNull
    }.getOrNull()
    return (fromJson ?: text).take(300)
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(1024)
    while (out.size() < max) {
        val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** User-facing message for a connection-level failure (offline, DNS, timeout, TLS...). */
internal fun networkErrorMessage(e: IOException, host: String = "huggingface.co"): String =
    "Network error while contacting $host (${e.javaClass.simpleName}): ${e.describe()}"
