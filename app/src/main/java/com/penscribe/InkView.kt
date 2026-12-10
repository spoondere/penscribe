package com.penscribe

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import android.view.MotionEvent
import android.view.View

/**
 * Transparent full-screen view that lives in the IME's stylus handwriting window.
 * It draws the pen strokes and reports each finished stroke to [listener].
 */
@SuppressLint("ViewConstructor")
class InkView(context: Context) : View(context) {

    interface Listener {
        fun onStrokeStarted(view: InkView)
        fun onStrokeFinished(view: InkView, stroke: InkStroke)
    }

    /**
     * Ignore finger touches and only ink with the pen. Used by the floating pad, so a hand
     * resting on the pad doesn't draw.
     */
    var stylusOnly = false

    var listener: Listener? = null

    private val strokes = ArrayList<InkStroke>()
    private var current: InkStroke? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Pure black reads best on E Ink and needs the fewest refresh passes.
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 3f * resources.displayMetrics.density
    }

    /** Draw a crosshair where the pen was reported and print the raw coordinates. */
    var showDiagnostics = false

    private var diagText: String? = null
    private var diagX = 0f
    private var diagY = 0f
    private val diagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = 14f * resources.displayMetrics.density
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xFF, 0x6C, 0x39)
        strokeWidth = 2f * resources.displayMetrics.density
    }

    /**
     * If the pen rests this long mid-stroke, an orange dot appears under it, so you know a
     * hold has registered (e.g. at the ⊔ corner). 0 turns the cue off.
     */
    var holdCueMs = 0L

    private var holdAnchorX = 0f
    private var holdAnchorY = 0f
    private var holdCue: android.graphics.PointF? = null
    private val holdRunnable = Runnable {
        if (current != null && holdCue == null) {
            holdCue = android.graphics.PointF(holdAnchorX, holdAnchorY)
            invalidate()
        }
    }
    private val holdPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xFF, 0x6C, 0x39)
        style = Paint.Style.FILL
    }

    /** Restart the hold timer if the pen has moved away from where it last settled. */
    private fun trackHold(x: Float, y: Float) {
        if (holdCueMs <= 0) return
        val radius = 5f * resources.displayMetrics.density
        val moved = holdAnchorX.isNaN() ||
            kotlin.math.hypot(x - holdAnchorX, y - holdAnchorY) > radius
        if (moved) {
            holdAnchorX = x
            holdAnchorY = y
            // An earlier dot stays until the pen lifts, so it's still visible going up.
            removeCallbacks(holdRunnable)
            postDelayed(holdRunnable, holdCueMs)
        }
    }

    private fun stopHold() {
        removeCallbacks(holdRunnable)
        holdCue = null
    }

    private val screenPos = IntArray(2)

    /** Screen position of a sample (event.rawX - event.x is the event's own offset), minus ours. */
    private fun localX(event: MotionEvent, x: Float) = x + (event.rawX - event.x) - screenPos[0]
    private fun localY(event: MotionEvent, y: Float) = y + (event.rawY - event.y) - screenPos[1]

    val isEmpty: Boolean get() = strokes.isEmpty() && current == null

    /** Copy of the finished strokes currently on screen. */
    fun snapshot(): List<InkStroke> = ArrayList(strokes)

    fun remove(toRemove: Collection<InkStroke>) {
        strokes.removeAll(toRemove.toSet())
        invalidate()
    }

    fun clear() {
        strokes.clear()
        current = null
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (stylusOnly && event.actionMasked == MotionEvent.ACTION_DOWN) {
            val tool = event.getToolType(0)
            if (tool != MotionEvent.TOOL_TYPE_STYLUS && tool != MotionEvent.TOOL_TYPE_ERASER) {
                return false
            }
        }
        if (showDiagnostics) recordDiagnostics(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Where this view really sits on screen. Pen events normally arrive in this
                // view's coordinates, but on some devices they arrive in full-screen terms
                // instead; converting from screen coordinates is right in both cases.
                getLocationOnScreen(screenPos)
                current = InkStroke(screenPos[0].toFloat(), screenPos[1].toFloat()).also {
                    it.add(localX(event, event.x), localY(event, event.y), event.eventTime)
                }
                holdAnchorX = Float.NaN // force the first trackHold to start the timer
                trackHold(localX(event, event.x), localY(event, event.y))
                listener?.onStrokeStarted(this)
            }

            MotionEvent.ACTION_MOVE -> {
                val stroke = current ?: return true
                // Batched samples give smoother lines than the latest point alone.
                for (i in 0 until event.historySize) {
                    stroke.add(
                        localX(event, event.getHistoricalX(i)),
                        localY(event, event.getHistoricalY(i)),
                        event.getHistoricalEventTime(i),
                    )
                }
                stroke.add(localX(event, event.x), localY(event, event.y), event.eventTime)
                trackHold(localX(event, event.x), localY(event, event.y))
            }

            MotionEvent.ACTION_UP -> {
                stopHold()
                val stroke = current ?: return true
                stroke.add(localX(event, event.x), localY(event, event.y), event.eventTime)
                current = null
                strokes.add(stroke)
                listener?.onStrokeFinished(this, stroke)
            }

            MotionEvent.ACTION_CANCEL -> {
                stopHold()
                current = null
            }
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        for (stroke in strokes) canvas.drawPath(stroke.path, paint)
        current?.let { canvas.drawPath(it.path, paint) }
        holdCue?.let { canvas.drawCircle(it.x, it.y, 7f * resources.displayMetrics.density, holdPaint) }

        val text = diagText
        if (showDiagnostics && text != null) {
            val arm = 24f * resources.displayMetrics.density
            canvas.drawLine(diagX - arm, diagY, diagX + arm, diagY, crossPaint)
            canvas.drawLine(diagX, diagY - arm, diagX, diagY + arm, crossPaint)
            var y = 160f * resources.displayMetrics.density
            for (line in text.lines()) {
                canvas.drawText(line, 24f * resources.displayMetrics.density, y, diagPaint)
                y += diagPaint.textSize * 1.4f
            }
        }
    }

    private fun toolName(type: Int): String = when (type) {
        MotionEvent.TOOL_TYPE_STYLUS -> "stylus"
        MotionEvent.TOOL_TYPE_ERASER -> "eraser"
        MotionEvent.TOOL_TYPE_FINGER -> "finger"
        MotionEvent.TOOL_TYPE_MOUSE -> "mouse"
        else -> "unknown ($type)"
    }

    private fun recordDiagnostics(event: MotionEvent) {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return
        val loc = IntArray(2).also { getLocationOnScreen(it) }
        val dm = resources.displayMetrics
        diagX = event.rawX - loc[0]
        diagY = event.rawY - loc[1]
        diagText = buildString {
            appendLine("event x,y   ${event.x.toInt()}, ${event.y.toInt()}")
            appendLine("raw x,y     ${event.rawX.toInt()}, ${event.rawY.toInt()}")
            appendLine("view at     ${loc[0]}, ${loc[1]}  size ${width} x ${height}")
            appendLine("screen      ${dm.widthPixels} x ${dm.heightPixels}  density ${dm.density}")
            append("tool        ${toolName(event.getToolType(0))}")
        }
        Log.d("Penscribe", diagText!!.replace("\n", " | "))
    }
}
