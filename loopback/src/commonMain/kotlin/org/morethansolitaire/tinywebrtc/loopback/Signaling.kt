package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerPage
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A network between two sides that every packet between them goes through, with a UDP socket for each. A side that's given the other's
 * socket as its only candidate can't reach it any other way. An ICE restart can interrupt the link here for up to 0.3 s if candidates are in the SDP, as the
 * old way and the new one share it; without such a network, it never did.
 */
interface Network {
    /** The IPv4 address of both sockets */
    val address: String

    /** The port the answering side reaches the offering side at */
    val offeringPort: Int

    /** The port the offering side reaches the answering side at */
    val answeringPort: Int

    /** What happens to the packets, which can be changed at any time */
    val line: Line

    /** Whether every packet is lost */
    var isDown: Boolean
        get() = line.isDown
        set(value) {
            line.isDown = value
        }

    /** Ends it for good */
    fun close()
}

/** What a [Network] does to its packets: nothing, unless it's told to */
class Line {
    /** Whether every packet is lost */
    @Volatile var isDown = false

    /** How many of 100 packets are lost, whichever they are */
    @Volatile var lost = 0

    /** The most bytes a packet gets through with, without the headers of UDP and IP */
    @Volatile var largestPacket = Int.MAX_VALUE

    /** How long a packet takes, in ms: any time in here, so that one can overtake another */
    @Volatile var delayMs = 0..0

    /** How many bytes get through in a second, both ways together, or 0 for no limit */
    @Volatile var rate = 0

    /** What [freeAt] counts from */
    private val start = TimeSource.Monotonic.markNow()

    /** When the packets that came so far are through at this [rate], in ms */
    @Volatile private var freeAt = 0L

    /** How many packets came, lost or not */
    val count = MutableStateFlow(0)

    /** Gets the header of each packet of sound or video, from any thread, as only what's behind it is encrypted */
    @Volatile var watch: ((RtpHeader) -> Unit)? = null

    /** How many bytes the longest packet had */
    val longest = MutableStateFlow(0)

    /** Gets what each packet is and whose, from any thread, as [packetKind] says it */
    @Volatile var note: ((String) -> Unit)? = null

    /** In how many ms the packet in the first [length] bytes of [packet] goes on, which the offering side sent or not, or null if it's lost */
    fun take(packet: ByteArray, length: Int, isOffering: Boolean): Int? {
        note?.invoke("${if (isOffering) "the offering" else "the answering"} side's ${packet.packetKind(length)}")
        count.update { it + 1 }
        longest.update { maxOf(it, length) }
        if (isDown || length > largestPacket || (0..99).random() < lost) return null
        return if (rate == 0) delayMs.random() else wait(length)?.plus(delayMs.random())
    }

    /** How long a packet of [length] bytes waits for those before it at this [rate], in ms, or null if that's more than a router keeps */
    private fun wait(length: Int): Int? {
        val now = start.elapsedNow().inWholeMilliseconds
        if (freeAt - now > 1_500) return null
        freeAt = maxOf(freeAt, now) + (length + 28) * 1_000L / rate
        return (freeAt - now).toInt()
    }
}

/**
 * What's readable of a packet of sound or video: its [stream], the [kind] of what's in it, as its number in the description, its [time], and its [place] among the packets of the stream; both go
 * round
 */
class RtpHeader(val stream: Int, val kind: Int, val time: Int, val place: Short)

/** What the packet in the first [length] bytes is, by how RFC 7983 tells them apart, and how long */
internal fun ByteArray.packetKind(length: Int): String {
    val first = if (length == 0) -1 else this[0].toInt() and 0xff
    val kind =
        when (first) {
            // a check has an answer with the same id, whose type has another bit
            0, 1 -> if (first == 0) "ICE check" else "answer to an ICE check"

            20, 21, 22, 23 -> "DTLS record of the type $first"

            in 128..191 -> "sound, video or a report about them"

            else -> "packet that starts with $first"
        }
    return "$kind, $length bytes"
}

/** The header of the packet in the first [length] bytes, or null if it's neither sound nor video */
internal fun ByteArray.rtpHeader(length: Int): RtpHeader? {
    fun at(index: Int) = this[index].toInt() and 0xff
    fun number(index: Int) = (at(index) shl 24) or (at(index + 1) shl 16) or (at(index + 2) shl 8) or at(index + 3)
    // the reports about them have 192 to 223 there
    if (length < 12 || at(0) shr 6 != 2 || at(1) in 192..223) return null
    return RtpHeader(stream = number(8), kind = at(1) and 0x7f, time = number(4), place = ((at(2) shl 8) or at(3)).toShort())
}

/** This description of a side that can only be reached at [address] and [port], in all of its lines */
internal fun String.onlyAt(address: String, port: Int): String = trimEnd().lines()
    .filterNot { it.startsWith("a=candidate:") }
    .flatMap { if (it.startsWith("a=ice-pwd:")) listOf(it, "a=candidate:1 1 udp 2122260223 $address $port typ host") else listOf(it) }
    .joinToString("\r\n", postfix = "\r\n")

/** The line of a description that says how many bytes a message to that side can have */
private val LARGEST = Regex("a=max-message-size:(\\d+)")

/** How many bytes a message to the side that this description is of can have, which is 64 KB if it doesn't say */
internal fun String.largestMessage(): Long = LARGEST.find(this)?.groupValues?.get(1)?.toLong() ?: 65_536

