package com.edgedeck.app.crash

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedTraceTest {
    @Test fun shortTraceIsReturnedWhole() {
        val source = "ANR trace".toByteArray()

        val result = readBoundedTrace(ByteArrayInputStream(source), maxBytes = 32)

        assertArrayEquals(source, result.bytes)
        assertFalse(result.truncated)
    }

    @Test fun oversizedTraceIsCappedAndMarkedTruncated() {
        val source = ByteArray(100) { it.toByte() }
        val input = ByteArrayInputStream(source)

        val result = readBoundedTrace(input, maxBytes = 12)

        assertArrayEquals(source.copyOf(12), result.bytes)
        assertTrue(result.truncated)
        // The helper reads at most one byte beyond the returned cap to detect truncation.
        assertEquals(source.size - 13, input.available())
    }

    @Test fun exactLimitIsNotMarkedTruncated() {
        val source = ByteArray(12) { it.toByte() }

        val result = readBoundedTrace(ByteArrayInputStream(source), maxBytes = source.size)

        assertArrayEquals(source, result.bytes)
        assertFalse(result.truncated)
    }
}
