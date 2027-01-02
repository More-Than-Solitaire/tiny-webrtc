package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.Device
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.logWarning
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.jvm.JvmName

/**
 * WebRTC in one page: its connections, and the tracks that any of them can send. The page opens once something needs it, and the next one if the system
 * ends it. Any thread may call this; what happens is told on the thread that the app gave it. `RtcEngine(…)` makes one, with a `Context` on Android.
 */
@EngineApi
public class RtcEngine internal constructor(
    private val pages: Pages,
    @JvmField internal val thread: EngineThread,
    private val events: Events,
    /** Why audio and video can't be encrypted on this platform, or null if they can */
    private val cannotEncrypt: String? = null,
    /** What pages run first on this platform, or null for nothing */
    private val platformScript: String? = null,
    /** What this platform's pages run besides, after what encrypts, to hold back what isn't encrypted, or nothing */
    private val sealScript: String = "",
) {
    // Locks: whoever holds one only takes others further down in this order, or two threads could wait for each other: a connection's lines (RtcLines), a track, a source, its Drawing,
    // RtcCodecs, the engine, its Sounds, a channel (RtcChannel), its page. A source's list of tracks and an RtcConnection have one each with which nothing else is taken.
    // Nothing calls the app while it holds one, not even to release a picture, but for RtcTrack.Viewer, which mustn't wait. In tiny-webrtc-compat, the locks of a capturer and a FrameCryptorKeyProvider and that of
    // TrackPixels.all come before all of these.

    /** Makes pages */
    internal fun interface Pages {
        /** One that hasn't loaded anything yet */
        fun make(): ScriptPage
    }

    /** What an app hears of what isn't about a single connection or camera; called on the engine's thread */
    public interface Events {
        /** The microphone was opened, or closed */
        public fun onMicrophone(isOpen: Boolean) {}

        /** The microphone couldn't be opened because of [reason] */
        public fun onMicrophoneRefused(reason: String) {}

        /** The microphone was open, and isn't any more because of [reason] */
        public fun onMicrophoneLost(reason: String) {}

        /** A page said what the web view can encode and decode, or the one that was asked is gone; see [RtcCodecs.ask] */
        public fun onCodecs() {}

        /** Something went wrong that nobody else is told of, or that a developer should know as well; it goes to the log if the app doesn't do anything else with it */
        public fun onProblem(text: String, isError: Boolean): Unit = logWarning(text)
    }

    /** Hears how large something is that a page shows */
    internal fun interface SizeListener {
        /** It has a picture of this size, the first one or one of another size; called on the engine's thread */
        fun onSize(width: Int, height: Int)

        /** The same, but at once and on the page's thread, even while the engine's waits */
        fun onShown() {}
    }

    /** Changes the microphone's sound, such as to disguise a voice */
    public fun interface SoundChanger {
        /**
         * Changes [data] in place, 20 ms of it, as 16-bit samples of one channel with the lower byte first, [rate] of them a second. If this throws, silence is sent instead. Called on the
         * worker that [changeMicrophone] got.
         */
        public fun change(data: ByteArray, rate: Int)
    }

    /** What pages tell, which is nothing for the app */
    private val shared =
        object : FactoryPage.Shared {
            override fun onPosted(page: FactoryPage, type: String, key: Int, value: String) =
                this@RtcEngine.onPosted(page, type, key, value)

            override fun onShown(key: Int) {
                lock.hold { sizes[key] }?.onShown()
            }

            override fun onGone(page: FactoryPage, reason: String) = this@RtcEngine.onGone(page, reason)

            override fun onEnded(page: FactoryPage) = this@RtcEngine.onEnded(page)
        }

    /** Guards everything below but [recording] */
    private val lock = Lock()

    /** The page, or null before the first */
    private var page: FactoryPage? = null

    /** Whether [close] was called */
    private var isClosed = false

    /** How many tracks the app made */
    private var tracks = 0

    /** Who hears how large what the page shows by a number is, and how many there were */
    private val sizes = HashMap<Int, SizeListener>()
    private var sizesHeard = 0

    /** How many sources the app made */
    private var sources = 0

    /** Whether the app muted the microphone */
    private var mutesMicrophone = false

    /** Whether the app muted what's played */
    private var mutesPlaying = false

    /** The sources whose cameras are on or close just now, by their numbers. Others aren't in here, as whoever hears of a camera is often a whole screen. */
    private val filming = HashMap<Int, RtcVideoSource>()

    /** What draws the app's own pictures, by the numbers of the sources */
    private val drawings = HashMap<Int, Drawing>()

    /** The tracks that somebody hears the frames of, by what pages call their pictures */
    private val counted = HashMap<String, RtcTrack>()

    /** Gives sound as samples, or null before anybody listened */
    @Volatile
    private var sounds: Sounds? = null

    /** Changes the microphone's sound, or null if it's sent as it is; written before the first page */
    @Volatile
    private var voice: Voice? = null

    /** Encrypts what connections send and decrypts what they receive, or null if the app didn't ask for that */
    @Volatile
    private var cryptors: Cryptors? = null

    /** Whether the app was told that nothing is played for want of a sound output; only used on the engine's thread */
    private var isUnplayed = false

    /** The page that has the microphone open, or null; only used on the engine's thread */
    private var recording: FactoryPage? = null

    /** What the web view can encode and decode */
    public val codecs: RtcCodecs = RtcCodecs(this)

    /**
     * The page, which opens if there's none; also without a connection, as an app can show its camera before it calls anybody.
     * @throws IllegalStateException if this is closed
     */
    @JvmName("page")
    internal fun page(): FactoryPage = checkNotNull(pageOrNull()) { "The engine is closed." }

    /** The same, or null if this is closed, as nobody would end the page */
    internal fun pageOrNull(): FactoryPage? = lock.hold {
        if (isClosed) return null
        val before = page
        // the system can end a page at any time, for example to update the web view
        if (before != null && before.isAlive) return before
        val next = FactoryPage(pages.make(), thread, shared)
        page = next
        platformScript?.let { next.run(it) }
        tellMuted(next)
        voice?.start(next)
        cryptors?.start(next)
        sounds?.follow(Sounds.MICROPHONE, next)
        next
    }

    /**
     * A track [id] of the microphone, with what's done to its sound. It's opened once both sides of a connection agreed that it sends the track, for which the app needs the permission; iOS
     * asks for that by itself.
     */
    public fun microphone(
        id: String,
        echoCancellation: Boolean = true,
        noiseSuppression: Boolean = true,
        autoGainControl: Boolean = true,
    ): RtcTrack {
        val asks = "{ echoCancellation: $echoCancellation, noiseSuppression: $noiseSuppression, autoGainControl: $autoGainControl }"
        return RtcTrack.ofMicrophone(this, id, lock.hold { ++tracks }, asks)
    }

    /** Has [listener] get what the microphone hears while any track of it is open, as it's sent: after the echo was taken out, and silence while it's muted or turned off */
    public fun addMicrophoneListener(listener: RtcTrack.SampleListener): Unit = lock.hold {
        // the page isn't opened for this, as there's nothing to hear before something else needs it
        sounds().add(Sounds.MICROPHONE, page?.takeIf { it.isAlive }, listener)
    }

    /** Has [listener] get nothing more. A call that has already begun on the engine's thread goes on to its end, unless this is called there. */
    public fun removeMicrophoneListener(listener: RtcTrack.SampleListener) {
        sounds?.remove(Sounds.MICROPHONE, listener)
    }

    /**
     * Has [changer] change the sound of every microphone on [worker] before it's sent, for as long as this is open; [worker] ends with it. The sound is never sent as it was: whatever comes
     * back too late, or not at all, is silence. It comes after echo and noise were taken out, and arrives later: by 110 ms on the one phone it was measured on, never by less than 60, and by 200 at most.
     * @throws IllegalStateException if there's a page already, as with a track or a connection, or a changer
     */
    public fun changeMicrophone(changer: SoundChanger, worker: EngineWorker): Unit = lock.hold {
        check(page == null && voice == null && !isClosed) {
            "The microphone's sound can only be changed by one, from before the first track and connection on."
        }
        voice = Voice(this, changer, worker)
    }

    /** What gives sound as samples */
    internal fun sounds(): Sounds = lock.hold { sounds ?: Sounds(this).also { sounds = it } }

    /** The same, or null if nobody ever listened */
    internal fun soundsOrNull(): Sounds? = sounds

    /** A track [id] of [source] */
    public fun video(id: String, source: RtcVideoSource): RtcTrack = RtcTrack.ofSource(this, id, lock.hold { ++tracks }, source)

    /** A source without a camera or pictures, which come with [RtcVideoSource.start] and [RtcVideoSource.draw] */
    public fun source(): RtcVideoSource = RtcVideoSource(this, lock.hold { ++sources })

    /** What encrypts, which there is once a connection does; throws an [IllegalStateException] before */
    internal fun cryptors(): Cryptors = checkNotNull(cryptors) { "The connection was made without encryption." }

    /** The same, and there is one from now on */
    private fun cryptorsOrNew(): Cryptors = lock.hold {
        cryptors ?: Cryptors(this, sealScript).also { made ->
            cryptors = made
            val now = page
            if (now != null && now.isAlive) made.start(now)
        }
    }

    /**
     * A new connection, which [RtcConnection.start] opens
     * @throws IllegalStateException if this is closed
     */
    public fun connect(): RtcConnection = connect(encrypts = false)

    /**
     * The same, and if it [encrypts], it sends and plays nothing but what goes through an [RtcCryptor] of [RtcSender.encrypt] or [RtcTransceiver.decrypt], as long as it's there. What's meant to go
     * out as it is needs one too, which is switched off. That takes a web view with Chrome 109; in an older one, it fails at once. It sends no dial tones, as they go past what encrypts. On iOS it
     * takes 26.0, and was only tried in the simulators of 26.0, 26.1, 26.2, 26.4 and 26.5, never on a real iPhone.
     * @throws IllegalStateException if this is closed
     * @throws UnsupportedOperationException if it's to encrypt on an iOS before 26.0, the oldest whose web view it was tried in
     */
    public fun connect(encrypts: Boolean): RtcConnection {
        if (encrypts && cannotEncrypt != null) throw UnsupportedOperationException(cannotEncrypt)
        val cryptors = if (encrypts) cryptorsOrNew() else null
        while (true) {
            val page = page()
            // the page can go right now, and then there's a new one
            var connection: RtcConnection? = null
            var number = 0
            page.add {
                number = it
                RtcConnection(this, page, thread, it, encrypts).also { made -> connection = made }.link
            }
            val made = connection ?: continue
            // the page has to know that before the app can begin
            cryptors?.seal(page, number)
            return made
        }
    }

    /** Has all connections send silence instead of the [microphone], and play nothing, or not any more */
    public fun mute(microphone: Boolean, playing: Boolean): Unit = lock.hold {
        mutesMicrophone = microphone
        mutesPlaying = playing
        page?.let(::tellMuted)
    }

    /** Has [page] know what's muted */
    private fun tellMuted(page: FactoryPage) = page.run("muteMicrophone($mutesMicrophone); mutePlaying($mutesPlaying)")

    /** Lets go of the page and the thread once the last connection is gone */
    public fun close() {
        val page =
            lock.hold {
                if (isClosed) return
                isClosed = true
                page
            }
        if (page == null) {
            voice?.end()
            thread.end()
        } else {
            page.endAfterLast()
        }
    }

    /** Tells [source] of its camera, until [stopFollowing] */
    internal fun follow(source: RtcVideoSource) {
        lock.hold { filming[source.number] = source }
    }

    /** [source] has no camera any more that something could happen to */
    internal fun stopFollowing(source: RtcVideoSource) {
        lock.hold { filming.remove(source.number) }
    }

    /** Tells [drawing] when there's room for the next picture of [source], until [unfollow] */
    internal fun follow(source: RtcVideoSource, drawing: Drawing) {
        lock.hold { drawings[source.number] = drawing }
    }

    /** Nothing of [source] is drawn any more */
    internal fun unfollow(source: RtcVideoSource) {
        lock.hold { drawings.remove(source.number) }
    }

    /** Has [page] tell [track] of its frames */
    internal fun count(track: RtcTrack, page: FactoryPage) {
        val feed = track.feed
        lock.hold { counted[feed] = track }
        page.run("countFrames(${FactoryPage.quote(feed)})")
    }

    /** Has [page] not count the frames of [track] any more, if one does */
    internal fun stopCounting(track: RtcTrack, page: FactoryPage?) {
        val feed = track.feed
        lock.hold { counted.remove(feed) }
        page?.run("stopCounting(${FactoryPage.quote(feed)})")
    }

    /** Has [listener] hear of what a page shows by the number that this returns, until [stopHearing] */
    internal fun hearSize(listener: SizeListener): Int = lock.hold {
        sizes[++sizesHeard] = listener
        sizesHeard
    }

    /** Nobody hears of [number] any more */
    internal fun stopHearing(number: Int) {
        lock.hold { sizes.remove(number) }
    }

    /** Tells the app's developer of a problem */
    internal fun tellProblem(text: String, isError: Boolean) = events.onProblem(text, isError)

    /** Follows [page]; on the engine's thread */
    private fun onPosted(page: FactoryPage, type: String, key: Int, value: String) {
        when (type) {
            "recording" -> if (value == "true") recorded(page) else stopped(page)

            "refused" -> {
                val reason = "The microphone couldn't be opened: " + (page.refusal(Device.MICROPHONE) ?: value)
                events.onProblem(reason, true)
                events.onMicrophoneRefused(reason)
            }

            "lost" -> {
                events.onProblem("The microphone was lost: $value", true)
                events.onMicrophoneLost(value)
            }

            "silenced" ->
                events.onProblem(
                    "Android gives silence instead of the microphone, as it does in the background or while another app records",
                    false,
                )

            "codecs" -> {
                codecs.tell(value)
                events.onCodecs()
            }

            "frames" -> {
                val it = Reader(value)
                val feed = it.word()
                val track = lock.hold { counted[feed] } ?: return
                // it was told of those already
                if (track.hasOwnFrames) return
                val count = it.number()
                val width = it.number()
                val height = it.number()
                for (one in track.frameListeners()) one.onFrames(count, width, height)
            }

            "shown" -> {
                val it = Reader(value)
                lock.hold { sizes[key] }?.onSize(it.number(), it.number())
            }

            "drawn" -> {
                lock.hold { drawings[key] }?.drawn()
                if (value.isNotEmpty()) events.onProblem("A frame couldn't be drawn: $value", true)
            }

            "seal" -> cryptors?.onPosted(key, value)

            // the page looks every 2 seconds, and once is enough for whoever reads the log
            "unplayed" -> {
                if (!isUnplayed) events.onProblem(value, false)
                isUnplayed = true
                page.page.playSilent()
            }

            "limitRefused" -> events.onProblem("The camera's pictures weren't limited: $value", false)

            else -> {
                if (sounds?.onPosted(type, value) == true || voice?.onPosted(page, type, value) == true) return
                check(type.startsWith(CAMERA)) { type }
                lock.hold { filming[key] }?.onPosted(page, type.substring(CAMERA.length), value)
            }
        }
    }

    /** [page] opened the microphone */
    private fun recorded(page: FactoryPage) {
        recording = page
        events.onMicrophone(true)
    }

    /** The microphone is closed in [page], if that had it open */
    private fun stopped(page: FactoryPage) {
        if (recording !== page) return
        recording = null
        events.onMicrophone(false)
    }

    /** [page] is gone because of [reason]; on the engine's thread */
    private fun onGone(page: FactoryPage, reason: String) {
        // the page can't say it itself
        if (recording === page) events.onMicrophoneLost(reason)
        stopped(page)
        endPictures(page, reason)
    }

    /** [page] ended with its last connection; on the engine's thread */
    private fun onEnded(page: FactoryPage) {
        stopped(page)
        endPictures(page, "The factory was disposed")
    }

    /** [page] is gone because of [reason], or ended, and with it what was drawn and filmed there */
    private fun endPictures(page: FactoryPage, reason: String) {
        if (codecs.gone(page)) events.onCodecs()
        for (it in lock.hold { ArrayList(drawings.values) }) it.gone(page)
        for (it in lock.hold { ArrayList(filming.values) }) it.gone(page, reason)
        // there's no next page
        if (lock.hold { isClosed }) voice?.end()
    }

    private companion object {
        /** What everything about a camera starts with */
        const val CAMERA = "camera"
    }
}
