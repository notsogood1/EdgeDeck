package com.edgedeck.inference

import android.system.Os
import android.util.Log
import com.edgedeck.domain.SocVendor
import java.io.File

/** The current source build bundles only Google's Tensor NPU dispatch library. */
object DispatchLibrarySelection {
    data class Selection(val dirName: String, val dispatchLibrary: String, val files: List<String>)

    const val GOOGLE_TENSOR_DISPATCH = "libLiteRtDispatch_GoogleTensor.so"

    /** Files from the app's native library dir to expose for this SoC; null when no dispatch is bundled. */
    fun select(vendor: SocVendor?, available: List<String>): Selection? {
        if (vendor != SocVendor.GOOGLE_TENSOR || GOOGLE_TENSOR_DISPATCH !in available) return null
        val files = (listOf(GOOGLE_TENSOR_DISPATCH) + available.filter {
            it == "libLiteRtCompilerPlugin_google_tensor.so"
        }).distinct()
        check(files.count { it.startsWith("libLiteRtDispatch") } == 1)
        return Selection("google_tensor", GOOGLE_TENSOR_DISPATCH, files)
    }
}

/**
 * Builds `filesDir/litert_dispatch/google_tensor/` with symlinks to the bundled Tensor libraries.
 * The files stay in Android's extracted native library directory, which the linker and SELinux allow LiteRT to load.
 */
internal class DispatchLibraryDir(private val filesDir: File, private val nativeLibraryDir: String) {
    data class Prepared(val dir: String, val dispatchLibrary: String, val files: List<String>)

    fun prepare(vendor: SocVendor?): Result<Prepared> = runCatching {
        val available = File(nativeLibraryDir).list()?.toList().orEmpty()
        val selection = DispatchLibrarySelection.select(vendor, available)
            ?: error(
                "No NPU dispatch library is bundled for ${vendor?.label ?: "this SoC"}; " +
                    "the current EdgeDeck target is Pixel 10 (Google Tensor G5).",
            )
        val root = File(filesDir, "litert_dispatch")
        root.deleteRecursively()
        val dir = File(root, selection.dirName).apply { mkdirs() }
        for (name in selection.files) {
            Os.symlink(File(nativeLibraryDir, name).absolutePath, File(dir, name).absolutePath)
        }
        val listed = dir.list()?.sorted().orEmpty()
        check(listed.count { it.startsWith("libLiteRtDispatch") } == 1) { "Dispatch dir check failed: $listed" }
        Log.i("EdgeDeckDispatch", "NPU dispatch dir ${dir.absolutePath}: $listed")
        Prepared(dir.absolutePath, selection.dispatchLibrary, listed)
    }
}
