package com.edgedeck.app.feature.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceSplitterTest {

    @Test fun emitsSentencesAsTokensArrive() {
        val s = SentenceSplitter()
        assertEquals(emptyList<String>(), s.add("Hel"))
        assertEquals(emptyList<String>(), s.add("lo."))
        assertEquals(listOf("Hello."), s.add(" Wor"))
        assertEquals(emptyList<String>(), s.add("ld!"))
        assertEquals("World!", s.flush())
        assertNull(s.flush())
    }

    @Test fun severalSentencesInOneToken() {
        val s = SentenceSplitter()
        assertEquals(listOf("Hello there.", "How are you?"), s.add("Hello there. How are you? I"))
        assertEquals("I", s.flush())
    }

    @Test fun decimalsAndAbbreviationsDoNotSplit() {
        val s = SentenceSplitter()
        assertEquals(listOf("Pi is 3.14 today."), s.add("Pi is 3.14 today. "))
        assertEquals(listOf("Use a tool, e.g. a fork."), s.add("Use a tool, e.g. a fork. "))
        assertEquals(listOf("Made in the U.S. by Dr. Smith."), s.add("Made in the U.S. by Dr. Smith. "))
    }

    @Test fun lineBreaksEndAPiece() {
        val s = SentenceSplitter()
        assertEquals(listOf("Line one"), s.add("Line one\nLine two"))
        assertEquals("Line two", s.flush())
    }

    @Test fun closingQuotesStayWithTheSentence() {
        val s = SentenceSplitter()
        assertEquals(listOf("He said \"hi.\""), s.add("He said \"hi.\" Then"))
    }

    @Test fun markdownMarkersAreNotSpoken() {
        val s = SentenceSplitter()
        assertEquals(listOf("Bold text."), s.add("**Bold** text. "))
        assertEquals(listOf("item one"), s.add("- item one\n"))
        assertEquals(listOf("Title"), s.add("## Title\n"))
    }

    @Test fun piecesWithoutWordsAreDropped() {
        val s = SentenceSplitter()
        assertEquals(emptyList<String>(), s.add("...\n"))
        s.add("**")
        assertNull(s.flush())
    }

    @Test fun longRunsWithoutPunctuationAreCut() {
        val s = SentenceSplitter(maxChars = 50)
        val words = (1..40).joinToString(" ") { "word$it" }
        val pieces = s.add(words)
        assertTrue(pieces.isNotEmpty())
        pieces.forEach { assertTrue(it.length <= 50) }
        val all = (pieces + listOfNotNull(s.flush())).joinToString(" ")
        assertEquals(words, all)
    }
}
