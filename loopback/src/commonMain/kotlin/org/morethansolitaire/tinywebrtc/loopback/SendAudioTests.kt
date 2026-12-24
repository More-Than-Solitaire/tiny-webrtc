package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.IceTransportPolicy
import org.morethansolitaire.tinywebrtc.MicrophoneState
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.seconds

/** Checks of the microphone with [webRtc], in an app that may use it. All but [opensTheMicrophone] and [isRefusedIfNobodyListens] are only for devices whose microphone is made up. Audio [canBeSilent] in web views from 2019. */
class SendAudioTests(private val webRtc: TinyWebRtc, private val canBeSilent: Boolean = false) {
    /** Opens the microphone and lets go of it at once, before there's anyone who could hear it */
    @Throws(Exception::class)
    suspend fun opensTheMicrophone() = talking { peer ->
        within("the offer") { peer.createOffer() }
        within("the microphone") { peer.startMicrophone() }
        peer.stopMicrophone()
        within("the microphone to stop") { peer.microphone.first { it == MicrophoneState.OFF } }
    }

    /** Sends the microphone while the page's tone plays, stops and starts it again without a new offer, and goes on after an ICE restart */
    @Throws(Exception::class)
    suspend fun sendsTheMicrophone(page: WebPage) = talking { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("take(${inPage(within("the offer") { peer.createOffer() })}); ''")
        peer.acceptAnswer(page.next("sdp"))
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        check(page.packets() == 0) { "It sent something before the microphone started" }

        within("the microphone") { peer.startMicrophone() }
        check(peer.microphone.value == MicrophoneState.ON) { "It's ${peer.microphone.value}" }
        page.gets("audio")
        peer.audio("the page's tone", canBeSilent) { it.isPlaying && it.level > 0.005 }

        peer.stopMicrophone()
        within("the microphone to stop") { peer.microphone.first { it == MicrophoneState.OFF } }
        // what was on its way still arrives
        delay(1.seconds)
        val before = page.packets()
        delay(1.seconds)
        check(page.packets() == before) { "It goes on sending" }

        within("the microphone again") { peer.startMicrophone(echoCancellation = false) }
        page.gets("audio")
        peer.restartIce()
        page.runSoon("sdp = ''; take(${inPage(within("a new offer") { peer.offers.first() })}); ''")
        peer.acceptAnswer(page.next("sdp"))
        page.gets("audio")
    }

    /** Is heard by a page that listens in another line than the one it sends its tone in, which plays */
    @Throws(Exception::class)
    suspend fun isHeardInALineOfItsOwn(page: WebPage) = talking { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("makeApart(out.stream.getAudioTracks()[0]); ''")
        page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        within("the microphone") { peer.startMicrophone() }
        page.gets("audio")
        peer.audio("the page's tone", canBeSilent) { it.isPlaying && it.level > 0.005 }
        check(peer.microphone.value == MicrophoneState.ON) { "It's ${peer.microphone.value}" }
    }

    /** Isn't started for another side that takes no audio */
    @Throws(Exception::class)
    suspend fun isRefusedIfNobodyListens() = talking { offering -> webRtc.unheard(offering) { failure { offering.startMicrophone() } } }

    /** Stops when the other side answers that it takes no audio */
    @Throws(Exception::class)
    suspend fun stopsIfNobodyListens() = talking { offering ->
        val offer = within("the offer") { offering.createOffer() }
        within("the microphone") { offering.startMicrophone() }
        check(offering.microphone.value == MicrophoneState.ON) { "It's ${offering.microphone.value}" }
        webRtc.unheard(offering, offer) { within("the microphone to stop") { offering.microphone.first { it == MicrophoneState.OFF } } }
    }

    /** Runs [block] once [offering] is connected to a side without audio, by its [offer] or a new one if null, and checks that messages arrive */
    private suspend fun TinyWebRtc.unheard(offering: PeerConnection, offer: String? = null, block: suspend () -> Unit) {
        val answering = connect()
        try {
            offering.acceptAnswer(within("the answer") { answering.acceptOffer(offer ?: offering.createOffer()) })
            block()
            within("the connection") { offering.state.first { it == PeerConnectionState.OPEN } }
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
        } finally {
            answering.close()
        }
    }

    /** Never tells the other side the device's own address if only TURN servers may be used, though iOS does once the microphone is open */
    @Throws(Exception::class)
    suspend fun keepsTheAddressWithOnlyTurnServers(page: WebPage) {
        val offer = offerWithTheMicrophoneOpen(page, IceTransportPolicy.RELAY)
        check("a=candidate:" !in offer) { "It has an address: $offer" }
        // without that, it's there: Android always gives it, and iOS while the microphone is open
        val other = offerWithTheMicrophoneOpen(page, IceTransportPolicy.ALL)
        check(other.lines().any { "a=candidate:" in it && ".local " !in it }) { "It has no address either: $other" }
    }

    /** What a new offer has in it for an ICE restart after the microphone was opened, with the candidates of 2 seconds */
    private suspend fun offerWithTheMicrophoneOpen(page: WebPage, policy: IceTransportPolicy): String {
        // an address nothing answers at, so WebRTC looks for a while and the connection doesn't end meanwhile
        val server = IceServer("turn:192.0.2.1:3478", username = "user", credential = "password")
        val config = PeerConfig(listOf(server), trickle = true, iceTransportPolicy = policy, audio = AudioConfig(microphone = true))
        val peer = webRtc.connect(config)
        try {
            page.runSoon(TALKING_PAGE)
            page.runSoon("take(${inPage(within("the offer") { peer.createOffer() })}); ''")
            peer.acceptAnswer(page.next("sdp"))
            within("the microphone") { peer.startMicrophone() }
            peer.restartIce()
            within("a new offer") { peer.offers.first() }
            delay(2.seconds)
            // the same one, with the candidates found since
            return within("the offer again") { peer.createOffer() }
        } finally {
            peer.close()
        }
    }

    /** Runs [block] with a connection that can send the microphone */
    private suspend fun talking(block: suspend (PeerConnection) -> Unit) {
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true)))
        try {
            block(peer)
        } finally {
            peer.close()
        }
    }
}

/** How many packets of audio or video, as [kind] says, the page got */
private suspend fun WebPage.packets(kind: String = "audio"): Int {
    runSoon("count('$kind'); ''")
    return next("packets").toInt()
}

/** Returns once the page gets more audio or video, as [kind] says */
internal suspend fun WebPage.gets(kind: String) {
    val before = packets(kind)
    within("$kind in the page") { while (packets(kind) < before + 20) delay(100) }
}
