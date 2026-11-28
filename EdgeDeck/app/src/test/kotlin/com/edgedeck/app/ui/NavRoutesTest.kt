package com.edgedeck.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavRoutesTest {
    @Test fun chatRoutesMapToChatTab() {
        assertEquals("chat", tabRouteFor("chat"))
        assertEquals("chat", tabRouteFor("chat/{conversationId}"))
        assertEquals("home", tabRouteFor("home"))
        assertNull(tabRouteFor(null))
        assertEquals("chat/abc", Routes.chat("abc"))
    }
}
