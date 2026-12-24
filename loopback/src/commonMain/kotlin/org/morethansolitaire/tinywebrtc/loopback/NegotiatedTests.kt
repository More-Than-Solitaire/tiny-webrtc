package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** Runs [block] with two connected sides, whose main channels are [main] and which both open [others] before connecting, and closes both */
internal suspend fun TinyWebRtc.agreed(
    main: ChannelConfig,
    others: List<ChannelConfig> = emptyList(),
    block: suspend (offering: PeerConnection, answering: PeerConnection, pairs: List<Pair<DataChannel, DataChannel>>) -> Unit,
) {
    var pairs = emptyList<Pair<DataChannel, DataChannel>>()
    connected(
        before = { offering, answering -> pairs = others.map { offering.openChannel(it) to answering.openChannel(it) } },
        offeringConfig = PeerConfig(channel = main),
        answeringConfig = PeerConfig(channel = main),
    ) { offering, answering -> block(offering, answering, pairs) }
}

/** What has to work in a real web view with channels whose ids both sides agreed on. Each throws if it doesn't. */
class NegotiatedTests(private val webRtc: TinyWebRtc) {
    /** What either side sends the moment a channel opens there arrives, though the other side may not be open yet */
    @Throws(Exception::class)
    suspend fun nothingIsSentTooEarly() = repeat(5) { number ->
        val main = ChannelConfig(label = "main", id = if (number % 2 == 0) 0 else null)
        val sides = listOf(webRtc.connect(PeerConfig(channel = main)), webRtc.connect(PeerConfig(channel = main)))
        try {
            // the answering side opens them in another order, and later
            val first = listOf(1, 1_023).associateWith { sides[0].openChannel(ChannelConfig(label = "$it", id = it)) }
            val offer = within("the offer") { sides[0].createOffer() }
            val second = listOf(1_023, 1).associateWith { sides[1].openChannel(ChannelConfig(label = "$it", id = it)) }
            coroutineScope {
                val sending =
                    (first + second.mapKeys { -it.key }).map { (id, channel) ->
                        async { check(channel.opened().send("to $id")) { "Not sent" } }
                    }
                within("the answer to be taken") { sides[0].acceptAnswer(sides[1].acceptOffer(offer)) }
                sending.forEach { it.await() }
            }
            for (id in listOf(1, 1_023)) {
                val texts = listOf(second.getValue(id).nextText(), first.getValue(id).nextText())
                check(texts == listOf("to $id", "to -$id")) { "Got $texts in $id" }
            }
            sides[1].checkConnected(sides[0])
        } finally {
            sides.forEach { it.close() }
        }
    }

    /** An offer with channels this side hasn't opened is refused, and taken once it has */
    @Throws(Exception::class)
    suspend fun refusesAnOfferWithOtherIds() {
        val offering = webRtc.connect()
        val answering = webRtc.connect()
        try {
            val there = offering.openChannel(ChannelConfig(label = "agreed", id = 4))
            val offer = within("the offer") { offering.createOffer() }
            failure { answering.acceptOffer(offer) }
            check(answering.state.value == PeerConnectionState.CONNECTING) { "It's ${answering.state.value}" }
            val here = answering.openChannel(ChannelConfig(label = "agreed", id = 4))
            within("the answer to be taken") { offering.acceptAnswer(answering.acceptOffer(offer)) }
            check(there.opened().send("hello")) { "Not sent" }
            check(here.nextText() == "hello") { "Not the text that was sent" }
        } finally {
            offering.close()
            answering.close()
        }
    }

    /** A channel that one side closes before the connection is there closes on the other side too, which would go on sending in it */
    @Throws(Exception::class)
    suspend fun closingBeforeConnectingReachesTheOtherSide() {
        val ids = listOf(0, 7)
        var others = emptyList<DataChannel>()
        webRtc.connected(
            before = { offering, answering ->
                val (first, second) = ids.map { ChannelConfig(label = "$it", id = it) }
                others = listOf(answering.openChannel(first), offering.openChannel(second))
                offering.openChannel(first).close()
                answering.openChannel(second).close()
            },
        ) { offering, answering ->
            others.forEach { it.closed() }
            answering.checkConnected(offering)
        }
    }

    /**
     * A web page whose channels all have an id, the main one too, as other WebRTC libraries need them, with [page] as its web view. It
     * sends as soon as they open.
     */
    @Throws(Exception::class)
    suspend fun aWebPageCanAgree(page: WebPage) {
        val offering = webRtc.connect(PeerConfig(channel = ChannelConfig(label = "main", id = 1)))
        try {
            val other = offering.openChannel(ChannelConfig(label = "other", id = 100))
            page.runSoon(
                """
                var pc = new RTCPeerConnection(), errors = [], answer = '', announced = 0;
                pc.ondatachannel = () => { announced++; };
                pc.onicecandidate = (e) => { if (!e.candidate) answer = pc.localDescription.sdp; };
                [1, 100].forEach((id) => {
                  const channel = pc.createDataChannel('page ' + id, { negotiated: true, id: id });
                  channel.onopen = () => channel.send('page ' + id);
                  channel.onmessage = (m) => channel.send(m.data.toUpperCase() + announced);
                });
                function take(offer) {
                  pc.setRemoteDescription({ type: 'offer', sdp: offer }).then(() => pc.createAnswer())
                    .then((it) => pc.setLocalDescription(it)).catch((e) => { errors.push(String(e)); });
                }
                ''
                """.trimIndent(),
            )
            page.runSoon("take(${inPage(within("the offer") { offering.createOffer() })}); ''")
            offering.acceptAnswer(page.next("answer"))
            for ((id, channel) in listOf(1 to offering.channel, 100 to other)) {
                check(channel.opened().send("hello $id")) { "Not sent" }
                val texts = List(2) { channel.nextText() }
                check(texts == listOf("page $id", "HELLO ${id}0")) { "Got $texts" }
            }
        } finally {
            offering.close()
        }
    }
}
