package org.morethansolitaire.tinywebrtc

import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/** The page [PagePeerConnection] runs, and the scripts it takes */
internal object PeerPage {
    /** What the page's script calls the app: an object with `post` on Android, a message handler on iOS */
    const val BRIDGE_NAME = "TinyWebRtcBridge"

    /** What the page calls the main channel */
    const val MAIN = 0

    /** The script that sends what waits, closes the channels and then the connection, and posts `shut` */
    const val CLOSE = "shut()"

    /** [CLOSE], but it gives up after [ms] and posts `shut` then */
    fun closeWithin(ms: Long): String = "shut($ms)"

    /** The script that asks for new ICE candidates, and posts `needed` once an offer can get them */
    const val RESTART = "restartIce()"

    /**
     * The line in this library's offers that says the main channel has the lowest id that's left. Offers of others can't be relied on for that, and
     * WebRTC skips lines it doesn't know.
     */
    const val MAIN_IS_FIRST = "a=tiny-webrtc-main-is-first"

    /**
     * What starts the line in this library's offers with the ids that both sides have to agree on, as [ids] writes them. Without it, one
     * side could send in a channel the other never opened, where WebRTC loses everything without a word.
     */
    const val IDS = "a=tiny-webrtc-ids:"

    /** Why a channel is refused on a connection without a line for channels in its SDP, as an expression in the page's script */
    const val NO_DATA = "'One of the sides takes no data channels'"

    /** What starts the line in this library's answers that says which offer they're for, as an SDP can't */
    const val ANSWERS = "a=tiny-webrtc-answers:"

    /**
     * How long the other side has to close a channel whose id was agreed on too, in s, before this side takes it that it never opened it. What was
     * sent last may still be on its way, which can take long after a while without any packet getting through.
     */
    const val GIVE_UP_S = 25

    /** [GIVE_UP_S] before Chrome 80, where a longer wait makes the web view lock up more often */
    const val GIVE_UP_OLD_S = 10

    /**
     * How long after a channel opened it can be closed, in ms, if something was sent in it. Chromium loses that if the other side hears of the
     * channel, the message and the close at once, or before it's connected. Both happen when a packet gets lost, and WebRTC sends it again after
     * 0.4 s, or 1 s at the connection's start.
     */
    const val SETTLES_MS = 1500

    /** The most bytes of a message that a web view with an old SCTP takes, as it can tear larger ones */
    const val LARGEST_WHOLE = 65536

    /** How many bytes an old SCTP's channels may have in it and what has to be free there, together, so that none can hold up the others for good */
    const val SAFE = 235000

    /** The most bytes an old SCTP can have in it, with what's added on the wire */
    const val ROOM = 290000

    /** How many bytes may be left in an old SCTP once the next channels have their turn */
    const val LEFT = 60000

    /** How many bytes of a channel the web view may keep before the page waits with more, if channels take turns */
    const val AHEAD = 130000

    /** How long a channel goes on once another one waits for its turn, in ms */
    const val TURN_MS = 100

    /** How often the page looks whether this side is connected too, in ms, while a channel is open and it isn't yet */
    const val LOOKS_MS = 100

    /** [GIVE_UP_S] once the link was down meanwhile, counted from when it's back; old web views wait up to 60 s before they send something again */
    const val GIVE_UP_LATE_S = 70

    /** How long a channel has to be closing until that's a sign that the other side closed it, in ms, and not just the start of its end */
    const val HEARS_MS = 50

    /** How long a page goes on after the connection was closed, in ms, on a line that's slower than [SLOW] */
    const val LONGEST_MS = 600000

    /** How many bytes have to go out in a ms so that a closed connection may take as long as it needs */
    const val SLOW = 8

    /** How long a closed connection goes on without asking for more time, in ms; a little less than the app gives it */
    const val GIVE_UP_CLOSING_MS = 25000

    /** How long after the link went down the side that made the first offer is asked for an ICE restart, in s; WebRTC may get it back before */
    const val FIRST_ASKS_S = 2

