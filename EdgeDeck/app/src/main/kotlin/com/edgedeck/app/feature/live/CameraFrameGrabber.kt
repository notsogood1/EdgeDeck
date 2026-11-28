package com.edgedeck.app.feature.live

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CameraX [ImageAnalysis.Analyzer] that keeps only the newest frame (use with
 * STRATEGY_KEEP_ONLY_LATEST and RGBA_8888 output). Frames are converted at most every
 * [minIntervalMs] (upright, long edge ≤ [MAX_IMAGE_EDGE_PX]); JPEG encoding happens only when a
 * turn asks for the frame. Frames older than [MAX_FRAME_AGE_MS] are not returned.
 */
class CameraFrameGrabber(
    private val minIntervalMs: Long = 250L,
    private val jpegQuality: Int = 85,
) : ImageAnalysis.Analyzer, FrameSource {

    private class Held(val bitmap: Bitmap, val atMs: Long)

    private val latest = AtomicReference<Held?>(null)
    @Volatile private var lastConvertMs = 0L

    /** Mirror frames (off by default: the model gets the real-world orientation, so text stays readable). */
    @Volatile var mirror: Boolean = false

    override fun analyze(image: ImageProxy) {
        image.use { proxy ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastConvertMs < minIntervalMs) return
            lastConvertMs = now
            val upright = runCatching { uprightScaled(proxy.toBitmap(), proxy.imageInfo.rotationDegrees) }.getOrNull()
                ?: return
            latest.set(Held(upright, now))
        }
    }

    override suspend fun capture(): CapturedFrame? {
        val held = latest.get() ?: return null
        if (SystemClock.elapsedRealtime() - held.atMs > MAX_FRAME_AGE_MS) return null
        return withContext(Dispatchers.Default) {
            val out = ByteArrayOutputStream()
            if (!held.bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)) return@withContext null
            CapturedFrame(out.toByteArray(), held.bitmap.width, held.bitmap.height, held.atMs)
        }
    }

    /** Camera off / switched: forget the last frame so it is never sent later. */
    fun clear() {
        latest.set(null)
    }

    private fun uprightScaled(src: Bitmap, rotationDegrees: Int): Bitmap {
        val rotated = rotationDegrees % 180 != 0
        val w = if (rotated) src.height else src.width
        val h = if (rotated) src.width else src.height
        val (tw, th) = fitWithin(w, h)
        val scale = tw.toFloat() / w
        if (rotationDegrees == 0 && !mirror && scale == 1f) return src
        val m = Matrix().apply {
            postRotate(rotationDegrees.toFloat())
            postScale(if (mirror) -scale else scale, scale)
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }
}
