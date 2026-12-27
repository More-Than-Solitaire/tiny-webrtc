package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Has this page take all sound outputs that the app's web views have, and from then on each that gets free, until [freesOutputs]. Returns how many it has once it found no other for
 * 6 seconds, or null if the web view has no limit up to 40.
 */
internal suspend fun WebPage.takesOutputs(): Int? {
    runSoon(OUTPUTS)
    var last = -1
    var since = TimeSource.Monotonic.markNow()
    return within("every sound output to be taken", 90.seconds) {
        while (true) {
            val now = runSoon("'' + outputs.length").toInt()
            if (now >= 40) return@within null
            if (now != last) since = TimeSource.Monotonic.markNow()
            last = now
            // time for two tries, as a slow device can take a while to start one that's free
            if (since.elapsedNow() > 6.seconds) return@within now
            delay(100.milliseconds)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }
}

/** Gives them all back, and takes no more */
internal suspend fun WebPage.freesOutputs() {
    runSoon("takes = false; outputs.splice(0).forEach((it) => it.close()); ''")
}

/** What a page needs for [takesOutputs]; one that doesn't start is closed again, as it wouldn't start later either */
private val OUTPUTS =
    """
    var errors = window.errors || [], outputs = [], takes = true;
    function takeOutput() {
      if (!takes || outputs.length >= 40) return;
      var it = new (window.AudioContext || window.webkitAudioContext)(), from = it.createOscillator(), tries = 0;
      from.connect(it.createMediaStreamDestination());
      from.start();
      it.resume().catch(() => {});
      var look = () => {
        if (!takes) return it.close();
        if (it.currentTime > 0) { outputs.push(it); return takeOutput(); }
        if (++tries < 25) return setTimeout(look, 100);
        it.close();
        setTimeout(takeOutput, 50);
      };
      look();
    }
    // some at once, as one that's given up for a moment has to be found in that moment
    for (var i = 0; i < 16; i++) setTimeout(takeOutput, i * 160);
    ''
    """.trimIndent()