/** This description, whose only section is that of the channels, with [maximum] instead. Offers of web views from 2019 don't have the line, nor do those of any that take 64 KB. */
internal fun String.withMaximum(maximum: Int): String {
    val line = "a=max-message-size:$maximum"
    return if (LARGEST in this) replace(LARGEST, line) else "${trimEnd()}\r\n$line\r\n"
}

/** What two apps send each other to connect */
internal sealed interface Signal {
    /** For `acceptOffer` */
    class Offer(val sdp: String) : Signal

    /** For `acceptAnswer` */
    class Answer(val sdp: String) : Signal

    /** For `addCandidate` */
    class Candidate(val candidate: IceCandidate) : Signal
}

/** One of two sides, and the app that has it, which does what README.md says; it [trickles] if [peer] does */
internal class Side(val peer: PeerConnection, private val trickles: Boolean = false) {
    /** What the other side sends this one, in order */
    val inbox = Channel<Signal>(Channel.UNLIMITED)

    /** How many answers of the other side this one took */
    val answered = MutableStateFlow(0)

    /** Which of its offers were answered, by what the answers call them */
    private val answers = MutableStateFlow(emptySet<String>())

    /** How many offers of the other side this one answered */
    private val accepted = MutableStateFlow(0)

    /** Why an offer or an answer was refused, for each */
    val refused = MutableStateFlow(emptyList<String>())

    /** The address and port the other side reaches this one at, or null for the real ones */
    var route: Pair<String, Int>? = null

    /** Whether this side's offers and answers don't arrive as they are */
    var garbles = false

    /** What this side's offer or answer [sdp] is when it arrives */
    fun arriving(sdp: String): String {
        if (garbles) return "garbled"
        val (address, port) = route ?: return sdp
        val lines = sdp.trimEnd().lines().filterNot { it.startsWith("a=candidate:") }
        return (if (trickles) lines else lines + "a=${candidate(address, port)}").joinToString("\r\n", postfix = "\r\n")
    }

    /** What this side's [candidate] is when it arrives */
    private fun arriving(candidate: IceCandidate): IceCandidate {
        val (address, port) = route ?: return candidate
        if (candidate.isLast) return candidate
        return IceCandidate(candidate(address, port), candidate.sdpMid, candidate.sdpMLineIndex, candidate.usernameFragment)
    }

    /** The text of a candidate that's [port] of [address] */
    private fun candidate(address: String, port: Int) = "candidate:1 1 udp 2122260223 $address $port typ host"

    /** Tells the other side about new offers and candidates in its [other] inbox, and takes what it sends, until it's cancelled */
    suspend fun run(other: Channel<Signal>): Unit = coroutineScope {
        launch { peer.offers.collect { other.send(Signal.Offer(arriving(it))) } }
        launch { peer.candidates.collect { other.send(Signal.Candidate(arriving(it))) } }
        for (signal in inbox) {
            try {
                when (signal) {
                    is Signal.Offer -> {
                        val answer = peer.acceptOffer(signal.sdp)
                        accepted.update { it + 1 }
                        other.send(Signal.Answer(arriving(answer)))
                    }

                    is Signal.Answer -> {
                        peer.acceptAnswer(signal.sdp)
                        answered.update { it + 1 }
                        answers.update { it + signal.sdp.substringAfter(PeerPage.ANSWERS, "").lineSequence().first() }
                    }

                    is Signal.Candidate -> peer.addCandidate(signal.candidate)
                }
            } catch (ex: PeerConnectionException) {
                refused.update { it + ex.message.orEmpty() }
            }
        }
    }

    /**
     * Has the [other] side answer a new offer, and returns once this one has the answer to just that. If an offer of the other side meets it, this one may be taken
     * back without a word, as it may not be needed any more, so then it's made again.
     */
    suspend fun offer(other: Side) {
        while (true) {
            val before = accepted.value
            val offer = within("an offer") { peer.createOffer() }
            val (id, version) = offer.substringAfter("o=").split(' ').drop(1)
            other.inbox.send(Signal.Offer(arriving(offer)))
            within("the answer") { combine(answers, accepted) { all, now -> "$id $version" in all || now > before }.first { it } }
            if ("$id $version" in answers.value) return
        }
    }
}

/** Runs [block] with two sides that connected and go on telling each other what's needed, and closes both */
internal suspend fun TinyWebRtc.signaling(
    trickle: Boolean = false,
    restartTimeout: Duration = Duration.ZERO,
    network: Network? = null,
    config: PeerConfig = PeerConfig(trickle = trickle, restartTimeout = restartTimeout),
    answeringConfig: PeerConfig = config,
    block: suspend CoroutineScope.(offering: Side, answering: Side) -> Unit,
) {
    val offering = Side(connect(config), trickle)
    val answering = Side(connect(answeringConfig), trickle)
    if (network != null) use(network, offering, answering)
    try {
        coroutineScope {
            launch { offering.run(answering.inbox) }
            launch { answering.run(offering.inbox) }
            offering.offer(answering)
            answering.peer.checkConnected(offering.peer)
            block(offering, answering)
            coroutineContext.cancelChildren()
        }
    } catch (ex: IllegalStateException) {
        // on Android, that's one too
        if (ex is CancellationException) throw ex
        val sides = listOf(offering, answering).joinToString(" and ") {
            "${it.peer.state.value} with ${it.answered.value} answers, refused ${it.refused.value}"
        }
        throw IllegalStateException("${ex.message} ($sides)", ex)
    } finally {
        offering.peer.close()
        answering.peer.close()
    }
}

/** Lets the two sides reach each other through [network] only, from their next offer or answer on */
internal fun use(network: Network, offering: Side, answering: Side) {
    offering.route = network.address to network.offeringPort
    answering.route = network.address to network.answeringPort
}