    /**
     * How far ahead the app's own sound is played, in ms, so that it doesn't break off when the page is busy; after a break it's as much again,
     * so what comes too late once is in time from then on
     */
    const val AHEAD_MS = 100

    /** How many kilobits a second the app's own sound gets if the network has them; WebRTC gives a voice some 30, with which music is thin */
    const val SOUND_KBITS = 128

    /** How many WebRTC gives audio by itself, in kbit/s, of which 30 or so are used */
    const val VOICE_KBITS = 32

    /** The oldest Chrome that sends a video in several sizes */
    const val LAYERS_FROM = 91

    /** The least one of these sizes can have to be sent, in kbit/s, as WebRTC sends none with less */
    const val LAYER_KBITS = 30

    /** The most WebRTC gives video by itself, in kbit/s; it's less for small pictures */
    const val VIDEO_KBITS = 2500

    /**
     * How many frames a connection encrypts with one key. NIST SP 800-38D allows 2^32 for all that have the key together, as with more, two could get the
     * same random IV, which would give both away; this leaves room for 16 people who send to a server, and is 38 days of sound and pictures.
     */
    const val MOST_FRAMES = 268435456

    /** The most bytes an encoded picture can have to be encrypted or decrypted, which is far more than any real one */
    const val LARGEST_FRAME = 8000000

    /** How long what encrypts can take to say that a line's frames go through it, in ms, before the connection fails */
    const val WORKER_MS = 20000

    /** How often what encrypts is asked for a sign of life, in ms; the connection fails after the third time without one */
    const val PULSE_MS = 10000

    /** How long after the link went down the other side is asked, in s, in case the first one's offer can't get there */
    const val OTHER_ASKS_S = 6

    /** How long until a side is asked again, in s, if its offer isn't answered or the link is still down */
    const val REMIND_S = 15

    /**
     * Something the page posted: what happened, in which channel or step ([MAIN], which is also the first step, if it's about neither), and
     * what it's about
     */
    class Event(val type: String, val channel: Int, val value: String)

    /** Whether the page for this [config] needs [LIMITS] from the start */
    private fun needsLimits(config: PeerConfig) =
        config.audio?.maxBitrate != null || config.video?.maxBitrate != null || config.audio?.sound == true || config.video?.layers != null

    /** The scripts for limits, which can run in a page again and again: it has them from the start only if there is one, or anything else that needs them */
    private val LIMITS: String get() = "${PageScripts.SENDERS}\n${PageScripts.LIMITS}\n"

    /** The page that only posts `support`, with what [support] reads */
    val SUPPORT: String
        get() = page("${PageScripts.SUPPORT}\ntellSupport()")

    /** What the web view can do, from the [value] of a `support` event: the names of the codecs it sends and shows video with, and sends sound with, and whether there are layers */
    fun support(value: String): MediaSupport {
        val (sent, received, audio, layers) = value.split('\n').map { it.split(' ') }
        return MediaSupport(
            VideoCodec.entries.filter { it.name in sent }.toSet(),
            VideoCodec.entries.filter { it.name in received }.toSet(),
            AudioCodec.entries.filter { it.name in audio }.toSet(),
            layers.single().toBoolean(),
        )
    }

    /** The page that runs [script] and can load nothing, but for what [allowed] adds */
    private fun page(script: String, allowed: String = "") = "<!doctype html>\n" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'$allowed\">\n" +
        "<script>\n$script\n</script>"

