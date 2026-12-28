package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** [PeerConnection] with the WebRTC of [page], which is never shown. If [cannotEncrypt] says why it can't encrypt, one that has to fails with that. */
internal class PagePeerConnection(private val page: ScriptPage, private val config: PeerConfig, cannotEncrypt: String? = null) :
    PeerConnection {
    /** Backs [state] */
    private val _state = MutableStateFlow(PeerConnectionState.CONNECTING)
    override val state: StateFlow<PeerConnectionState> = _state.asStateFlow()

    /** Null while there's no reason, or why the connection ended, which only the first end sets */
    private val end = MutableStateFlow<End?>(null)
    override val failure: PeerConnectionException? get() = end.value?.failure

    @Volatile override var maxMessageSize: Long = 0
        private set

    /** [channel], which the page calls [PeerPage.MAIN] */
    private val main = channel(PeerPage.MAIN, config.channel ?: ChannelConfig())
    override val channel: DataChannel get() = main

    /** The channels the page still has, by what it calls them; one the app closed stays until everything in it went out */
    private val channels = MutableStateFlow(mapOf(PeerPage.MAIN to main))

    /** How many channels [openChannel] made, which the page calls 1, 2 and so on; it calls the other side's -1, -2 and so on */
    private val opened = MutableStateFlow(0)

    /** The other side's channels that aren't in [incomingChannels] yet, as they only just arrived; only used by [listener] */
    private val arriving = mutableSetOf<PageDataChannel>()

    /** Backs [incomingChannels]; unlimited, as the messages in them mustn't be lost */
    private val arrived = Channel<DataChannel>(Channel.UNLIMITED)
    override val incomingChannels: Flow<DataChannel> = arrived.receiveAsFlow()

    /** The state of what's open: [PeerConnectionState.OPEN], or [PeerConnectionState.INTERRUPTED] while the link is down */
    @Volatile private var link = PeerConnectionState.OPEN

    /**
     * Whether [state] follows the link, as this side has no main channel or the other side's first description takes none; otherwise it follows
     * the channels
     */
    @Volatile private var followsLink = config.channel == null

    /** The servers, and which ways to the other side may be used, as the app wants them from the next offer or answer on that looks for any */
    @Volatile private var ways = config.iceServers to config.iceTransportPolicy

    /** Held while dial tones are sent, as WebRTC sends one series at a time */
    private val dialing = Mutex()

    /** The scripts that wait for the page to have a connection, in order, or null once it has one */
    private val waiting = MutableStateFlow<List<String>?>(emptyList())

    /**
     * The channels whose ids both sides agreed on, by what the page calls them, or null once the page was given the connection's first
     * offer or answer to make: they all have to be there before anything can arrive
     */
    private val agreed =
        MutableStateFlow<Map<Int, ChannelConfig>?>(config.channel?.takeIf { it.id != null }?.let { mapOf(PeerPage.MAIN to it) }.orEmpty())

    /** How many steps there were, which the page calls 0, 1 and so on */
    private val stepped = MutableStateFlow(0)

    /** Whether the first offer or answer has an ICE candidate in it; only used by [listener] */
    private var hasCandidate = false

    /** The offers and answers under way, by what the page calls them */
    private val steps = MutableStateFlow(emptyMap<Int, Step>())

    /** Held while this side makes an answer, as an offer that overtakes it would confuse the other side, and until the page made an offer */
    private val answering = Mutex()

    /** What [offers] waits for; it's enough to know once that an offer is needed */
    private val needed = Channel<Unit>(Channel.CONFLATED)

    /** Backs [candidates]; unlimited, as the other side may need any of them */
    private val trickled = Channel<IceCandidate>(Channel.UNLIMITED)
    override val candidates: Flow<IceCandidate> = trickled.receiveAsFlow()

    /** How many candidates [addCandidate] was given, which the page calls 1, 2 and so on */
    private val given = MutableStateFlow(0)

    /** What [addCandidate] returned for the candidates that aren't in use yet, by what the page calls them */
    private val adding = MutableStateFlow(emptyMap<Int, CompletableDeferred<Unit>>())

    /** How often [stats] asked the page, which numbers the questions */
    private val questions = MutableStateFlow(0)

    /** What [stats] waits for, by the number of its question */
    private val asked = MutableStateFlow(mapOf<Int, CompletableDeferred<ConnectionStats>>())

    /** The audio and video of both sides, or null for a connection with neither, so that R8 leaves out the code for them where all are */
    private val media = if (config.audio == null &&
        config.video == null
    ) {
        null
    } else {
        PageMedia(page, config.encryption != null, if (config.audio?.samples == true) PageSamples(::run) else null) { end.value != null }
    }
    override val remoteVideo: StateFlow<VideoTrack?> get() = media?.remoteVideo ?: MutableStateFlow(null)
    override val remoteVideos: StateFlow<List<VideoTrack>> get() = media?.remoteVideos ?: MutableStateFlow(emptyList())
    override val remoteAudios: StateFlow<List<AudioTrack>> get() = media?.remoteAudios ?: MutableStateFlow(emptyList())
    override val localVideo: StateFlow<VideoTrack?> get() = media?.localVideo ?: MutableStateFlow(null)
    override val camera: StateFlow<CameraState> get() = media?.camera ?: MutableStateFlow(CameraState.OFF)
    override val microphone: StateFlow<MicrophoneState> get() = media?.microphone ?: MutableStateFlow(MicrophoneState.OFF)
    override val microphoneSamples: Flow<AudioBlock>
        get() {
            check(config.audio?.microphone == true) { "The microphone needs PeerConfig(audio = AudioConfig(microphone = true))" }
            return checkNotNull(media?.samples) { PageSamples.MISSING }.of(name = null)
        }

    /** The index of the key this side encrypts with, or null if there's none yet */
    @Volatile private var usedKey = config.encryption?.key?.index

    /** Follows the page */
    private val listener =
        object : ScriptPageListener {
            override fun onPosted(text: String) {
                val event = PeerPage.decode(text)
                when (event.type) {
                    "described" -> {
                        runWaiting()
                        // whatever an offer was needed for may be in this one, or in the other side's; if not, the page says so again
                        needed.tryReceive()
                        steps.value[event.channel]?.onPosted(event)
                    }

                    "sdp", "gathered", "undone", "accepted", "rejected" -> {
                        if (event.channel == FIRST_STEP) endWithoutRelay(event)
                        steps.value[event.channel]?.onPosted(event)
                    }

                    "needed" -> needed.trySend(Unit)

                    "candidate" -> if (config.trickle) trickled.trySend(PeerPage.candidate(event.value))

                    "added" -> added(event.value)

                    "failed" -> fail(event.value)

                    "sending" -> keepSending()

                    // ending the page any sooner could lock up all the others
                    "asking" -> page.close(LINGER_MS)

                    "gaveUp" -> logWarning(event.value)

                    "shut" -> {
                        // in case it never said that one of them was over
                        channels.value.values.forEach { it.end(null) }
                        page.close(afterMs = 0)
                    }

                    "data" -> followsLink = config.channel == null || !event.value.toBoolean()

                    "link" ->
                        when (event.value) {
                            "disconnected" -> linked(from = PeerConnectionState.OPEN, to = PeerConnectionState.INTERRUPTED)

                            // the link comes up before the channel opens, which is what CONNECTING waits for
                            "connected" -> {
                                linked(from = PeerConnectionState.INTERRUPTED, to = PeerConnectionState.OPEN)
                                if (followsLink) change(from = PeerConnectionState.CONNECTING, to = PeerConnectionState.OPEN)
                            }

                            // otherwise the channels tell, once everything in them has arrived
                            "closed" -> if (followsLink) end(null)

                            "failed" -> end(PeerConnectionException("The other side can't be reached"))
                        }

                    "channel" -> arrive(event)

                    "stats" -> asked.value[event.channel]?.complete(PeerPage.stats(event.value, openChannels(), media))

                    "tracks", "video", "camera", "microphone", "decrypted", "warn" -> media?.onPosted(event)

                    "heard", "unheard" -> media?.samples?.onPosted(event)

                    "silent" -> page.playSilent()

                    // one that isn't there any more failed, or the connection ended
                    else -> channels.value[event.channel]?.let { onChannel(it, event) }
                }
            }

            override fun onGone(reason: String) {
                fail(reason)
                // it won't say `shut` any more
                page.close(GOODBYE_MS)
            }
        }

    init {
        config.encryption?.let {
            // not in the page's own text, which the web view may quote or keep
            it.key?.let { key -> run(PeerPage.key(0, key, isUsed = true)) }
            if (cannotEncrypt != null) end(PeerConnectionException(cannotEncrypt))
        }
    }

    /** Follows what happened in [channel] */
    private fun onChannel(channel: PageDataChannel, event: PeerPage.Event) {
        when (event.type) {
            "open" -> {
                // "Infinity" is an answer too
                maxMessageSize = event.value.toLongOrNull() ?: Long.MAX_VALUE
                channel.change(from = PeerConnectionState.CONNECTING, to = link)
                open()
            }

            "text" -> channel.received(Message.Text(event.value))

            "bytes" -> channel.received(Message.Binary(Base64.decode(event.value)))

            "sent" -> {
                keepSending()
                event.value.toLongOrNull()?.let(channel::sent)
            }

            "closing" -> {
                channel.closing()
                // the page says `shut` once their last messages are here, which takes a little longer than a goodbye
                if (!followsLink && channels.value.values.all { it.isClosing }) end(null, LINGER_MS, isComplete = false)
            }

            "closed" -> remove(event.channel, channel, failure = null)

            "refused" -> remove(event.channel, channel, PeerConnectionException(event.value))
        }
        // it's open by now, so the app can send at once, unless the other side closed it already
        if (arriving.remove(channel)) arrived.trySend(channel)
    }

    /** Gives the page more time after [close], as what waits in some channel is still going out */
    private fun keepSending() {
        if (end.value?.lingerMs == LINGER_MS) page.close(LINGER_MS)
    }

    /** Takes a channel the other side opened */
    private fun arrive(event: PeerPage.Event) {
        val config =
            try {
                PeerPage.channel(event.value)
            } catch (ex: IllegalArgumentException) {
                // browsers can't make one, but the other side can be anything
                return end(PeerConnectionException("The other side opened a channel that can't be: ${ex.message}"))
            }
        if (event.channel == PeerPage.MAIN) {
            main.config = config
            // the app closed it before the page had it
            if (main.state.value == PeerConnectionState.CLOSED) run(PeerPage.close(PeerPage.MAIN))
        } else {
            arriving += add(event.channel, config)
        }
    }

    /** A channel the page calls [key] */
    private fun channel(key: Int, config: ChannelConfig) = PageDataChannel(key, config, ::run) { maxMessageSize }

    /** Makes a channel the page calls [key], which has ended if the connection has */
    private fun add(key: Int, config: ChannelConfig): PageDataChannel {
        val channel = channel(key, config)
        channels.update { it + (key to channel) }
        // it may have ended before it could see this channel
        end.value?.let { channel.end(it.failure) }
        return channel
    }

    /** Ends [channel], which the page calls [key] and has no more, for [failure]; and the connection if it was the last, unless that [followsLink] */
    private fun remove(key: Int, channel: PageDataChannel, failure: PeerConnectionException?) {
        // the connection's state changes first, so whoever sees the last message sees it closed
        val isLast = !followsLink && channels.value.keys == setOf(key)
        if (isLast) end(failure)
        channel.end(failure)
        if (isLast) return
        channels.update { it - key }
        open()
    }

    /** Ends the connection because of [reason], and each channel whose last messages may be lost by that */
    private fun fail(reason: String) {
        val failure = PeerConnectionException(reason)
        end(failure)
        channels.value.values.forEach { it.end(failure) }
    }

    /** Makes [state] open if [main] opened, or if it closed and another channel is open, unless it [followsLink] */
    private fun open() {
        if (followsLink || main.state.value == PeerConnectionState.CONNECTING ||
            channels.value.values.none { it.state.value == link }
        ) {
            return
        }
        change(from = PeerConnectionState.CONNECTING, to = link)
    }

    /** Makes everything that's [from] [to], as the link came or went */
    private fun linked(from: PeerConnectionState, to: PeerConnectionState) {
        link = to
        channels.value.values.forEach { it.change(from, to) }
        change(from, to)
    }

    /** Makes [state] [to] if it's [from] */
    private fun change(from: PeerConnectionState, to: PeerConnectionState) = _state.update { if (it == from) to else it }

    /** Runs [script] in the page once it has a connection, after those before it */
    private fun run(script: String) {
        if (waiting.updateAndGet { it?.plus(script) } == null) page.run(script)
    }

    /** Runs what waited for the page; whatever comes meanwhile waits its turn */
    private fun runWaiting() {
        while (true) {
            val scripts = waiting.getAndUpdate { if (it.isNullOrEmpty()) null else emptyList() }
            if (scripts.isNullOrEmpty()) return
            scripts.forEach(page::run)
        }
    }

    /**
     * Ends the connection for [failure], or because either side closed it if null, and frees the page within [lingerMs]. Unless it [isComplete],
     * channels that the other side closed can get messages until the page says that they're over.
     */
    private fun end(failure: PeerConnectionException?, lingerMs: Long = GOODBYE_MS, isComplete: Boolean = true) {
        if (end.getAndUpdate { it ?: End(failure, lingerMs) } != null) return
        // so whoever is told that it's closed finds no track of it any more
        media?.end()
        _state.value = PeerConnectionState.CLOSED
        val error = failure ?: PeerConnectionException("The connection was closed")
        needed.close()
        channels.value.values.forEach { if (isComplete || !it.isClosing) it.end(failure) }
        // after the channels, so whoever is told by a step that fails sees them closed
        steps.value.values.forEach { it.fail(error) }
        arrived.close()
        trickled.close()
        adding.getAndUpdate { emptyMap() }.values.forEach { it.completeExceptionally(error) }
        asked.value.values.forEach { it.complete(ConnectionStats()) }
        run(if (lingerMs == GOODBYE_MS) PeerPage.closeWithin(lingerMs) else PeerPage.CLOSE)
        // A page that's busy can take seconds until it runs that, and ending it before could lock up all the others, so it ends itself. One without a
        // connection doesn't run it.
        page.close(if (waiting.value == null) LINGER_MS else lingerMs)
    }

    override val offers: Flow<String> =
        flow {
            for (need in needed) {
                val offer =
                    try {
                        createOffer()
                    } catch (ex: PeerConnectionException) {
                        if (end.value == null) throw ex else return@flow
                    }
                emit(offer)
            }
        }

    override suspend fun createOffer(): String {
        val first = start()
        if (first != null) {
            return during { _, step ->
                load(PeerPage.offer(config, first, settings()))
                step.firstReady()
            }.description()
        }
        while (true) {
            val step =
                during { number, step ->
                    // the other side has to have the answer first, and one that comes meanwhile takes this back
                    answering.withLock {
                        run(PeerPage.offerAgain(number))
                        step.described.await()
                    }
                    step.ready()
                }
            if (!step.undone) return step.description()
        }
    }

    override suspend fun acceptOffer(offer: String): String = answering.withLock {
        // WebRTC takes seconds for some hundreds, also for those it turns down
        if (offer.lineSequence().count { it.startsWith("m=") } > MAX_LINES) {
            throw PeerConnectionException("The offer has more than $MAX_LINES lines for channels, audio and video")
        }
        val first = start(offer)
        during { number, step ->
            if (first != null) {
                load(PeerPage.answer(config, offer, first, settings()))
                step.firstReady()
            } else {
                run(PeerPage.answerAgain(number, offer))
                step.ready()
            }
        }.description()
    }

    /**
     * What was [agreed], if this is the first offer, or the first answer to [offer], which [load] makes; null if there was one.
     * @throws PeerConnectionException if the other side agreed on something else, which leaves the connection as it was
     */
    private fun start(offer: String? = null): Map<Int, ChannelConfig>? {
        val theirs = offer?.let { PeerPage.ids(it) }
        while (true) {
            val own = agreed.value ?: return null
            val ours = PeerPage.ids(own)
            // what one side sends in a channel that the other hasn't opened would be lost
            if (theirs != null && theirs != ours) {
                throw PeerConnectionException(
                    "Both sides have to open the same channels with an id. The main one's id, or - if it has none, and the others are " +
                        "\"$theirs\" there and \"$ours\" here",
                )
            }
            if (agreed.compareAndSet(own, null)) return own
        }
    }

    /** Takes note of a channel with an id, which the page calls [key] */
    private fun agree(key: Int, config: ChannelConfig) {
        while (true) {
            val now =
                checkNotNull(agreed.value) { "Open a channel with an id before the first offer or answer; what came before would be lost" }
            require(now.values.none { it.id == config.id }) { "There's a channel with the id ${config.id} already" }
            if (agreed.compareAndSet(now, now + (key to config))) return
        }
    }

    /** What the page's script takes for [ways] */
    private fun settings() = ways.let { (servers, policy) -> PeerPage.configuration(servers, policy) }

    /** Loads the page, which starts with [script] */
    private fun load(script: String) = page.load(PeerPage.html(config, script, page.copiesPictures, page.more(config)), setup(), listener)

    /** What the page may do for [config] */
    private fun setup() = PageSetup(
        plays = config.audio != null || config.video != null,
        microphone = config.audio?.microphone == true,
        camera = config.video?.camera == true,
        opens = config.video != null,
        encrypts = config.encryption != null,
        listens = config.audio?.samples == true,
    )

    /** Returns once this offer or answer can go to the other side, or is [Step.undone] */
    private suspend fun Step.ready() {
        described.await()
        if (config.trickle) return
        // the other side can't reach a description without candidates, however long the first one takes
        withTimeoutOrNull(config.gatheringTimeout) { gathered.await() } ?: found.await()
    }

    /**
     * Returns once the first offer or answer can go to the other side, or ends the connection and throws if the web view never gets that far.
     * Later ones may wait for as long as the connection does, as the network can be away meanwhile.
     */
    private suspend fun Step.firstReady() {
        val limit = config.gatheringTimeout + FIRST_TIMEOUT
        if (withTimeoutOrNull(limit) { ready() } != null) return
        val missing = if (described.isCompleted) "found no address the other side could reach" else "made no offer or answer"
        val failure = PeerConnectionException("The web view $missing within ${limit.inWholeSeconds} seconds")
        end(failure)
        throw failure
    }

    /** Runs [block] with a new step and its number, which the page can tell about it until then, and returns the step */
    private suspend fun during(block: suspend (Int, Step) -> Unit): Step {
        val number = stepped.updateAndGet { it + 1 } - 1
        val step = Step()
        steps.update { it + (number to step) }
        try {
            // it may have ended before it could see this step
            end.value?.let { throw it.failure ?: PeerConnectionException("The connection was closed") }
            block(number, step)
            return step
        } finally {
            steps.update { it - number }
        }
    }

    override suspend fun acceptAnswer(answer: String) {
        check(waiting.value == null || end.value != null) { "There's no offer to answer yet" }
        during { number, step ->
            run(PeerPage.accept(number, answer))
            step.described.await()
        }
    }

    override fun restartIce() {
        // before that there are no candidates to replace
        if (waiting.value == null) page.run(PeerPage.RESTART)
    }

    override fun addCandidate(candidate: IceCandidate): Deferred<Unit> {
        val step = CompletableDeferred<Unit>()
        val index = candidate.sdpMLineIndex
        // the page would wrap it around to another one
        if (index != null && index !in 0..MAX_LINE_INDEX) {
            step.completeExceptionally(PeerConnectionException("sdpMLineIndex must be from 0 to $MAX_LINE_INDEX, and it's $index"))
            return step
        }
        val number = given.updateAndGet { it + 1 }
        adding.update { it + (number to step) }
        // it may have ended before it could see this step
        val ended = end.value
        if (ended == null) {
            run(PeerPage.add(number, candidate))
        } else {
            adding.update { it - number }
            step.completeExceptionally(ended.failure ?: PeerConnectionException("The connection was closed"))
        }
        return step
    }

    /** Completes what [addCandidate] returned, from the [value] of an `added` event: the candidate's number, and why it was refused if it was */
    private fun added(value: String) {
        val number = value.substringBefore('\n').toInt()
        val refusal = value.substringAfter('\n')
        val step = adding.getAndUpdate { it - number }[number] ?: return
        if (refusal.isEmpty()) step.complete(Unit) else step.completeExceptionally(PeerConnectionException(refusal))
    }

    override fun openChannel(config: ChannelConfig): DataChannel {
        config.checkAnnounced()
        val key = opened.updateAndGet { it + 1 }
        val channel = add(key, config)
        if (config.id != null && end.value == null) {
            try {
                // after it was added, as another thread may make the offer at once, and the page tells about it from then on
                agree(key, config)
            } catch (ex: RuntimeException) {
                channels.update { it - key }
                throw ex
            }
        }
        // one with an id is part of the first offer or answer
        if (config.id == null && channel.state.value != PeerConnectionState.CLOSED) run(PeerPage.open(key, config))
        return channel
    }

    /**
     * Ends a connection that may only use TURN servers if none gave it a candidate for its first offer or answer, which [event] is about, as
     * it can't reach the other side, nor be reached. A later one without any may just be from before the network is back.
     */
    private fun endWithoutRelay(event: PeerPage.Event) {
        if (event.type == "sdp" && "a=candidate:" in event.value) hasCandidate = true
        if (event.type != "gathered" || ways.second != IceTransportPolicy.RELAY || hasCandidate) return
        end(PeerConnectionException("No TURN server gave a way to the other side, and iceTransportPolicy allows no other"))
    }

    /** The channels that are open for the app; the page has one longer, until what was sent in it is out and the other side knows */
    private fun openChannels() = channels.value.filterValues {
        it.state.value == PeerConnectionState.OPEN || it.state.value == PeerConnectionState.INTERRUPTED
    }

    @Volatile override var volume: Double = 1.0
        set(value) {
            require(value in 0.0..1.0) { "volume must be from 0 to 1, and it's $value" }
            field = value
            // without audio, the page has nothing to set it for
            if (config.audio != null) run(PeerPage.volume(value))
        }

    @UnreviewedEncryption
    override suspend fun setEncryptionKey(key: EncryptionKey, isUsed: Boolean) {
        checkEncrypts()
        if (isUsed) usedKey = key.index else checkUnused(key.index)
        change { PeerPage.key(it, key, isUsed) }
    }

    @UnreviewedEncryption
    override suspend fun removeEncryptionKey(index: Int) {
        checkEncrypts()
        checkUnused(index)
        change { PeerPage.removeKey(it, index) }
    }

    /** Has the page change a key with the [script] for a step, and returns once it did; before there's an offer or answer, at once, as nothing is sent yet */
    private suspend fun change(script: (Int) -> String) {
        if (waiting.value != null) {
            end.value?.let { throw it.failure ?: PeerConnectionException("The connection was closed") }
            // not a step, as the first one is the first offer or answer
            return run(script(0))
        }
        during { number, step ->
            run(script(number))
            step.described.await()
        }
    }

    /** Throws an [IllegalStateException] if this connection doesn't encrypt */
    private fun checkEncrypts() = check(config.encryption != null) { "Keys need PeerConfig(encryption = EncryptionConfig())" }

    /** Throws an [IllegalStateException] if this side encrypts with the key [index], as it couldn't go on sending without it */
    private fun checkUnused(index: Int) =
        check(index != usedKey) { "This side encrypts with the key $index; have it use another one first" }

    override suspend fun startCamera(config: CameraConfig) {
        check(this.config.video?.camera == true) { "The camera needs PeerConfig(video = VideoConfig(camera = true))" }
        check(waiting.value == null || end.value != null) { "There's no offer or answer yet" }
        page.refusal(Device.CAMERA)?.let { throw PeerConnectionException(it) }
        during { number, step ->
            try {
                run(VideoScript.startCamera(number, config))
                step.described.await()
            } catch (ex: CancellationException) {
                // the user may still be asked, and would be seen once they agree
                stopCamera()
                throw ex
            }
        }
    }

    override suspend fun sendPictures(next: suspend () -> ByteArray) {
        check(config.video?.pictures == true) { "Pictures need PeerConfig(video = VideoConfig(pictures = true))" }
        check(waiting.value == null || end.value != null) { "There's no offer or answer yet" }
        untilClosed { draw(next) }
    }

    /** Runs [block], but not longer than the connection is open: what the app gives can take long, and nobody needs it then */
    private suspend fun untilClosed(block: suspend () -> Unit) = coroutineScope {
        val sending = launch { block() }
        val watching = launch {
            state.first { it == PeerConnectionState.CLOSED }
            sending.cancel()
        }
        sending.join()
        watching.cancel()
    }

    /** Sends what [next] gives, one after another, until something else is sent or the connection closes */
    private suspend fun draw(next: suspend () -> ByteArray) {
        var series: Int? = null
        try {
            while (true) {
                val picture = next()
                val step =
                    during { number, step ->
                        val first = series ?: number.also { series = it }
                        run(VideoScript.draw(number, first, picture))
                        step.described.await()
                    }
                if (step.undone) return
            }
        } catch (ex: PeerConnectionException) {
            if (end.value == null) throw ex
        } finally {
            series?.let { run(VideoScript.stopPictures(it)) }
        }
    }

    override suspend fun sendSound(sampleRate: Int, next: suspend () -> ShortArray) {
        require(sampleRate in 8_000..96_000) { "sampleRate must be from 8000 to 96000, and it's $sampleRate" }
        check(config.audio?.sound == true) { "Sound needs PeerConfig(audio = AudioConfig(sound = true))" }
        check(waiting.value == null || end.value != null) { "There's no offer or answer yet" }
        untilClosed { play(sampleRate, next) }
    }

    /** Plays what [next] gives, [rate] samples a second, until other sound is sent or the connection closes */
    private suspend fun play(rate: Int, next: suspend () -> ShortArray) {
        // What the page has and hasn't said yet that there's room after, some 0.3 s. Waiting for that after each block would be too slow.
        val away = mutableListOf<Part>()
        var series: Int? = null
        try {
            while (true) {
                val block = next()
                var from = 0
                do {
                    val part = Part(stepped.updateAndGet { it + 1 } - 1, minOf(rate / 10, block.size - from))
                    away += part
                    steps.update { it + (part.number to part.step) }
                    // it may have ended before it could see this step
                    if (end.value != null) return
                    // The first one says whether any can be played. An empty one is waited for too, or this could never be ended if the app has nothing
                    // and doesn't wait either.
                    var room = if (series == null || part.size == 0) -1 else rate * 3 / 10
                    val first = series ?: part.number.also { series = it }
                    run(PeerPage.play(part.number, first, rate, block, from, part.size))
                    from += part.size
                    for (it in away) room -= it.size
                    while (room < 0 && away.isNotEmpty()) {
                        val oldest = away[0]
                        oldest.step.described.await()
                        if (oldest.step.undone) return
                        steps.update { it - oldest.number }
                        away.removeAt(0)
                        room += oldest.size
                    }
                } while (from < block.size)
            }
        } catch (ex: PeerConnectionException) {
            if (end.value == null) throw ex
        } finally {
            for (part in away) steps.update { it - part.number }
            series?.let { run(PeerPage.stopSound(it)) }
        }
    }

    /** So many samples of the app's own sound that the page got as the step [number], which ends once there's room for more after them */
    private class Part(val number: Int, val size: Int, val step: Step = Step())

    // before there's a page, there's no camera to stop
    override fun stopCamera() {
        if (config.video != null && waiting.value == null) page.run(VideoScript.STOP_CAMERA)
    }

    override suspend fun startMicrophone(echoCancellation: Boolean) {
        check(config.audio?.microphone == true) { "The microphone needs PeerConfig(audio = AudioConfig(microphone = true))" }
        check(waiting.value == null || end.value != null) { "There's no offer or answer yet" }
        page.refusal(Device.MICROPHONE)?.let { throw PeerConnectionException(it) }
        during { number, step ->
            try {
                run(PeerPage.startMicrophone(number, echoCancellation))
                step.described.await()
            } catch (ex: CancellationException) {
                // the user may still be asked, and would be heard once they agree
                stopMicrophone()
                throw ex
            }
        }
    }

    // before there's a page, there's no microphone to stop
    override fun stopMicrophone() {
        if (config.audio != null && waiting.value == null) page.run(PeerPage.STOP_MICROPHONE)
    }

    override suspend fun sendTones(tones: String, duration: Duration, gap: Duration) {
        require(tones.all { it in TONES }) { "Dial tones are digits, A to D, * and #, and a comma for a pause" }
        require(duration in 40.milliseconds..6.seconds) { "A tone can take from 40 ms to 6 seconds, and it's $duration" }
        require(gap in 30.milliseconds..6.seconds) { "The gap can be from 30 ms to 6 seconds, and it's $gap" }
        check(config.audio?.tones == true) { "Dial tones need PeerConfig(audio = AudioConfig(tones = true))" }
        check(waiting.value == null || end.value != null) { "There's no offer or answer yet" }
        if (tones.isEmpty()) return
        dialing.withLock {
            during { number, step ->
                try {
                    run(PeerPage.tones(number, tones, duration.inWholeMilliseconds, gap.inWholeMilliseconds))
                    step.described.await()
                } catch (ex: CancellationException) {
                    run(PeerPage.endTones(number))
                    throw ex
                }
            }
        }
    }

    override suspend fun setIceServers(iceServers: List<IceServer>, iceTransportPolicy: IceTransportPolicy?) {
        end.value?.let { throw it.failure ?: PeerConnectionException("The connection was closed") }
        val before = ways
        val now = iceServers.toList() to (iceTransportPolicy ?: before.second)
        ways = now
        // the first offer or answer has them, and fails if it can't read them
        if (agreed.value != null) return
        try {
            during { number, step ->
                run(PeerPage.servers(number, settings()))
                step.described.await()
            }
        } catch (ex: PeerConnectionException) {
            if (ways === now) ways = before
            throw ex
        }
    }

    override suspend fun limitVideo(maxBitrate: Int?) {
        check(config.video != null) { "A limit for video needs PeerConfig(video = VideoConfig())" }
        limit("video", maxBitrate)
    }

    override suspend fun limitAudio(maxBitrate: Int?) {
        check(config.audio != null) { "A limit for audio needs PeerConfig(audio = AudioConfig())" }
        limit("audio", maxBitrate)
    }

    /** Has the page send its [kind] with at most [most] bits a second, or as many as it can if that's null */
    private suspend fun limit(kind: String, most: Int?) {
        checkBitrate(most)
        change { PeerPage.limit(it, kind, most) }
    }

    override suspend fun stats(): ConnectionStats {
        // the page has no connection to ask about yet
        if (waiting.value != null) return ConnectionStats()
        val number = questions.updateAndGet { it + 1 }
        val answer = CompletableDeferred<ConnectionStats>()
        asked.update { it + (number to answer) }
        try {
            // it may have ended before it could see this question
            if (end.value != null) return ConnectionStats()
            run(PeerPage.stats(number))
            return withTimeoutOrNull(STATS_MS) { answer.await() } ?: ConnectionStats()
        } finally {
            asked.update { it - number }
        }
    }

    override val incoming: Flow<Message> get() = main.incoming

    override val bufferedAmount: StateFlow<Long> get() = main.bufferedAmount

    override fun send(text: String): Boolean = main.send(text)

    override fun send(bytes: ByteArray): Boolean = main.send(bytes)

    override fun close() = end(null, LINGER_MS)

    /** An offer or an answer under way */
    private class Step {
        /** This side's SDP with the ICE candidates found so far, or null before there's one */
        @Volatile private var sdp: String? = null

        /** Whether another offer took the place of this one, which mustn't be sent any more */
        @Volatile var undone = false
            private set

        /** Completes once there's an SDP, or the other side's is applied */
        val described = CompletableDeferred<Unit>()

        /** Completes once an ICE candidate is in [sdp], or there are none to find */
        val found = CompletableDeferred<Unit>()

        /** Completes once every ICE candidate is in [sdp] */
        val gathered = CompletableDeferred<Unit>()

        /** Follows the page */
        fun onPosted(event: PeerPage.Event) {
            when (event.type) {
                "sdp" -> {
                    sdp = event.value
                    if ("a=candidate:" in event.value) found.complete(Unit)
                }

                "described", "accepted" -> described.complete(Unit)

                "rejected" -> fail(PeerConnectionException(event.value))

                "gathered" -> {
                    gathered.complete(Unit)
                    found.complete(Unit)
                }

                "undone" -> {
                    undone = true
                    listOf(described, gathered, found).forEach { it.complete(Unit) }
                }
            }
        }

        /** Has whoever waits for it get [error] */
        fun fail(error: PeerConnectionException) = listOf(described, gathered, found).forEach { it.completeExceptionally(error) }

        /** This side's SDP as it is now */
        fun description(): String = sdp ?: throw PeerConnectionException("WebRTC has no local description")
    }

    /** Why a connection ended, and how long its page had for it; [failure] is null if either side just closed it */
    private class End(val failure: PeerConnectionException?, val lingerMs: Long)

    private companion object {
        /** What the page calls the first offer or answer */
        const val FIRST_STEP = 0

        /** What there can be in dial tones, as WebRTC takes them */
        const val TONES = "0123456789ABCDabcd*#,"

        /** How long a page goes on after [close] without any of what waits going out, in ms; right after an outage, the page asks for more */
        const val LINGER_MS = 30_000L

        /** How long the web view has for the first offer or answer besides [PeerConfig.gatheringTimeout]; slow devices can take over 20 seconds */
        val FIRST_TIMEOUT = 60.seconds

        /** How long a page has to end when there's nothing left to send, in ms */
        const val GOODBYE_MS = 500L

        /** The highest [IceCandidate.sdpMLineIndex] there can be, as it's an unsigned short */
        const val MAX_LINE_INDEX = 65_535

        /** How many lines for channels, audio and video an offer can have */
        const val MAX_LINES = 100

        /** How long the page has to answer [stats], in ms */
        const val STATS_MS = 10_000L
    }
}
