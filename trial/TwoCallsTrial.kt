package org.morethansolitaire.tinywebrtc.loopback

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import org.junit.Test
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.TinyWebRtc

class TwoCallsTrial {
    private val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext)

    private suspend fun call(page: WebPage): PeerConnection {
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig()))
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
        return peer
    }

    /** Whether it's heard within 10 s, and gets quiet once the page is, as the level stays what it was if nothing plays any more */
    private suspend fun isHeard(peer: PeerConnection, page: WebPage): Boolean {
        val end = System.nanoTime() + 10_000_000_000L
        suspend fun within(fits: (Double) -> Boolean): Boolean {
            while (System.nanoTime() < end) {
                if (fits(peer.stats().audio?.level ?: 0.0)) return true
                delay(50)
            }
            return false
        }
        if (!within { it > 0.005 }) return false
        page.run("context.suspend(); ''")
        val isLive = within { it < 0.003 }
        page.run("context.resume(); ''")
        return isLive && within { it > 0.005 }
    }

    private fun note(what: String, round: Int, isOk: Boolean) = Log.w("ROUND", "$what $round${if (isOk) " ok" else " STUCK [silent]"} after 0")

    @Test
    fun overlapping() = repeat(5) { round ->
        inWebPage { one ->
            inWebPage { two ->
                val first = call(one)
                note("${webViewVersion()} first", round, isHeard(first, one))
                val second = call(two)
                note("${webViewVersion()} second", round, isHeard(second, two))
                first.close()
                delay(3000)
                note("${webViewVersion()} left", round, isHeard(second, two))
                second.close()
                delay(2500)
            }
        }
    }

    @Test
    fun oneAfterAnother() = repeat(8) { round ->
        inWebPage { page ->
            val peer = call(page)
            note("${webViewVersion()} next at once", round, isHeard(peer, page))
            peer.close()
        }
    }
}
