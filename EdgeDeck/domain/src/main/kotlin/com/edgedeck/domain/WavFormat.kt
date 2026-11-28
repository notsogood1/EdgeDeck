package com.edgedeck.domain

/**
 * RIFF/WAVE header parsing, validation and writing. EdgeDeck records 16 kHz mono PCM16 WAV, which
 * LiteRT-LM decodes itself (Content.AudioFile / Content.AudioBytes). Pure Kotlin, no I/O.
 */
object WavFormat {
    const val PCM_FORMAT = 1
    const val EXTENSIBLE_FORMAT = 0xFFFE
    const val EDGEDECK_SAMPLE_RATE = 16_000
    /** Canonical header size written by [pcm16Header]. */
    const val CANONICAL_HEADER_BYTES = 44

    data class Header(
        /** fmt chunk wFormatTag (1 = PCM; for WAVE_FORMAT_EXTENSIBLE, the sub-format's tag). */
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val byteRate: Int,
        val blockAlign: Int,
        val bitsPerSample: Int,
        /** Offset of the first PCM byte. */
        val dataOffset: Long,
        /** Declared data chunk size in bytes. */
        val dataSize: Long,
    ) {
        /** Duration from the declared data size; null when the format does not allow computing it. */
        val durationMs: Long?
            get() = if (blockAlign > 0 && sampleRate > 0) (dataSize / blockAlign) * 1000L / sampleRate else null
    }

    sealed interface ParseResult {
        data class Ok(val header: Header) : ParseResult
        data class Invalid(val reason: String) : ParseResult
    }

    /**
     * Parses the header from the first bytes of a file ([bytes] must include the `fmt ` chunk and the
     * `data` chunk header; 4 KB is plenty for normal files). Unknown chunks (LIST, fact...) are skipped.
     */
    fun parse(bytes: ByteArray): ParseResult {
        if (bytes.size < 12) return ParseResult.Invalid("File too short for a RIFF header (${bytes.size} bytes).")
        if (ascii(bytes, 0, 4) != "RIFF") return ParseResult.Invalid("Not a RIFF file.")
        if (ascii(bytes, 8, 4) != "WAVE") return ParseResult.Invalid("RIFF file is not WAVE.")
        var pos = 12
        var fmt: IntArray? = null // format, channels, rate, byteRate, blockAlign, bits
        while (pos + 8 <= bytes.size) {
            val id = ascii(bytes, pos, 4)
            val size = u32(bytes, pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    if (size < 16 || body + 16 > bytes.size) return ParseResult.Invalid("fmt chunk truncated.")
                    var format = u16(bytes, body)
                    if (format == EXTENSIBLE_FORMAT && size >= 40 && body + 26 <= bytes.size) {
                        // WAVEFORMATEXTENSIBLE: sub-format GUID starts at offset 24; its first 2 bytes are the tag.
                        format = u16(bytes, body + 24)
                    }
                    fmt = intArrayOf(
                        format,
                        u16(bytes, body + 2),
                        u32(bytes, body + 4).toInt(),
                        u32(bytes, body + 8).toInt(),
                        u16(bytes, body + 12),
                        u16(bytes, body + 14),
                    )
                }
                "data" -> {
                    val f = fmt ?: return ParseResult.Invalid("data chunk before fmt chunk.")
                    return ParseResult.Ok(Header(f[0], f[1], f[2], f[3], f[4], f[5], body.toLong(), size))
                }
            }
            // Chunks are word-aligned.
            val next = body.toLong() + size + (size and 1L)
            if (next > Int.MAX_VALUE) break
            pos = next.toInt()
        }
        return ParseResult.Invalid(if (fmt == null) "No fmt chunk found." else "No data chunk found.")
    }

    /**
     * Problems that make [header] differ from mono PCM16 at [sampleRate] (empty = valid). The byte
     * rate / block align are checked for consistency too.
     */
    fun problems(header: Header, sampleRate: Int = EDGEDECK_SAMPLE_RATE): List<String> = buildList {
        if (header.audioFormat != PCM_FORMAT) add("Audio format ${header.audioFormat}, expected PCM (1).")
        if (header.bitsPerSample != 16) add("${header.bitsPerSample} bits per sample, expected 16.")
        if (header.channels != 1) add("${header.channels} channels, expected mono.")
        if (header.sampleRate != sampleRate) add("Sample rate ${header.sampleRate} Hz, expected $sampleRate Hz.")
        val expectedAlign = header.channels * header.bitsPerSample / 8
        if (header.blockAlign != expectedAlign) add("Block align ${header.blockAlign}, expected $expectedAlign.")
        if (header.byteRate != header.sampleRate * expectedAlign) {
            add("Byte rate ${header.byteRate}, expected ${header.sampleRate * expectedAlign}.")
        }
        if (header.dataSize <= 0L) add("No audio samples (empty data chunk).")
    }

    /** Parses and checks in one step: null when [bytes] start a valid mono PCM16 WAV at [sampleRate], else the reason. */
    fun validatePcm16Mono(bytes: ByteArray, sampleRate: Int = EDGEDECK_SAMPLE_RATE): String? =
        when (val r = parse(bytes)) {
            is ParseResult.Invalid -> r.reason
            is ParseResult.Ok -> problems(r.header, sampleRate).takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

    /** Canonical 44-byte header for [dataBytes] of little-endian PCM16 at [sampleRate] / [channels]. */
    fun pcm16Header(sampleRate: Int = EDGEDECK_SAMPLE_RATE, dataBytes: Long, channels: Int = 1): ByteArray {
        require(sampleRate > 0 && channels > 0 && dataBytes >= 0 && dataBytes <= 0xFFFFFFFFL - 36) { "invalid WAV parameters" }
        val blockAlign = channels * 2
        val out = ByteArray(CANONICAL_HEADER_BYTES)
        putAscii(out, 0, "RIFF"); putU32(out, 4, 36 + dataBytes); putAscii(out, 8, "WAVE")
        putAscii(out, 12, "fmt "); putU32(out, 16, 16); putU16(out, 20, PCM_FORMAT); putU16(out, 22, channels)
        putU32(out, 24, sampleRate.toLong()); putU32(out, 28, sampleRate.toLong() * blockAlign)
        putU16(out, 32, blockAlign); putU16(out, 34, 16)
        putAscii(out, 36, "data"); putU32(out, 40, dataBytes)
        return out
    }

    private fun ascii(b: ByteArray, at: Int, n: Int): String =
        if (at + n > b.size) "" else String(b, at, n, Charsets.US_ASCII)

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, at: Int): Long =
        (u16(b, at).toLong()) or (u16(b, at + 2).toLong() shl 16)

    private fun putAscii(b: ByteArray, at: Int, s: String) = s.toByteArray(Charsets.US_ASCII).copyInto(b, at)
    private fun putU16(b: ByteArray, at: Int, v: Int) { b[at] = v.toByte(); b[at + 1] = (v shr 8).toByte() }
    private fun putU32(b: ByteArray, at: Int, v: Long) {
        for (k in 0 until 4) b[at + k] = (v shr (8 * k)).toByte()
    }
}
