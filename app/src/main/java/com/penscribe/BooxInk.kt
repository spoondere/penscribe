package com.penscribe

import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.onyx.android.sdk.data.note.TouchPoint
import com.onyx.android.sdk.pen.RawInputCallback
import com.onyx.android.sdk.pen.TouchHelper
import com.onyx.android.sdk.pen.data.TouchPointList

/**
 * The only place Penscribe touches the Onyx pen SDK. Created only on Boox tablets (by
 * [FastInk]), so other devices never load an Onyx class.
 *
 * The e-ink controller draws the pen's line itself, in its fast mode, while the pen moves.
 * Penscribe doesn't need the SDK's points: it already gets every pen point from Android and
 * draws the finished stroke itself. The SDK's only jobs are the live preview, and telling us it
 * saw the pen go down (proof the preview is really working).
 *
 * Order matters to the SDK: limit rect → openRawDrawing → render on → raw drawing on.
 * Rectangles are in screen pixels. Same calls as Signotes, which works on current firmware.
 */
internal class BooxInk(
    /** The view the SDK attaches to: the window's root view. */
    private val host: View,
) {
    private val main = Handler(Looper.getMainLooper())
    private var opened = false

    /** When the SDK last saw the pen go down ([SystemClock.uptimeMillis]). */
    @Volatile var lastPenDownAt = 0L
        private set

    private val callback = object : RawInputCallback() {
        override fun onBeginRawDrawing(b: Boolean, p: TouchPoint?) {
            lastPenDownAt = SystemClock.uptimeMillis()
        }
        override fun onEndRawDrawing(b: Boolean, p: TouchPoint?) {}
        override fun onRawDrawingTouchPointMoveReceived(p: TouchPoint?) {}
        override fun onRawDrawingTouchPointListReceived(list: TouchPointList?) {}
        override fun onBeginRawErasing(b: Boolean, p: TouchPoint?) {}
        override fun onEndRawErasing(b: Boolean, p: TouchPoint?) {}
        override fun onRawErasingTouchPointMoveReceived(p: TouchPoint?) {}
        override fun onRawErasingTouchPointListReceived(list: TouchPointList?) {}
        override fun onPenUpRefresh(rect: RectF?) {
            // The SDK has cleared its preview: redraw, so Penscribe's own stroke shows in its place.
            main.post { host.invalidate() }
        }
    }

    private val helper: TouchHelper = TouchHelper.create(host, callback)

    /** Start drawing the pen's line over [area] (screen pixels) at [widthPx]. */
    fun arm(area: Rect, widthPx: Float) {
        if (opened) off()
        helper.setStrokeWidth(widthPx)
        helper.setStrokeColor(Color.BLACK)
        helper.setLimitRect(mutableListOf(area), mutableListOf<Rect>())
        helper.openRawDrawing()
        opened = true
        helper.setStrokeStyle(TouchHelper.STROKE_STYLE_PENCIL) // a plain line, like Penscribe's ink
        helper.setStrokeWidth(widthPx)
        helper.setStrokeColor(Color.BLACK)
        helper.setRawDrawingRenderEnabled(true)
        helper.setPenUpRefreshEnabled(true)
        helper.setRawDrawingEnabled(true)
    }

    fun off() {
        if (!opened) return
        helper.setRawDrawingEnabled(false)
        helper.closeRawDrawing()
        opened = false
    }

    /** Lets the panel leave its fast mode, so the app's own screen updates look normal again. */
    fun cycleRenderer() {
        if (!opened) return
        helper.setRawDrawingRenderEnabled(false)
        helper.setRawDrawingRenderEnabled(true)
    }
}
