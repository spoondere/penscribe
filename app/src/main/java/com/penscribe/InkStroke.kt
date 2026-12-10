package com.penscribe

import android.graphics.Path
import android.graphics.RectF

/** One point of a pen stroke, in ink-view coordinates, with the time it was sampled. */
class InkPoint(val x: Float, val y: Float, val t: Long)

/**
 * One pen-down-to-pen-up stroke.
 *
 * Points are stored in the ink view's own coordinates (for drawing and recognition).
 * [screenOffsetX]/[screenOffsetY] convert them to screen coordinates, which is what
 * handwriting gestures such as DeleteGesture expect.
 *
 * Deliberately not a data class: strokes are compared by identity when removed.
 */
class InkStroke(val screenOffsetX: Float, val screenOffsetY: Float) {
    val points = ArrayList<InkPoint>()
    val path = Path()
    val bounds = RectF()

    fun add(x: Float, y: Float, t: Long) {
        if (points.isEmpty()) {
            path.moveTo(x, y)
            bounds.set(x, y, x, y)
        } else {
            path.lineTo(x, y)
            bounds.union(x, y)
        }
        points.add(InkPoint(x, y, t))
    }

    /** How long the pen was down, in milliseconds. */
    val durationMs: Long get() = if (points.size < 2) 0 else points.last().t - points.first().t

    /** Length of the path the pen travelled, in pixels. */
    val length: Float
        get() {
            var total = 0f
            for (i in 1 until points.size) {
                total += kotlin.math.hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
            }
            return total
        }

    /** Average pen speed in pixels per second, or 0 for a dot. */
    val speed: Float get() = if (durationMs <= 0) 0f else length * 1000f / durationMs

    /** Bounds of the stroke in screen coordinates. */
    fun screenBounds(): RectF = RectF(bounds).apply { offset(screenOffsetX, screenOffsetY) }
}
