package com.penscribe

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.inputmethodservice.InputMethodService.Insets
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.DeleteGesture
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.HandwritingGesture
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InsertGesture
import android.view.inputmethod.JoinOrSplitGesture
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The handwriting keyboard. Ink comes from one of two surfaces:
 *
 *  - **Direct writing:** Android 14+ starts a "stylus handwriting session" when the pen starts
 *    writing on a text field. We draw the ink in a transparent full-screen window, recognise
 *    it once the pen pauses, and type the result into the field. Gestures can act on the
 *    field's text where they're drawn (delete, join/split, insert a space).
 *  - **Floating pad** (optional): a movable writing pad shown instead of the bottom bar, for
 *    fields in awkward places. Text goes in at the cursor.
 *
 * Password fields, where Android doesn't allow pen writing, get a plain typing keypad
 * ([PasswordKeypad]) or, if chosen, a hand-over to the previous keyboard.
 */
class PenscribeIme : InputMethodService(), InkView.Listener, PasswordKeypad.Listener {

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
        /**
         * A first stroke this small and quick is the pen tapping a field, not writing. Android
         * can mistake a slightly wobbly tap for the start of writing.
         */
        const val TAP_MAX_SIZE_DP = 6f
        const val TAP_MAX_MS = 250L
        /** Widest the floating pad gets, in dp. */
        const val PAD_MAX_WIDTH_DP = 560
    }

    private val main = Handler(Looper.getMainLooper())
    private val recognizer = InkRecognizer()

    /** Boox fast ink, for whichever surface is in use (only does anything on Boox tablets). */
    private val fastInk by lazy { FastInk(this) }

    /** A direct-writing session is open (fast ink belongs to it, not the pad, meanwhile). */
    private var directSession = false
    private val armPadRunnable = Runnable { armPadFastInk() }

    /** Ink view in the system's handwriting window (direct writing on fields). */
    private var directInk: InkView? = null
    private var attachedWindow: Window? = null

    /** Ink view inside the floating pad, when the pad is in use. */
    private var padInk: InkView? = null
    private var pad: View? = null
    private var statusView: TextView? = null

    /** Which keyboard view is showing. */
    private enum class Mode { BAR, PAD, PASSWORD, PIN }
    private var mode = Mode.BAR

    /** Pen strokes finished in the current direct-writing session. */
    private var sessionStrokes = 0

    /** Strokes already sent for recognition, so they're not sent twice. */
    private val inFlight = HashSet<InkStroke>()

    /** The surface whose ink is waiting to be recognised. */
    private var pendingView: InkView? = null

    private val recognizeRunnable = Runnable { pendingView?.let { recognizePending(it) } }
    private val endSessionRunnable = Runnable { finishStylusHandwriting() }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        recognizer.onStatusChanged = { statusView?.text = statusLine(it) }
        recognizer.prepare(Prefs.language(this))
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        fastInk.release()
        recognizer.close()
        super.onDestroy()
    }

    /** Never take over the whole screen in landscape; the field must stay visible. */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)

        // Pen writing never starts in password fields. Unless the keypad is chosen, hand over
        // to a keyboard that can type the password.
        if (info != null && isPasswordField(info) && !Prefs.passwordUsesKeypad(this)) {
            main.post { switchToSystemKeyboard() }
            return
        }

        // Picks up a language changed in the settings screen.
        recognizer.prepare(Prefs.language(this))

        // Bar, pad or keypad, depending on the field and the settings.
        if (wantedMode(info) != mode) setInputView(onCreateInputView())
        configureImeWindow()
        if (mode == Mode.PAD) scheduleArmPad()
        statusView?.text = statusLine(recognizer.status)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        disarmPadFastInk()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        disarmPadFastInk()
        // Typing the pad's leftover ink into the field before it closes.
        padInk?.let { if (!it.isEmpty) recognizePending(it) }
        super.onFinishInputView(finishingInput)
    }

    // ---------------------------------------------------------------- password fields

    private fun wantedMode(info: EditorInfo?): Mode = when {
        info != null && isPasswordField(info) ->
            if ((info.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER) Mode.PIN
            else Mode.PASSWORD
        Prefs.floatingPad(this) -> Mode.PAD
        else -> Mode.BAR
    }

    private fun isPasswordField(info: EditorInfo): Boolean {
        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** Switches to the keyboard used before Penscribe, or else any other enabled keyboard. */
    private fun switchToSystemKeyboard(): Boolean {
        if (switchToPreviousInputMethod()) return true
        val other = getSystemService(InputMethodManager::class.java)
            .enabledInputMethodList
            .firstOrNull { it.packageName != packageName }
        if (other == null) {
            toast("No other keyboard is enabled for typing passwords")
            return false
        }
        switchInputMethod(other.id)
        return true
    }

    // ---------------------------------------------------------------- keyboard views

    override fun onCreateInputView(): View {
        mode = wantedMode(currentInputEditorInfo)
        padInk = null
        pad = null
        statusView = null

        if (mode == Mode.PASSWORD || mode == Mode.PIN) {
            return PasswordKeypad(this, numeric = mode == Mode.PIN, listener = this)
        }

        val floating = mode == Mode.PAD
        val root = layoutInflater.inflate(
            if (floating) R.layout.floating_pad else R.layout.keyboard_bar, null
        )
        statusView = root.findViewById<TextView>(if (floating) R.id.pad_status else R.id.status)
            .also { it.text = statusLine(recognizer.status) }

        root.findViewById<View>(R.id.key_space).setOnClickListener {
            currentInputConnection?.commitText(" ", 1)
        }
        root.findViewById<View>(R.id.key_delete).setOnClickListener {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        root.findViewById<View>(R.id.key_enter).setOnClickListener {
            if (!sendDefaultEditorAction(true)) sendKeyChar('\n')
        }
        root.findViewById<View>(R.id.key_switch).setOnClickListener {
            // Over to another keyboard for typing; otherwise show the picker.
            if (!switchToPreviousInputMethod()) {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            }
        }

        if (floating) setUpPad(root as FrameLayout)
        return root
    }

    // PasswordKeypad.Listener

    override fun onKeyText(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    override fun onKeyDelete() {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun onKeyEnter() {
        if (!sendDefaultEditorAction(true)) sendKeyChar('\n')
    }

    override fun onKeySwitchKeyboard() {
        if (!switchToPreviousInputMethod()) {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
    }

    private fun statusLine(status: String): String = when {
        mode == Mode.PAD && recognizer.isReady -> "⠿ Penscribe"
        mode == Mode.PAD -> "⠿ $status"
        recognizer.isReady -> "✎ Write in any text field · $status"
        else -> "✎ $status"
    }

    /**
     * The keyboard window normally hugs the bottom of the screen. The floating pad needs it to
     * cover the whole screen so the pad can be dragged anywhere; [onComputeInsets] then tells
     * Android it takes up no space and only the pad catches touches.
     */
    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        if (mode == Mode.PAD) win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun configureImeWindow() {
        val win = window.window ?: return
        win.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (mode == Mode.PAD) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        if (mode == Mode.PAD) {
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Hear about the first touch outside the pad (see PadRoot.onOutsideTouch).
            win.addFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val padView = pad
        val decor = window.window?.decorView
        if (mode != Mode.PAD || padView == null || decor == null || !padView.isShown) return

        // The app keeps its full size: the pad floats over it rather than pushing it up.
        outInsets.contentTopInsets = decor.height
        outInsets.visibleTopInsets = decor.height
        // Only the pad takes touches; taps anywhere else go to the app underneath.
        val loc = IntArray(2)
        padView.getLocationInWindow(loc)
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(loc[0], loc[1], loc[0] + padView.width, loc[1] + padView.height)
    }

    // ---------------------------------------------------------------- floating pad

    @SuppressLint("ClickableViewAccessibility")
    private fun setUpPad(root: FrameLayout) {
        val density = resources.displayMetrics.density
        val padView = root.findViewById<View>(R.id.pad)
        pad = padView

        val ink = InkView(this).also {
            it.listener = this
            it.stylusOnly = true // a resting hand shouldn't draw
            it.holdCueMs = SPACE_MARK_HOLD_MS
            it.showDiagnostics = Prefs.diagnostics(this)
            it.background = DotGridDrawable(density)
        }
        root.findViewById<FrameLayout>(R.id.pad_ink_area).addView(
            ink, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
        )
        padInk = ink

        root.findViewById<View>(R.id.pad_close).setOnClickListener { requestHideSelf(0) }

        // After writing with fast ink, the e-ink panel can stay in its fast mode, which can stop
        // swipes working in the app. The first touch outside the pad releases it.
        (root as? PadRoot)?.onOutsideTouch = {
            if (padWroteFast) {
                padWroteFast = false
                fastInk.cycleRenderer()
            }
        }

        // Size and place the pad once the screen size is known, and again on rotation.
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if (r - l != or_ - ol || b - t != ob - ot) root.post { placePad(root, padView) }
        }

        // Drag the header to move the pad.
        var grabX = 0f
        var grabY = 0f
        root.findViewById<View>(R.id.pad_header).setOnTouchListener { _, e ->
            val lp = padView.layoutParams as FrameLayout.LayoutParams
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    grabX = e.rawX - lp.leftMargin
                    grabY = e.rawY - lp.topMargin
                    disarmPadFastInk() // re-armed where the pad lands
                }
                MotionEvent.ACTION_MOVE -> {
                    moveSnapped(root, padView, (e.rawX - grabX).toInt(), (e.rawY - grabY).toInt())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    savePadPosition(root, padView)
                    scheduleArmPad()
                }
            }
            true
        }
    }

    /** Sizes the pad to fit the screen and puts it where it was last left. */
    private fun placePad(root: FrameLayout, padView: View) {
        if (root.width == 0) return
        val density = resources.displayMetrics.density
        val lp = padView.layoutParams as FrameLayout.LayoutParams
        lp.width = minOf((PAD_MAX_WIDTH_DP * density).toInt(), root.width - (16 * density).toInt())
        lp.gravity = Gravity.TOP or Gravity.START
        padView.layoutParams = lp
        padView.post {
            val (fx, fy) = Prefs.padPosition(this)
            val freeX = (root.width - padView.width).coerceAtLeast(0)
            val freeY = (root.height - padView.height).coerceAtLeast(0)
            moveSnapped(root, padView, (fx * freeX).toInt(), (fy * freeY).toInt())
            scheduleArmPad()
        }
    }

    /** Moves the pad, keeping it fully on screen. */
    private fun moveSnapped(root: FrameLayout, padView: View, x: Int, y: Int) {
        val lp = padView.layoutParams as FrameLayout.LayoutParams
        lp.leftMargin = x.coerceIn(0, (root.width - padView.width).coerceAtLeast(0))
        lp.topMargin = y.coerceIn(0, (root.height - padView.height).coerceAtLeast(0))
        // A layout pass (not just a redraw) so the touchable area follows the pad.
        padView.layoutParams = lp
    }

    private fun savePadPosition(root: FrameLayout, padView: View) {
        val lp = padView.layoutParams as FrameLayout.LayoutParams
        val freeX = (root.width - padView.width).coerceAtLeast(1)
        val freeY = (root.height - padView.height).coerceAtLeast(1)
        Prefs.setPadPosition(this, lp.leftMargin.toFloat() / freeX, lp.topMargin.toFloat() / freeY)
    }

    // ---------------------------------------------------------------- Boox fast ink

    /** Arms fast ink over the pad once it has settled (debounced, so dragging doesn't re-arm). */
    private fun scheduleArmPad() {
        if (!FastInk.supported) return
        main.removeCallbacks(armPadRunnable)
        main.postDelayed(armPadRunnable, 150)
    }

    private fun armPadFastInk() {
        val ink = padInk ?: return
        val decor = window.window?.decorView ?: return
        if (mode != Mode.PAD || directSession || !ink.isShown || ink.width == 0) return
        val loc = IntArray(2)
        ink.getLocationOnScreen(loc)
        val area = android.graphics.Rect(loc[0], loc[1], loc[0] + ink.width, loc[1] + ink.height)
        ink.fastInk = fastInk.arm(decor, area, ink.inkWidthPx)
    }

    private fun disarmPadFastInk() {
        main.removeCallbacks(armPadRunnable)
        val ink = padInk ?: return
        if (ink.fastInk) {
            ink.fastInk = false
            fastInk.disarm()
        }
    }

    /** The pad has been written on with fast ink since the panel was last released. */
    private var padWroteFast = false

    /** Fast ink switched itself off: draw live ink normally everywhere again. */
    private fun fastInkGaveUp() {
        directInk?.fastInk = false
        padInk?.fastInk = false
    }

    // ---------------------------------------------------------------- direct writing session

    override fun onStartStylusHandwriting(): Boolean {
        val window = stylusHandwritingWindow ?: return false
        recognizer.prepare(Prefs.language(this))

        val view = directInk ?: InkView(this).also {
            it.listener = this
            directInk = it
        }
        // The system keeps the ink window between sessions but may recreate it
        // (e.g. after rotation), so reattach the view whenever the window changes.
        if (window !== attachedWindow) {
            // No title bar: must be requested before the first content is added.
            try {
                window.requestFeature(Window.FEATURE_NO_TITLE)
            } catch (_: RuntimeException) {
                // Content already installed on this window; nothing to do.
            }
            (view.parent as? ViewGroup)?.removeView(view)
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
        sessionStrokes = 0
        // Ink left from a previous session is typed rather than wiped.
        recognizePending(view)

        // Boox fast ink over the whole screen for this session (the pad's gives way meanwhile).
        directSession = true
        view.fastInk = false // the stroke that started the session is already under way
        if (FastInk.supported) {
            disarmPadFastInk()
            val decor = window.decorView
            decor.post {
                if (!directSession) return@post
                val loc = IntArray(2)
                decor.getLocationOnScreen(loc)
                val area = android.graphics.Rect(loc[0], loc[1], loc[0] + decor.width, loc[1] + decor.height)
                view.fastInk = fastInk.arm(decor, area, view.inkWidthPx)
            }
        }
        return true // accept the session; Android now routes pen events to our ink window
    }

    /**
     * Some themes (including the one Boox gives keyboards) mark windows as "floating", which
     * makes Android shrink the ink window to fit its content and centre it. Pen coordinates
     * still arrive in full-screen terms, so the ink lands to one side of the pen.
     * Force the window back to covering the whole screen from the top-left corner.
     */
    private fun makeFullScreen(window: Window) {
        val lp = window.attributes
        val needsUpdate = lp.width != ViewGroup.LayoutParams.MATCH_PARENT ||
            lp.height != ViewGroup.LayoutParams.MATCH_PARENT ||
            lp.gravity != (Gravity.TOP or Gravity.START) ||
            lp.x != 0 || lp.y != 0 || lp.dimAmount != 0f
        if (!needsUpdate) return

        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            dimAmount = 0f
        }
        // The system adds the ink window before we get to set it up, so push the new
        // size to the window manager if it's already on screen.
        val decor = window.decorView
        if (decor.isAttachedToWindow) {
            try {
                window.context.getSystemService(WindowManager::class.java)
                    .updateViewLayout(decor, window.attributes)
            } catch (e: IllegalArgumentException) {
                android.util.Log.w("Penscribe", "Couldn't resize ink window", e)
            }
        }
    }

    override fun onFinishStylusHandwriting() {
        main.removeCallbacks(endSessionRunnable)
        directSession = false
        directInk?.let { if (it.fastInk) { it.fastInk = false; fastInk.disarm() } }
        if (mode == Mode.PAD && isInputViewShown) scheduleArmPad()
        // Don't lose a word written just before the session ended.
        directInk?.let {
            if (pendingView === it) main.removeCallbacks(recognizeRunnable)
            recognizePending(it)
        }
    }

    // ---------------------------------------------------------------- strokes

    override fun onStrokeStarted(view: InkView) {
        main.removeCallbacks(recognizeRunnable)
        main.removeCallbacks(endSessionRunnable)
        // Ink left waiting on the other surface: type it now rather than lose it.
        val other = pendingView
        if (other != null && other !== view) recognizePending(other)
    }

    override fun onStrokeFinished(view: InkView, stroke: InkStroke) {
        val density = resources.displayMetrics.density
        if (Prefs.diagnostics(this)) showGestureDiagnostics(stroke, density)

        val onPad = view === padInk
        val pendingOthers = view.snapshot().any { it !== stroke && it !in inFlight }
        if (view.fastInk) {
            fastInk.checkStroke(stroke.points.first().t) { fastInkGaveUp() }
            if (onPad) padWroteFast = true
        }

        if (view === directInk) {
            sessionStrokes++
            // A tiny, quick first stroke was the pen tapping the field, which Android took as
            // the start of writing. End the session (otherwise pen strokes anywhere on screen
            // keep going to the keyboard) and open the keyboard view as a tap would.
            if (sessionStrokes == 1 && !pendingOthers && isTap(stroke)) {
                view.remove(listOf(stroke))
                finishStylusHandwriting()
                requestShowSelf(0)
                return
            }
        }

        when {
            // A ⊔ with a hold at the bottom-right corner; without the hold it's a "u".
            ScratchDetector.isSpaceMark(stroke, density) &&
                ScratchDetector.cornerHoldMs(stroke, density) >= SPACE_MARK_HOLD_MS ->
                handleSpaceMark(view, stroke)
            ScratchDetector.isScratch(stroke, density) -> handleScratch(view, stroke)
            // On the pad there's no field text under the pen, so the gestures below would
            // only ever be writing there.
            onPad -> scheduleRecognize(view)
            // A wavy line could be "mmm" or "www", so only try it as a scratch when it's
            // a stroke on its own. If there's no word under it, it's read as writing.
            !pendingOthers && ScratchDetector.isWavy(stroke, density) -> handleWavy(view, stroke)
            // A vertical line through a line of text adds or removes the space there.
            // Anywhere else it's an "l", "I" or "1".
            !pendingOthers && ScratchDetector.isVerticalLine(stroke, density) &&
                textLineUnder(stroke) != null ->
                handleJoinOrSplit(view, stroke, textLineUnder(stroke)!!)
            else -> scheduleRecognize(view)
        }
    }

    private fun isTap(stroke: InkStroke): Boolean {
        val maxSize = TAP_MAX_SIZE_DP * resources.displayMetrics.density
        return stroke.bounds.width() <= maxSize && stroke.bounds.height() <= maxSize &&
            stroke.durationMs <= TAP_MAX_MS
    }

    private fun showGestureDiagnostics(stroke: InkStroke, density: Float) {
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

    // ---------------------------------------------------------------- recognition

    private fun scheduleRecognize(view: InkView) {
        pendingView = view
        main.removeCallbacks(recognizeRunnable)
        main.postDelayed(recognizeRunnable, RECOGNIZE_DELAY_MS)
    }

    private fun recognizePending(view: InkView) {
        if (pendingView === view) pendingView = null
        val batch = view.snapshot().filter { it !in inFlight }
        if (batch.isEmpty()) return

        if (!recognizer.isReady) {
            view.remove(batch)
            flushPendingSpaces()
            toast(recognizer.status)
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
            scheduleEndIfIdle(view)
        }
    }

    /** Types [text] at the cursor, adding a space first if a typist would. */
    private fun commitRecognized(text: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(100, 0) ?: ""
        val spaced = if (Spacing.needsSpaceBefore(before, text)) " $text" else text
        ic.commitText(spaced, 1)
    }

    /** Ends a direct-writing session once its ink is all typed. The pad has no session. */
    private fun scheduleEndIfIdle(view: InkView) {
        if (view === directInk && view.isEmpty && inFlight.isEmpty()) {
            main.postDelayed(endSessionRunnable, END_SESSION_DELAY_MS)
        }
    }

    // ---------------------------------------------------------------- scratch out

    private fun handleScratch(view: InkView, scratch: InkStroke) {
        val others = view.snapshot().filter { it !== scratch && it !in inFlight }
        val crossedOut = others.filter { RectF.intersects(it.bounds, scratch.bounds) }

        when {
            crossedOut.isNotEmpty() -> {
                // Scratching over ink that hasn't become text yet: just rub that ink out.
                if (Prefs.diagnostics(this)) toast("Scratch rubbed out ${crossedOut.size} unfinished stroke(s)")
                view.remove(crossedOut + scratch)
                if (others.size > crossedOut.size) scheduleRecognize(view)
            }
            view === padInk -> {
                // Scratching on an empty pad deletes the last word typed.
                view.remove(listOf(scratch))
                deletePreviousWord()
            }
            else -> {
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
        }
        scheduleEndIfIdle(view)
    }

    /** Deletes the word before the cursor, and any spaces between it and the cursor. */
    private fun deletePreviousWord() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(64, 0) ?: return
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        while (i > 0 && !before[i - 1].isWhitespace()) i--
        val count = before.length - i
        if (count > 0) ic.deleteSurroundingText(count, 0)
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
            scheduleRecognize(view)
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
                recognizePending(view)
            }
            inFlight.isNotEmpty() -> pendingSpaces++
            view === padInk -> currentInputConnection?.commitText(" ", 1)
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
        if (InsertGesture::class.java !in supported) {
            ic.commitText(" ", 1)
            return
        }
        val box = mark.screenBounds()
        // Aim at the middle of the text line the mark sits on, if we know where it is.
        val line = textLines.firstOrNull { box.centerY() > it.top && box.centerY() < it.bottom }
        val point = PointF(box.centerX(), line?.centerY() ?: box.centerY())
        val gesture = InsertGesture.Builder()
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
    private var textLines: List<RectF> = emptyList()

    /** Ask the field to keep us told where its lines of text are on screen. */
    private fun requestLineBounds() {
        textLines = emptyList()
        currentInputConnection?.requestCursorUpdates(
            InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR,
            InputConnection.CURSOR_UPDATE_FILTER_VISIBLE_LINE_BOUNDS,
        )
    }

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        // Line bounds are in the field's own coordinates; the matrix converts them to screen.
        textLines = info.visibleLineBounds.map { line ->
            RectF(line).also { info.matrix.mapRect(it) }
        }
    }

    /**
     * The text line a vertical stroke crosses, if the stroke is clearly inside it
     * (not just before its first character or after its last).
     */
    private fun textLineUnder(stroke: InkStroke): RectF? {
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

    private fun handleJoinOrSplit(view: InkView, stroke: InkStroke, line: RectF) {
        val ic = currentInputConnection
        val supported = currentInputEditorInfo?.supportedHandwritingGestures.orEmpty()
        if (ic == null || JoinOrSplitGesture::class.java !in supported) {
            scheduleRecognize(view)
            return
        }
        // Aim at the middle of the text line, at the line's horizontal position.
        val point = PointF(stroke.screenBounds().centerX(), line.centerY())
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
                scheduleRecognize(view)
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
