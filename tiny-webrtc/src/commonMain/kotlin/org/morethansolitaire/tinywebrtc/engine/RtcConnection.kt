package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.Runnable
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmName

/**
 * A connection in [page], which calls it [number]; [RtcEngine.connect] makes it. The app says when to do what, as with WebRTC itself, and it's done in that order. Any thread
 * may call this. States have the web's names.
 */
@EngineApi
public class RtcConnection internal constructor(
    private val engine: RtcEngine,
    /** Where it is */
    @get:JvmName("page") internal val page: FactoryPage,
    /** Where everything is told */
    internal val thread: EngineThread,
    private val number: Int,
    /** Whether it sends and plays only what goes through an [RtcCryptor] */
    encrypts: Boolean,
) {
    /** Hears what happens; called on the engine's thread, and what it's told is already true. After [close], nothing comes but that. */
    public interface Events {
        /** Where both sides are with their offers and answers: [state] is [signaling] now */
        public fun onSignaling(state: String) {}

        /** How ICE is doing: [state] is [ice] now */
        public fun onIce(state: String) {}

        /** How the connection is doing: [state] is [RtcConnection.state] now */
        public fun onState(state: String) {}

        /** Whether it looks for candidates: [state] is [gathering] now */
        public fun onGathering(state: String) {}

        /** This side may be reached by [candidate], which the other side has to know, unless it gets the description only once it has them all */
        public fun onCandidate(candidate: RtcCandidate) {}

        /** The server [url] couldn't be asked from [address] and [port], if those are known, because of [reason] and its STUN error [code] */
        public fun onUnreachable(address: String, port: Int, code: Int, url: String, reason: String) {}

        /** Something changed that needs an offer */
        public fun onNeeded() {}

        /** The other side opened [channel]. Its messages wait until the app listens to it. */
        public fun onChannel(channel: RtcChannel) {}

        /**
         * Something about the lines for audio and video changed: the other side sends in those [added] now, and no more in those [removed]. The streams of any can be others, see
         * [RtcTransceiver.remoteStreams].
         */
        public fun onTransceivers(added: List<RtcTransceiver>, removed: List<RtcTransceiver>) {}
    }

    /** Hears how something went; called on the engine's thread */
    public interface Done {
        /** It's done; [made] is the description it made, or null if it's not for that */
        public fun onDone(made: RtcDescription?)

        /** It failed because of [reason] */
        public fun onFailed(reason: String)
    }

    /** Hears of stats; called on the engine's thread */
    public fun interface Report {
        /** [json] is a list of what the web's `getStats()` has; empty if the page is gone, or for a line that is */
        public fun onReport(json: String)
    }

    /** What the page hands over, which is nothing for the app */
    private inner class Link : FactoryPage.Connection {
        override fun onPosted(type: String, key: Int, value: String) = this@RtcConnection.onPosted(type, key, value)

        override fun onGone(reason: String) = this@RtcConnection.onGone(reason)
    }

    /** See [Link] */
    internal val link: FactoryPage.Connection = Link()

    /** Only puts it into the log if something failed */
    private inner class Logged(private val problem: String) : Done {
        override fun onDone(made: RtcDescription?) = Unit

        override fun onFailed(reason: String) = tellProblem("$problem: $reason")
    }

    /** Its lines for audio and video */
    internal val lines =
        RtcLines(engine, page, number, encrypts, { answered }) { added, removed -> events!!.onTransceivers(added, removed) }

    /** Guards the collections, [made] and that states change one at a time */
    private val lock = Lock()

    /** Who hears what happens, or null before [start] */
    @Volatile
    private var events: Events? = null

    /** The channels there are, by what the page calls them */
    private val channels = LinkedHashMap<Int, RtcChannel>()

    /** The ids of the channels that aren't announced */
    private val agreedIds = HashSet<Int>()

    /** Who waits for each step, by its number */
    private val steps = LinkedHashMap<Int, Done>()

    /** Who asked for stats, by the number of the question */
    private val questions = LinkedHashMap<Int, Report>()

    /** How many channels, steps and questions there were */
    private var made = 0

    /** The id of the other side's next channel, which the page tells first; only used on the engine's thread */
    private var nextId = -1

    /** Why the page went before [start], or null; only used on the engine's thread */
    private var lost: String? = null

    /** Why the page has no connection, or null if it has one; only used on the engine's thread */
    private var broken: String? = null

    /** The step whose description took effect last, though it may not have been told yet that it's done; only used on the engine's thread */
    private var effective = 0

    /** Whether it has ended in the page; only used on the engine's thread */
    private var hasEnded = false

    /** Ends a closed connection though something may still wait; one object, so that it can be put off */
    private val giveUp = Runnable {
        if (!hasEnded) {
            run("cut()")
            ended()
        }
    }

    /** This side's description with the candidates found so far, or null before there's one */
    @Volatile
    public var local: RtcDescription? = null
        private set

    /** The other side's description with its candidates, or null before there's one */
    @Volatile
    public var remote: RtcDescription? = null
        private set

    /** Where both sides are with their offers and answers: `stable`, `have-local-offer` and so on, or `closed` */
    @Volatile
    public var signaling: String = "stable"
        private set

    /** How ICE is doing: `new`, `checking`, `connected`, `completed`, `disconnected`, `failed` or `closed` */
    @Volatile
    public var ice: String = NEW
        private set

    /** How it's doing: `new`, `connecting`, `connected`, `disconnected`, `failed` or `closed` */
    @Volatile
    public var state: String = NEW
        private set

    /** Whether it looks for candidates: `new`, `gathering` or `complete` */
    @Volatile
    public var gathering: String = NEW
        private set

    /** The last answer of either side, which has what both agreed on */
    @Volatile
    private var answered: RtcDescription? = null

    /** Whether the app ever set the other side's description, so that candidates can follow */
    @Volatile
    public var hasRemote: Boolean = false
        private set

    /** Whether the web view loses messages with nothing in them, which is known before a channel opens */
    @Volatile
    internal var losesEmpty = false
        private set

    /** Whether the app closed it */
    @Volatile
    public var isClosed: Boolean = false
        private set

    /** Whether the app gave it up */
    @Volatile
    public var isReleased: Boolean = false
        private set

    /** Makes it in the page as [config] says, and has [events] hear what happens. If it [rollsBack], an offer of the other side takes back this one's. */
    public fun start(config: RtcConfig, rollsBack: Boolean, events: Events) {
        this.events = events
        page.run("begin($number, ${config.script()}, $rollsBack)")
        thread.post { lost?.let(::onGone) }
    }

    /** Runs [script] on it in the page, after everything before it */
    internal fun run(script: String) = page.run("at($number).$script")

    /** Puts [text] into the log */
    internal fun tellProblem(text: String) = engine.tellProblem(text, isError = true)

    /** Has the page do [script] once everything before it is done, and tells [done] how it went */
    private fun step(script: String, done: Done) {
        val id = lock.hold { (++made).also { steps[it] = done } }
        run("step($id, () => at($number).$script)")
        // it may have broken or closed before it could see this step
        thread.post {
            val broken = broken
            if (broken != null) {
                fail(id, broken)
            } else if (isClosed) {
                fail(id, "The connection is closed")
            }
        }
    }

    /** Tells the step [id] that it failed, if it doesn't know yet how it went */
    private fun fail(id: Int, reason: String) {
        lock.hold { steps.remove(id) }?.onFailed(reason)
    }

    /** Tells every step that doesn't know yet how it went that it failed */
    private fun failAll(reason: String) {
        for (id in lock.hold { ArrayList(steps.keys) }) {
            // the app only heard of the change, and closed the connection for that
            if (id == effective) lock.hold { steps.remove(id) }?.onDone(null) else fail(id, reason)
        }
    }

    /** Makes an offer. If it [restartsIce], both look for new ways; [audio] and [video] are whether it takes those without a line for them, or null to leave that open. */
    public fun offer(restartsIce: Boolean, audio: Boolean?, video: Boolean?, done: Done) {
        val options = StringBuilder("offer({ iceRestart: ").append(restartsIce)
        if (audio != null) options.append(", offerToReceiveAudio: ").append(audio)
        if (video != null) options.append(", offerToReceiveVideo: ").append(video)
        step(options.append(" })").toString(), done)
    }

    /** Makes an answer to the other side's offer */
    public fun answer(done: Done): Unit = step("answer()", done)

    /** Sets this side's description, and starts looking for candidates; null makes and sets whichever is due. A connection that encrypts refuses to take back its offer, and goes on as it was. */
    public fun setLocal(description: RtcDescription?, done: Done): Unit = step("setLocal(${description?.script()})", done)

    /**
     * Sets the other side's description. A connection that encrypts refuses a provisional answer, to take back an offer, and an offer while its own has no answer, and goes on as it was; if it can't have all
     * of what comes in decrypted, it fails. So if both sides offer at once and the other one ignores this side's offer, nothing can be agreed any more: have only one side make offers, or connect anew.
     */
    public fun setRemote(description: RtcDescription, done: Done) {
        if (description.type != "rollback") hasRemote = true
        step("setRemote(${description.script()})", done)
    }

    /** Adds a candidate of the other side; if [done] is null and the web view refuses it, that's only in the log */
    public fun addCandidate(candidate: RtcCandidate, done: Done?): Unit = step(
        "addCandidate(${candidate.script()})",
        done ?: Logged("A candidate was refused"),
    )

    /** Changes its servers and which candidates count, from the next ICE restart on. If the web view refuses it, that's only in the log. */
    public fun configure(config: RtcConfig): Unit = step("configure(${config.script()})", Logged("The configuration wasn't changed"))

    /** Has the next offer look for new ways, and says that one is needed */
    public fun restartIce() {
        if (!isClosed) run("restart()")
    }

    /** Turns all that it plays on or off */
    public fun setPlayout(isOn: Boolean) {
        if (!isClosed) run("setPlayout($isOn)")
    }

    /** Turns all that it records on or off */
    public fun setRecording(isOn: Boolean) {
        if (!isClosed) run("setRecording($isOn)")
    }

    /**
     * Sends [track] in a line that's free, or in a new one, once there's an offer and an answer with it. The other side sees it in [streams].
     * @throws IllegalStateException if the connection or the track is over, if it's sent here already, or if it's the other side's, which a web view can't send on
     */
    public fun addTrack(track: RtcTrack, streams: List<String>): RtcSender = lines.addTrack(track, streams)

    /** Stops sending what [sender] sends, which stays there without a track; false if it isn't one of this connection, or that's over */
    public fun removeTrack(sender: RtcSender): Boolean = lines.removeTrack(sender)

    /**
     * Makes a new line for [kind], which is [RtcTrack.AUDIO] or [RtcTrack.VIDEO], for [track] or one that comes later if it's null, with these [encodings] or the one that WebRTC has by
     * itself if there are none
     * @throws IllegalStateException if the connection or the track is over, or it's the other side's
     */
    public fun addTransceiver(
        kind: String,
        track: RtcTrack?,
        direction: RtcDirection,
        streams: List<String>,
        encodings: List<RtcEncoding>,
    ): RtcTransceiver = lines.add(kind, track, direction, streams, encodings)

    /** All lines there are, in their order, also those that have ended but are still in the last description */
    public fun transceivers(): List<RtcTransceiver> = lines.all()

    /** Opens a channel as [config] says; null if this is closed, there can't be such a channel, or its id is in use */
    public fun openChannel(config: RtcChannelConfig): RtcChannel? {
        if (!config.isPossible) return null
        val channel =
            lock.hold {
                if (isClosed || (config.id != null && !agreedIds.add(config.id))) return null
                RtcChannel(this, ++made, config.label, config.id).also { channels[it.key] = it }
            }
        run("openChannel(${channel.key}, ${FactoryPage.quote(config.label)}, ${config.script()})")
        // it may have broken or closed before it could see this channel
        thread.post { if (broken != null || isClosed) endChannels() }
        return channel
    }

    /** Takes [id] back from a channel that has ended */
    internal fun freeId(id: Int) {
        lock.hold { agreedIds.remove(id) }
    }

    /** Tells every channel that it has ended; on the engine's thread */
    private fun endChannels() {
        val all =
            lock.hold {
                ArrayList(channels.values).also { channels.clear() }
            }
        for (it in all) it.closed()
    }

    /** Asks for the stats, which are how it was before if it's closed, and tells [to] */
    public fun askStats(to: Report): Unit = run("tellStats(${question(to)})")

    /** Asks for the stats of what [sender] sends, none if this is closed, and tells [to] */
    public fun askStats(sender: RtcSender, to: Report): Unit = lines.askStats(question(to), sender)

    /** Asks for the stats of what's received in [transceiver], none if this is closed, and tells [to] */
    public fun askStats(transceiver: RtcTransceiver, to: Report): Unit = lines.askStats(question(to), transceiver)

    /** Asks for the stats of the line that [track] is in, or for all if it's in none, and tells [to] */
    public fun askStats(track: RtcTrack, to: Report) {
        val id = question(to)
        if (!lines.askStats(id, track)) run("tellStats($id)")
    }

    /** The number of a question that [to] gets the answer to */
    private fun question(to: Report): Int {
        val id = lock.hold { (++made).also { questions[it] = to } }
        // the page may have ended before it could see this question
        thread.post { if (!page.isAlive) report(id, NO_STATS) }
        return id
    }

    /** Gives [json] to who asked the question [id], unless they have it; on the engine's thread */
    private fun report(id: Int, json: String) {
        val to = lock.hold { questions.remove(id) }
        if (!isReleased) to?.onReport(json)
    }

    /** Follows the page; on the engine's thread */
    private fun onPosted(type: String, key: Int, value: String) {
        when (type) {
            "shut" -> ended()

            "sending", "asking" -> if (isClosed && !hasEnded) lingerOn()

            "gaveUp" -> tellProblem(value)

            "stats" -> report(key, value)

            // the app knows how a closed connection is, or one that failed, and expects to hear nothing more of it
            else -> if (!isClosed && broken == null) onEvent(type, key, value)
        }
    }

    /** The page is gone because of [reason]; on the engine's thread */
    private fun onGone(reason: String) {
        lost = reason
        if (events == null) return
        fail(reason)
        for (id in lock.hold { ArrayList(questions.keys) }) report(id, NO_STATS)
        ended()
    }

    /** Follows the page while the connection is open; on the engine's thread */
    private fun onEvent(type: String, key: Int, value: String) {
        val events = events!!
        val channel = lock.hold { channels[key] }
        val it = Reader(value)
        when (type) {
            "local" -> local = description(it)?.also(::remember)

            "remote" -> remote = description(it)?.also(::remember)

            "signaling" -> {
                effective = key
                lock.hold {
                    if (isClosed) return
                    signaling = value
                }
                events.onSignaling(value)
            }

            "ice" -> changeIce(value)

            "connection" -> change(value)

            "gathering" -> {
                gathering = value
                events.onGathering(value)
            }

            "candidate" -> {
                val line = it.line()
                val mid = it.line()
                val url = it.line()
                events.onCandidate(RtcCandidate(it.rest(), mid, if (line.isEmpty()) 0 else line.toInt(), url))
            }

            "unreachable" -> events.onUnreachable(it.line(), it.number(), it.number(), it.line(), it.rest())

            "needed" -> events.onNeeded()

            "losesEmpty" -> losesEmpty = true

            "id" -> if (channel == null) nextId = value.toInt() else channel.id = value.toInt()

            "channel" -> {
                // whether it's ordered and both limits, which nobody asks for, and then the label and the protocol, which can have any character in them
                repeat(3) { _ -> it.line() }
                val length = it.number()
                val arrived = RtcChannel(this, key, it.rest().substring(0, length), null)
                arrived.id = nextId
                lock.hold { channels[key] = arrived }
                events.onChannel(arrived)
            }

            // a script writes Infinity for no limit
            "open" -> channel?.opened(if (value == "Infinity") Long.MAX_VALUE else value.toLong())

            "sent" -> channel?.sent(value.toLong())

            "text" -> channel?.received(value.encodeToByteArray(), isText = true)

            "bytes" -> channel?.received(decodeBase64(value), isText = false)

            "closing" -> channel?.closingThere()

            "refused", "closed" -> {
                if (type == "refused") tellProblem("A channel was closed: $value")
                lock.hold { channels.remove(key) }
                channel?.closed()
            }

            "done" -> lock.hold { steps.remove(key) }?.onDone(description(it))

            "undone" -> fail(key, value)

            "failed" -> fail(value)

            else -> check(lines.onPosted(type, key, value)) { type }
        }
    }

    /** Keeps [it] if it's an answer */
    private fun remember(it: RtcDescription) {
        if (it.type == "answer") answered = it
    }

    /** The description in [text], whose first line is its type, or null if there's none */
    private fun description(text: Reader): RtcDescription? = if (text.isDone) null else RtcDescription(text.line(), text.rest())

    /** Makes [ice] [now], and tells the app; on the engine's thread */
    private fun changeIce(now: String) {
        lock.hold {
            if (isClosed) return
            ice = now
        }
        events!!.onIce(now)
    }

    /** Makes [state] [now], and tells the app; on the engine's thread */
    private fun change(now: String) {
        lock.hold {
            if (isClosed) return
            state = now
        }
        events!!.onState(now)
    }

    /** Ends what there is of it because of [reason], and leaves it to the app to close it; on the engine's thread */
    private fun fail(reason: String) {
        if (broken != null) return
        broken = reason
        tellProblem("The connection failed: $reason")
        // so that the other side doesn't go on sending
        run("cut()")
        if (isClosed) return
        lines.end()
        endChannels()
        failAll(reason)
        changeIce(FAILED)
        change(FAILED)
    }

    /**
     * Closes it and its channels. The app is told before this returns, unless it's called on the engine's thread, where that's done at once. What was sent still goes out, for as
     * long as the other side takes it.
     */
    public fun close() {
        lock.hold {
            if (isClosed) return
            isClosed = true
            signaling = CLOSED
            ice = CLOSED
            state = CLOSED
        }
        run("close()")
        lines.end()
        thread.call {
            endChannels()
            failAll("The connection was closed")
            events?.onIce(CLOSED)
            events?.onState(CLOSED)
            events?.onSignaling(CLOSED)
            if (!hasEnded) lingerOn()
        }
    }

    /** Closes it and gives it up, and runs [last] on the engine's thread, after which nothing of it is told any more */
    public fun release(last: Runnable = Runnable {}) {
        close()
        lock.hold {
            if (isReleased) return
            isReleased = true
        }
        thread.call {
            last.run()
            if (hasEnded) page.remove(number)
        }
    }

    /** Gives it [LINGER_MS] more, though it's closed; on the engine's thread */
    private fun lingerOn() {
        thread.cancel(giveUp)
        thread.postDelayed(giveUp, LINGER_MS)
    }

    /** Takes note that it has ended in the page; on the engine's thread */
    private fun ended() {
        if (hasEnded) return
        hasEnded = true
        thread.cancel(giveUp)
        if (isReleased) page.remove(number)
    }

    private companion object {
        /** What nothing has happened to yet */
        const val NEW = "new"

        /** What failed, though the app didn't close it */
        const val FAILED = "failed"

        /** What the app closed */
        const val CLOSED = "closed"

        /** A report with nothing in it */
        const val NO_STATS = "[]"

        /** How long a closed connection goes on without anything going out, in ms, as something may still wait for the network */
        const val LINGER_MS = 30_000L
    }
}
