package com.edgedeck.data.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

/** Code scanning alert #4: network responses are read with a size limit. */
class BoundedReadTest {
    @Test fun readsUpToTheLimit() {
        val data = ByteArray(1000) { it.toByte() }
        assertArrayEquals(data, ByteArrayInputStream(data).readBounded(1000))
    }

    @Test fun refusesLargerBodies() {
        assertThrows(ResponseTooLargeException::class.java) { ByteArrayInputStream(ByteArray(1001)).readBounded(1000) }
    }
}
