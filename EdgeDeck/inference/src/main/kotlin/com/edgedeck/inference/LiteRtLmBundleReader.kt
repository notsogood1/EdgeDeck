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
 * It also lists the sections themselves ([readSections] / [readSectionModelTypes]): each section object
 * carries `items` (KeyValuePairs) whose `model_type` string names the section, e.g.
 * `tf_lite_vision_encoder` or `tf_lite_audio_encoder_hw` in multimodal bundles.
 *
 * Only reads what it needs with a [RandomAccessFile]; never loads model weights.
 */
object LiteRtLmBundleReader {

    data class BuildStamp(val socManufacturer: String, val socModel: String, val sectionIndex: Int)

    private val MAGIC = "LITERTLM".toByteArray(Charsets.US_ASCII)
    private const val DISPATCH_OP = "DISPATCH_OP"
    /** Upper bound for a LiteRtStamp buffer (the format is 250 bytes). */
    internal const val MAX_STAMP_BYTES = 4096
    /** Upper bound for any flatbuffer string EdgeDeck reads (section types, metadata keys, signature names). */
    internal const val MAX_STRING_BYTES = 4096
    private const val HEADER_END_OFFSET_POS = 24L
    private const val HEADER_BEGIN = 32L
    private const val DATA_TYPE_TFLITE_MODEL = 3
    private const val STAMP_KEY = "LiteRtStamp"
    private const val STAMP_MODEL_OFFSET = 125
    private const val MODEL_TYPE_KEY = "model_type"
    private const val VDATA_STRING_VALUE = 9

    /**
     * One entry of the container's `section_metadata.objects[]`.
     * [modelType] is the string value of the section's `model_type` item (e.g. `tf_lite_prefill_decode`,
     * `tf_lite_vision_encoder`, `tf_lite_audio_encoder_hw`), null when the section has none.
     */
    data class Section(
        val index: Int,
        val modelType: String?,
        val dataType: Int,
        val beginOffset: Long,
        val endOffset: Long,
    )

    /** Returns the first `LiteRtStamp` found in a TFLite section, or null if none / not a container. */
    fun readBuildStamp(file: File): BuildStamp? = try {
        RandomAccessFile(file, "r").use { raf ->
            val fb = Fb(raf)
            sections(fb)?.firstNotNullOfOrNull { s ->
                if (s.dataType != DATA_TYPE_TFLITE_MODEL) return@firstNotNullOfOrNull null
                if (s.beginOffset < 0 || s.endOffset <= s.beginOffset || s.endOffset > fb.length) return@firstNotNullOfOrNull null
                stampInTflite(fb, s.beginOffset, s.endOffset)?.let { (maker, model) -> BuildStamp(maker, model, s.index) }
            }
        }
    } catch (_: Exception) {
        null
    }

    /** All sections listed in the container header, or null if the file is not a readable container. */
    fun readSections(file: File): List<Section>? = try {
        RandomAccessFile(file, "r").use { raf -> sections(Fb(raf)) }
    } catch (_: Exception) {
        null
    }

    /**
     * The `model_type` string of every section in header order (sections without one are skipped),
     * as `litert-lm-peek` prints them; null if the file is not a readable container.
     */
    fun readSectionModelTypes(file: File): List<String>? = readSections(file)?.mapNotNull { it.modelType }

    /**
     * KV-cache precision of an LLM bundle, read from the first TFLite section that has KV-cache inputs
     * (normally `tf_lite_prefill_decode`): the element types of every signature input named `kv_cache_k_*` /
     * `kv_cache_v_*`, and the cache lengths (dimension 2 of those tensors). This is fixed when the model is
     * converted; LiteRT-LM 0.20.0 has no runtime option to change it.
     */
    data class KvCacheInfo(
        val elementTypes: Map<String, Int>,
        val cacheLengths: List<Int>,
        val sectionIndex: Int,
        /** True when a kv_cache tensor's shape_signature has a dynamic (-1) cache dimension (dynamic-context export). */
        val dynamic: Boolean = false,
    ) {
        /** e.g. "INT8", or "INT8 / FLOAT16" when signatures differ. */
        val summary: String get() = elementTypes.entries.sortedByDescending { it.value }.joinToString(" / ") { it.key }
    }

