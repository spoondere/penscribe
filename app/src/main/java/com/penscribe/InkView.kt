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
 * Draws pen strokes and reports each finished stroke to [listener]. Used full-screen in the
 * system's handwriting window (direct writing) and inside the floating pad.
 */
@SuppressLint("ViewConstructor")
class InkView(context: Context) : View(context) {

    interface Listener {
        fun onStrokeStarted(view: InkView)
        fun onStrokeFinished(view: InkView, stroke: InkStroke)
    }

    /**
     * Palm rejection: only the pen inks. Fingers and a resting palm are ignored (and swallowed,
     * so they don't reach anything else), and a palm landing mid-stroke can't interrupt the
     * pen's stroke. On by default; there's no reason to ink with a finger in Penscribe.
     */
    var stylusOnly = true

    /**
     * Boox fast ink is drawing the live line, so don't draw the stroke in progress here (two
     * drawings would fight over the e-ink panel). The finished stroke is drawn on pen-up.
     */
    var fastInk = false

    /** Whether the stroke in progress is drawn live by this view (decided at pen-down). */
    private var liveDraw = true

    /** Ink line width in pixels, so fast ink can match it. */
    val inkWidthPx: Float get() = paint.strokeWidth

    /** The pointer currently inking, so a palm's pointer in the same event is ignored. */
    private var penPointerId = -1

    /** Finger and palm touches ignored, shown in diagnostics. */
    private var ignoredTouches = 0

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

    private fun isPen(event: MotionEvent, index: Int): Boolean {
        if (!stylusOnly) return true
        val tool = event.getToolType(index)
        return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                if (!isPen(event, index)) {
                    ignoredTouches++
                    return true // a finger or palm: swallow it, never ink
                }
                if (current != null) return true // already inking with the pen
                penPointerId = event.getPointerId(index)
                liveDraw = !fastInk
                if (showDiagnostics) recordDiagnostics(event, index)
                // Where this view really sits on screen. Pen events normally arrive in this
                // view's coordinates, but on some devices they arrive in full-screen terms
                // instead; converting from screen coordinates is right in both cases.
                getLocationOnScreen(screenPos)
                val x = localX(event, event.getX(index))
                val y = localY(event, event.getY(index))
                current = InkStroke(screenPos[0].toFloat(), screenPos[1].toFloat()).also {
                    it.add(x, y, event.eventTime)
                }
                holdAnchorX = Float.NaN // force the first trackHold to start the timer
                trackHold(x, y)
                listener?.onStrokeStarted(this)
            }

            MotionEvent.ACTION_MOVE -> {
                val stroke = current ?: return true
                val index = event.findPointerIndex(penPointerId)
                // The pen and a palm can arrive as separate event streams that both number
                // their first pointer 0, so check it's really the pen moving.
                if (index < 0 || !isPen(event, index)) return true
                // Batched samples give smoother lines than the latest point alone.
                for (i in 0 until event.historySize) {
                    stroke.add(
                        localX(event, event.getHistoricalX(index, i)),
                        localY(event, event.getHistoricalY(index, i)),
                        event.getHistoricalEventTime(i),
                    )
                }
                val x = localX(event, event.getX(index))
                val y = localY(event, event.getY(index))
                stroke.add(x, y, event.eventTime)
                trackHold(x, y)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                // Only the pen lifting ends the stroke; a palm lifting changes nothing.
                val index = event.actionIndex
                if (event.getPointerId(index) != penPointerId || !isPen(event, index)) return true
                current?.add(localX(event, event.getX(index)), localY(event, event.getY(index)), event.eventTime)
                finishStroke()
            }

            MotionEvent.ACTION_CANCEL -> {
                // A palm's touches being cancelled doesn't concern the pen.
                if (!isPen(event, 0)) return true
                // The system cancelled the pen's touch (for example when the session ends).
                // Keep what was written rather than losing it.
                finishStroke()
            }

            else -> return true
        }
        // With fast ink, skip redrawing on every pen movement; the Boox layer shows the line.
        if (liveDraw || event.actionMasked != MotionEvent.ACTION_MOVE) invalidate()
        return true
    }

    private fun finishStroke() {
        stopHold()
        penPointerId = -1
        val stroke = current ?: return
        current = null
        if (stroke.points.isEmpty()) return
        strokes.add(stroke)
        listener?.onStrokeFinished(this, stroke)
    }

    override fun onDraw(canvas: Canvas) {
        for (stroke in strokes) canvas.drawPath(stroke.path, paint)
        if (liveDraw) current?.let { canvas.drawPath(it.path, paint) }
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

    private fun recordDiagnostics(event: MotionEvent, index: Int) {
        val loc = IntArray(2).also { getLocationOnScreen(it) }
        val dm = resources.displayMetrics
        diagX = event.getRawX(index) - loc[0]
        diagY = event.getRawY(index) - loc[1]
        diagText = buildString {
            appendLine("event x,y   ${event.getX(index).toInt()}, ${event.getY(index).toInt()}")
            appendLine("raw x,y     ${event.getRawX(index).toInt()}, ${event.getRawY(index).toInt()}")
            appendLine("view at     ${loc[0]}, ${loc[1]}  size ${width} x ${height}")
            appendLine("screen      ${dm.widthPixels} x ${dm.heightPixels}  density ${dm.density}")
            appendLine("tool        ${toolName(event.getToolType(index))}")
            append("palm/finger touches ignored: $ignoredTouches")
        }
        Log.d("Penscribe", diagText!!.replace("\n", " | "))
    }
}
