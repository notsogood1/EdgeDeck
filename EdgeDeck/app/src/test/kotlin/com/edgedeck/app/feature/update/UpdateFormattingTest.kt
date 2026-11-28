package com.edgedeck.app.feature.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class UpdateFormattingTest {

    @Test fun rateLimitShowsResetTime() {
        val text = UpdateFormatting.problemText("Rate limited.", 1795849788L, null, ZoneOffset.UTC)
        assertEquals("Rate limited. Resets at 2026-11-28 07:09:48.", text)
        assertEquals("Rate limited. Retry after 60 s.", UpdateFormatting.problemText("Rate limited.", null, 60, ZoneOffset.UTC))
        assertEquals("Plain.", UpdateFormatting.problemText("Plain.", null, null))
    }

    @Test fun publishedDate() {
        assertEquals("2026-11-23", UpdateFormatting.publishedDate("2026-11-23T23:31:21Z"))
        assertNull(UpdateFormatting.publishedDate(null))
    }

    @Test fun debugPackageDetection() {
        assertTrue(UpdateFormatting.isDebugPackage("com.edgedeck.app.debug"))
        assertFalse(UpdateFormatting.isDebugPackage("com.edgedeck.app"))
        assertTrue(UpdateFormatting.debugBuildNotice("com.edgedeck.app.debug").contains("(com.edgedeck.app)"))
    }
}