    /**
     * The page for a connection with this [config] that runs [start] as soon as it loads, which is [offer] or [answer], and may
     * [copy pictures][ScriptPage.copiesPictures]; [more] is what this system's web view needs besides, see [ScriptPage.more]
     */
    fun html(config: PeerConfig, start: String, copiesPictures: Boolean = false, more: String = ""): String = page(
        PageScripts.CHANNELS + "\n" +
            PageScripts.PEER + "\n" +
            (if (config.audio == null && config.video == null) "" else PageScripts.MEDIA + "\n") +
            (if (config.audio == null) "" else PageScripts.PLAYING + "\n" + PageScripts.AUDIO + "\n") +
            (if (needsLimits(config)) LIMITS else "") +
            (if (config.audio?.sound == true || config.audio?.samples == true) PageScripts.OUTPUTS + "\n" else "") +
            (if (config.audio?.sound == true) PageScripts.SOUND + "\n" else "") +
            (if (config.audio?.samples == true) PageScripts.TAPS + "\n" + PageScripts.SAMPLES + "\n" else "") +
            (if (config.video == null) "" else PageScripts.VIDEO + "\n") +
            (if (config.video?.pictures == true) PageScripts.PICTURES + "\n" else "") +
            (if (config.video?.layers == null) "" else PageScripts.LAYERS + "\n") +
            (if (config.encryption == null) "" else PageScripts.CRYPTOR + "\n" + PageScripts.SOURCES + "\n") +
            (if (config.encryption == null) "" else PageScripts.ENCRYPTION + "\n") +
            (if (config.audio?.codecs == null && config.video?.codecs == null) "" else PageScripts.CODECS + "\n") +
            (if (config.audio?.tones == true) PageScripts.CLOCKS + "\n" + PageScripts.TONES + "\n" else "") +
            more +
            start,
        // what collects the samples, which is part of the script; it goes on with what scripts may be
        (if (config.audio?.samples == true) " blob:" else "") +
            // the app's own pictures, which are part of the script that has them; still nothing from anywhere else
            (if (config.video?.pictures == true) "; img-src data:" else "") +
            // what encrypts and what copies pictures, which are part of the script too
            (if (config.encryption != null || (copiesPictures && config.video != null)) "; worker-src blob:" else ""),
    )

    /** What iOS's web view needs in the page for a connection with this [config] besides, so that pictures come out of its encoder; empty if it sends none. Android's pages don't have it. */
    fun forWebKit(config: PeerConfig): String {
        val video = config.video?.takeIf { it.camera || it.pictures } ?: return ""
        // the page has it already if the app likes some better
        return (if (config.audio?.codecs == null && video.codecs == null) PageScripts.CODECS + "\n" else "") +
            // an app's own pictures can have any size, and a camera's rarely more than 1920 by 1080
            "const h264Level = ${if (video.pictures) 51 else 40};\n" + PageScripts.LEVELS + "\n"
    }

    /** The script that makes the main channel, if there's one, the [agreed] ones, and an offer */
    fun offer(
        config: PeerConfig,
        agreed: Map<Int, ChannelConfig>,
        settings: String = configuration(config.iceServers, config.iceTransportPolicy),
    ): String {
        val main = config.channel?.let { "${quote(it.label)}, ${options(it)}" } ?: "null, null"
        return start(config) + "offer($settings, $main, ${quote("$IDS${ids(agreed)}\r\n")}, ${channels(agreed - MAIN)})"
    }

    /** The script that opens the [agreed] channels and answers the other side's offer [sdp] */
    fun answer(
        config: PeerConfig,
        sdp: String,
        agreed: Map<Int, ChannelConfig>,
        settings: String = configuration(config.iceServers, config.iceTransportPolicy),
    ): String = start(config) + "answer($settings, ${quote(sdp)}, ${channels(agreed)})"

    /** What the page's script takes for the channels [agreed], by what the app calls them */
    private fun channels(agreed: Map<Int, ChannelConfig>): String =
        agreed.entries.joinToString(prefix = "[", postfix = "]") { (key, channel) ->
            "[$key, ${quote(channel.label)}, ${options(channel)}]"
        }

    /** The ids of the channels [agreed]: that of the main one, or `-` if it's announced, and then the others in order */
    fun ids(agreed: Map<Int, ChannelConfig>): String =
        (listOf(agreed[MAIN]?.id ?: "-") + (agreed - MAIN).values.mapNotNull { it.id }.sorted()).joinToString(" ")

    /** The [ids] of the side that made [offer], or null if it doesn't say, as it's not from this library, or from its first versions */
    fun ids(offer: String): String? = offer.lineSequence().firstOrNull { it.startsWith(IDS) }?.removePrefix(IDS)?.trim()
        // version 0.2 has no channels with an id
        ?: if (MAIN_IS_FIRST in offer) ids(emptyMap()) else null