    fun readKvCacheInfo(file: File): KvCacheInfo? = try {
        RandomAccessFile(file, "r").use { raf ->
            val fb = Fb(raf)
            sections(fb)?.firstNotNullOfOrNull { s ->
                if (s.dataType != DATA_TYPE_TFLITE_MODEL) return@firstNotNullOfOrNull null
                if (s.beginOffset < 0 || s.endOffset <= s.beginOffset || s.endOffset > fb.length) return@firstNotNullOfOrNull null
                kvInTflite(fb, s.beginOffset)?.let { r -> KvCacheInfo(r.types, r.lengths, s.index, r.dynamic) }
            }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * `model_type` of every TFLite section whose operator codes include the LiteRT `DISPATCH_OP` custom op, i.e. the
     * sections AOT-compiled for an NPU. In the official Gemma 4 E2B Tensor_G5 bundle: `tf_lite_prefill_decode`,
     * `tf_lite_mtp_drafter`, `tf_lite_vision_encoder`, `tf_lite_audio_encoder_hw`, `tf_lite_audio_adapter`
     * (the embedders, aux models and vision adapter are plain TFLite). Null if the file is not a container.
     */
    fun readNpuCompiledSections(file: File): List<String>? = try {
        RandomAccessFile(file, "r").use { raf ->
            val fb = Fb(raf)
            sections(fb)?.filter { s ->
                s.dataType == DATA_TYPE_TFLITE_MODEL && s.beginOffset >= 0 && s.endOffset > s.beginOffset &&
                    s.endOffset <= fb.length && hasDispatchOp(fb, s.beginOffset)
            }?.map { it.modelType ?: "section ${it.index}" }
        }
    } catch (_: Exception) {
        null
    }

    private fun hasDispatchOp(fb: Fb, base: Long): Boolean {
        // Model { operator_codes: 6 }; OperatorCode { custom_code: 6 }.
        val model = base + fb.u32(base)
        val codes = fb.vectorField(model, 6) ?: return false
        if (codes.count > 10_000) return false
        return (0 until codes.count).any { i -> fb.stringField(fb.vectorTable(codes, i), 6) == DISPATCH_OP }
    }

    /** TFLite TensorType enum values -> names (tflite schema). */
    internal fun tensorTypeName(type: Int): String = when (type) {
        0 -> "FLOAT32"; 1 -> "FLOAT16"; 2 -> "INT32"; 3 -> "UINT8"; 4 -> "INT64"; 6 -> "BOOL"; 7 -> "INT16"
        9 -> "INT8"; 10 -> "FLOAT64"; 15 -> "UINT32"; 16 -> "UINT16"; 17 -> "INT4"; 18 -> "BFLOAT16"
        else -> "TYPE_$type"
    }

    private class KvScan(val types: Map<String, Int>, val lengths: List<Int>, val dynamic: Boolean)

    private fun kvInTflite(fb: Fb, base: Long): KvScan? {
        // Model { subgraphs: 8, signature_defs: 18 }; SignatureDef { inputs: 4, signature_key: 8, subgraph_index: 12 };
        // TensorMap { name: 4, tensor_index: 6 }; SubGraph { tensors: 4 }; Tensor { shape: 4, type: 6 (u8) }.
        val model = base + fb.u32(base)
        val sigs = fb.vectorField(model, 18) ?: return null
        val subgraphs = fb.vectorField(model, 8) ?: return null
        val types = linkedMapOf<String, Int>()
        val lengths = sortedSetOf<Int>()
        var dynamic = false
        for (i in 0 until sigs.count) {
            val sig = fb.vectorTable(sigs, i)
            val sgIndex = fb.scalarField(sig, 12, 4)?.toInt() ?: 0
            if (sgIndex < 0 || sgIndex >= subgraphs.count) continue
            val tensors = fb.vectorField(fb.vectorTable(subgraphs, sgIndex), 4) ?: continue
            val inputs = fb.vectorField(sig, 4) ?: continue
            for (j in 0 until inputs.count) {
                val tm = fb.vectorTable(inputs, j)
                val name = fb.stringField(tm, 4) ?: continue
                if (!name.startsWith("kv_cache_k_") && !name.startsWith("kv_cache_v_")) continue
                val ti = fb.scalarField(tm, 6, 4)?.toInt() ?: continue
                if (ti < 0 || ti >= tensors.count) continue
                val tensor = fb.vectorTable(tensors, ti)
                val type = tensorTypeName(fb.scalarField(tensor, 6, 1)?.toInt() ?: 0)
                types[type] = (types[type] ?: 0) + 1
                // Tensor.shape_signature (voffset 18) carries -1 for dynamic dimensions; shape (4) the static extent.
                val sigDim = fb.vectorField(tensor, 18)?.takeIf { it.count >= 3 }?.let { fb.u32(it.start + 4L * 2).toInt() }
                if (sigDim != null && sigDim < 0) {
                    dynamic = true
                } else {
                    fb.vectorField(tensor, 4)?.takeIf { it.count >= 3 }?.let { shape ->
                        val len = fb.u32(shape.start + 4L * 2).toInt()
                        if (len > 0) lengths += len
                    }
                }
            }
        }
        return if (types.isEmpty()) null else KvScan(types, lengths.toList(), dynamic)
    }

    private fun sections(fb: Fb): List<Section>? {
        val magic = fb.bytes(0, MAGIC.size)
        if (!magic.contentEquals(MAGIC)) return null
        val headerEnd = fb.u64(HEADER_END_OFFSET_POS)
        if (headerEnd <= HEADER_BEGIN || headerEnd > fb.length) return null

        // Header flatbuffer root: LiteRTLMMetaData { system_metadata: 4, section_metadata: 6 }
        val root = HEADER_BEGIN + fb.u32(HEADER_BEGIN)
        val sectionMetadata = fb.tableField(root, 6) ?: return null
        val objects = fb.vectorField(sectionMetadata, 4) ?: return null
        return (0 until objects.count).map { i ->
            val obj = fb.vectorTable(objects, i)
            // SectionObject { items: 4, begin_offset: 6 (u64), end_offset: 8 (u64), data_type: 10 (u8) }
            Section(
                index = i,
                modelType = modelTypeOf(fb, obj),
                dataType = fb.scalarField(obj, 10, 1)?.toInt() ?: 0,
                beginOffset = fb.scalarField(obj, 6, 8) ?: -1L,
                endOffset = fb.scalarField(obj, 8, 8) ?: -1L,
            )
        }
    }

    /**
     * KeyValuePair { key: 4 (string), value_type: 6 (u8, VData union tag), value: 8 (table) };
     * VData.StringValue = 9, StringValue { value: 4 (string) }.
     */
    private fun modelTypeOf(fb: Fb, section: Long): String? {
        val items = fb.vectorField(section, 4) ?: return null
        for (k in 0 until items.count) {
            val kv = fb.vectorTable(items, k)
            if (fb.stringField(kv, 4) != MODEL_TYPE_KEY) continue
            if (fb.scalarField(kv, 6, 1)?.toInt() != VDATA_STRING_VALUE) return null
            val value = fb.tableField(kv, 8) ?: return null
            return fb.stringField(value, 4)?.takeIf { it.isNotBlank() }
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
            // Both stamp forms are capped: the stamp is 250 bytes, and an untrusted file must not make the reader
            // allocate an arbitrary amount (code scanning alert #2, CWE-770).
            val inline = fb.vectorField(buf, 4)?.takeIf { it.count > 0 }
            if (inline != null && inline.count > MAX_STAMP_BYTES) return null
            val bytes = inline?.let { fb.bytes(it.start, it.count) }
                ?: run {
                    val off = fb.scalarField(buf, 6, 8) ?: return null
                    val size = fb.scalarField(buf, 8, 8) ?: return null
                    if (off <= 0 || size <= 0 || size > MAX_STAMP_BYTES || base + off + size > end) return null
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

        /** Strings in the files EdgeDeck reads are short names; anything longer than [MAX_STRING_BYTES] is ignored. */
        fun stringField(table: Long, voffset: Int): String? = vectorField(table, voffset)?.let {
            if (it.count > MAX_STRING_BYTES) null else String(bytes(it.start, it.count), Charsets.UTF_8)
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
