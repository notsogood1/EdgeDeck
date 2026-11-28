package com.edgedeck.data.update

import com.edgedeck.domain.ChecksumSource
import com.edgedeck.domain.ExpectedChecksum
import com.edgedeck.domain.SemVer
import com.edgedeck.domain.UpdateAvailability
import com.edgedeck.domain.UpdateRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleasesTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/update/$name")) { "missing test resource $name" }.readText()

    @Test fun parsesRealGitHubResponse() {
        // Captured from https://api.github.com/repos/google-ai-edge/LiteRT-LM/releases/latest (2026-11-28).
        val release = GitHubReleaseParser.parseRelease(resource("litertlm_release_latest.json"))
        assertEquals("v0.20.0", release.tagName)
        assertFalse(release.prerelease)
        assertFalse(release.draft)
        assertEquals("https://github.com/google-ai-edge/LiteRT-LM/releases/tag/v0.20.0", release.htmlUrl)
        assertEquals("2026-11-23T23:31:21Z", release.publishedAt)
        assertEquals(3, release.assets.size)
        val first = release.assets[0]
        assertEquals("CLiteRTLM.xcframework.zip", first.name)
        assertEquals(94534683L, first.sizeBytes)
        assertEquals("uploaded", first.state)
        assertEquals("sha256:ae6b2b2ea3e46964152110ad5bd64b754f39273add2eb4cc417bbbbd72c5e6e7", first.digest)
        assertEquals(
            "https://github.com/google-ai-edge/LiteRT-LM/releases/download/v0.20.0/CLiteRTLM.xcframework.zip",
            first.downloadUrl,
        )
        assertTrue(release.body.startsWith("## "))
        // Not an EdgeDeck release: no APK asset to select.
        assertNull(UpdateRules.selectApkAsset(release.assets))
    }

    @Test fun parsesEdgeDeckFixtureAndOffersUpdate() {
        val release = GitHubReleaseParser.parseRelease(resource("edgedeck_release_latest.json"))
        val result = UpdateRules.evaluate("0.2.0", listOf(release), includePrereleases = false)
        val candidate = (result as UpdateAvailability.Available).candidate
        assertEquals(SemVer(0, 3, 0), candidate.version)
        assertEquals("EdgeDeck-v0.3.0.apk", candidate.asset?.name)
        assertEquals(85000000L, candidate.asset?.sizeBytes)
        assertEquals(
            ExpectedChecksum("ae6b2b2ea3e46964152110ad5bd64b754f39273add2eb4cc417bbbbd72c5e6e7", ChecksumSource.ASSET_DIGEST),
            candidate.checksum,
        )
        assertEquals(
            "ae6b2b2ea3e46964152110ad5bd64b754f39273add2eb4cc417bbbbd72c5e6e7",
            UpdateRules.sha256FromBody(release.body, "EdgeDeck-v0.3.0.apk"),
        )
    }

    @Test fun parsesReleaseListWithNullsDraftsAndPrereleases() {
        val list = GitHubReleaseParser.parseReleaseList(resource("edgedeck_releases_list.json"))
        assertEquals(listOf("v0.4.0-rc.1", "v0.5.0", "v0.3.0"), list.map { it.tagName })
        assertEquals("", list[1].body)
        assertTrue(list[1].draft)

        val pre = UpdateRules.evaluate("0.2.0", list, includePrereleases = true) as UpdateAvailability.Available
        assertEquals("v0.4.0-rc.1", pre.candidate.release.tagName)
        assertNull(pre.candidate.asset?.digest)
        assertEquals(ChecksumSource.RELEASE_NOTES, pre.candidate.checksum?.source)

        val stable = UpdateRules.evaluate("0.2.0", list, includePrereleases = false) as UpdateAvailability.Available
        assertEquals("v0.3.0", stable.candidate.release.tagName)
        assertNull(stable.candidate.asset)
    }

    @Test fun interpretsSuccess() {
        val r = GitHubResponses.interpret(200, emptyMap(), resource("edgedeck_release_latest.json"), listEndpoint = false)
        assertEquals("v0.3.0", (r as ReleaseFetchResult.Releases).releases.single().tagName)
    }

    @Test fun interpretsNotFoundHonestly() {
        val r = GitHubResponses.interpret(404, emptyMap(), """{"message":"Not Found","status":"404"}""", false)
        assertEquals(ReleaseFetchResult.NotFound, r)
        assertEquals("No public release found (repository may be private).", GitHubResponses.describe(r))
        assertEquals(ReleaseFetchResult.NotFound, GitHubResponses.interpret(200, emptyMap(), "[]", listEndpoint = true))
    }

    @Test fun interpretsRateLimit() {
        val headers = mapOf("x-ratelimit-remaining" to "0", "x-ratelimit-reset" to "1795849788")
        val r = GitHubResponses.interpret(403, headers, """{"message":"API rate limit exceeded"}""", false)
        assertEquals(ReleaseFetchResult.RateLimited(1795849788L, null), r)
        val secondary = GitHubResponses.interpret(429, mapOf("retry-after" to "60"), "", false)
        assertEquals(ReleaseFetchResult.RateLimited(null, 60L), secondary)
    }

    @Test fun interpretsOtherErrors() {
        val forbidden = GitHubResponses.interpret(403, mapOf("x-ratelimit-remaining" to "42"), """{"message":"Forbidden"}""", false)
        assertEquals(ReleaseFetchResult.HttpError(403, "Forbidden"), forbidden)
        assertEquals(ReleaseFetchResult.HttpError(502, "HTTP 502"), GitHubResponses.interpret(502, emptyMap(), "<html>", false))
        assertTrue(GitHubResponses.interpret(200, emptyMap(), "{not json", false) is ReleaseFetchResult.Malformed)
    }
}
