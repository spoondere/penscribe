package com.penscribe

import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.DeleteGesture
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.HandwritingGesture
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.JoinOrSplitGesture
import android.widget.TextView
import android.widget.Toast

/**
 * The handwriting keyboard.
 *
 * Android 14+ starts a "stylus handwriting session" when the pen starts writing on a text
 * field and this is the active keyboard. We then draw the ink in a transparent full-screen
 * window, recognise it once the pen pauses, and type the result into the field.
 */
class PenscribeIme : InputMethodService(), InkView.Listener {

    private companion object {
        /** Pause after the pen lifts before the ink is turned into text. */
        const val RECOGNIZE_DELAY_MS = 650L
        /**
         * A ⊔ only counts as a space if the pen rests this long at the bottom-right corner
         * before going up. Without the hold it's read as writing (a "u").
         */
        const val SPACE_MARK_HOLD_MS = 300L
        /** Idle time after the last word before the pen goes back to tapping and scrolling. */
        const val END_SESSION_DELAY_MS = 1500L
    }

    private val main = Handler(Looper.getMainLooper())
    private val recognizer = InkRecognizer()

    private var inkView: InkView? = null
    private var attachedWindow: android.view.Window? = null
    private var statusView: TextView? = null

    /** Strokes already sent for recognition, so they're not sent twice. */
    private val inFlight = HashSet<InkStroke>()

