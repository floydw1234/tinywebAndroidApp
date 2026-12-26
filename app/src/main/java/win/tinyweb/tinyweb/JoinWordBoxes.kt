package win.tinyweb.tinyweb

/**
 * The three invite words, one box each (Will, Dec 26: "the three words
 * should be in 3 boxes like they had before"). What one box takes in:
 * a space or a comma ends the word and moves on, and several words typed
 * or pasted into one box spread over it and the boxes after it. Capitals
 * are dropped; the word key ignores them anyway.
 */
object JoinWordBoxes {
    const val COUNT = 3

    /** The boxes after [box] took [typed], and the box to move to (null to stay). */
    data class Typed(val words: List<String>, val moveTo: Int?)

    fun type(words: List<String>, box: Int, typed: String): Typed {
        require(words.size == COUNT && box in 0 until COUNT)
        val lower = typed.lowercase()
        val parts = lower.split(Regex("[\\s,]+"))
        val ended = parts.size > 1 // a space or comma was typed
        val tokens = parts.filter { it.isNotEmpty() }
        if (!ended) {
            return Typed(words.toMutableList().also { it[box] = lower }, null)
        }
        val next = words.toMutableList()
        var at = box
        if (tokens.isEmpty()) next[box] = ""
        for (token in tokens) {
            if (at >= COUNT) break
            next[at] = token
            at++
        }
        // Past the last word filled: the next box, or stay on the third.
        val moveTo = if (tokens.isEmpty()) null else minOf(box + tokens.size, COUNT - 1).takeIf { it != box || tokens.size > 1 }
        return Typed(next, moveTo)
    }

    /** Backspace in an empty box goes back one; anywhere else it just deletes. */
    fun backFrom(words: List<String>, box: Int): Int? =
        if (box > 0 && words[box].isEmpty()) box - 1 else null

    fun complete(words: List<String>): Boolean = words.size == COUNT && words.all { it.isNotBlank() }

    /** What the join sends: the three words, one space apart. */
    fun joined(words: List<String>): String = words.joinToString(" ") { it.trim() }
}
