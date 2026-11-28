package com.edgedeck.data.hf

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Parses responses captured from huggingface.co (src/test/resources/hf). */
class HfApiParsingTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("hf/$name")) { "missing test resource $name" }.readText()

    @Test
    fun parsesSearchListing() {
        val results = parseSearch(resource("search_litertlm_downloads.json"))

        assertEquals(2, results.size)
        val first = results[0]
        assertEquals("litert-community/gemma-4-E2B-it-litert-lm", first.id)
        assertEquals("gemma-4-E2B-it-litert-lm", first.name)
        assertEquals("litert-community", first.author)
        assertEquals(1_586_284L, first.downloads)
        assertEquals(563L, first.likes)
        assertEquals(Instant.parse("2026-11-20T06:46:34.000Z").toEpochMilli(), first.lastModifiedEpochMs)
        assertNull(first.gatedMode)
        assertFalse(first.isGated)
        // Only .litertlm siblings are kept (.task, .pb, README... are dropped).
        assertEquals(9, first.litertlmFiles.size)
        assertTrue(first.litertlmFiles.all { it.endsWith(".litertlm") })
        assertTrue("gemma-4-E2B-it_Google_Tensor_G5.litertlm" in first.litertlmFiles)

        assertEquals(listOf("gemma-4-E4B-it-gpu.litertlm", "gemma-4-E4B-it-web.litertlm", "gemma-4-E4B-it.litertlm"), results[1].litertlmFiles)
    }

    @Test
    fun parsesGatedFlagFromSearch() {
        val gated = parseSearch(resource("search_gated.json")).single()
        assertEquals("litert-community/Gemma3-1B-IT", gated.id)
        assertEquals("auto", gated.gatedMode)
        assertTrue(gated.isGated)
    }

    @Test
    fun parsesDetailsWithLfsHashesAndSizes() {
        val details = parseDetails(resource("model_gemma-4-E2B-it-litert-lm_blobs.json"))

        assertEquals("litert-community/gemma-4-E2B-it-litert-lm", details.id)
        assertEquals("2e12bfd869b2962984f97a1f2a26807316d534cc", details.sha)
        assertFalse(details.isGated)
        assertEquals(9, details.files.size)
        val g5 = details.files.single { it.path == "gemma-4-E2B-it_Google_Tensor_G5.litertlm" }
        assertEquals(3_206_299_658L, g5.sizeBytes)
        assertEquals("72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191", g5.sha256)
        val web = details.files.single { it.path == "gemma-4-E2B-it-web.litertlm" }
        assertEquals(2_008_432_640L, web.sizeBytes)
        assertEquals(details.files.sumOf { it.sizeBytes!! }, details.totalLitertlmBytes)
    }

    @Test
    fun parsesGatedDetails() {
        val details = parseDetails(resource("model_Gemma3-1B-IT_gated_blobs.json"))
        assertEquals("auto", details.gatedMode)
        assertEquals(11, details.files.size)
        assertTrue(details.files.all { it.sha256 != null && it.sizeBytes != null })
    }

    @Test
    fun missingValuesStayNullAndTotalIsNotPartial() {
        val details = parseDetails(
            """{"id":"a/b","siblings":[{"rfilename":"x.litertlm","size":10,"lfs":{"sha256":"zz","size":10}},""" +
                """{"rfilename":"y.litertlm"}],"extraField":{"nested":true}}""",
        )
        assertNull(details.downloads)
        assertNull(details.likes)
        assertNull(details.lastModifiedEpochMs)
        assertEquals("a", details.author)
        // "zz" is not a SHA-256 hex digest: treated as not published.
        assertNull(details.files[0].sha256)
        assertEquals(10L, details.files[0].sizeBytes)
        assertNull(details.files[1].sizeBytes)
        assertNull(details.totalLitertlmBytes)
    }

    @Test
    fun gatedModeVariants() {
        assertNull(gatedMode(null))
        assertNull(gatedMode(JsonPrimitive(false)))
        assertEquals("gated", gatedMode(JsonPrimitive(true)))
        assertEquals("manual", gatedMode(JsonPrimitive("manual")))
        assertEquals("auto", gatedMode(JsonPrimitive("auto")))
    }

    @Test
    fun buildsUrls() {
        assertEquals(
            "https://huggingface.co/api/models?filter=litert-lm&sort=downloads&direction=-1&limit=30&full=true",
            searchUrl(HF_BASE_URL, "  ", "downloads", null),
        )
        assertEquals(
            "https://huggingface.co/api/models?search=gemma+4&author=litert-community&filter=litert-lm" +
                "&sort=lastModified&direction=-1&limit=30&full=true",
            searchUrl(HF_BASE_URL, "gemma 4", "lastModified", "litert-community"),
        )
        assertEquals(
            "https://huggingface.co/api/models/litert-community/gemma-4-E2B-it-litert-lm?blobs=true",
            detailsUrl(HF_BASE_URL, "litert-community/gemma-4-E2B-it-litert-lm"),
        )
        assertEquals(
            "https://huggingface.co/a/b/resolve/main/dir/my%20model.litertlm",
            resolveUrl(HF_BASE_URL, "a/b", "dir/my model.litertlm"),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedRepoIds() {
        detailsUrl(HF_BASE_URL, "../etc/passwd")
    }
}
