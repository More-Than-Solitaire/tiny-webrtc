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

    private suspend fun isHeard(peer: PeerConnection): Boolean {
        repeat(100) {
            if ((peer.stats().audio?.level ?: 0.0) > 0.005) return true
            delay(100)
        }
        return false
    }

    private fun note(what: String, round: Int, isOk: Boolean) = Log.w("ROUND", "$what $round${if (isOk) " ok" else " STUCK [silent]"} after 0")

    @Test
    fun overlapping() = repeat(5) { round ->
        inWebPage { one ->
            inWebPage { two ->
                val first = call(one)
                note("${webViewVersion()} first", round, isHeard(first))
                val second = call(two)
                note("${webViewVersion()} second", round, isHeard(second))
                first.close()
                delay(3000)
                note("${webViewVersion()} left", round, isHeard(second))
                second.close()
                delay(2500)
            }
        }
    }

    @Test
    fun oneAfterAnother() = repeat(8) { round ->
        inWebPage { page ->
            val peer = call(page)
            note("${webViewVersion()} next at once", round, isHeard(peer))
            peer.close()
        }
    }
}
