package com.edgedeck.inference

import android.system.Os
import android.util.Log
import com.edgedeck.domain.SocVendor
import java.io.File

/**
 * Which bundled native libraries LiteRT may see for an NPU load on this SoC.
 *
 * LiteRT's dispatch loader scans the directory given as Backend.NPU(nativeLibraryDir) for every
 * `libLiteRtDispatch*.so` and loads the **first** one it finds ("Multiple dispatch libraries found, loading the first
 * one"). The one-APK build (v0.3.0+) ships both the Google Tensor and the Qualcomm dispatch, so on a Pixel 10 it loaded
 * `libLiteRtDispatch_Qualcomm.so` (seen in the v0.4.3 diagnostics, issue #1). The dispatch API is also process-global:
 * the first library loaded stays for the life of the process.
 */
object DispatchLibrarySelection {
    data class Selection(val dirName: String, val dispatchLibrary: String, val files: List<String>)

    const val GOOGLE_TENSOR_DISPATCH = "libLiteRtDispatch_GoogleTensor.so"
    const val QUALCOMM_DISPATCH = "libLiteRtDispatch_Qualcomm.so"

    /** Files from the app's native library dir to expose for [vendor]; null = no NPU dispatch bundled for it. */
    fun select(vendor: SocVendor?, available: List<String>): Selection? {
        val (dir, dispatch, extra) = when (vendor) {
            SocVendor.GOOGLE_TENSOR -> Triple("google_tensor", GOOGLE_TENSOR_DISPATCH) { n: String -> n == "libLiteRtCompilerPlugin_google_tensor.so" }
            SocVendor.QUALCOMM -> Triple("qualcomm", QUALCOMM_DISPATCH) { n: String ->
                n == "libLiteRtCompilerPlugin_Qualcomm.so" || (n.startsWith("libQnn") && n.endsWith(".so"))
            }
            else -> return null
        }
        if (dispatch !in available) return null
        val files = (listOf(dispatch) + available.filter(extra).sorted()).distinct()
        // Never expose another vendor's dispatch library.
        check(files.count { it.startsWith("libLiteRtDispatch") } == 1)
        return Selection(dir, dispatch, files)
    }
}

/**
 * Builds `filesDir/litert_dispatch/<vendor>/` holding symlinks to only the matching libraries in the app's
 * native library dir, and returns it for Backend.NPU(nativeLibraryDir). Symlinks (not copies): the real files stay in
 * the APK's extracted lib dir, which the Android linker and SELinux allow the app to load; a copy in app data could
 * not be loaded. Rebuilt on every NPU load because the native library dir changes with each app update.
 */
internal class DispatchLibraryDir(private val filesDir: File, private val nativeLibraryDir: String) {
    data class Prepared(val dir: String, val dispatchLibrary: String, val files: List<String>)

    fun prepare(vendor: SocVendor?): Result<Prepared> = runCatching {
        val available = File(nativeLibraryDir).list()?.toList().orEmpty()
        val sel = DispatchLibrarySelection.select(vendor, available)
            ?: error(
                "No NPU dispatch library is bundled for ${vendor?.label ?: "this SoC"} " +
                    "(native library dir has: ${available.filter { it.startsWith("libLiteRtDispatch") }.joinToString().ifEmpty { "none" }}).",
            )
        val root = File(filesDir, "litert_dispatch")
        root.deleteRecursively()
        val dir = File(root, sel.dirName).apply { mkdirs() }
        for (name in sel.files) {
            Os.symlink(File(nativeLibraryDir, name).absolutePath, File(dir, name).absolutePath)
        }
        val listed = dir.list()?.sorted().orEmpty()
        check(listed.count { it.startsWith("libLiteRtDispatch") } == 1) { "Dispatch dir check failed: $listed" }
        Log.i("EdgeDeckDispatch", "NPU dispatch dir ${dir.absolutePath}: $listed")
        Prepared(dir.absolutePath, sel.dispatchLibrary, listed)
    }
}