    /** The script that makes a new offer as step [number], which posts `sdp`, `described` and `gathered`, or `undone` or `rejected` */
    fun offerAgain(number: Int): String = "offerAgain($number)"

    /** The script that answers the other side's new offer [sdp] as step [number], which posts what [offerAgain] does */
    fun answerAgain(number: Int, sdp: String): String = "answerAgain($number, ${quote(sdp)})"

    /** The script that applies the other side's answer [sdp] as step [number], which posts `accepted` or `rejected` */
    fun accept(number: Int, sdp: String): String = "accept($number, ${quote(sdp)})"

    /** The script that adds the other side's [candidate], and calls it [number] when it posts `added` */
    fun add(number: Int, candidate: IceCandidate): String {
        val init =
            listOfNotNull(
                "candidate: ${quote(candidate.candidate)}",
                candidate.sdpMid?.let { "sdpMid: ${quote(it)}" },
                candidate.sdpMLineIndex?.let { "sdpMLineIndex: $it" },
                candidate.usernameFragment?.let { "usernameFragment: ${quote(it)}" },
            )
        return "addCandidate($number, ${init.joinToString(prefix = "{ ", postfix = " }")})"
    }

    /** The script that opens the channel [key] */
    fun open(key: Int, channel: ChannelConfig): String = "openChannel($key, ${quote(channel.label)}, ${options(channel)})"

    /** The script that sends [text], [size] bytes long, in the channel [key] */
    fun send(key: Int, text: String, size: Int): String = "send($key, ${quote(text)}, $size)"

    /** The script that sends [bytes] in the channel [key] */
    fun send(key: Int, bytes: ByteArray): String = "send($key, decode(${quote(Base64.encode(bytes))}), ${bytes.size})"

    /** The script that closes the channel [key] once what waits in it is out */
    fun close(key: Int): String = "closeChannel($key)"

    /** The script that plays the other side's audio at [volume], from 0 to 1 */
    fun volume(volume: Double): String = "setVolume($volume)"

    /** The script that plays the track [name] at [volume] of that, from 0 to 1 */
    fun volume(name: String, volume: Double): String = "setVoice($name, $volume)"

    /** The script that sends the microphone as step [number], which posts `accepted` or `rejected`, and `microphone` whenever its state changes */
    fun startMicrophone(number: Int, echoCancellation: Boolean): String = "startMicrophone($number, $echoCancellation)"

    /** The script that stops sending the microphone and lets go of it */
    const val STOP_MICROPHONE = "stopMicrophone()"

    /**
     * The script that sends [size] of the 16-bit [samples] of one channel [from] there on, [rate] a second, as step [number], and posts `accepted` once
     * there's room for more, `undone` if other sound is sent by now, or `rejected`. [series] is the number of the first step of all that belong together.
     */
    fun play(number: Int, series: Int, rate: Int, samples: ShortArray, from: Int, size: Int): String {
        val bytes = ByteArray(size * 2) { (samples[from + it / 2].toInt() shr it % 2 * 8).toByte() }
        return "playSound($number, $series, $rate, '${Base64.encode(bytes)}')"
    }

    /** The script that ends a [series] of sound, unless other sound is sent by now */
    fun stopSound(series: Int): String = "stopSound($series)"

    /** The script that posts the sound of the track [name], or of the microphone if that's null, as `heard` events of [listener], and `unheard` when it's over */
    fun listen(listener: Int, name: String?): String = "listen($listener, $name)"

    /** The script that ends that */
    fun stopListening(listener: Int): String = "stopListening($listener)"

    /** The script that gives the page [key] as step [number], or 0 for none, and has it encrypt with it if it [isUsed]; it posts `accepted` once that's so */
    fun key(number: Int, key: EncryptionKey, isUsed: Boolean): String =
        "setKey($number, ${key.index}, '${Base64.encode(key.secret)}', $isUsed)"

    /** The script that has the page forget the key [index] as step [number], which posts `accepted` */
    fun removeKey(number: Int, index: Int): String = "removeKey($number, $index)"

