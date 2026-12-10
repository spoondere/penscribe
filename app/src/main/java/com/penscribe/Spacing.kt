package com.penscribe

/**
 * Decides whether recognised text needs a space in front of it, the way a person typing
 * would: "Hello world", "Hello,", "(word)", "well-known", "she said \"hi\"".
 */
object Spacing {

    /** After these, the next word follows straight on: "(word", "well-known", "@name". */
    private const val OPENERS = "([{<“‘«¿¡/@#-–—"

    /** These attach to the word before them: "word,", "word)", "50%". */
    private const val ATTACH_LEFT = ".,;:!?)]}>%”’»…-–—/"

    /**
     * @param before the text just before the cursor (a line or so is plenty)
     * @param text the recognised text about to be typed
     */
    fun needsSpaceBefore(before: CharSequence, text: String): Boolean {
        if (before.isEmpty() || text.isEmpty()) return false
        val prev = before[before.length - 1]
        val first = text[0]

        if (prev.isWhitespace()) return false
        if (prev in OPENERS) return false
        if (first.isWhitespace()) return false
        if (first in ATTACH_LEFT) return false

        // Straight quotes can open or close. One at the start of the text or after a
        // space opens a quotation, so the next word follows straight on: "\"hi".
        if (prev == '"' || prev == '\'') {
            val beforeQuote = if (before.length >= 2) before[before.length - 2] else ' '
            // Only treat it as opening if it's an opening quote (an even count before it).
            if (beforeQuote.isWhitespace() || beforeQuote in OPENERS) return false
        }
        // A straight double quote closes a quotation if one is already open on this line.
        if (first == '"') {
            val line = before.substring(before.lastIndexOf('\n') + 1)
            if (line.count { it == '"' } % 2 == 1) return false
        }
        // An apostrophe at the start of new text is almost always a contraction: "don" + "'t".
        if (first == '\'' || first == '’') return false

        return true
    }
}
