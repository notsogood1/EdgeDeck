package com.edgedeck.inference

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads the AOT build stamp of NPU-compiled models inside a `.litertlm` container, the same data
 * `litert-lm-peek` exposes through the container's TFLite sections:
 *
 *  - Container: magic `LITERTLM` (8 bytes), u32 major/minor/patch, u64 header-end offset at byte 24,
 *    header flatbuffer (`LiteRTLMMetaData`) from byte 32. Its `section_metadata.objects[]` give each
 *    section's `begin_offset`, `end_offset` and `data_type` (3 = TFLiteModel).
 *  - Each TFLite model (a flatbuffer at its section's begin offset) may carry a metadata entry named
 *    `LiteRtStamp` whose buffer is 250 bytes: SoC manufacturer as a C string at byte 0 and SoC model
 *    as a C string at byte 125 (e.g. "Google" / "Tensor_G5" in the official Tensor_G5 Gemma 4 bundle).
 *
 * Only reads what it needs with a [RandomAccessFile]; never loads model weights.
 */
object LiteRtLmBundleReader {

    data class BuildStamp(val socManufacturer: String, val socModel: String, val sectionIndex: Int)

    private val MAGIC = "LITERTLM".toByteArray(Charsets.US_ASCII)
    private const val HEADER_END_OFFSET_POS = 24L
    private const val HEADER_BEGIN = 32L
    private const val DATA_TYPE_TFLITE_MODEL = 3
    private const val STAMP_KEY = "LiteRtStamp"
    private const val STAMP_MODEL_OFFSET = 125

    /** Returns the first `LiteRtStamp` found in a TFLite section, or null if none / not a container. */
    fun readBuildStamp(file: File): BuildStamp? = try {
        RandomAccessFile(file, "r").use { raf -> read(Fb(raf)) }
    } catch (_: Exception) {
        null
    }

    private fun read(fb: Fb): BuildStamp? {
        val magic = fb.bytes(0, MAGIC.size)
        if (!magic.contentEquals(MAGIC)) return null
        val headerEnd = fb.u64(HEADER_END_OFFSET_POS)
        if (headerEnd <= HEADER_BEGIN || headerEnd > fb.length) return null

        // Header flatbuffer root: LiteRTLMMetaData { system_metadata: 4, section_metadata: 6 }
        val root = HEADER_BEGIN + fb.u32(HEADER_BEGIN)
        val sectionMetadata = fb.tableField(root, 6) ?: return null
        val objects = fb.vectorField(sectionMetadata, 4) ?: return null
        for (i in 0 until objects.count) {
            val obj = fb.vectorTable(objects, i)
            // SectionObject { items: 4, begin_offset: 6 (u64), end_offset: 8 (u64), data_type: 10 (u8) }
            val dataType = fb.scalarField(obj, 10, 1)?.toInt() ?: 0
            if (dataType != DATA_TYPE_TFLITE_MODEL) continue
            val begin = fb.scalarField(obj, 6, 8) ?: continue
            val end = fb.scalarField(obj, 8, 8) ?: continue
            if (begin < 0 || end <= begin || end > fb.length) continue
            stampInTflite(fb, begin, end)?.let { (maker, model) -> return BuildStamp(maker, model, i) }
        }
        return null
    }

    private fun stampInTflite(fb: Fb, base: Long, end: Long): Pair<String, String>? {
        // TFLite Model { buffers: 12, metadata: 16 }; Metadata { name: 4, buffer: 6 };
        // Buffer { data: 4, offset: 6 (u64), size: 8 (u64) } (offset is relative to the model start).
        val model = base + fb.u32(base)
        val metadata = fb.vectorField(model, 16) ?: return null
        val buffers = fb.vectorField(model, 12) ?: return null
        for (j in 0 until metadata.count) {
            val md = fb.vectorTable(metadata, j)
            if (fb.stringField(md, 4) != STAMP_KEY) continue
            val bufferIndex = fb.scalarField(md, 6, 4)?.toInt() ?: return null
            if (bufferIndex < 0 || bufferIndex >= buffers.count) return null
            val buf = fb.vectorTable(buffers, bufferIndex)
            val bytes = fb.vectorField(buf, 4)?.takeIf { it.count > 0 }?.let { fb.bytes(it.start, it.count) }
                ?: run {
                    val off = fb.scalarField(buf, 6, 8) ?: return null
                    val size = fb.scalarField(buf, 8, 8) ?: return null
                    if (off <= 0 || size <= 0 || size > 4096 || base + off + size > end) return null
                    fb.bytes(base + off, size.toInt())
                }
            return parseStamp(bytes)
        }
        return null
    }

    /** Parses the 250-byte stamp layout; null unless both fields are printable ASCII. */
    internal fun parseStamp(bytes: ByteArray): Pair<String, String>? {
        if (bytes.size <= STAMP_MODEL_OFFSET) return null
        val maker = cString(bytes, 0, STAMP_MODEL_OFFSET) ?: return null
        val model = cString(bytes, STAMP_MODEL_OFFSET, bytes.size) ?: return null
        return maker to model
    }

    private fun cString(bytes: ByteArray, from: Int, to: Int): String? {
        var end = from
        while (end < to && bytes[end] != 0.toByte()) end++
        if (end == from) return null
        val s = String(bytes, from, end - from, Charsets.US_ASCII)
        return s.takeIf { it.all { c -> c in ' '..'~' } }
    }

    /** Minimal little-endian flatbuffer reader over a file. Positions are absolute file offsets. */
    private class Fb(private val raf: RandomAccessFile) {
        val length: Long = raf.length()

        data class Vec(val start: Long, val count: Int)

        fun bytes(pos: Long, n: Int): ByteArray {
            require(pos >= 0 && n >= 0 && pos + n <= length) { "read out of range" }
            val out = ByteArray(n)
            raf.seek(pos)
            raf.readFully(out)
            return out
        }

        private fun le(pos: Long, n: Int): Long {
            val b = bytes(pos, n)
            var v = 0L
            for (k in n - 1 downTo 0) v = (v shl 8) or (b[k].toLong() and 0xFF)
            return v
        }

        fun u32(pos: Long): Long = le(pos, 4)
        fun u64(pos: Long): Long = le(pos, 8)
        private fun i32(pos: Long): Long = le(pos, 4).toInt().toLong()
        private fun u16(pos: Long): Int = le(pos, 2).toInt()

        /** Absolute position of a field inside [table], or null when absent. */
        private fun fieldPos(table: Long, voffset: Int): Long? {
            val vtable = table - i32(table)
            val vtableSize = u16(vtable)
            if (voffset >= vtableSize) return null
            val rel = u16(vtable + voffset)
            return if (rel == 0) null else table + rel
        }

        fun scalarField(table: Long, voffset: Int, size: Int): Long? = fieldPos(table, voffset)?.let { le(it, size) }

        fun tableField(table: Long, voffset: Int): Long? = fieldPos(table, voffset)?.let { it + u32(it) }

        fun vectorField(table: Long, voffset: Int): Vec? = fieldPos(table, voffset)?.let { p ->
            val v = p + u32(p)
            Vec(v + 4, u32(v).toInt())
        }

        fun vectorTable(vec: Vec, index: Int): Long {
            val slot = vec.start + 4L * index
            return slot + u32(slot)
        }

        fun stringField(table: Long, voffset: Int): String? = vectorField(table, voffset)?.let {
            String(bytes(it.start, it.count), Charsets.UTF_8)
        }
    }

    private val TENSOR_FILE_SOC = Regex("""(?i)_Google_Tensor_G(\d+)(?=[._]|$)""")
    private val QUALCOMM_FILE_SOC = Regex("""(?i)_(?:Qualcomm_)?(SM|QCS)(\d{4})(?=[._]|$)""")

    /**
     * Filename fallback (the caller marks it [com.edgedeck.domain.NpuSocSource.FILE_NAME_FALLBACK]):
     * `..._Google_Tensor_G5.litertlm` -> ("Google", "Tensor_G5"); `..._sm8750.litertlm`,
     * `..._SM8750...`, `..._Qualcomm_SM8850...` -> ("Qualcomm", "SM8750"/"SM8850");
     * `..._Qualcomm_QCS8275.litertlm` -> ("Qualcomm", "QCS8275").
     */
    fun socFromFileName(name: String): Pair<String, String>? {
        TENSOR_FILE_SOC.find(name)?.let { return "Google" to "Tensor_G${it.groupValues[1]}" }
        QUALCOMM_FILE_SOC.find(name)?.let { return "Qualcomm" to it.groupValues[1].uppercase() + it.groupValues[2] }
        return null
    }
}