    /** The script that says whether the system gives the page silence instead of the microphone */
    fun silence(isSilenced: Boolean): String = "silence($isSilenced)"

    /** The script that has a page go on playing after another page of the app is gone, if it plays anything; see audio.js */
    const val PLAY_AGAIN = "if (window.playAgain) playAgain()"

    /** The script that has a page that's silent for want of a sound output try again; see playing.js */
    const val PLAY_SILENT = "if (window.playSilent) playSilent()"

    /** The script that posts a `stats` event as the answer to [question], a number from 1 */
    fun stats(question: Int): String = "stats($question)"

    /** The event in [text], as the page's `post` wrote it */
    fun decode(text: String): Event {
        val head = text.substringBefore('\n')
        return Event(head.substringBefore(' '), head.substringAfter(' ').toInt(), text.substringAfter('\n'))
    }

    /**
     * What the other side's channel is like, from the [value] of a `channel` event: ordered, both limits, the label's length, and
     * then the label and the protocol, which can have any character in them.
     * @throws IllegalArgumentException if there can't be such a channel
     */
    fun channel(value: String): ChannelConfig {
        val (ordered, retransmits, lifeTime, length, texts) = value.split('\n', limit = 5)
        return ChannelConfig(
            label = texts.take(length.toInt()),
            ordered = ordered.toBoolean(),
            maxRetransmits = retransmits.toIntOrNull(),
            maxPacketLifeTimeMs = lifeTime.toIntOrNull(),
            protocol = texts.drop(length.toInt()),
        )
    }

    /**
     * This side's candidate in the [value] of a `candidate` event: the index, username fragment and mid, each empty if it has none, and
     * then the candidate.
     */
    fun candidate(value: String): IceCandidate {
        val (index, ufrag, mid, candidate) = value.split('\n', limit = 4)
        return IceCandidate(candidate, mid.ifEmpty { null }, index.toIntOrNull(), ufrag.ifEmpty { null })
    }

    /** The start of a script that makes a connection, which gives a failed link the time [config] has for it, and says what media it wants */
    private fun start(config: PeerConfig): String {
        val seconds = config.restartTimeout.toDouble(DurationUnit.SECONDS)
        val patience = if (seconds > 0) "patience = ${ceil(seconds).toLong().coerceAtMost(Int.MAX_VALUE.toLong())}; " else ""
        val wants =
            listOfNotNull(
                config.audio?.let {
                    val sends = it.microphone || it.sound || it.tones
                    "audio: { most: ${it.maxIncoming}, sends: $sends${codecs(it.codecs)}${limit(it.maxBitrate)} }"
                },
                config.video?.let {
                    val sends = it.camera || it.pictures
                    val more = codecs(it.codecs) + limit(it.maxBitrate) + layers(it.layers)
                    "video: { most: ${it.maxIncoming}, sends: $sends$more }"
                },
            )
        return if (wants.isEmpty()) patience else patience + wants.joinToString(prefix = "wants = { ", postfix = " }; ")
    }

    /** The [wanted] codecs of a kind of media, the best first, as the end of an object in the page's script; nothing if there are none */
    private fun codecs(wanted: List<Enum<*>>?): String =
        if (wanted == null) "" else wanted.distinct().joinToString(prefix = ", codecs: [", postfix = "]") { "'${it.name}'" }

    /** The same for the most bits a second it's sent with; nothing if that's null */
    private fun limit(most: Int?): String = if (most == null) "" else ", limit: $most"

    /** The same for the sizes a video is sent in */
    private fun layers(all: List<VideoLayer>?): String = if (all == null) {
        ""
    } else {
        all.joinToString(prefix = ", layers: [", postfix = "]") {
            "{ rid: '${it.name}', scale: ${it.scaleDownBy}${limit(it.maxBitrate)} }"
        }
    }

    /** The script that uses the [settings], as [configuration] gives them, from the next ICE restart on; it posts `accepted` or `rejected` for the step [number] */
    fun servers(number: Int, settings: String): String = "${PageScripts.SERVERS}\nsetServers($number, $settings)"