    private val recognizeRunnable = Runnable { recognizePending() }
    private val endSessionRunnable = Runnable { finishStylusHandwriting() }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        recognizer.onStatusChanged = { statusView?.text = statusLine(it) }
        recognizer.prepare(Prefs.language(this))
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        recognizer.close()
        super.onDestroy()
    }

    /** Never take over the whole screen in landscape; the field must stay visible. */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Picks up a language changed in the settings screen.
        recognizer.prepare(Prefs.language(this))
        statusView?.text = statusLine(recognizer.status)
    }

    // ---------------------------------------------------------------- finger keyboard bar

    override fun onCreateInputView(): View {
        val bar = layoutInflater.inflate(R.layout.keyboard_bar, null)
        statusView = bar.findViewById<TextView>(R.id.status).also {
            it.text = statusLine(recognizer.status)
        }
        bar.findViewById<View>(R.id.key_space).setOnClickListener {
            currentInputConnection?.commitText(" ", 1)
        }
        bar.findViewById<View>(R.id.key_delete).setOnClickListener {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        bar.findViewById<View>(R.id.key_enter).setOnClickListener {
            if (!sendDefaultEditorAction(true)) sendKeyChar('\n')
        }
        bar.findViewById<View>(R.id.key_switch).setOnClickListener {
            // Back to the previous keyboard for typing; otherwise show the picker.
            if (!switchToPreviousInputMethod()) {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            }
        }
        return bar
    }

    private fun statusLine(status: String): String =
        if (recognizer.isReady) "✎ Write in any text field · $status" else "✎ $status"

    // ---------------------------------------------------------------- stylus handwriting session

    override fun onStartStylusHandwriting(): Boolean {
        val window = stylusHandwritingWindow ?: return false
        recognizer.prepare(Prefs.language(this))

        val view = inkView ?: InkView(this).also {
            it.listener = this
            inkView = it
        }
        // The system keeps the ink window between sessions but may recreate it
        // (e.g. after rotation), so reattach the view whenever the window changes.
        if (window !== attachedWindow) {
            // No title bar: must be requested before the first content is added.
            try {
                window.requestFeature(android.view.Window.FEATURE_NO_TITLE)
            } catch (_: RuntimeException) {
                // Content already installed on this window; nothing to do.
            }
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            window.setContentView(view)
            // Ink must line up with the pen exactly, so the ink view has to start at the
            // screen's top-left corner. Don't let system bars or cutouts push it inwards.
            window.setDecorFitsSystemWindows(false)
            window.decorView.setPadding(0, 0, 0, 0)
            view.setOnApplyWindowInsetsListener { _, _ -> android.view.WindowInsets.CONSUMED }
            attachedWindow = window
        }
        makeFullScreen(window)
        requestLineBounds()
        view.showDiagnostics = Prefs.diagnostics(this)
        view.holdCueMs = SPACE_MARK_HOLD_MS
        Prefs.markPenWorked(this)
        view.clear()
        return true // accept the session; Android now routes pen events to our ink window
    }

    /**
     * Some themes (including the one Boox gives keyboards) mark windows as "floating", which
     * makes Android shrink the ink window to fit its content and centre it. Pen coordinates
     * still arrive in full-screen terms, so the ink lands to one side of the pen.
     * Force the window back to covering the whole screen from the top-left corner.
     */
    private fun makeFullScreen(window: android.view.Window) {
        val lp = window.attributes
        val needsUpdate = lp.width != android.view.ViewGroup.LayoutParams.MATCH_PARENT ||
            lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT ||
            lp.gravity != (android.view.Gravity.TOP or android.view.Gravity.START) ||
            lp.x != 0 || lp.y != 0 || lp.dimAmount != 0f
        if (!needsUpdate) return

        window.setLayout(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = 0
            y = 0
            dimAmount = 0f
        }
        // The system adds the ink window before we get to set it up, so push the new
        // size to the window manager if it's already on screen.
        val decor = window.decorView
        if (decor.isAttachedToWindow) {
            try {
                window.context.getSystemService(android.view.WindowManager::class.java)
                    .updateViewLayout(decor, window.attributes)
            } catch (e: IllegalArgumentException) {
                android.util.Log.w("Penscribe", "Couldn't resize ink window", e)
            }
        }
    }

    override fun onFinishStylusHandwriting() {
        main.removeCallbacks(endSessionRunnable)
        main.removeCallbacks(recognizeRunnable)
        // Don't lose a word written just before the session ended.
        recognizePending()
    }

    override fun onStrokeStarted() {
        main.removeCallbacks(recognizeRunnable)
        main.removeCallbacks(endSessionRunnable)
    }

    override fun onStrokeFinished(stroke: InkStroke) {
        val view = inkView ?: return
        val density = resources.displayMetrics.density
        if (Prefs.diagnostics(this)) {
            val turns = ScratchDetector.reversals(stroke, density)
            val waves = ScratchDetector.waves(stroke, density)
            if (ScratchDetector.isSpaceMark(stroke, density)) {
                val hold = ScratchDetector.cornerHoldMs(stroke, density)
                toast(
                    "⊔ shape, corner hold $hold ms: " +
                        (if (hold >= SPACE_MARK_HOLD_MS) "space" else "too short, read as writing") +
                        "\nNeeds $SPACE_MARK_HOLD_MS ms"
                )
            } else if (turns > 0 || waves > 0) {
                toast(
                    "Left-right turns: $turns (scratch needs ${ScratchDetector.MIN_REVERSALS})\n" +
                        "Up-down turns: $waves (wavy scratch needs ${ScratchDetector.MIN_WAVES})"
                )
            }
        }
        val pendingOthers = view.snapshot().any { it !== stroke && it !in inFlight }
        when {
            // A ⊔ with a hold at the bottom-right corner; without the hold it's a "u".
            ScratchDetector.isSpaceMark(stroke, density) &&
                ScratchDetector.cornerHoldMs(stroke, density) >= SPACE_MARK_HOLD_MS ->
                handleSpaceMark(view, stroke)
            ScratchDetector.isScratch(stroke, density) -> handleScratch(view, stroke)
            // A wavy line could be "mmm" or "www", so only try it as a scratch when it's
            // a stroke on its own. If there's no word under it, it's read as writing.
            !pendingOthers && ScratchDetector.isWavy(stroke, density) -> handleWavy(view, stroke)
            // A vertical line through a line of text adds or removes the space there.
            // Anywhere else it's an "l", "I" or "1".
            !pendingOthers && ScratchDetector.isVerticalLine(stroke, density) &&
                textLineUnder(stroke) != null ->
                handleJoinOrSplit(view, stroke, textLineUnder(stroke)!!)
            else -> main.postDelayed(recognizeRunnable, RECOGNIZE_DELAY_MS)
        }
    }

    // ---------------------------------------------------------------- recognition

    private fun recognizePending() {
        val view = inkView ?: return
        val batch = view.snapshot().filter { it !in inFlight }
        if (batch.isEmpty()) return

        if (!recognizer.isReady) {
            view.remove(batch)
            flushPendingSpaces()
            Toast.makeText(this, recognizer.status, Toast.LENGTH_SHORT).show()
            return
        }

        inFlight.addAll(batch)
        val preContext = currentInputConnection
            ?.getTextBeforeCursor(20, 0)?.toString().orEmpty()

        recognizer.recognize(batch, preContext) { text ->
            inFlight.removeAll(batch.toSet())
            view.remove(batch)
            if (!text.isNullOrBlank()) commitRecognized(text)
            flushPendingSpaces()
            if (view.isEmpty && inFlight.isEmpty()) {
                main.postDelayed(endSessionRunnable, END_SESSION_DELAY_MS)
            }
        }
    }

    /** Types [text] at the cursor, adding a space first if a typist would. */
    private fun commitRecognized(text: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(100, 0) ?: ""
        val spaced = if (Spacing.needsSpaceBefore(before, text)) " $text" else text
        ic.commitText(spaced, 1)
    }

    // ---------------------------------------------------------------- scratch out

    private fun handleScratch(view: InkView, scratch: InkStroke) {
        val others = view.snapshot().filter { it !== scratch && it !in inFlight }
        val crossedOut = others.filter { android.graphics.RectF.intersects(it.bounds, scratch.bounds) }

        if (crossedOut.isNotEmpty()) {
            // Scratching over ink that hasn't become text yet: just rub that ink out.
            view.remove(crossedOut + scratch)
            if (others.size > crossedOut.size) main.postDelayed(recognizeRunnable, RECOGNIZE_DELAY_MS)
        } else {
            // Scratching over text already in the field: delete the words underneath.
            view.remove(listOf(scratch))
            deleteTextUnder(scratch) { result ->
                toast(
                    when {
                        result == InputConnection.HANDWRITING_GESTURE_RESULT_UNSUPPORTED ->
                            "This app doesn't support scratch-out"
                        Prefs.diagnostics(this) -> "Scratch-out found no word (result $result)"
                        else -> "Scratch through the middle of the words to delete them"
                    }
                )
            }
        }
        scheduleEndIfIdle(view)
    }

    /**
     * A wavy stroke on its own: delete the words under it if there are any,
     * otherwise keep the ink and recognise it as handwriting.
     */
    private fun handleWavy(view: InkView, stroke: InkStroke) {
        deleteTextUnder(stroke, extraHeight = false, onDeleted = {
            view.remove(listOf(stroke))
            scheduleEndIfIdle(view)
        }) {
            // Nothing to delete there, so it was writing after all.
            main.postDelayed(recognizeRunnable, RECOGNIZE_DELAY_MS)
        }
    }

    // ---------------------------------------------------------------- space mark

    /** Spaces drawn while earlier ink was still being recognised; typed once it's done. */
    private var pendingSpaces = 0

    private fun handleSpaceMark(view: InkView, mark: InkStroke) {
        view.remove(listOf(mark))
        val waiting = view.snapshot().any { it !in inFlight }
        when {
            waiting -> {
                // Ink written before the mark: turn it into text first, then add the space.
                pendingSpaces++
                main.removeCallbacks(recognizeRunnable)
                recognizePending()
            }
            inFlight.isNotEmpty() -> pendingSpaces++
            else -> {
                insertSpaceAt(mark)
                scheduleEndIfIdle(view)
            }
        }
    }

    private fun flushPendingSpaces() {
        if (pendingSpaces == 0) return
        currentInputConnection?.commitText(" ".repeat(pendingSpaces), 1)
        pendingSpaces = 0
    }

    /**
     * Inserts a space where the mark was drawn if that's inside the text, otherwise at the
     * cursor (an empty field, or past the end of the text).
     */
    private fun insertSpaceAt(mark: InkStroke) {
        val ic = currentInputConnection ?: return
        val supported = currentInputEditorInfo?.supportedHandwritingGestures.orEmpty()
        if (android.view.inputmethod.InsertGesture::class.java !in supported) {
            ic.commitText(" ", 1)
            return
        }
        val box = mark.screenBounds()
        // Aim at the middle of the text line the mark sits on, if we know where it is.
        val line = textLines.firstOrNull { box.centerY() > it.top && box.centerY() < it.bottom }
        val point = android.graphics.PointF(box.centerX(), line?.centerY() ?: box.centerY())
        val gesture = android.view.inputmethod.InsertGesture.Builder()
            .setInsertionPoint(point)
            .setTextToInsert(" ")
            .setFallbackText(" ") // not over any text: type the space at the cursor instead
            .build()
        ic.performHandwritingGesture(gesture, mainExecutor) { result ->
            android.util.Log.d("Penscribe", "InsertGesture $point -> result $result")
            if (result != InputConnection.HANDWRITING_GESTURE_RESULT_SUCCESS &&
                result != InputConnection.HANDWRITING_GESTURE_RESULT_FALLBACK
            ) {
                ic.commitText(" ", 1)
            }
        }
    }

    // ---------------------------------------------------------------- join / split

    /** Screen rectangles of the field's visible lines of text, from the app. */
    private var textLines: List<android.graphics.RectF> = emptyList()

    /** Ask the field to keep us told where its lines of text are on screen. */
    private fun requestLineBounds() {
        textLines = emptyList()
        currentInputConnection?.requestCursorUpdates(
            InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR,
            InputConnection.CURSOR_UPDATE_FILTER_VISIBLE_LINE_BOUNDS,
        )
    }

    override fun onUpdateCursorAnchorInfo(info: android.view.inputmethod.CursorAnchorInfo) {
        // Line bounds are in the field's own coordinates; the matrix converts them to screen.
        textLines = info.visibleLineBounds.map { line ->
            android.graphics.RectF(line).also { info.matrix.mapRect(it) }
        }
    }

    /**
     * The text line a vertical stroke crosses, if the stroke is clearly inside it
     * (not just before its first character or after its last).
     */
    private fun textLineUnder(stroke: InkStroke): android.graphics.RectF? {
        val box = stroke.screenBounds()
        val x = box.centerX()
        val margin = 4f * resources.displayMetrics.density
        val y = box.centerY()
        return textLines.firstOrNull { line ->
            // The stroke's middle must be on this line, so a tall "l" written on the
            // next line down doesn't count just because its top clips this one.
            x > line.left + margin && x < line.right - margin &&
                y > line.top - line.height() * 0.5f && y < line.bottom + line.height() * 0.5f
        }
    }

    private fun handleJoinOrSplit(view: InkView, stroke: InkStroke, line: android.graphics.RectF) {
        val ic = currentInputConnection
        val supported = currentInputEditorInfo?.supportedHandwritingGestures.orEmpty()
        if (ic == null || JoinOrSplitGesture::class.java !in supported) {
            main.postDelayed(recognizeRunnable, RECOGNIZE_DELAY_MS)
            return
        }
        // Aim at the middle of the text line, at the line's horizontal position.
        val point = android.graphics.PointF(stroke.screenBounds().centerX(), line.centerY())
        val gesture = JoinOrSplitGesture.Builder()
            .setJoinOrSplitPoint(point)
            .setFallbackText(null)
            .build()
        ic.performHandwritingGesture(gesture, mainExecutor) { result ->
            android.util.Log.d("Penscribe", "JoinOrSplitGesture $point -> result $result")
            if (result == InputConnection.HANDWRITING_GESTURE_RESULT_SUCCESS) {
                view.remove(listOf(stroke))
                scheduleEndIfIdle(view)
            } else {
                // The field didn't take it, so treat the line as writing.
                main.postDelayed(recognizeRunnable, RECOGNIZE_DELAY_MS)
            }
        }
    }

    private fun scheduleEndIfIdle(view: InkView) {
        if (view.isEmpty && inFlight.isEmpty()) {
            main.postDelayed(endSessionRunnable, END_SESSION_DELAY_MS)
        }
    }

    /**
     * Asks the field to delete the words under [scratch]. Calls [onDeleted] if it did,
     * or [onNotDeleted] with the gesture result code if it didn't (including when the app
     * doesn't support handwriting gestures).
     */
    private fun deleteTextUnder(
        scratch: InkStroke,
        extraHeight: Boolean = true,
        onDeleted: () -> Unit = {},
        onNotDeleted: (result: Int) -> Unit,
    ) {
        val ic = currentInputConnection
        val supported = currentInputEditorInfo?.supportedHandwritingGestures.orEmpty()
        if (ic == null || DeleteGesture::class.java !in supported) {
            onNotDeleted(InputConnection.HANDWRITING_GESTURE_RESULT_UNSUPPORTED)
            return
        }

        // Android deletes a word only if the area covers the word's centre point.
        // A flat scratch often sits above or below the middle of the text, so make
        // the area taller to catch the words it crosses. Wavy strokes are tall already,
        // and extra height there could delete a neighbouring line when writing "mm".
        val area = scratch.screenBounds().apply {
            if (extraHeight) inset(0f, -14f * resources.displayMetrics.density)
        }
        val gesture = DeleteGesture.Builder()
            .setGranularity(HandwritingGesture.GRANULARITY_WORD)
            .setDeletionArea(area)
            .setFallbackText(null)
            .build()
        ic.performHandwritingGesture(gesture, mainExecutor) { result ->
            android.util.Log.d("Penscribe", "DeleteGesture $area -> result $result")
            if (result == InputConnection.HANDWRITING_GESTURE_RESULT_SUCCESS) onDeleted()
            else onNotDeleted(result)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
