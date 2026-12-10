package com.penscribe

import android.content.Context

object Prefs {
    private const val FILE = "penscribe"
    private const val KEY_LANGUAGE = "language"
    const val DEFAULT_LANGUAGE = "en-US"

    fun language(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, DEFAULT_LANGUAGE) ?: DEFAULT_LANGUAGE

    fun setLanguage(context: Context, tag: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANGUAGE, tag).apply()
    }

    private const val KEY_PEN_WORKED = "pen_worked"
    private const val KEY_DIAGNOSTICS = "diagnostics"

    /** True once Android has started at least one pen-writing session with Penscribe. */
    fun penWorked(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_PEN_WORKED, false)

    fun markPenWorked(context: Context) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PEN_WORKED, false)) {
            prefs.edit().putBoolean(KEY_PEN_WORKED, true).apply()
        }
    }

    /** Show pen coordinates and a crosshair on the ink, for lining the ink up with the pen. */
    fun diagnostics(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_DIAGNOSTICS, false)

    fun setDiagnostics(context: Context, on: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DIAGNOSTICS, on).apply()
    }

    private const val KEY_FLOATING_PAD = "floating_pad"
    private const val KEY_PASSWORD_MODE = "password_mode"
    private const val KEY_PAD_X = "pad_x"
    private const val KEY_PAD_Y = "pad_y"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Write in a movable floating pad instead of showing the bottom bar. */
    fun floatingPad(context: Context): Boolean = prefs(context).getBoolean(KEY_FLOATING_PAD, false)

    fun setFloatingPad(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_FLOATING_PAD, on).apply()
    }

    /**
     * In password fields (where Android doesn't allow pen writing): true shows Penscribe's own
     * typing keypad; false switches to the keyboard used before Penscribe.
     */
    fun passwordUsesKeypad(context: Context): Boolean =
        prefs(context).getString(KEY_PASSWORD_MODE, "keypad") == "keypad"

    fun setPasswordUsesKeypad(context: Context, keypad: Boolean) {
        prefs(context).edit().putString(KEY_PASSWORD_MODE, if (keypad) "keypad" else "system").apply()
    }

    /**
     * Where the floating pad sits, as fractions (0–1) of the space it can move in, so the
     * position survives rotation. Defaults to centred, a little below the middle.
     */
    fun padPosition(context: Context): Pair<Float, Float> =
        prefs(context).getFloat(KEY_PAD_X, 0.5f) to prefs(context).getFloat(KEY_PAD_Y, 0.6f)

    fun setPadPosition(context: Context, x: Float, y: Float) {
        prefs(context).edit().putFloat(KEY_PAD_X, x).putFloat(KEY_PAD_Y, y).apply()
    }

    private const val KEY_FAST_INK = "fast_ink"

    /** Boox fast ink (only used on Boox tablets). On by default. */
    fun fastInk(context: Context): Boolean = prefs(context).getBoolean(KEY_FAST_INK, true)

    fun setFastInk(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_FAST_INK, on).apply()
    }
}
