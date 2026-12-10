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
}
