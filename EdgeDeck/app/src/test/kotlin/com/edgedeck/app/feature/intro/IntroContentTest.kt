package com.edgedeck.app.feature.intro

import org.junit.Assert.assertTrue
import org.junit.Test

class IntroContentTest {
    private val text = IntroContent.pages.joinToString("\n") { (listOf(it.title, it.lead) + it.points).joinToString("\n") }

    @Test fun everyPageHasContent() {
        assertTrue(IntroContent.pages.size >= 6)
        IntroContent.pages.forEach { p ->
            assertTrue(p.title.isNotBlank() && p.lead.isNotBlank() && p.points.isNotEmpty())
            p.points.forEach { assertTrue(it.isNotBlank()) }
        }
    }

    @Test fun coversTheRequestedTopics() {
        listOf("Library", "Hugging Face", "Load", "CPU", "GPU", "NPU", "Chat", "Photo", "Camera", "Mic", "Live", "Settings → About")
            .forEach { assertTrue("missing topic: $it", text.contains(it)) }
    }

    @Test fun makesNoClaimsThatDontExist() {
        // EdgeDeck ships no model and never falls back silently; the guide must not suggest otherwise.
        assertTrue(text.contains("ships no model"))
        assertTrue(text.contains("never switches backends"))
    }
}
