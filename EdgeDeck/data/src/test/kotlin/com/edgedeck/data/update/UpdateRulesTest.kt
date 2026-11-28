package com.edgedeck.data.update

import com.edgedeck.domain.ApkFacts
import com.edgedeck.domain.ChecksumSource
import com.edgedeck.domain.ExpectedChecksum
import com.edgedeck.domain.InstalledSigningFacts
import com.edgedeck.domain.ReleaseAsset
import com.edgedeck.domain.ReleaseInfo
import com.edgedeck.domain.SemVer
import com.edgedeck.domain.UpdateAvailability
import com.edgedeck.domain.UpdateRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRulesTest {

    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)

    private fun asset(name: String, digest: String? = null, state: String? = "uploaded", id: Long = name.hashCode().toLong()) =
        ReleaseAsset(id, name, 1000, "https://github.com/x/y/releases/download/t/$name", null, state, digest)

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        body: String = "",
        assets: List<ReleaseAsset> = listOf(asset("EdgeDeck-$tag.apk", "sha256:$hashA")),
    ) = ReleaseInfo(tag, tag, body, prerelease, draft, "https://github.com/x/y/releases/tag/$tag", null, assets)

    // --- SemVer ---

    @Test fun parsesTagsWithAndWithoutPrefix() {
        assertEquals(SemVer(0, 2, 0), SemVer.parse("v0.2.0"))
        assertEquals(SemVer(1, 2, 0), SemVer.parse("1.2"))
        assertEquals(SemVer(0, 4, 0, listOf("rc", "1")), SemVer.parse("v0.4.0-rc.1"))
        assertEquals(SemVer(1, 0, 0), SemVer.parse("1.0.0+build.7"))
        assertNull(SemVer.parse("latest"))
        assertNull(SemVer.parse("v1"))
        assertNull(SemVer.parse("1.2.3.4"))
    }

    @Test fun comparesSemantically() {
        assertTrue(SemVer.parse("0.10.0")!! > SemVer.parse("0.9.9")!!)
        assertTrue(SemVer.parse("1.0.0")!! > SemVer.parse("1.0.0-rc.1")!!)
        assertTrue(SemVer.parse("1.0.0-rc.2")!! > SemVer.parse("1.0.0-rc.1")!!)
        assertTrue(SemVer.parse("1.0.0-rc.10")!! > SemVer.parse("1.0.0-rc.9")!!)
        assertTrue(SemVer.parse("1.0.0-beta")!! > SemVer.parse("1.0.0-alpha.1")!!)
        assertTrue(SemVer.parse("1.0.0-alpha.beta")!! > SemVer.parse("1.0.0-alpha.1")!!)
        assertTrue(SemVer.parse("1.0.0-alpha.1")!! > SemVer.parse("1.0.0-alpha")!!)
        assertEquals(0, SemVer.parse("v1.2")!!.compareTo(SemVer.parse("1.2.0")!!))
    }

    // --- Version decision ---

    @Test fun newerStableReleaseIsAvailable() {
        val result = UpdateRules.evaluate("0.2.0", listOf(release("v0.3.0")), includePrereleases = false)
        val available = result as UpdateAvailability.Available
        assertEquals(SemVer(0, 3, 0), available.candidate.version)
        assertEquals("EdgeDeck-v0.3.0.apk", available.candidate.asset?.name)
        assertEquals(ExpectedChecksum(hashA, ChecksumSource.ASSET_DIGEST), available.candidate.checksum)
        assertNull(available.candidate.blocker)
    }

    @Test fun sameOrOlderReleaseIsUpToDate() {
        assertTrue(UpdateRules.evaluate("0.2.0", listOf(release("v0.2.0")), false) is UpdateAvailability.UpToDate)
        assertTrue(UpdateRules.evaluate("0.2.0", listOf(release("v0.1.0")), false) is UpdateAvailability.UpToDate)
    }

    @Test fun prereleasesSkippedUnlessOptedIn() {
        val releases = listOf(release("v0.4.0-rc.1", prerelease = true), release("v0.3.0"))
        val stable = UpdateRules.evaluate("0.2.0", releases, includePrereleases = false) as UpdateAvailability.Available
        assertEquals(SemVer(0, 3, 0), stable.candidate.version)
        val pre = UpdateRules.evaluate("0.2.0", releases, includePrereleases = true) as UpdateAvailability.Available
        assertEquals(SemVer(0, 4, 0, listOf("rc", "1")), pre.candidate.version)
    }

    @Test fun onlyPrereleasesExplainsTheOptIn() {
        val result = UpdateRules.evaluate("0.2.0", listOf(release("v0.3.0-rc.1", prerelease = true)), false)
        assertTrue((result as UpdateAvailability.Unavailable).reason.contains("pre-release"))
    }

    @Test fun draftsAreIgnored() {
        val result = UpdateRules.evaluate("0.2.0", listOf(release("v0.9.0", draft = true)), true)
        assertEquals(UpdateRules.NO_RELEASE_MESSAGE, (result as UpdateAvailability.Unavailable).reason)
    }

    @Test fun nonVersionTagIsReported() {
        val result = UpdateRules.evaluate("0.2.0", listOf(release("nightly")), false)
        assertTrue((result as UpdateAvailability.Unavailable).reason.contains("nightly"))
    }

    @Test fun missingChecksumBlocksInstall() {
        val r = release("v0.3.0", assets = listOf(asset("EdgeDeck-v0.3.0.apk", digest = null)))
        val candidate = (UpdateRules.evaluate("0.2.0", listOf(r), false) as UpdateAvailability.Available).candidate
        assertNull(candidate.checksum)
        assertTrue(candidate.blocker!!.contains("SHA-256"))
    }

    @Test fun missingApkBlocksInstall() {
        val r = release("v0.3.0", assets = listOf(asset("EdgeDeck-v0.3.0-debug.apk", "sha256:$hashA")))
        val candidate = (UpdateRules.evaluate("0.2.0", listOf(r), false) as UpdateAvailability.Available).candidate
        assertNull(candidate.asset)
        assertNotNull(candidate.blocker)
    }

    // --- Asset selection ---

    @Test fun selectsNonDebugEdgeDeckApk() {
        val assets = listOf(
            asset("EdgeDeck-v0.3.0-debug.apk"),
            asset("source.zip"),
            asset("EdgeDeck-v0.3.0.apk"),
            asset("Other-v0.3.0.apk"),
        )
        assertEquals("EdgeDeck-v0.3.0.apk", UpdateRules.selectApkAsset(assets)?.name)
    }

    @Test fun prefersReleaseNamedApk() {
        val assets = listOf(asset("EdgeDeck-v0.3.0-arm64.apk"), asset("EdgeDeck-release.apk"))
        assertEquals("EdgeDeck-release.apk", UpdateRules.selectApkAsset(assets)?.name)
    }

    @Test fun skipsIncompleteUploadsAndDebugOnly() {
        assertNull(UpdateRules.selectApkAsset(listOf(asset("EdgeDeck-v0.3.0.apk", state = "starter"))))
        assertNull(UpdateRules.selectApkAsset(listOf(asset("EdgeDeck-debug.apk"))))
        assertNull(UpdateRules.selectApkAsset(emptyList()))
    }

    // --- Checksums ---

    @Test fun digestParsing() {
        assertEquals(hashA, UpdateRules.sha256FromDigest("sha256:$hashA"))
        assertEquals(hashA, UpdateRules.sha256FromDigest("sha256:${hashA.uppercase()}"))
        assertNull(UpdateRules.sha256FromDigest("sha512:$hashA"))
        assertNull(UpdateRules.sha256FromDigest("sha256:abc"))
        assertNull(UpdateRules.sha256FromDigest(null))
    }

    @Test fun bodyChecksumSingleLine() {
        val body = "Notes\r\n\r\nSHA-256: `${hashA.uppercase()}`\r\n"
        assertEquals(hashA, UpdateRules.sha256FromBody(body, "EdgeDeck-v0.3.0.apk"))
    }

    @Test fun bodyChecksumPrefersLineNamingAsset() {
        val body = """
            EdgeDeck-v0.3.0-debug.apk SHA-256: `$hashB`
            EdgeDeck-v0.3.0.apk SHA-256: `$hashA`
        """.trimIndent()
        assertEquals(hashA, UpdateRules.sha256FromBody(body, "EdgeDeck-v0.3.0.apk"))
    }

    @Test fun bodyChecksumSha256sumFormat() {
        val body = "```\n$hashB  EdgeDeck-v0.3.0-debug.apk\n$hashA  EdgeDeck-v0.3.0.apk\n```"
        assertEquals(hashA, UpdateRules.sha256FromBody(body, "EdgeDeck-v0.3.0.apk"))
    }

    @Test fun ambiguousBodyChecksumIsRejected() {
        val body = "SHA-256: `$hashA`\nSHA-256: `$hashB`"
        assertNull(UpdateRules.sha256FromBody(body, "EdgeDeck-v0.3.0.apk"))
        assertNull(UpdateRules.sha256FromBody("No checksum here", "EdgeDeck-v0.3.0.apk"))
    }

    @Test fun digestWinsOverBody() {
        val r = release("v0.3.0", body = "SHA-256: `$hashB`", assets = listOf(asset("EdgeDeck-v0.3.0.apk", "sha256:$hashA")))
        assertEquals(ExpectedChecksum(hashA, ChecksumSource.ASSET_DIGEST), UpdateRules.expectedChecksum(r, r.assets[0]))
        val noDigest = r.copy(assets = listOf(asset("EdgeDeck-v0.3.0.apk")))
        assertEquals(
            ExpectedChecksum(hashB, ChecksumSource.RELEASE_NOTES),
            UpdateRules.expectedChecksum(noDigest, noDigest.assets[0]),
        )
    }

    @Test fun checksumCheck() {
        val expected = ExpectedChecksum(hashA, ChecksumSource.ASSET_DIGEST)
        assertTrue(UpdateRules.checksumCheck(expected, hashA.uppercase()).passed)
        assertFalse(UpdateRules.checksumCheck(expected, hashB).passed)
    }

    // --- Package / signer / version decision ---

    private val installed = InstalledSigningFacts("com.edgedeck.app", 2, setOf(hashA))
    private fun apk(
        pkg: String = "com.edgedeck.app",
        code: Long = 3,
        signers: Set<String> = setOf(hashA),
        history: List<String> = emptyList(),
    ) = ApkFacts(pkg, code, "0.3.0", signers, history)

    @Test fun matchingApkPassesAllChecks() {
        val checks = UpdateRules.verifyApk(apk(), installed)
        assertEquals(listOf("Package", "Signer", "Version code"), checks.map { it.label })
        assertTrue(checks.all { it.passed })
    }

    @Test fun differentSignerFails() {
        val checks = UpdateRules.verifyApk(apk(signers = setOf(hashB)), installed)
        assertFalse(checks.single { it.label == "Signer" }.passed)
    }

    @Test fun rotatedSignerWithLineagePasses() {
        val checks = UpdateRules.verifyApk(apk(signers = setOf(hashB), history = listOf(hashA, hashB)), installed)
        assertTrue(checks.single { it.label == "Signer" }.passed)
    }

    @Test fun unreadableSignerFails() {
        assertFalse(UpdateRules.verifyApk(apk(signers = emptySet()), installed).single { it.label == "Signer" }.passed)
        val noInstalled = installed.copy(currentSignersSha256 = emptySet())
        assertFalse(UpdateRules.verifyApk(apk(), noInstalled).single { it.label == "Signer" }.passed)
    }

    @Test fun notHigherVersionCodeFails() {
        assertFalse(UpdateRules.verifyApk(apk(code = 2), installed).single { it.label == "Version code" }.passed)
        assertFalse(UpdateRules.verifyApk(apk(code = 1), installed).single { it.label == "Version code" }.passed)
    }

    @Test fun debugInstallCannotTakeReleaseInPlace() {
        val debug = InstalledSigningFacts("com.edgedeck.app.debug", 1, setOf(hashB))
        val pkg = UpdateRules.verifyApk(apk(), debug).single { it.label == "Package" }
        assertFalse(pkg.passed)
        assertTrue(pkg.detail.contains("debug build"))
    }

    @Test fun unparseableApkFails() {
        val checks = UpdateRules.verifyApk(null, installed)
        assertEquals(1, checks.size)
        assertFalse(checks[0].passed)
    }

    @Test fun notesExcerptCutsLongText() {
        val long = (1..100).joinToString("\n") { "line $it with some text" }
        val excerpt = UpdateRules.releaseNotesExcerpt(long, 200)
        assertTrue(excerpt.length <= 202)
        assertTrue(excerpt.endsWith("…"))
        assertEquals("short", UpdateRules.releaseNotesExcerpt("short\r\n"))
    }
}
