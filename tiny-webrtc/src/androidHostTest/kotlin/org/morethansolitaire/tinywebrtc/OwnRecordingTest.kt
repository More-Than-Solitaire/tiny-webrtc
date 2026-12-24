package org.morethansolitaire.tinywebrtc

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [OwnRecording] with made-up recordings: ours are 10 and up, those of other apps 1 to 9 */
class OwnRecordingTest {
    private val own = OwnRecording()

    /** What it says at [now] for [recordings], each with whether it's silenced */
    private fun isSilenced(now: Long, vararg recordings: Pair<Int, Boolean>) = own.isSilenced(now, mapOf(*recordings))

    /** Opens 10 while 1 goes on, which was there before */
    private fun open() {
        own.opens(0, setOf(1))
        assertFalse(isSilenced(100, 1 to true, 10 to false))
    }

    @Test
    fun followsTheFirstRecordingAfterThePageOpensIt() {
        open()
        assertTrue(isSilenced(60_000, 1 to false, 10 to true))
        assertFalse(isSilenced(70_000, 1 to true, 10 to false))
    }

    @Test
    fun anotherAppThatTakesTheMicrophoneLaterIsNotThePage() {
        open()
        // that's when Android silences the page's
        assertTrue(isSilenced(20_000, 10 to true, 2 to false))
        assertTrue(isSilenced(21_000, 10 to true, 2 to false))
        assertFalse(isSilenced(30_000, 10 to false))
        assertFalse(isSilenced(40_000, 10 to false, 3 to true))
    }

    @Test
    fun followsTheWebViewWhenItOpensItsRecordingAgain() {
        // closes the old one first
        open()
        assertFalse(isSilenced(20_000))
        assertFalse(isSilenced(20_500, 11 to false))
        assertTrue(isSilenced(30_000, 11 to true, 2 to false))
        // opens the new one first
        assertTrue(isSilenced(40_000, 11 to true, 2 to false, 12 to false))
        assertFalse(isSilenced(40_300, 2 to false, 12 to false))
        assertTrue(isSilenced(50_000, 2 to false, 12 to true))
    }

    @Test
    fun anotherAppThatStartsJustBeforeTheWebViewReopensIsDropped() {
        open()
        assertTrue(isSilenced(20_000, 10 to true, 2 to false))
        isSilenced(21_000, 2 to false)
        assertTrue(isSilenced(21_400, 2 to false, 11 to true))
        assertTrue(isSilenced(60_000, 2 to false, 11 to true))
    }

    @Test
    fun startingAgainKeepsTheRecordingOrTakesTheNewOne() {
        // the web view goes on with the same one
        open()
        own.opens(20_000, setOf(10))
        assertTrue(isSilenced(30_000, 10 to true, 2 to false))

        // with other settings, it opens a new one next to the old
        own.opens(40_000, setOf(10, 2))
        assertFalse(isSilenced(40_200, 10 to true, 2 to true, 11 to false))
        assertFalse(isSilenced(40_300, 2 to true, 11 to false))
        assertTrue(isSilenced(50_000, 2 to false, 11 to true))
    }

    @Test
    fun startingAfterAStopForgetsTheOldOne() {
        open()
        isSilenced(20_000)
        isSilenced(30_000, 2 to false)
        own.opens(40_000, setOf(2))
        assertTrue(isSilenced(40_200, 2 to false, 11 to true))
    }

    @Test
    fun otherAppsRecordingsAreNeverThePagesWhileItHasNone() {
        own.opens(0, setOf(1))
        assertFalse(isSilenced(100, 1 to true))

        // after the page has stopped its own
        assertFalse(isSilenced(200, 1 to true, 10 to false))
        assertFalse(isSilenced(20_000, 1 to true))
        assertFalse(isSilenced(30_000, 1 to true, 2 to true))
    }
}
