package com.penscribe

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A plain typing keypad for password fields, where Android doesn't allow pen writing.
 * Penscribe shows it instead of handing over to another keyboard, so it stays the active
 * keyboard and the pen is back as soon as you leave the field.
 *
 * Deliberately simple: no suggestions, no key pop-ups (they flicker on E Ink), and nothing
 * typed here is stored or logged.
 */
@SuppressLint("ViewConstructor")
class PasswordKeypad(
    context: Context,
    /** A PIN or other number-only password: show a number pad. */
    private val numeric: Boolean,
    private val listener: Listener,
) : LinearLayout(context) {

    interface Listener {
        fun onKeyText(text: String)
        fun onKeyDelete()
        fun onKeyEnter()
        fun onKeySwitchKeyboard()
    }

    private enum class Page { LETTERS, SYMBOLS, MORE_SYMBOLS }
    private enum class Shift { OFF, ONCE, LOCKED }

    private var page = Page.LETTERS
    private var shift = Shift.OFF
    private var lastShiftTap = 0L

    private val density = resources.displayMetrics.density

    /** One key: what it shows, how wide it is (a letter key is 1), and what it does. */
    private class Key(
        val label: String,
        val weight: Float = 1f,
        val accent: Boolean = false,
        val repeat: Boolean = false,
        val action: () -> Unit,
    )

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.WHITE)
        val pad = (6 * density).toInt()
        setPadding(pad, pad, pad, pad)
        build()
    }

    private fun build() {
        removeAllViews()
        addView(TextView(context).apply {
            text = "Password · typed with Penscribe's keypad"
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(Color.rgb(0x6B, 0x6B, 0x6B))
            setPadding((6 * density).toInt(), 0, 0, (4 * density).toInt())
        })
        if (numeric) buildNumberPad() else when (page) {
            Page.LETTERS -> buildLetters()
            Page.SYMBOLS -> buildSymbols()
            Page.MORE_SYMBOLS -> buildMoreSymbols()
        }
    }

    // ---------------------------------------------------------------- pages

    private fun buildLetters() {
        row("qwertyuiop".map { letter(it) })
        row("asdfghjkl".map { letter(it) })
        row(listOf(shiftKey()) + "zxcvbnm".map { letter(it) } + deleteKey())
        bottomRow(Key("?123", 1.5f) { page = Page.SYMBOLS; build() })
    }

    private fun buildSymbols() {
        row("1234567890".map { text(it.toString()) })
        row("@#\$_&-+()/".map { text(it.toString()) })
        row(
            listOf(Key("=\\<", 1.5f) { page = Page.MORE_SYMBOLS; build() }) +
                "*\"':;!?".map { text(it.toString()) } + deleteKey()
        )
        bottomRow(Key("ABC", 1.5f) { page = Page.LETTERS; build() })
    }

    private fun buildMoreSymbols() {
        row("~`|\\{}[]<>".map { text(it.toString()) })
        row("^%=€£¥°•".map { text(it.toString()) })
        row(listOf(Key("?123", 1.5f) { page = Page.SYMBOLS; build() }, deleteKey()))
        bottomRow(Key("ABC", 1.5f) { page = Page.LETTERS; build() })
    }

    private fun buildNumberPad() {
        row("123".map { text(it.toString()) }, keyHeightDp = 60)
        row("456".map { text(it.toString()) }, keyHeightDp = 60)
        row("789".map { text(it.toString()) }, keyHeightDp = 60)
        row(
            listOf(
                Key("⌨") { listener.onKeySwitchKeyboard() },
                text("0"),
                deleteKey(weight = 1f),
            ),
            keyHeightDp = 60,
        )
        row(listOf(Key("↵", 3f, accent = true) { listener.onKeyEnter() }), keyHeightDp = 60)
    }

    private fun bottomRow(pageKey: Key) {
        row(
            listOf(
                pageKey,
                Key("⌨") { listener.onKeySwitchKeyboard() },
                text(","),
                Key("space", 4f) { listener.onKeyText(" ") },
                text("."),
                Key("↵", 1.5f, accent = true) { listener.onKeyEnter() },
            )
        )
    }

    // ---------------------------------------------------------------- keys

    private fun letter(c: Char): Key {
        val shown = if (shift == Shift.OFF) c.toString() else c.uppercaseChar().toString()
        return Key(shown) {
            listener.onKeyText(shown)
            if (shift == Shift.ONCE) {
                shift = Shift.OFF
                build()
            }
        }
    }

    private fun text(s: String) = Key(s) { listener.onKeyText(s) }

    /** Tap for one capital; tap twice quickly to lock capitals; tap again to turn off. */
    private fun shiftKey() = Key(
        label = if (shift == Shift.LOCKED) "⇪" else "⇧",
        weight = 1.5f,
        accent = shift != Shift.OFF,
    ) {
        val now = System.currentTimeMillis()
        shift = when {
            shift == Shift.ONCE && now - lastShiftTap < 400 -> Shift.LOCKED
            shift == Shift.OFF -> Shift.ONCE
            else -> Shift.OFF
        }
        lastShiftTap = now
        build()
    }

    private fun deleteKey(weight: Float = 1.5f) =
        Key("⌫", weight, repeat = true) { listener.onKeyDelete() }

    // ---------------------------------------------------------------- layout

    /** Lays out a row of keys. Rows are 10 units wide, so keys line up between rows. */
    private fun row(keys: List<Key>, keyHeightDp: Int = 52) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            weightSum = if (numeric) 3f else 10f
        }
        val used = keys.sumOf { it.weight.toDouble() }.toFloat()
        val side = ((row.weightSum - used) / 2f).coerceAtLeast(0f)
        if (side > 0f) row.addView(View(context), LayoutParams(0, 1, side))
        for (key in keys) row.addView(button(key), LayoutParams(0, (keyHeightDp * density).toInt(), key.weight))
        if (side > 0f) row.addView(View(context), LayoutParams(0, 1, side))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun button(key: Key): Button = Button(context).apply {
        text = key.label
        isAllCaps = false
        typeface = Typeface.MONOSPACE
        textSize = 20f
        setTextColor(Color.BLACK)
        setBackgroundResource(if (key.accent) R.drawable.button_accent else R.drawable.button_outline)
        stateListAnimator = null
        minWidth = 0
        minHeight = 0
        minimumWidth = 0
        minimumHeight = 0
        setPadding(0, 0, 0, 0)
        val gap = (3 * density).toInt()
        // Inset rather than margins, so the whole cell stays tappable.
        background = android.graphics.drawable.InsetDrawable(background, gap)

        if (key.repeat) {
            // Delete repeats while held: once straight away, then faster after a pause.
            val repeat = object : Runnable {
                override fun run() {
                    key.action()
                    postDelayed(this, 60)
                }
            }
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        key.action()
                        v.postDelayed(repeat, 400)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.removeCallbacks(repeat)
                }
                true
            }
        } else {
            setOnClickListener { key.action() }
        }
    }
}
