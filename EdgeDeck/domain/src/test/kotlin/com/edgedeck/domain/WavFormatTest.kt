package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WavFormatTest {

    private fun ok(bytes: ByteArray) = (WavFormat.parse(bytes) as WavFormat.ParseResult.Ok).header

    @Test fun writtenHeaderRoundTrips() {
        val header = WavFormat.pcm16Header(dataBytes = 32_000)
        assertEquals(WavFormat.CANONICAL_HEADER_BYTES, header.size)
        val h = ok(header)
        assertEquals(WavFormat.PCM_FORMAT, h.audioFormat)
        assertEquals(1, h.channels)
        assertEquals(16_000, h.sampleRate)
        assertEquals(32_000, h.byteRate)
        assertEquals(2, h.blockAlign)
        assertEquals(16, h.bitsPerSample)
        assertEquals(44L, h.dataOffset)
        assertEquals(32_000L, h.dataSize)
        assertEquals(1000L, h.durationMs)
        assertTrue(WavFormat.problems(h).isEmpty())
        assertNull(WavFormat.validatePcm16Mono(header))
    }

    @Test fun reportsWrongFormat() {
        val stereo44k = ok(WavFormat.pcm16Header(sampleRate = 44_100, dataBytes = 400, channels = 2))
        val problems = WavFormat.problems(stereo44k)
        assertTrue(problems.any { it.contains("2 channels") })
        assertTrue(problems.any { it.contains("44100 Hz") })
        assertTrue(WavFormat.problems(stereo44k, sampleRate = 44_100).single().contains("channels"))
        assertTrue(WavFormat.validatePcm16Mono(WavFormat.pcm16Header(dataBytes = 0))!!.contains("empty"))
        val float = WavFormat.pcm16Header(dataBytes = 100).also { it[20] = 3 }
        assertTrue(WavFormat.validatePcm16Mono(float)!!.contains("expected PCM"))
    }

    @Test fun skipsUnknownChunksIncludingOddSizes() {
        val base = WavFormat.pcm16Header(dataBytes = 64)
        // RIFF/WAVE + fmt (36 bytes) + LIST chunk with 3-byte (odd, padded) body + data header.
        val list = byteArrayOf('L'.code.toByte(), 'I'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte(), 3, 0, 0, 0, 1, 2, 3, 0)
        val bytes = base.copyOfRange(0, 36) + list + base.copyOfRange(36, 44)
        val h = ok(bytes)
        assertEquals(56L, h.dataOffset)
        assertEquals(64L, h.dataSize)
    }

    @Test fun rejectsNonWav() {
        assertTrue(WavFormat.parse(ByteArray(4)) is WavFormat.ParseResult.Invalid)
        assertTrue(WavFormat.parse("RIFF\u0000\u0000\u0000\u0000AVI ".toByteArray()) is WavFormat.ParseResult.Invalid)
        assertTrue(WavFormat.parse("OggS0000000000000000".toByteArray()) is WavFormat.ParseResult.Invalid)
        val noData = WavFormat.pcm16Header(dataBytes = 10).copyOfRange(0, 36)
        assertEquals("No data chunk found.", (WavFormat.parse(noData) as WavFormat.ParseResult.Invalid).reason)
        val truncatedFmt = WavFormat.pcm16Header(dataBytes = 10).copyOfRange(0, 24)
        assertTrue(WavFormat.parse(truncatedFmt) is WavFormat.ParseResult.Invalid)
    }
}
