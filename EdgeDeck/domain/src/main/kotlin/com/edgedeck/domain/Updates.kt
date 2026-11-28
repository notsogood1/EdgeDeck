package com.edgedeck.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

// In-app updates from GitHub Releases: pure models and decision rules. The network client,
// downloader and Android package checks live in :data (com.edgedeck.data.update).

/** Update preferences. Both default OFF: EdgeDeck never contacts GitHub unless the user asks. */
@Serializable
data class UpdatePreferences(
    /** Check once per app start (in addition to the manual "Check for updates" button). */
    val checkOnLaunch: Boolean = false,
    /** Consider GitHub releases marked as pre-release. */
    val includePrereleases: Boolean = false,
)

interface UpdatePreferencesRepository {
    val preferences: Flow<UpdatePreferences>
    suspend fun update(transform: (UpdatePreferences) -> UpdatePreferences)
}

/**
 * Semantic version (major.minor.patch with optional pre-release), parsed from tags such as
 * "v0.3.0", "0.3.0-rc.1" or "v1.2" (patch defaults to 0). Build metadata ("+abc") is ignored.
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<SemVer> {

    val isPreRelease: Boolean get() = preRelease.isNotEmpty()

    override fun compareTo(other: SemVer): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        // A version without pre-release identifiers has higher precedence (1.0.0 > 1.0.0-rc.1).
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1
        for (i in 0 until minOf(preRelease.size, other.preRelease.size)) {
            val c = compareIdentifier(preRelease[i], other.preRelease[i])
            if (c != 0) return c
        }
        return compareValues(preRelease.size, other.preRelease.size)
    }

    override fun toString(): String =
        "$major.$minor.$patch" + if (preRelease.isEmpty()) "" else "-" + preRelease.joinToString(".")

    companion object {
        private val PATTERN =
            Regex("""^[vV]?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z.-]+)?$""")

        fun parse(text: String): SemVer? {
            val m = PATTERN.matchEntire(text.trim()) ?: return null
            val (major, minor, patch, pre) = m.destructured
            return SemVer(
                major = major.toIntOrNull() ?: return null,
                minor = minor.toIntOrNull() ?: return null,
                patch = if (patch.isEmpty()) 0 else patch.toIntOrNull() ?: return null,
                preRelease = if (pre.isEmpty()) emptyList() else pre.split('.'),
            )
        }

        /** SemVer 2.0 identifier precedence: numeric < alphanumeric; numerics by value; others ASCII. */
        private fun compareIdentifier(a: String, b: String): Int {
            val na = a.toLongOrNull()?.takeIf { a.all(Char::isDigit) }
            val nb = b.toLongOrNull()?.takeIf { b.all(Char::isDigit) }
            return when {
                na != null && nb != null -> na.compareTo(nb)
                na != null -> -1
                nb != null -> 1
                else -> a.compareTo(b)
            }
        }
    }
}

/** One downloadable file attached to a GitHub release. */
data class ReleaseAsset(
    val id: Long,
    val name: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val contentType: String?,
    /** GitHub upload state; only "uploaded" assets are complete. */
    val state: String?,
    /** GitHub-computed digest, e.g. "sha256:<hex>" (present on newer API responses). */
    val digest: String?,
)

/** A GitHub release as returned by the REST API. */
data class ReleaseInfo(
    val tagName: String,
    val name: String?,
    val body: String,
    val prerelease: Boolean,
    val draft: Boolean,
    val htmlUrl: String,
    val publishedAt: String?,
    val assets: List<ReleaseAsset>,
)

enum class ChecksumSource { ASSET_DIGEST, RELEASE_NOTES }

/** The SHA-256 the downloaded APK must match, and where it was published. */
data class ExpectedChecksum(val sha256Hex: String, val source: ChecksumSource)

/** The running app, as reported by PackageManager. */
data class InstalledApp(val packageName: String, val versionName: String, val versionCode: Long)

/** A release that is newer than the running app. */
data class UpdateCandidate(
    val release: ReleaseInfo,
    val version: SemVer,
    val asset: ReleaseAsset?,
    val checksum: ExpectedChecksum?,
) {
    /** Why this release cannot be downloaded and installed by EdgeDeck, or null if it can. */
    val blocker: String?
        get() = when {
            asset == null -> "This release has no EdgeDeck-*.apk (non-debug) asset."
            checksum == null -> "No SHA-256 checksum is published for ${asset.name} (no asset digest and no " +
                "\"SHA-256: `<hex>`\" line in the release notes). EdgeDeck will not install an unverifiable APK."
            else -> null
        }
}

sealed interface UpdateAvailability {
    data class UpToDate(val latest: ReleaseInfo, val latestVersion: SemVer) : UpdateAvailability
    data class Available(val candidate: UpdateCandidate) : UpdateAvailability
    data class Unavailable(val reason: String) : UpdateAvailability
}

