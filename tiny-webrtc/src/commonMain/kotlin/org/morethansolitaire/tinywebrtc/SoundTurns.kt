package org.morethansolitaire.tinywebrtc

/**
 * Whose turn it is among the app's pages [P], where the system lets one be heard at a time and pauses the others for good, as iOS does: once that one is through, the one before it
 * goes on. [later] runs something in a moment, [goOn] has a page play. Not for several threads at once.
 */
internal class SoundTurns<P : Any>(private val later: (() -> Unit) -> Unit, private val goOn: (P) -> Unit) {
    /** Those that play, and those that did when they were last heard of */
    private val playing = mutableSetOf<P>()

    /** Those that the system paused, the last one last, and whether they would be heard, as the app can mute them */
    private val waiting = mutableMapOf<P, Boolean>()

    /** The one that was last told to go on, or null */
    private var asked: P? = null

    /** The [page] does [what] now, one of the constants here; it's [PLAYS_NOTHING] too once it's gone */
    fun tell(page: P, what: String) {
        when (what) {
            PLAYS -> {
                waiting -= page
                playing += page
                if (asked == page) asked = null
            }

            WAITS, WAITS_MUTED -> {
                playing -= page
                waiting[page] = what == WAITS
            }

            // One that waited has nothing to give up: the app itself may play something, which mustn't be interrupted
            PLAYS_NOTHING -> {
                val wasItsTurn = playing.remove(page) || asked == page
                waiting -= page
                if (asked == page) asked = null
                if (wasItsTurn) later(::next)
            }

            // the only one has nobody to wait for
            WANTS_BACK -> if (playing.isEmpty() && waiting.size == 1) next() else later(::next)
        }
    }

    /** Has the one that was paused last go on, rather one that's heard than a muted one, unless another one plays */
    private fun next() {
        if (playing.isNotEmpty()) return
        val page = (waiting.entries.lastOrNull { it.value } ?: waiting.entries.lastOrNull())?.key ?: return
        asked = page
        goOn(page)
    }

    companion object {
        /** What the pages post these to, see shares.js */
        const val SHARES_NAME = "shares"

        /** Something plays in it, though it may be muted */
        const val PLAYS = "plays"

        /** The system paused all it plays */
        const val WAITS = "waits"

        /** The same, but the app doesn't want to hear any of it */
        const val WAITS_MUTED = "muted"

        /** There's nothing to play */
        const val PLAYS_NOTHING = "nothing"

        /** One that waits has more to play, or the app came back on the screen or left it */
        const val WANTS_BACK = "back"
    }
}
