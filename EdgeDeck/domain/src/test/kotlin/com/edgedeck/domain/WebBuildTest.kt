package com.edgedeck.domain

import com.edgedeck.domain.CompatibilityReport.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #13: gemma-4-E4B-it-gpu.litertlm (web GPU Artisan build) gave garbled replies on a Pixel 10. */
class WebBuildTest {
    private val checker = DefaultCompatibilityChecker()

    @Test fun androidFileForWebNames() {
        assertEquals("gemma-4-E4B-it.litertlm", WebBuild.androidFileFor("gemma-4-E4B-it-gpu.litertlm"))
        assertEquals("gemma-4-E4B-it.litertlm", WebBuild.androidFileFor("gemma-4-E4B-it-web.litertlm"))
        assertEquals("gemma-4-E2B-it.litertlm", WebBuild.androidFileFor("dir/gemma-4-E2B-it-GPU.litertlm"))
        assertNull(WebBuild.androidFileFor("gemma-4-E4B-it.litertlm"))
        assertNull(WebBuild.androidFileFor("gemma-4-E2B-it_Google_Tensor_G5.litertlm"))
        assertNull(WebBuild.androidFileFor("gemma-4-E4B-it-web.task"))
    }

    @Test fun webArtisanBuildWarnsOnGpuAndBlocksCpu() {
        val web = inspection().copy(webArtisanBuild = true)
        val r = checker.evaluate(entry(inspection = web), device())
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, r.perBackend[BackendKind.GPU])
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.CPU])
        assertTrue(r.findings.any { it.severity == Severity.WARNING && it.message.contains("issue #13") })
        assertTrue(r.findings.any { it.severity == Severity.BLOCKER && it.message.startsWith("CPU:") })
    }

    @Test fun standardBuildUnchanged() {
        val r = checker.evaluate(entry(inspection = inspection().copy(webArtisanBuild = false)), device())
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.GPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.CPU])
    }
}
