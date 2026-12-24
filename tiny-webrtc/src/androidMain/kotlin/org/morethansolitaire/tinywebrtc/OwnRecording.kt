package org.morethansolitaire.tinywebrtc

/**
 * Tells which of the device's recordings is the page's own, as Android gives an app their ids but not whose they are. The page's is the first
 * one after it was let use the microphone. One that starts while the page's goes on is another app's, unless the page's ends right then: the
 * WebView opens a new one for another device or other settings, before or after closing the old one. Times are in ms.
 */
internal class OwnRecording {
    /** The id of the page's recording, or null while it has none */
    private var own: Int? = null

    /** The recordings that aren't the page's, by id, with the time each started, or null if that doesn't matter */
    private var others = emptyMap<Int, Long?>()

    /** Until when the next new recording is the page's */
    private var expectedUntil = Long.MIN_VALUE

    /** The page is about to open the microphone at [now], while [recordings] go on */
    fun opens(now: Long, recordings: Set<Int>) {
        if (own in recordings) {
            // it may just go on with that one
            expectedUntil = now + REOPENS_MS
        } else {
            own = null
            others = recordings.associateWith { null }
            expectedUntil = Long.MAX_VALUE
        }
    }

    /** Whether Android silences the page's recording, as of [now] and the [recordings] there are, each with whether it's silenced */
    fun isSilenced(now: Long, recordings: Map<Int, Boolean>): Boolean {
        others = others.filterKeys { it in recordings }
        for (id in recordings.keys - others.keys - setOfNotNull(own)) {
            if (now > expectedUntil) {
                others += id to now
            } else {
                own?.let { others += it to null }
                own = id
                expectedUntil = Long.MIN_VALUE
            }
        }
        if (own != null && own !in recordings) {
            // the new one may have come first, and otherwise it comes next
            own = others.entries.filter { (_, start) -> start != null && now - start <= REOPENS_MS }.maxByOrNull { it.value!! }?.key
            own?.let { others -= it }
            expectedUntil = now + REOPENS_MS
        }
        return recordings[own] == true
    }

    private companion object {
        /** How long the WebView has between closing a recording and opening the next, in either order, in ms */
        const val REOPENS_MS = 3_000L
    }
}
