package com.edgedeck.data.library

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Code scanning alert #1: an import never exceeds the declared size or fills the volume. */
class ImportLimitsTest {
    private val gib = 1L shl 30

    @Test fun streamLongerThanDeclaredSizeStops() {
        val err = ImportLimits.check(afterWrite = 101, declared = 100, nextSpaceCheckAt = Long.MAX_VALUE) { gib }
        assertTrue(err!!.contains("more data than its reported size"))
        assertNull(ImportLimits.check(100, 100, Long.MAX_VALUE) { gib })
    }

    @Test fun unknownSizeStopsBeforeStorageIsFull() {
        // Unknown size, check due, only 100 MiB free: the next 64 MiB step would leave less than the 64 MiB reserve.
        val err = ImportLimits.check(afterWrite = 5 * gib, declared = null, nextSpaceCheckAt = 5 * gib) { 100L shl 20 }
        assertTrue(err!!.contains("storage is almost full"))
        assertNull(ImportLimits.check(5 * gib, null, 5 * gib) { 10 * gib })
        // Not due yet: free space isn't read.
        assertNull(ImportLimits.check(1, null, 64L shl 20) { error("must not be called") })
    }
}
