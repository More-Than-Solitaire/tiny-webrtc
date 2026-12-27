package org.morethansolitaire.tinywebrtc.engine

/**
 * Reads what a page posted, from the start on. Kotlin has functions for that, such as `split`, but in an app that uses none of them yet they're larger
 * than all of this.
 */
internal class Reader(private val text: String) {
    /** Where it goes on */
    private var at = 0

    /** Whether everything was read */
    val isDone: Boolean get() = at >= text.length

    /** What's there up to the next space or the end of the line, neither of which is in it */
    fun word(): String {
        val from = at
        while (at < text.length && text[at] != ' ' && text[at] != '\n') at++
        return text.substring(from, at++)
    }

    /** The same as a number */
    fun number(): Int = word().toInt()

    /** The rest of the line, empty at the end */
    fun line(): String {
        if (isDone) return ""
        val from = at
        while (at < text.length && text[at] != '\n') at++
        return text.substring(from, at++)
    }

    /** All that's left, with every line */
    fun rest(): String = if (isDone) "" else text.substring(at).also { at = text.length }
}