/** Facts read from a downloaded APK (PackageManager.getPackageArchiveInfo). */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    /** SHA-256 (lower-case hex) of the certificates that sign the APK contents. */
    val currentSignersSha256: Set<String>,
    /** Signing certificate lineage (oldest first) when the APK uses v3 key rotation; may be empty. */
    val signerHistorySha256: List<String>,
)

/** Facts about the installed package that an in-place update must match. */
data class InstalledSigningFacts(
    val packageName: String,
    val versionCode: Long,
    val currentSignersSha256: Set<String>,
)

data class VerificationCheck(val label: String, val passed: Boolean, val detail: String)

data class ApkVerification(val checks: List<VerificationCheck>) {
    /** Installing is allowed only if every check ran and passed. */
    val allPassed: Boolean get() = checks.isNotEmpty() && checks.all { it.passed }
}

object UpdateRules {

    const val NO_RELEASE_MESSAGE = "No public release found (repository may be private)."

    private val APK_NAME = Regex("""(?i)^edgedeck[-_].*\.apk$""")
    private val HEX64 = Regex("""^[0-9a-fA-F]{64}$""")
    private val BODY_SHA = Regex("""(?i)sha-?256\s*(?:checksum|digest|sum)?\s*[:=]?\s*`?\s*([0-9a-f]{64})(?![0-9a-f])""")
    private val SUM_LINE = Regex("""(?i)^\s*`?([0-9a-f]{64})`?\s+\*?`?([^\s`]+)`?\s*$""")

    /**
     * Picks the APK to install: names like `EdgeDeck-*.apk`, fully uploaded, never a debug build.
     * Preference: name containing "release", then the shortest name, then alphabetical.
     */
    fun selectApkAsset(assets: List<ReleaseAsset>): ReleaseAsset? =
        assets.asSequence()
            .filter { APK_NAME.matches(it.name) }
            .filter { it.state == null || it.state == "uploaded" }
            .filterNot { it.name.contains("debug", ignoreCase = true) }
            .sortedWith(
                compareBy<ReleaseAsset> { !it.name.contains("release", ignoreCase = true) }
                    .thenBy { it.name.length }
                    .thenBy { it.name },
            )
            .firstOrNull()

    /** "sha256:<hex>" -> "<hex>" (lower case). Other algorithms or malformed values -> null. */
    fun sha256FromDigest(digest: String?): String? {
        val d = digest?.trim() ?: return null
        if (!d.startsWith("sha256:", ignoreCase = true)) return null
        val hex = d.substring("sha256:".length).trim()
        return if (HEX64.matches(hex)) hex.lowercase() else null
    }

    /**
     * Extracts the SHA-256 for [assetName] from release notes. Accepts `SHA-256: \`<hex>\`` lines and
     * sha256sum-style `<hex>  <file>` lines. A line naming the asset wins; otherwise a hash is used only
     * if it is the single distinct hash in the notes (ambiguous notes yield null).
     */
    fun sha256FromBody(body: String?, assetName: String): String? {
        if (body.isNullOrBlank()) return null
        val all = mutableListOf<Pair<String, String>>() // hash to line
        for (line in body.lines()) {
            SUM_LINE.matchEntire(line)?.let { m ->
                val (hash, file) = m.destructured
                if (file.equals(assetName, ignoreCase = true)) return hash.lowercase()
                all += hash.lowercase() to line
            }
            BODY_SHA.findAll(line).forEach { all += it.groupValues[1].lowercase() to line }
        }
        val named = all.filter { it.second.contains(assetName, ignoreCase = true) }.map { it.first }.distinct()
        if (named.size == 1) return named.single()
        if (named.size > 1) return null
        val distinct = all.map { it.first }.distinct()
        return distinct.singleOrNull()
    }

    /** Asset digest first (computed by GitHub), release-notes checksum as fallback. */
    fun expectedChecksum(release: ReleaseInfo, asset: ReleaseAsset): ExpectedChecksum? =
        sha256FromDigest(asset.digest)?.let { ExpectedChecksum(it, ChecksumSource.ASSET_DIGEST) }
            ?: sha256FromBody(release.body, asset.name)?.let { ExpectedChecksum(it, ChecksumSource.RELEASE_NOTES) }

