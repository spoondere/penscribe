package com.penscribe

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** White paper with a light dot-matrix grid, like a dotted notebook page. */
class DotGridDrawable(density: Float) : Drawable() {

    private val spacing = 18f * density
    private val radius = 1.1f * density
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 200, 200) }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        val b = bounds
        var y = b.top + spacing / 2
        while (y < b.bottom) {
            var x = b.left + spacing / 2
            while (x < b.right) {
                canvas.drawCircle(x, y, radius, dot)
                x += spacing
            }
            y += spacing
        }
    }

    override fun setAlpha(alpha: Int) {
        dot.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        dot.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
