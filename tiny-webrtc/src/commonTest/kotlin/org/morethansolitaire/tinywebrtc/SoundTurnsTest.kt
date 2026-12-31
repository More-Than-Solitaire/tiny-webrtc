package org.morethansolitaire.tinywebrtc

import org.morethansolitaire.tinywebrtc.SoundTurns.Companion.PLAYS
import org.morethansolitaire.tinywebrtc.SoundTurns.Companion.PLAYS_NOTHING
import org.morethansolitaire.tinywebrtc.SoundTurns.Companion.WAITS
import org.morethansolitaire.tinywebrtc.SoundTurns.Companion.WAITS_MUTED
import org.morethansolitaire.tinywebrtc.SoundTurns.Companion.WANTS_BACK
import kotlin.test.Test
import kotlin.test.assertEquals

class SoundTurnsTest {
    private val soon = mutableListOf<() -> Unit>()
    private val wentOn = mutableListOf<String>()
    private val turns = SoundTurns<String>(later = { soon += it }) { wentOn += it }

    /** Those that go on in a moment */
    private fun after(): List<String> {
        wentOn.clear()
        while (soon.isNotEmpty()) soon.removeAt(0)()
        return wentOn.toList()
    }

    /** Has [pages] begin one after the other, so each pauses the one before */
    private fun begin(vararg pages: String) = pages.forEachIndexed { i, page ->
        turns.tell(page, PLAYS)
        if (i > 0) turns.tell(pages[i - 1], WAITS)
    }

    @Test
    fun theOneBeforeGoesOnAndThenTheOneBeforeThat() {
        begin("a", "b", "c")
        turns.tell("c", PLAYS_NOTHING)
        assertEquals(listOf("b"), after())
        turns.tell("b", PLAYS)
        turns.tell("b", PLAYS_NOTHING)
        assertEquals(listOf("a"), after())
    }

    @Test
    fun nobodyGoesOnWhileAnotherPlays() {
        begin("a", "b", "c")
        turns.tell("b", PLAYS_NOTHING)
        assertEquals(emptyList(), after())
        // the app came back on the screen
        turns.tell("a", WANTS_BACK)
        assertEquals(emptyList(), after())
        turns.tell("c", PLAYS_NOTHING)
        turns.tell("d", PLAYS)
        assertEquals(emptyList(), after())
    }

    @Test
    fun oneThatWasClosedOrStoppedMeanwhileDoesNot() {
        begin("a", "b", "c")
        turns.tell("b", PLAYS_NOTHING)
        turns.tell("c", PLAYS_NOTHING)
        turns.tell("a", PLAYS_NOTHING)
        assertEquals(emptyList(), after())
    }

    @Test
    fun theNextOneGoesOnIfTheOneThatWasAskedIsGone() {
        begin("a", "b", "c")
        turns.tell("c", PLAYS_NOTHING)
        assertEquals(listOf("b"), after())
        turns.tell("b", PLAYS_NOTHING)
        assertEquals(listOf("a"), after())
    }

    @Test
    fun whatTheAppPlaysItselfIsNotInterrupted() {
        begin("a", "b")
        // by a page of the app's own
        turns.tell("b", WAITS)
        turns.tell("b", PLAYS_NOTHING)
        assertEquals(emptyList(), after())
        // the same for one that went on before
        turns.tell("a", WANTS_BACK)
        assertEquals(listOf("a"), wentOn)
        turns.tell("a", PLAYS)
        begin("a", "c")
        turns.tell("c", PLAYS_NOTHING)
        assertEquals(listOf("a"), after())
        turns.tell("a", PLAYS)
        turns.tell("z", WAITS)
        turns.tell("a", WAITS)
        turns.tell("a", PLAYS_NOTHING)
        assertEquals(emptyList(), after())
    }

    @Test
    fun oneThatIsHeardComesBeforeAMutedOne() {
        begin("a", "b", "c")
        turns.tell("b", WAITS_MUTED)
        turns.tell("c", PLAYS_NOTHING)
        assertEquals(listOf("a"), after())
        turns.tell("a", PLAYS)
        turns.tell("a", PLAYS_NOTHING)
        assertEquals(listOf("b"), after())
    }

    @Test
    fun theOnePausedLastGoesOnAfterTheBackground() {
        begin("a", "b")
        // each says that it wants to go on as the app comes back, before the last one says that it was paused
        turns.tell("a", WANTS_BACK)
        turns.tell("b", WAITS)
        turns.tell("b", WANTS_BACK)
        assertEquals(setOf("b"), after().toSet())
    }

    @Test
    fun theOnlyOneNeedNotWait() {
        turns.tell("a", PLAYS)
        turns.tell("a", WAITS)
        turns.tell("a", WANTS_BACK)
        assertEquals(listOf("a"), wentOn)
    }
}
