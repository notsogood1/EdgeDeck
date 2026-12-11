package com.edgedeck.inference

import android.os.Process
import android.util.Log
import com.edgedeck.domain.SocVendor
import java.io.File

/**
 * Order of engine configurations tried when an NPU load fails. The main backend (the text decoder) always stays
 * on the NPU — EdgeDeck never moves a load to another main backend. Only the vision/audio encoders change:
 *  1. as configured in Settings,
 *  2. encoders on LiteRT-LM's defaults (vision GPU, audio CPU — what Google's AI Edge Gallery passes),
 *  3. text only (no encoders).
 * Duplicates are dropped; a text-only plan is tried once.
 */
object NpuLoadLadder {
    fun attempts(configured: EncoderPlan): List<EncoderPlan> {
        if (!configured.hasEncoders) return listOf(configured)
        val defaults = EncoderPlan(
            visionBackend = configured.visionBackend?.let { EncoderPlanner.VISION_DEFAULT },
            audioBackend = configured.audioBackend?.let { EncoderPlanner.AUDIO_DEFAULT },
            maxNumImages = configured.maxNumImages,
            note = configured.note,
        )
        val textOnly = EncoderPlan.NONE
        return listOf(configured, defaults, textOnly).distinctBy { Triple(it.visionBackend, it.audioBackend, it.maxNumImages) }
    }

    fun label(plan: EncoderPlan): String = when {
        !plan.hasEncoders -> "text only (no vision/audio encoder)"
        else -> listOfNotNull(
            plan.visionBackend?.let { "vision encoder $it" },
            plan.audioBackend?.let { "audio encoder $it" },
        ).joinToString(", ")
    }

    /** Structured, user-visible record of what changed after the configured NPU load failed. */
    fun fallback(configured: EncoderPlan, loaded: EncoderPlan, failures: List<Pair<EncoderPlan, String>>): com.edgedeck.domain.EncoderFallback {
        val visionOff = configured.visionBackend != null && loaded.visionBackend == null
        val audioOff = configured.audioBackend != null && loaded.audioBackend == null
        val changes = buildList {
            when {
                visionOff && audioOff -> add("Images and audio off, text only")
                visionOff -> add(if (loaded.audioBackend == null) "Images off, text only" else "Images off")
                audioOff -> add(if (loaded.visionBackend == null) "Audio off, text only" else "Audio off")
            }
            if (!visionOff && loaded.visionBackend != configured.visionBackend && loaded.visionBackend != null) {
                add("Vision moved to ${loaded.visionBackend}")
            }
            if (!audioOff && loaded.audioBackend != configured.audioBackend && loaded.audioBackend != null) {
                add("Audio moved to ${loaded.audioBackend}")
            }
            if (isEmpty()) add("Encoders changed")
        }
        return com.edgedeck.domain.EncoderFallback(
            changes = changes,
            originalError = failures.first().second,
            attempts = failures.map { (p, e) -> label(p) to e },
            textOnly = !loaded.hasEncoders,
            visionOff = visionOff,
            audioOff = audioOff,
        )
    }

    /** Ready-state note after an earlier configuration failed. */
    fun recoveredNote(failures: List<Pair<EncoderPlan, String>>, loaded: EncoderPlan): String = buildString {
        append("The text decoder loaded on the NPU with ").append(label(loaded)).append(" after ")
        append(if (failures.size == 1) "this configuration failed: " else "these configurations failed: ")
        append(failures.joinToString("; ") { (p, e) -> "${label(p)} → ${e.take(MAX_ERROR)}" })
        append('.')
        if (!loaded.hasEncoders) append(" Image and audio input are off for this load.")
    }

    /** Failed-state message when every configuration failed. */
    fun failedMessage(failures: List<Pair<EncoderPlan, String>>): String =
        if (failures.size == 1) {
            failures.single().second
        } else buildString {
            append("NPU initialization failed in all ").append(failures.size)
            append(" configurations tried (text decoder on the NPU in each):")
            failures.forEachIndexed { i, (p, e) -> append("\n").append(i + 1).append(") ").append(label(p)).append(": ").append(e) }
        }

    private const val MAX_ERROR = 400
}

/**
 * On-device facts for an NPU load failure, so a report from the phone carries the real native error:
 * which Google Tensor vendor libraries exist and can be loaded by this app, and the app's own log lines from
 * LiteRT / the dispatch library for the failed load. Reads only this process's log (no permission needed).
 */
