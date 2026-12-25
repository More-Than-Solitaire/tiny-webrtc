package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig

/** What a browser of today says, in the device's WebView, which can be years older */
class NewerOfferTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(120)

    /** The library under test */
    private val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun answersAnOfferOfChannels() = answers(CHANNELS, PeerConfig(), listOf("application"))

    @Test
    fun answersAnOfferOfEverything() = answers(
        EVERYTHING,
        PeerConfig(audio = AudioConfig(sound = true), video = VideoConfig(pictures = true)),
        listOf("audio", "video", "application"),
    )

    @Test
    fun turnsDownWhatItDoesNotWant() {
        assumeWebView(72, "can't turn media down unless the app wants some")
        answers(EVERYTHING, PeerConfig(), listOf("application"))
    }

    /** Nothing answers to the offers from a file, so this is a real connection whose descriptions have the line in question */
    @Test
    fun connectsWithALineItCannotRead() = runBlocking {
        val withLine = { offer: String -> offer.replace("$ALLOWS_MIXED\r\n", "").replaceFirst("t=0 0\r\n", "t=0 0\r\n$ALLOWS_MIXED\r\n") }
        webRtc.connected(changeOffer = withLine) { offering, answering ->
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
        }
    }

    /** Has the library answer this [offer], and checks that just the lines of these [kinds] are used, and nothing is left out */
    private fun answers(offer: String, config: PeerConfig, kinds: List<String>) = runBlocking {
        val peer = webRtc.connect(config)
        try {
            check(ALLOWS_MIXED in offer) { "The offer doesn't have the line" }
            val answer = within("the answer") { peer.acceptOffer(offer) }
            val lines = answer.split("\nm=").drop(1)
            check(lines.size == offer.split("\nm=").size - 1) { "The answer has other lines: $answer" }
            val used = lines.filter {
                !it.substringAfter(' ').startsWith("0 ") && "\na=inactive" !in it
            }.map { it.substringBefore(' ') }
            check(used == kinds) { "It uses $used" }
        } finally {
            peer.close()
        }
    }

    private companion object {
        /** The line that web views before Chrome 71 refuse */
        const val ALLOWS_MIXED = "a=extmap-allow-mixed"

        /** What Chrome 156 offers for a data channel */
        val CHANNELS =
            sdp(
                """
    v=0
    o=- 9072628503757209304 2 IN IP4 127.0.0.1
    s=-
    t=0 0
    a=group:BUNDLE 0
    a=extmap-allow-mixed
    a=msid-semantic: WMS
    m=application 9 UDP/DTLS/SCTP webrtc-datachannel
    c=IN IP4 0.0.0.0
    a=ice-ufrag:XwGX
    a=ice-pwd:RNEK1Ag6dc4RC7F3l8YD5Nrq
    a=ice-options:trickle
    a=fingerprint:sha-256 44:3A:7D:59:01:65:CA:29:E6:D6:00:99:C7:08:8A:3F:4B:A9:CC:D9:74:2A:8C:C5:DC:14:C2:83:E7:49:6E:81
    a=setup:actpass
    a=mid:0
    a=sctp-port:5000
    a=max-message-size:262144
        """,
            )

        /** What Chrome 156 offers for audio and video both ways, and a data channel */
        val EVERYTHING =
            sdp(
                """
    v=0
    o=- 434626296603039877 2 IN IP4 127.0.0.1
    s=-
    t=0 0
    a=group:BUNDLE 0 1 2
    a=extmap-allow-mixed
    a=msid-semantic: WMS bfb965c9-b80f-4b28-a404-8f77872319ff
    m=audio 9 UDP/TLS/RTP/SAVPF 111 63 9 0 8 13 110 126
    c=IN IP4 0.0.0.0
    a=rtcp:9 IN IP4 0.0.0.0
    a=ice-ufrag:QHEh
    a=ice-pwd:5Bxs92JM/UYh7i9f7hiA+s+M
    a=ice-options:trickle
    a=fingerprint:sha-256 C8:7A:3B:53:FC:96:13:93:CA:04:D5:E8:18:51:7B:89:16:DF:93:87:46:22:E8:F2:5B:F9:F7:C4:66:A2:9D:7F
    a=setup:actpass
    a=mid:0
    a=extmap:1 urn:ietf:params:rtp-hdrext:ssrc-audio-level
    a=extmap:2 http://www.webrtc.org/experiments/rtp-hdrext/abs-send-time
    a=extmap:3 http://www.ietf.org/id/draft-holmer-rmcat-transport-wide-cc-extensions-01
    a=extmap:4 urn:ietf:params:rtp-hdrext:sdes:mid
    a=sendrecv
    a=msid:bfb965c9-b80f-4b28-a404-8f77872319ff 8e5c8805-e976-4136-9c44-c103cf89767c
    a=rtcp-mux
    a=rtcp-rsize
    a=rtcp-xr:rcvr-rtt=all
    a=rtpmap:111 opus/48000/2
    a=rtcp-fb:111 transport-cc
    a=fmtp:111 minptime=10;useinbandfec=1
    a=rtpmap:63 red/48000/2
    a=fmtp:63 111/111
    a=rtpmap:9 G722/8000
    a=rtpmap:0 PCMU/8000
    a=rtpmap:8 PCMA/8000
    a=rtpmap:13 CN/8000
    a=rtpmap:110 telephone-event/48000
    a=rtpmap:126 telephone-event/8000
    a=ssrc:509190154 cname:njLCGlBd92NwOZBW
    a=ssrc:509190154 msid:bfb965c9-b80f-4b28-a404-8f77872319ff 8e5c8805-e976-4136-9c44-c103cf89767c
    m=video 9 UDP/TLS/RTP/SAVPF 96 97 102 103 104 107 108 109 114 115 116 117 39 40 45 46 98 99 100 101 122 123 124
    c=IN IP4 0.0.0.0
    a=rtcp:9 IN IP4 0.0.0.0
    a=ice-ufrag:QHEh
    a=ice-pwd:5Bxs92JM/UYh7i9f7hiA+s+M
    a=ice-options:trickle
    a=fingerprint:sha-256 C8:7A:3B:53:FC:96:13:93:CA:04:D5:E8:18:51:7B:89:16:DF:93:87:46:22:E8:F2:5B:F9:F7:C4:66:A2:9D:7F
    a=setup:actpass
    a=mid:1
    a=extmap:14 urn:ietf:params:rtp-hdrext:toffset
    a=extmap:2 http://www.webrtc.org/experiments/rtp-hdrext/abs-send-time
    a=extmap:13 urn:3gpp:video-orientation
    a=extmap:3 http://www.ietf.org/id/draft-holmer-rmcat-transport-wide-cc-extensions-01
    a=extmap:5 http://www.webrtc.org/experiments/rtp-hdrext/playout-delay
    a=extmap:6 http://www.webrtc.org/experiments/rtp-hdrext/video-content-type
    a=extmap:7 http://www.webrtc.org/experiments/rtp-hdrext/video-timing
    a=extmap:8 http://www.webrtc.org/experiments/rtp-hdrext/color-space
    a=extmap:4 urn:ietf:params:rtp-hdrext:sdes:mid
    a=extmap:10 urn:ietf:params:rtp-hdrext:sdes:rtp-stream-id
    a=extmap:11 urn:ietf:params:rtp-hdrext:sdes:repaired-rtp-stream-id
    a=sendrecv
    a=msid:bfb965c9-b80f-4b28-a404-8f77872319ff 512294ad-7d4c-4dff-9c64-15fc50fe7422
    a=rtcp-mux
    a=rtcp-rsize
    a=rtcp-xr:rcvr-rtt=all
    a=rtpmap:96 VP8/90000
    a=rtcp-fb:96 goog-remb
    a=rtcp-fb:96 transport-cc
    a=rtcp-fb:96 ccm fir
    a=rtcp-fb:96 nack
    a=rtcp-fb:96 nack pli
    a=rtpmap:97 rtx/90000
    a=fmtp:97 apt=96
    a=rtpmap:102 H264/90000
    a=rtcp-fb:102 goog-remb
    a=rtcp-fb:102 transport-cc
    a=rtcp-fb:102 ccm fir
    a=rtcp-fb:102 nack
    a=rtcp-fb:102 nack pli
    a=fmtp:102 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42001f
    a=rtpmap:103 rtx/90000
    a=fmtp:103 apt=102
    a=rtpmap:104 H264/90000
    a=rtcp-fb:104 goog-remb
    a=rtcp-fb:104 transport-cc
    a=rtcp-fb:104 ccm fir
    a=rtcp-fb:104 nack
    a=rtcp-fb:104 nack pli
    a=fmtp:104 level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=42001f
    a=rtpmap:107 rtx/90000
    a=fmtp:107 apt=104
    a=rtpmap:108 H264/90000
    a=rtcp-fb:108 goog-remb
    a=rtcp-fb:108 transport-cc
    a=rtcp-fb:108 ccm fir
    a=rtcp-fb:108 nack
    a=rtcp-fb:108 nack pli
    a=fmtp:108 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f
    a=rtpmap:109 rtx/90000
    a=fmtp:109 apt=108
    a=rtpmap:114 H264/90000
    a=rtcp-fb:114 goog-remb
    a=rtcp-fb:114 transport-cc
    a=rtcp-fb:114 ccm fir
    a=rtcp-fb:114 nack
    a=rtcp-fb:114 nack pli
    a=fmtp:114 level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=42e01f
    a=rtpmap:115 rtx/90000
    a=fmtp:115 apt=114
    a=rtpmap:116 H264/90000
    a=rtcp-fb:116 goog-remb
    a=rtcp-fb:116 transport-cc
    a=rtcp-fb:116 ccm fir
    a=rtcp-fb:116 nack
    a=rtcp-fb:116 nack pli
    a=fmtp:116 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f
    a=rtpmap:117 rtx/90000
    a=fmtp:117 apt=116
    a=rtpmap:39 H264/90000
    a=rtcp-fb:39 goog-remb
    a=rtcp-fb:39 transport-cc
    a=rtcp-fb:39 ccm fir
    a=rtcp-fb:39 nack
    a=rtcp-fb:39 nack pli
    a=fmtp:39 level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=4d001f
    a=rtpmap:40 rtx/90000
    a=fmtp:40 apt=39
    a=rtpmap:45 AV1/90000
    a=rtcp-fb:45 goog-remb
    a=rtcp-fb:45 transport-cc
    a=rtcp-fb:45 ccm fir
    a=rtcp-fb:45 nack
    a=rtcp-fb:45 nack pli
    a=fmtp:45 level-idx=5;profile=0;tier=0
    a=rtpmap:46 rtx/90000
    a=fmtp:46 apt=45
    a=rtpmap:98 VP9/90000
    a=rtcp-fb:98 goog-remb
    a=rtcp-fb:98 transport-cc
    a=rtcp-fb:98 ccm fir
    a=rtcp-fb:98 nack
    a=rtcp-fb:98 nack pli
    a=fmtp:98 profile-id=0
    a=rtpmap:99 rtx/90000
    a=fmtp:99 apt=98
    a=rtpmap:100 VP9/90000
    a=rtcp-fb:100 goog-remb
    a=rtcp-fb:100 transport-cc
    a=rtcp-fb:100 ccm fir
    a=rtcp-fb:100 nack
    a=rtcp-fb:100 nack pli
    a=fmtp:100 profile-id=2
    a=rtpmap:101 rtx/90000
    a=fmtp:101 apt=100
    a=rtpmap:122 red/90000
    a=rtpmap:123 rtx/90000
    a=fmtp:123 apt=122
    a=rtpmap:124 ulpfec/90000
    a=ssrc-group:FID 912174251 3136208710
    a=ssrc:912174251 cname:njLCGlBd92NwOZBW
    a=ssrc:912174251 msid:bfb965c9-b80f-4b28-a404-8f77872319ff 512294ad-7d4c-4dff-9c64-15fc50fe7422
    a=ssrc:3136208710 cname:njLCGlBd92NwOZBW
    a=ssrc:3136208710 msid:bfb965c9-b80f-4b28-a404-8f77872319ff 512294ad-7d4c-4dff-9c64-15fc50fe7422
    m=application 9 UDP/DTLS/SCTP webrtc-datachannel
    c=IN IP4 0.0.0.0
    a=ice-ufrag:QHEh
    a=ice-pwd:5Bxs92JM/UYh7i9f7hiA+s+M
    a=ice-options:trickle
    a=fingerprint:sha-256 C8:7A:3B:53:FC:96:13:93:CA:04:D5:E8:18:51:7B:89:16:DF:93:87:46:22:E8:F2:5B:F9:F7:C4:66:A2:9D:7F
    a=setup:actpass
    a=mid:2
    a=sctp-port:5000
    a=max-message-size:262144
        """,
            )

        /** The [text] with the line ends of an SDP */
        fun sdp(text: String) = text.trimIndent().lines().joinToString("\r\n", postfix = "\r\n")
    }
}
