package com.penscribe

import kotlin.math.max

/**
 * Recognises scratch-out strokes, the way you'd cross a word out on paper.
 *
 * Two shapes:
 *  - **Back-and-forth** ([isScratch]): the pen zig-zags left and right over the word.
 *    Handwriting rarely does this, so it is always treated as a scratch.
 *  - **Wavy** ([isWavy]): the pen waves up and down while moving along the word.
 *    This looks the same as writing "mmm" or "www", so callers should only treat it as a
 *    scratch if there is actually text underneath it, and otherwise recognise it as writing.
 *
 * Also recognises the vertical line used to join or split words ([isVerticalLine]) and
 * the "⊔" space mark ([isSpaceMark], confirmed by a hold at its corner: [cornerHoldMs]).
 */
object ScratchDetector {

    const val MIN_REVERSALS = 3
    const val MIN_WAVES = 5
    /** How many widths of travel a back-and-forth scratch needs, at least. */
    const val MIN_SCRATCH_PASSES = 3f

    fun isScratch(stroke: InkStroke, density: Float): Boolean =
        reversals(stroke, density) >= MIN_REVERSALS

    fun isWavy(stroke: InkStroke, density: Float): Boolean =
        waves(stroke, density) >= MIN_WAVES

    /**
     * How many times the stroke changes horizontal direction by a big enough swing,
     * or 0 if its shape rules it out as a back-and-forth scratch.
     */
    fun reversals(stroke: InkStroke, density: Float): Int {
        if (stroke.points.size < 8) return 0
        val width = stroke.bounds.width()
        val height = stroke.bounds.height()
        if (width < 20f * density) return 0
        // A back-and-forth scratch is wide and fairly flat. Tall zig-zags are more likely letters.
        if (height > width * 1.5f) return 0
        // A real scratch goes back and forth over the same ground, so the pen travels several
        // times the stroke's width. Curly handwriting (a cursive "ee", "ll") moves along
        // instead, travelling only about twice its width.
        if (stroke.length < width * MIN_SCRATCH_PASSES) return 0
        // Each swing must cover a good share of the width, so the small back-and-forth
        // inside letters like "e" or "s" doesn't count.
        return countTurns(stroke.points.map { it.x }, max(6f * density, width * 0.2f))
    }

    /**
     * How many times the stroke changes vertical direction by a big enough swing,
     * or 0 if it's too small to be a wavy scratch.
     */
    fun waves(stroke: InkStroke, density: Float): Int {
        if (stroke.points.size < 8) return 0
        val width = stroke.bounds.width()
        val height = stroke.bounds.height()
        if (height < 8f * density || width < 20f * density) return 0
        // Swings must cover most of the stroke's height, so the small bumps in ordinary
        // handwriting don't count; a scratch goes fully up and fully down each time.
        return countTurns(stroke.points.map { it.y }, max(6f * density, height * 0.4f))
    }

    /**
     * A single, nearly straight up-and-down line: the join/split gesture.
     * (It's also how "l", "I" and "1" are written, so callers decide by what's under it.)
     */
    fun isVerticalLine(stroke: InkStroke, density: Float): Boolean {
        val pts = stroke.points
        if (pts.size < 4) return false
        val width = stroke.bounds.width()
        val height = stroke.bounds.height()
        if (height < 16f * density) return false
        if (width > height * 0.25f) return false
        // No doubling back: one stroke straight down (or up).
        if (countTurns(pts.map { it.y }, max(4f * density, height * 0.15f)) > 0) return false
        // Roughly straight: the path isn't much longer than the line itself.
        var length = 0f
        for (i in 1 until pts.size) {
            length += kotlin.math.hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        return length < height * 1.3f
    }

    /**
     * The proofreader's space mark "⊔": down, flat along the bottom, back up.
     * Kept strict so a "u" isn't mistaken for it: wider than tall, a flat bottom covering most
     * of the width, starting top-left, ending top-right, and no tail after it.
     */
    fun isSpaceMark(stroke: InkStroke, density: Float): Boolean {
        val pts = stroke.points
        if (pts.size < 6) return false
        val b = stroke.bounds
        val width = b.width()
        val height = b.height()
        if (width < 16f * density || height < 8f * density) return false
        if (width < height * 1.3f) return false

        val first = pts.first()
        val last = pts.last()
        // Starts at the top-left and ends at the top-right.
        if (first.y > b.top + height * 0.35f || last.y > b.top + height * 0.35f) return false
        if (first.x > b.left + width * 0.25f || last.x < b.right - width * 0.25f) return false

        // Exactly one turn vertically (down, then up) and none horizontally (always rightwards).
        if (countTurns(pts.map { it.y }, height * 0.5f) != 1) return false
        if (countTurns(pts.map { it.x }, max(4f * density, width * 0.15f)) != 0) return false

        // Flat bottom with corners: the points along the bottom quarter span at least 3/4 of
        // the width. (A round "u" only manages about 2/3.)
        val bottomBand = b.bottom - height * 0.25f
        val bottomXs = pts.filter { it.y >= bottomBand }.map { it.x }
        if (bottomXs.isEmpty()) return false
        return (bottomXs.max() - bottomXs.min()) >= width * 0.75f
    }

    /**
     * How long the pen rested at the ⊔'s bottom-right corner before going up, in ms.
     * The corner is the lowest point in the right half of the mark; the hold is the time
     * from the pen arriving within a small radius of it to leaving that radius.
     */
    fun cornerHoldMs(stroke: InkStroke, density: Float): Long {
        val pts = stroke.points
        if (pts.size < 2) return 0
        val b = stroke.bounds
        var corner = -1
        for (i in pts.indices) {
            if (pts[i].x >= b.centerX() && (corner < 0 || pts[i].y >= pts[corner].y)) corner = i
        }
        if (corner < 0) return 0

        // Small enough to ignore the strokes either side, big enough for pen wobble.
        val radius = max(5f * density, b.width() * 0.06f)
        val c = pts[corner]
        fun near(i: Int) = kotlin.math.hypot(pts[i].x - c.x, pts[i].y - c.y) <= radius

        var first = corner
        while (first > 0 && near(first - 1)) first--
        var last = corner
        while (last < pts.size - 1 && near(last + 1)) last++
        // The pen may send no samples while perfectly still, so measure up to the first
        // sample after it moves away: that gap is the hold.
        val leave = if (last < pts.size - 1) last + 1 else last
        return pts[leave].t - pts[first].t
    }

    /** Counts direction changes along one axis, ignoring swings smaller than [minSwing]. */
    private fun countTurns(values: List<Float>, minSwing: Float): Int {
        var turns = 0
        var direction = 0 // 1 = increasing, -1 = decreasing, 0 = not yet known
        var extreme = values.first()

        for (v in values) {
            when (direction) {
                0 -> when {
                    v - extreme > minSwing -> { direction = 1; extreme = v }
                    extreme - v > minSwing -> { direction = -1; extreme = v }
                }
                1 -> when {
                    v > extreme -> extreme = v
                    extreme - v > minSwing -> { turns++; direction = -1; extreme = v }
                }
                -1 -> when {
                    v < extreme -> extreme = v
                    v - extreme > minSwing -> { turns++; direction = 1; extreme = v }
                }
            }
        }
        return turns
    }
}
