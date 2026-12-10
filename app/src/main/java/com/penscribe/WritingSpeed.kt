package com.penscribe

/**
 * Learns how fast you normally write, from your recent handwriting strokes, so gestures that
 * should be drawn deliberately (the ⊔ space mark) can be told apart from letters written
 * at normal speed.
 */
class WritingSpeed(private val density: Float) {

    private companion object {
        /** Strokes remembered. */
        const val HISTORY = 40
        /** Strokes needed before trusting what we've learned over the default. */
        const val MIN_SAMPLES = 8
        /** Typical handwriting speed before we've seen any, in dp per second. */
        const val DEFAULT_DP_PER_SECOND = 250f
    }

    private val recent = ArrayDeque<Float>()

    /** Record a stroke that was ordinary handwriting. */
    fun addWriting(stroke: InkStroke) {
        val s = stroke.speed
        if (s <= 0f || stroke.points.size < 4) return
        recent.addLast(s)
        if (recent.size > HISTORY) recent.removeFirst()
    }

    /** Your typical (median) writing speed, in pixels per second. */
    val typical: Float
        get() {
            if (recent.size < MIN_SAMPLES) return DEFAULT_DP_PER_SECOND * density
            val sorted = recent.sorted()
            return sorted[sorted.size / 2]
        }

    fun toDp(pxPerSecond: Float): Int = (pxPerSecond / density).toInt()
}
