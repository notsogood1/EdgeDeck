package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentRulesTest {
    private fun att(kind: AttachmentKind, mime: String, id: String = mime) = Attachment(id, kind, "/f/$id", mime, 1)
    private fun image(id: String = "i") = att(AttachmentKind.IMAGE, "image/jpeg", id)
    private val audio = att(AttachmentKind.AUDIO, "audio/wav")

    @Test fun mimeTypes() {
        assertEquals(AttachmentKind.IMAGE, AttachmentRules.kindForMime("image/jpeg"))
        assertEquals(AttachmentKind.IMAGE, AttachmentRules.kindForMime("IMAGE/PNG"))
        assertEquals(AttachmentKind.IMAGE, AttachmentRules.kindForMime("image/webp"))
        assertEquals(AttachmentKind.AUDIO, AttachmentRules.kindForMime("audio/wav; codecs=1"))
        assertNull(AttachmentRules.kindForMime("image/gif"))
        assertNull(AttachmentRules.kindForMime("audio/mpeg"))
        assertFalse(AttachmentRules.isAllowedMime("application/pdf"))
    }

    @Test fun imageLimitFollowsMaxNumImages() {
        assertTrue(AttachmentRules.canAdd(listOf(image("a")), AttachmentKind.IMAGE, 2))
        assertFalse(AttachmentRules.canAdd(listOf(image("a"), image("b")), AttachmentKind.IMAGE, 2))
        assertTrue(AttachmentRules.canAdd(listOf(image("a"), image("b")), AttachmentKind.AUDIO, 2))
        assertFalse(AttachmentRules.canAdd(emptyList(), AttachmentKind.IMAGE, 0))
        val v = AttachmentRules.violations(listOf(image("a"), image("b"), image("c")), maxNumImages = 2)
        assertEquals(listOf("3 images attached; at most 2 per message."), v)
    }

    @Test fun mimeAndKindViolations() {
        assertTrue(AttachmentRules.violations(listOf(image(), audio), 4).isEmpty())
        val gif = AttachmentRules.violations(listOf(att(AttachmentKind.IMAGE, "image/gif")), 4)
        assertTrue(gif.single().startsWith("Unsupported file type image/gif"))
        val mismatch = AttachmentRules.violations(listOf(att(AttachmentKind.AUDIO, "image/png")), 4)
        assertTrue(mismatch.single().contains("does not match"))
    }

    @Test fun modalityViolations() {
        val textOnly = ModalitySupport(false, false, "no vision encoder", "no audio encoder")
        val v = AttachmentRules.violations(listOf(image(), audio), 4, textOnly)
        assertEquals(2, v.size)
        assertTrue(v[0].contains("does not accept images (no vision encoder)"))
        assertTrue(v[1].contains("does not accept audio"))
        val both = ModalitySupport(true, true, "", "")
        assertTrue(AttachmentRules.violations(listOf(image(), audio), 4, both).isEmpty())
    }
}
