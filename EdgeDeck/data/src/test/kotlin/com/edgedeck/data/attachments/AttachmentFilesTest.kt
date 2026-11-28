package com.edgedeck.data.attachments

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AttachmentFilesTest {

    @Test fun smallImagesKeepTheirSize() {
        assertEquals(PixelSize(1536, 1000), scaledSize(1536, 1000))
        assertEquals(PixelSize(640, 480), scaledSize(640, 480))
        assertEquals(PixelSize(1, 1), scaledSize(1, 1))
    }

    @Test fun landscapeIsScaledToTheLongEdge() {
        // 4000x3000 -> 1536x1152 (exact 0.384 scale)
        assertEquals(PixelSize(1536, 1152), scaledSize(4000, 3000))
    }

    @Test fun portraitIsScaledToTheLongEdge() {
        // 3024x4032 (phone portrait) -> 1152x1536
        assertEquals(PixelSize(1152, 1536), scaledSize(3024, 4032))
    }

    @Test fun squareAndExtremeAspect() {
        assertEquals(PixelSize(1536, 1536), scaledSize(5000, 5000))
        // Very thin panorama: short edge never rounds to 0.
        assertEquals(PixelSize(1536, 1), scaledSize(20000, 3))
    }

    @Test fun customLimit() {
        assertEquals(PixelSize(100, 50), scaledSize(1000, 500, maxLongEdge = 100))
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroSizeIsRejected() {
        scaledSize(0, 100)
    }

    @Test fun wavHeaderIsCanonicalPcm16Mono16k() {
        val dataBytes = 32_000 // one second
        val h = wavHeader(dataBytes)
        assertEquals(44, h.size)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(h, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + dataBytes, b.getInt(4))
        assertEquals("WAVE", String(h, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(h, 12, 4, Charsets.US_ASCII))
        assertEquals(16, b.getInt(16))
        assertEquals(1.toShort(), b.getShort(20))          // PCM
        assertEquals(1.toShort(), b.getShort(22))          // mono
        assertEquals(16_000, b.getInt(24))                 // sample rate
        assertEquals(32_000, b.getInt(28))                 // byte rate
        assertEquals(2.toShort(), b.getShort(32))          // block align
        assertEquals(16.toShort(), b.getShort(34))         // bits per sample
        assertEquals("data", String(h, 36, 4, Charsets.US_ASCII))
        assertEquals(dataBytes, b.getInt(40))
    }

    @Test fun wavHeaderForEmptyAndStereo() {
        val empty = ByteBuffer.wrap(wavHeader(0)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36, empty.getInt(4))
        assertEquals(0, empty.getInt(40))
        val stereo = ByteBuffer.wrap(wavHeader(400, sampleRate = 48_000, channels = 2)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(192_000, stereo.getInt(28))
        assertEquals(4.toShort(), stereo.getShort(32))
    }

    @Test fun pcmIsLittleEndian() {
        val bytes = pcm16ToLittleEndian(shortArrayOf(0x0102, -1, Short.MIN_VALUE))
        assertArrayEquals(byteArrayOf(0x02, 0x01, -1, -1, 0x00, 0x80.toByte()), bytes)
        assertArrayEquals(byteArrayOf(0x02, 0x01), pcm16ToLittleEndian(shortArrayOf(0x0102, 7), count = 1))
    }

    @Test fun duration() {
        assertEquals(1000L, pcmDurationMs(16_000))
        assertEquals(30_000L, pcmDurationMs(480_000))
        assertEquals(0L, pcmDurationMs(0))
    }

    @Test fun orphansAreUnreferencedAndOlderThanTheCutoff() {
        val files = listOf(
            StoredFile("/a/old-unref.jpg", 10),
            StoredFile("/a/old-ref.jpg", 10),
            StoredFile("/a/new-unref.wav", 500),
        )
        val orphans = orphanedFiles(files, referencedPaths = setOf("/a/old-ref.jpg"), olderThanEpochMs = 100)
        assertEquals(listOf("/a/old-unref.jpg"), orphans.map { it.path })
    }
}