    /** The script that sends dial [tones] as the step [number], each for [duration] ms with [gap] ms after it; it posts `accepted` once they're over */
    fun tones(number: Int, tones: String, duration: Long, gap: Long): String = "sendTones($number, ${quote(tones)}, $duration, $gap)"

    /** The script that ends the dial tones of the step [number] */
    fun endTones(number: Int): String = "endTones($number)"

    /** The script that has this side send its [kind], `audio` or `video`, with at most [most] bits a second, or null for no limit; as [key] with the step [number] */
    fun limit(number: Int, kind: String, most: Int?): String = "${LIMITS}limit($number, '$kind', $most)"

    /** How the connection is doing, from the [value] of a `stats` event, with [channels] by what the page calls them, and its [media] if any */
    fun stats(value: String, channels: Map<Int, DataChannel>, media: PageMedia?): ConnectionStats {
        val lines = value.split('\n')
        val audios = media?.audioStats(lines).orEmpty()
        return ConnectionStats(
            route = route(lines[0], lines.getOrElse(1) { "" }),
            roundTripTime = lines.getOrNull(2)?.toDoubleOrNull()?.seconds,
            bytesSent = lines.getOrNull(3)?.toLongOrNull(),
            bytesReceived = lines.getOrNull(4)?.toLongOrNull(),
            channels =
            lines.drop(5).mapNotNull { line ->
                val (key, sent, received) = line.split(' ').map { it.toLongOrNull() }
                val channel = channels[key?.toInt()]
                if (channel == null || sent == null || received == null) null else channel to ChannelStats(sent, received)
            }.toMap(),
            audio = audios.values.firstOrNull(),
            audioTracks = audios,
            codecs = lines,
        )
    }

    /** The route between a [local] and a [remote] ICE candidate of these types, or null if there's none */
    private fun route(local: String, remote: String): Route? = when {
        local.isEmpty() || remote.isEmpty() -> null

        local == "relay" || remote == "relay" -> Route.RELAYED

        // an address that a STUN server saw, and that the device doesn't have itself
        local == "srflx" || remote == "srflx" -> Route.THROUGH_NAT

        // `prflx`, an address neither side told, is no sign of NAT: iOS has it even in a connection within one device
        else -> Route.DIRECT
    }

    /** The `RTCConfiguration` with these [servers] and this [way] to the other side */
    fun configuration(servers: List<IceServer>, way: IceTransportPolicy): String {
        val policy = ", iceTransportPolicy: \"${if (way == IceTransportPolicy.RELAY) "relay" else "all"}\""
        return servers.joinToString(prefix = "{ iceServers: [", postfix = "]$policy }") { server ->
            listOfNotNull(
                "urls: [${server.urls.joinToString { quote(it) }}]",
                server.username?.let { "username: ${quote(it)}" },
                server.credential?.let { "credential: ${quote(it)}" },
            ).joinToString(prefix = "{ ", postfix = " }")
        }
    }

    /** The `RTCDataChannelInit` of [channel] */
    private fun options(channel: ChannelConfig): String = listOfNotNull(
        "ordered: ${channel.ordered}",
        channel.maxRetransmits?.let { "maxRetransmits: $it" },
        channel.maxPacketLifeTimeMs?.let { "maxPacketLifeTime: $it" },
        "protocol: ${quote(channel.protocol)}",
        channel.id?.let { "negotiated: true, id: $it" },
    ).joinToString(prefix = "{ ", postfix = " }")

    /** [text] as a JavaScript string that can't end itself, its line or, with `<`, the page's script element */
    fun quote(text: String): String = buildString(text.length + 2) {
        append('"')
        for (char in text) {
            when {
                char == '"' || char == '\\' -> append('\\').append(char)

                char < ' ' || char == '<' || char == '\u2028' || char == '\u2029' || char.isSurrogate() ->
                    append("\\u").append(char.code.toString(radix = 16).padStart(4, '0'))

                else -> append(char)
            }
        }
        append('"')
    }
}
