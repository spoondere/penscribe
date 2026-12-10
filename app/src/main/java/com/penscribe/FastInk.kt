package com.penscribe

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View

/**
 * Boox fast ink: on Onyx Boox tablets, the e-ink controller draws the pen's line while you write
 * (about 20 ms behind the nib instead of 150–300 ms). Penscribe still draws the finished stroke
 * itself and recognises it from its own pen points.
 *
 * This class holds no Onyx code: it only creates [BooxInk] on a Boox, so other devices never
 * load the SDK. Any failure switches fast ink off for the rest of the run and normal ink is
 * used, so no stroke is ever lost.
 *
 * Self-check: the SDK reports each pen-down it sees. If two strokes in a row go unseen, the
 * layer isn't working on this firmware, so it switches itself off.
 */
class FastInk(private val context: Context) {

    companion object {
        /** An Onyx Boox on Android 9 or later. */
        val supported: Boolean =
            Build.MANUFACTURER.equals("ONYX", ignoreCase = true) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

        private const val TAG = "PenscribeFastInk"

        /** Strokes that start this soon after arming aren't checked: the layer may not be ready. */
        private const val SETTLE_MS = 400L
        /** How long after a stroke to check the SDK saw it. */
        private const val CHECK_DELAY_MS = 300L
        /** The SDK's pen-down may come slightly before Android's. */
        private const val PEN_DOWN_SLACK_MS = 500L
        private const val MISSES_TO_GIVE_UP = 2

        /** Set when fast ink has switched itself off; cleared by switching it on again in settings. */
        @Volatile var failed = false
        private var seen = 0
        private var misses = 0
        private val log = ArrayDeque<String>()

        /** A line for the setup screen's status box and logcat (tag PenscribeFastInk). */
        fun note(line: String) {
            Log.i(TAG, line)
            synchronized(log) {
                log.addLast(line)
                while (log.size > 10) log.removeFirst()
            }
        }

        /** Status for the setup screen. */
        fun status(context: Context): String = synchronized(log) {
            val head = when {
                !supported -> "Not a Boox device."
                !Prefs.fastInk(context) -> "Off."
                failed -> "Off for now (switched itself off; see below). Turn it off and on to try again."
                else -> "On. Strokes drawn by the Boox layer: $seen."
            }
            (listOf(head) + log.toList().takeLast(6)).joinToString("\n")
        }

        /** Fresh start after the user switches fast ink back on. */
        fun reset() {
            failed = false
            misses = 0
            note("switched on in settings")
        }
    }

    private val main = Handler(Looper.getMainLooper())

    /** One SDK helper per host view (the handwriting window, the keyboard window). */
    private val helpers = HashMap<View, BooxInk>()
    private var armed: BooxInk? = null
    private var armedAt = 0L

    val active: Boolean get() = armed != null

    /**
     * Starts fast ink over [area] (screen pixels) for [host]'s window. Returns false if it's
     * unavailable or switched off, in which case normal ink should draw live.
     */
    fun arm(host: View, area: Rect, widthPx: Float): Boolean {
        if (!supported || failed || !Prefs.fastInk(context) || area.isEmpty) return false
        disarm()
        return try {
            val ink = helpers.getOrPut(host) { BooxInk(host).also { note("SDK started") } }
            ink.arm(area, widthPx)
            armed = ink
            armedAt = android.os.SystemClock.uptimeMillis()
            note("armed: ${area.toShortString()}")
            true
        } catch (t: Throwable) {
            giveUp("couldn't start: ${t.javaClass.simpleName}: ${t.message}", t)
            false
        }
    }

    fun disarm() {
        val ink = armed ?: return
        armed = null
        try {
            ink.off()
        } catch (t: Throwable) {
            Log.w(TAG, "off", t)
        }
    }

    /**
     * Checks that the SDK saw the stroke that started at [strokeStart] (uptime ms). If it misses
     * twice in a row, fast ink switches off and [onGiveUp] restores normal live ink.
     */
    fun checkStroke(strokeStart: Long, onGiveUp: () -> Unit) {
        val ink = armed ?: return
        if (strokeStart < armedAt + SETTLE_MS) return
        main.postDelayed({
            if (ink.lastPenDownAt >= strokeStart - PEN_DOWN_SLACK_MS) {
                seen++
                misses = 0
            } else {
                misses++
                note("a pen stroke wasn't seen by the Boox layer ($misses in a row)")
                if (misses >= MISSES_TO_GIVE_UP) {
                    giveUp("switched off: the Boox layer isn't seeing the pen here", null)
                    onGiveUp()
                }
            }
        }, CHECK_DELAY_MS)
    }

    /** Lets the panel leave its fast mode after writing, so normal screen updates look right. */
    fun cycleRenderer() {
        try {
            armed?.cycleRenderer()
        } catch (t: Throwable) {
            Log.w(TAG, "cycleRenderer", t)
        }
    }

    fun release() {
        disarm()
        helpers.clear()
    }

    private fun giveUp(reason: String, t: Throwable?) {
        Log.w(TAG, reason, t)
        note(reason)
        failed = true
        disarm()
    }
}