internal object NpuDiagnostics {
    private const val TAG = "EdgeDeckNpuDiag"

    /** Vendor libraries of the Google Tensor TPU stack; the last two are declared by Google's AI Edge Gallery. */
    val TENSOR_VENDOR_LIBS = listOf("edgetpu_litert", "edgetpu_util", "edgetpu_tachyon.google", "edgetpu_client.google")

    private val LOG_KEYS = listOf(
        "litert", "tflite", "edgetpu", "dispatch", "npu", "tachyon", "southbound", "darwinn",
        "compiled_model", "tensorbuffer", "tensor buffer", "ahwb", "dmabuf", "dma-buf", "linker", "dlopen",
        "edgedeck",
    )

    fun marker(): String = "npu-load-${System.nanoTime()}".also { Log.i(TAG, "BEGIN $it") }

    fun report(vendor: SocVendor?, nativeLibraryDir: String, marker: String, dispatch: DispatchLibraryDir.Prepared? = null): String = buildString {
        append("EdgeDeck NPU diagnostics\n")
        append("Device: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
        append(" · SoC ").append(android.os.Build.SOC_MANUFACTURER).append(' ').append(android.os.Build.SOC_MODEL)
        append(" · Android ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
        append("App native library dir: ").append(nativeLibraryDir).append('\n')
        val bundled = File(nativeLibraryDir).list()?.filter { it.startsWith("libLiteRt") }?.sorted().orEmpty()
        append("Bundled LiteRT libraries: ").append(bundled.joinToString().ifEmpty { "none found (APK may store them uncompressed)" }).append('\n')
        append("Dispatch library dir given to LiteRT: ").append(dispatch?.dir ?: "not prepared").append('\n')
        dispatch?.let { append("  contains: ").append(it.files.joinToString()).append('\n') }
        append("Dispatch library loaded (LiteRT log): ").append(loadedDispatch(marker) ?: "no \"Loading shared library\" line found").append('\n')
        if (vendor != SocVendor.GOOGLE_TENSOR) {
            append("NPU runtime: not bundled for ").append(vendor?.label ?: "unknown SoC")
                .append("; current EdgeDeck target is Pixel 10 (Google Tensor G5).\n")
        } else {
            append("Tensor vendor libraries (file / loadable by this app):\n")
            for (name in TENSOR_VENDOR_LIBS) append("  lib").append(name).append(".so: ").append(probe(name)).append('\n')
        }
        append("Native log for this load (this process, filtered):\n")
        append(logSince(marker).ifEmpty { "  (no matching lines; the runtime may log nothing at the current severity)" })
    }

    private fun probe(name: String): String {
        val file = listOf("/vendor/lib64", "/system/lib64", "/system_ext/lib64", "/odm/lib64")
            .map { File(it, "lib$name.so") }.firstOrNull { it.exists() }
        val where = file?.path ?: "not found in vendor/system lib64"
        val load = try {
            System.loadLibrary(name); "loadable"
        } catch (t: Throwable) {
            "not loadable (${t.message?.take(160) ?: t.javaClass.simpleName})"
        }
        return "$where · $load"
    }

    /** The library path from LiteRT's "Loading shared library: …" line (dispatch loader) for this load. */
    private fun loadedDispatch(marker: String): String? =
        rawSince(marker).lastOrNull { "Loading shared library" in it && "Dispatch" in it }
            ?.substringAfter("Loading shared library:")?.trim()

    private fun rawSince(marker: String): List<String> = try {
        val proc = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${Process.myPid()}", "-t", "2000")
            .redirectErrorStream(true).start()
        val lines = proc.inputStream.bufferedReader().readLines()
        proc.waitFor()
        val start = lines.indexOfLast { it.contains(marker) }
        lines.drop(if (start >= 0) start + 1 else 0)
    } catch (_: Throwable) {
        emptyList()
    }

    private fun logSince(marker: String): String = try {
        val proc = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${Process.myPid()}", "-t", "2000")
            .redirectErrorStream(true).start()
        val lines = proc.inputStream.bufferedReader().readLines()
        proc.waitFor()
        val start = lines.indexOfLast { it.contains(marker) }
        lines.drop(if (start >= 0) start + 1 else 0)
            .filter { l -> val low = l.lowercase(); LOG_KEYS.any { it in low } }
            .takeLast(120)
            .joinToString("\n") { "  " + it.take(500) }
    } catch (t: Throwable) {
        "  (could not read the app log: ${t.message})"
    }
}