    /**
     * Decides whether [releases] contain an update for [currentVersionName]. Drafts are ignored,
     * pre-releases only count when [includePrereleases]; the highest semantic version wins.
     */
    fun evaluate(currentVersionName: String, releases: List<ReleaseInfo>, includePrereleases: Boolean): UpdateAvailability {
        val current = SemVer.parse(currentVersionName)
            ?: return UpdateAvailability.Unavailable("Installed version \"$currentVersionName\" is not a semantic version.")
        val eligible = releases.filter { !it.draft && (includePrereleases || !it.prerelease) }
        if (eligible.isEmpty()) {
            return UpdateAvailability.Unavailable(
                if (releases.any { it.prerelease && !it.draft }) {
                    "Only pre-releases are published. Enable \"Include pre-releases\" to consider them."
                } else {
                    NO_RELEASE_MESSAGE
                },
            )
        }
        val versioned = eligible.mapNotNull { r -> SemVer.parse(r.tagName)?.let { r to it } }
        val (latest, latestVersion) = versioned.maxByOrNull { it.second }
            ?: return UpdateAvailability.Unavailable(
                "Release tag \"${eligible.first().tagName}\" is not a version tag (expected vX.Y.Z).",
            )
        if (latestVersion <= current) return UpdateAvailability.UpToDate(latest, latestVersion)
        val asset = selectApkAsset(latest.assets)
        return UpdateAvailability.Available(
            UpdateCandidate(
                release = latest,
                version = latestVersion,
                asset = asset,
                checksum = asset?.let { expectedChecksum(latest, it) },
            ),
        )
    }

    /** First part of the release notes for display, cut at a line boundary when possible. */
    fun releaseNotesExcerpt(body: String, maxChars: Int = 600): String {
        val text = body.replace("\r\n", "\n").trim()
        if (text.length <= maxChars) return text
        val cut = text.lastIndexOf('\n', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
        return text.substring(0, cut).trimEnd() + "\n…"
    }

    fun checksumCheck(expected: ExpectedChecksum, actualSha256Hex: String): VerificationCheck {
        val source = when (expected.source) {
            ChecksumSource.ASSET_DIGEST -> "GitHub asset digest"
            ChecksumSource.RELEASE_NOTES -> "release notes"
        }
        val ok = expected.sha256Hex.equals(actualSha256Hex, ignoreCase = true)
        return VerificationCheck(
            label = "SHA-256",
            passed = ok,
            detail = if (ok) {
                "Matches $source (${shortHash(actualSha256Hex)})."
            } else {
                "Mismatch: file ${shortHash(actualSha256Hex)}, $source ${shortHash(expected.sha256Hex)}. Download discarded."
            },
        )
    }

    /**
     * Package / signer / version checks that decide whether Android can update the installed app in place.
     * [apk] null means the file could not be parsed as an APK.
     */
    fun verifyApk(apk: ApkFacts?, installed: InstalledSigningFacts): List<VerificationCheck> {
        if (apk == null) {
            return listOf(VerificationCheck("APK", false, "The downloaded file could not be read as an Android package."))
        }
        val packageCheck = if (apk.packageName == installed.packageName) {
            VerificationCheck("Package", true, apk.packageName)
        } else {
            val debugNote = if (installed.packageName.endsWith(".debug") &&
                installed.packageName.removeSuffix(".debug") == apk.packageName
            ) {
                " This is the debug build; it cannot be updated in place. Install the release build once " +
                    "(it installs as a separate app); later releases then update it in place."
            } else {
                ""
            }
            VerificationCheck(
                "Package",
                false,
                "APK is ${apk.packageName}, installed app is ${installed.packageName}. In-place update impossible.$debugNote",
            )
        }
        val signerCheck = when {
            apk.currentSignersSha256.isEmpty() ->
                VerificationCheck("Signer", false, "The APK's signing certificate could not be read.")
            installed.currentSignersSha256.isEmpty() ->
                VerificationCheck("Signer", false, "The installed app's signing certificate could not be read.")
            apk.currentSignersSha256 == installed.currentSignersSha256 ->
                VerificationCheck("Signer", true, "Same certificate (${apk.currentSignersSha256.joinToString { shortHash(it) }}).")
            apk.signerHistorySha256.containsAll(installed.currentSignersSha256) ->
                VerificationCheck(
                    "Signer",
                    true,
                    "Rotated key; lineage includes the installed certificate " +
                        "(${installed.currentSignersSha256.joinToString { shortHash(it) }}).",
                )
            else -> VerificationCheck(
                "Signer",
                false,
                "Signed with a different key (${apk.currentSignersSha256.joinToString { shortHash(it) }}, installed " +
                    "${installed.currentSignersSha256.joinToString { shortHash(it) }}). Android would refuse an in-place update.",
            )
        }
        val versionCheck = if (apk.versionCode > installed.versionCode) {
            VerificationCheck("Version code", true, "${apk.versionCode} > installed ${installed.versionCode}.")
        } else {
            VerificationCheck(
                "Version code",
                false,
                "APK version code ${apk.versionCode} is not higher than installed ${installed.versionCode}.",
            )
        }
        return listOf(packageCheck, signerCheck, versionCheck)
    }

    fun shortHash(hex: String): String = if (hex.length > 16) hex.take(16).lowercase() + "…" else hex.lowercase()
}
