package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * How long things take that the library prevents, measured first with a web view by itself: a test that they don't happen only proves something if it waits longer than that, which depends on the
 * device. One of these is for one test.
 */
internal class Patience {
    /** What each took */
    private val took = HashMap<String, Duration>()

    /** Waits until [comes], but no longer than [limit], and keeps how long that took for the [what]; returns whether it came */
    suspend fun measure(what: String, limit: Duration = 15.seconds, comes: suspend () -> Boolean): Boolean {
        val start = TimeSource.Monotonic.markNow()
        val isThere = withTimeoutOrNull(limit) {
            while (!comes()) delay(50.milliseconds)
            true
        } ?: false
        if (isThere) took[what] = maxOf(took[what] ?: Duration.ZERO, start.elapsedNow())
        println("$what: ${if (isThere) "came after ${start.elapsedNow()}" else "didn't come in $limit"} by itself")
        return isThere
    }

    /** Waits for twice as long as [what] took, as it's never the same, and for [atLeast] in any case */
    suspend fun sitOut(what: String, atLeast: Duration) = delay(maxOf(atLeast, (took[what] ?: Duration.ZERO) * 2))
}
