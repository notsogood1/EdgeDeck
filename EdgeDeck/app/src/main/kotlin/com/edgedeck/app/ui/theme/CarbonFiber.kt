package com.edgedeck.app.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Matte 2/2 twill carbon weave drawn behind the content. Flat, low-contrast dark
 * grays only: no gradients, no glow, no shine highlights. The 4x4-cell repeat
 * tile is rendered once per size change and drawn as a repeating shader.
 */
fun Modifier.carbonFiber(): Modifier = drawWithCache {
    val cell = max(3, 3.dp.toPx().roundToInt())
    val tile = twillTile(cell)
    val brush = ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
    onDrawBehind {
        drawRect(Carbon.Black)
        drawRect(brush)
    }
}

private fun twillTile(cell: Int): ImageBitmap {
    val size = cell * 4
    val bitmap = ImageBitmap(size, size)
    val canvas = Canvas(bitmap)
    val paint = Paint()
    for (y in 0 until 4) {
        for (x in 0 until 4) {
            // 2/2 twill: a tow passes "over" for two cells, shifted by one cell per row.
            val horizontal = (x + y) % 4 < 2
            paint.color = if (horizontal) Carbon.WeaveA else Carbon.WeaveB
            val left = (x * cell).toFloat()
            val top = (y * cell).toFloat()
            canvas.drawRect(Rect(left, top, left + cell, top + cell), paint)
            // Hairline seam across the tow at the start of each two-cell float.
            paint.color = Carbon.WeaveSeam
            if (horizontal && (x + y) % 4 == 0) {
                canvas.drawRect(Rect(left, top, left + 1f, top + cell), paint)
            } else if (!horizontal && (x + y) % 4 == 2) {
                canvas.drawRect(Rect(left, top, left + cell, top + 1f), paint)
            }
        }
    }
    return bitmap
}
