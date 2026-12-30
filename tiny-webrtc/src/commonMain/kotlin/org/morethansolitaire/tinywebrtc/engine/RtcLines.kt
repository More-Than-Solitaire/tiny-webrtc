package org.morethansolitaire.tinywebrtc.engine

/**
 * The lines of the connection that [page] calls [number]. What the app does changes them at once, as with WebRTC itself, and the page tells after each
 * description what the web view made of it. Any thread may call this.
 */
internal class RtcLines(
    private val engine: RtcEngine,
    private val page: FactoryPage,
    private val number: Int,
    private val encrypts: Boolean,
    private val answered: () -> RtcDescription?,
    private val events: Events,
) {
    /** Hears what changes; called on the engine's thread, with nothing locked */
    fun interface Events {
        /** Something about the lines changed: the other side sends in those [added] now, and no more in those [removed]. The streams of any can be others, see [RtcTransceiver.remoteStreams]. */
        fun onLines(added: List<RtcTransceiver>, removed: List<RtcTransceiver>)
    }

    /** Guards everything below, and that no two changes of a line happen at once */
    private val lock = Lock()

    /** All lines, in their order */
    private val all = ArrayList<RtcTransceiver>()

    /** How many lines this side made */
    private var made = 0

    /** Whether the connection is closed or has failed */
    private var isOver = false

    /** Whether the app's developer knows that a connection that encrypts sends no tones */
    private var toldOfTones = false

    /** All lines there are, in their order, also those that have ended but are still in the last description */
    fun all(): List<RtcTransceiver> = lock.hold { ArrayList(all) }

    /** Runs [script] on the connection in the page */
    private fun run(script: String) = page.run("at($number).$script")

    /**
     * Sends [track] in a line that's free, or in a new one, once there's an offer and an answer with it. The other side sees it in [streams].
     * @throws IllegalStateException if the connection or the track is over, if it's sent here already, or if it's the other side's, which a web view can't send on
     */
    fun addTrack(track: RtcTrack, streams: List<String>): RtcSender = lock.hold {
        check(all.none { it.sender.track === track }) { "The connection sends this track already." }
        checkAdding(track)
        var line = all.firstOrNull { it.sender.track == null && !it.isStopped && !it.wasUsed && it.remoteTrack.kind == track.kind }
        if (line == null) {
            line = make(track.kind, track, RtcDirection.SEND_RECV, streams)
        } else {
            line.sender.track = track
            line.sender.streams = streams
            line.direction = RtcDirection.of(sends = true, receives = line.direction.receives)
        }
        run("addTrack(${line.key}, ${track.number}, ${FactoryPage.quote(line.sender.id)}, ${FactoryPage.quote(streams)})")
        line.sender
    }

    /**
     * Makes a new line for [kind], for [track] or one that comes later if it's null, with these [encodings] or the one that WebRTC has by itself if there are none
     * @throws IllegalStateException if the connection or the track is over, or it's the other side's
     */
    fun add(kind: String, track: RtcTrack?, direction: RtcDirection, streams: List<String>, encodings: List<RtcEncoding>): RtcTransceiver =
        lock.hold {
            check(direction != RtcDirection.STOPPED) { "A new line can't have ended." }
            checkAdding(track)
            val line = make(kind, track, direction, streams)
            line.sender.encodings = encodings
            run(
                "addTransceiver(${line.key}, '$kind', ${track?.number}, ${FactoryPage.quote(
                    line.sender.id,
                )}, ${FactoryPage.quote(streams)}, " +
                    "'${direction.web}', ${script(encodings)})",
            )
            line
        }

    /** Throws if there can't be a line for [track], and has the page know it otherwise, and the track that one more sender has it */
    private fun checkAdding(track: RtcTrack?) {
        check(!isOver) { "The connection is closed." }
        check(track == null || track.hold(page)) { "It's over, or it's a track of the other side, which a web view can't send on." }
    }

    /** The id of a new sender: that of its [track], unless there's none or another sender has it, as an offer with the same one twice is refused */
    private fun senderId(track: RtcTrack?): String = if (track == null || all.any { it.sender.id == track.id }) newId() else track.id

    /** A line that this side makes, with a sender for [track] or for none yet */
    private fun make(kind: String, track: RtcTrack?, direction: RtcDirection, streams: List<String>): RtcTransceiver {
        val line = line(++made, kind, newId(), direction)
        line.sender = RtcSender(this, senderId(track), line, track, streams)
        all += line
        return line
    }

    /** The line [key], in which the other side's track is [id]; the caller gives it a sender, and then puts it among the others */
    private fun line(key: Int, kind: String, id: String, direction: RtcDirection): RtcTransceiver {
        // not with the lock of this, as whoever turns a track on holds that of the track
        val ear = RtcTrack.Ear { isOn, volume -> run("hear($key, $isOn, $volume)") }
        val theirs = RtcTrack.ofOtherSide(engine, kind, id, ear, "$number/$key", page)
        return RtcTransceiver(this, key, theirs, direction)
    }

    /** Stops sending what [sender] sends, which stays there without a track; false if it isn't one of this connection, or that's over */
    fun removeTrack(sender: RtcSender): Boolean = lock.hold {
        if (isOver || sender.transceiver !in all) return false
        val before = sender.track ?: return true
        sender.track = null
        sender.transceiver.direction = RtcDirection.of(sends = false, receives = sender.transceiver.direction.receives)
        run("removeTrack(${sender.transceiver.key})")
        before.letGo()
        true
    }

    /** Has [sender] send [track] from now on without a new offer, or nothing if it's null; false if it can't */
    fun setTrack(sender: RtcSender, track: RtcTrack?): Boolean = lock.hold {
        if (isOver || sender.transceiver.isStopped) return false
        if (track != null && (track.kind != sender.transceiver.remoteTrack.kind || !track.hold(page))) return false
        val before = sender.track
        sender.track = track
        run("setTrack(${sender.transceiver.key}, ${track?.number})")
        before?.letGo()
        true
    }

    /** Has the other side see the track of [sender] in [streams], once there's a new offer */
    fun setStreams(sender: RtcSender, streams: List<String>) = lock.hold {
        sender.streams = streams
        if (!isOver) run("setStreams(${sender.transceiver.key}, ${FactoryPage.quote(streams)})")
    }

    /** What both sides agreed on for [line] */
    fun parameters(line: RtcTransceiver): RtcParameters = RtcParameters.of(answered(), line.mid)

    /** Has the next description use [line] this way; false if it's over */
    fun setDirection(line: RtcTransceiver, direction: RtcDirection): Boolean = lock.hold {
        if (isOver || line.isStopped || direction == RtcDirection.STOPPED) return false
        line.direction = direction
        run("setDirection(${line.key}, '${direction.web}')")
        true
    }

    /** Ends [line], for this side at once if [now], and otherwise with the next offer and answer */
    fun stop(line: RtcTransceiver, now: Boolean) = lock.hold {
        if (isOver || line.isStopped) return@hold
        run("stopLine(${line.key})")
        if (now) end(line)
    }

    /** Takes note that [line] has ended */
    private fun end(line: RtcTransceiver) {
        line.isStopped = true
        line.direction = RtcDirection.STOPPED
        line.currentDirection = null
        val before = line.sender.track
        line.sender.track = null
        before?.letGo()
        line.remoteTrack.end()
        unseal(line)
    }

    /** Whether [sender] can send tones now: once both sides agreed that it sends, if the other takes tones. Never if the connection encrypts, which the log says once. */
    fun takesTones(sender: RtcSender): Boolean {
        if (!encrypts) {
            return lock.hold {
                !isOver && !sender.transceiver.isStopped && sender.transceiver.takesTones && sender.track != null
            }
        }
        val isNews = lock.hold { !toldOfTones.also { toldOfTones = true } }
        if (isNews) engine.tellProblem(NO_TONES, isError = false)
        return false
    }

    /**
     * Has [sender] send [tones] beside its track, any of 0 to 9, A to D, # and *, and a comma for 2 s without one, each for [toneMs] (40 to 6000) with [gapMs] (30 or
     * more) after it; those that still wait are dropped. False if that can't be.
     */
    fun sendTones(sender: RtcSender, tones: String, toneMs: Int, gapMs: Int): Boolean {
        // it calls the app if the connection encrypts, so nothing may be locked
        if (encrypts) return takesTones(sender)
        return lock.hold {
            if (!takesTones(sender) || !tones.all(::isTone) || toneMs < 40 || toneMs > 6000 || gapMs < 30) return false
            sender.tones = tones
            sender.toneMs = toneMs
            sender.gapMs = gapMs
            run("sendTones(${sender.transceiver.key}, ${FactoryPage.quote(tones)}, $toneMs, $gapMs)")
            true
        }
    }

    /** Has the next description name only [codecs] for [line], in this order, or all if there are none; false if it's over. If there's no such codec, it's in the log. */
    fun prefer(line: RtcTransceiver, codecs: List<RtcCodec>): Boolean = lock.hold {
        if (isOver || line.isStopped) return false
        val all = StringBuilder("[")
        for (it in codecs) all.append("[${FactoryPage.quote(it.mimeType)}, ${FactoryPage.quote(it.parameters)}], ")
        run("preferCodecs(${line.key}, ${all.append("]")})")
        true
    }

    /**
     * Has [sender] send its track in [encodings], and go by [preference] if the network is slow. False if they aren't as many as it has, which is one if the app never said,
     * or if the line or the connection is over. If the web view refuses it later, it's in the log.
     */
    fun setParameters(sender: RtcSender, encodings: List<RtcEncoding>, preference: String?): Boolean = lock.hold {
        if (isOver || sender.transceiver.isStopped || encodings.size != maxOf(sender.encodings.size, 1)) return false
        sender.encodings = encodings
        sender.preference = preference
        val prefers = if (preference == null) null else FactoryPage.quote(preference)
        run("setParameters(${sender.transceiver.key}, { encodings: ${script(encodings)}, degradationPreference: $prefers }, $TRIES)")
        true
    }

    /** Has what [line] sends, or receives, go through a new cryptor with these [rules]; that's over from the start if the line or the connection is */
    fun seal(line: RtcTransceiver, sends: Boolean, rules: RtcCryptorRules): RtcCryptor = lock.hold {
        // that can come by itself at any time, such as when the system ends the page, so an app can't always know
        if (isOver || line.isStopped) return RtcCryptor.over(page)
        val made = engine.cryptors().add(page, number, line.key, sends, rules)
        val before = if (sends) line.sender.cryptor.also { line.sender.cryptor = made } else line.cryptor.also { line.cryptor = made }
        unseal(before)
        made
    }

    /** Nothing goes through [cryptor] any more, if there is one */
    private fun unseal(cryptor: RtcCryptor?) {
        if (cryptor != null) engine.cryptors().end(cryptor)
    }

    /** The same for both of [line] */
    private fun unseal(line: RtcTransceiver) {
        unseal(line.cryptor)
        unseal(line.sender.cryptor)
        line.cryptor = null
        line.sender.cryptor = null
    }

    /** Tells [watcher] when something arrives in [line], or nobody if it's null */
    fun watch(line: RtcTransceiver, watcher: RtcTransceiver.Watcher?) = lock.hold {
        line.watcher = watcher
        if (watcher != null && !isOver) run("watch(${line.key})")
    }

    /** Has the page answer [question] with the stats of what [sender] sends */
    fun askStats(question: Int, sender: RtcSender) = lock.hold { askStats(question, sender.transceiver, true) }

    /** Has the page answer [question] with the stats of what's received in [line] */
    fun askStats(question: Int, line: RtcTransceiver) = askStats(question, line, false)

    /** Has the page answer [question] with the stats of [line], of its sender or its receiver */
    private fun askStats(question: Int, line: RtcTransceiver, isSender: Boolean) = run("tellLineStats($question, ${line.key}, $isSender)")

    /** The same for whatever line [track] is in; false if it's in none */
    fun askStats(question: Int, track: RtcTrack): Boolean = lock.hold {
        val line = all.firstOrNull { it.sender.track === track || it.remoteTrack === track } ?: return false
        askStats(question, line, line.sender.track === track)
        true
    }

    /** Follows what the page says of a line, or of all; false if it's about something else. On the engine's thread. */
    fun onPosted(type: String, key: Int, value: String): Boolean {
        when (type) {
            "lines" -> follow(value)
            "sender" -> Reader(value).let { moved(it.number(), key, it.word() == "true") }
            "tones" -> lock.hold { byKey(key)?.sender?.tones = value }
            "arrives" -> lock.hold { byKey(key) }?.watcher?.onArrived(value == "first")
            "parameters" -> engine.tellProblem("The parameters of a sender weren't set: $value", isError = true)
            "preferences" -> engine.tellProblem("The codecs of a line weren't chosen: $value", isError = true)
            else -> return false
        }
        return true
    }

    /** The line [key], or null; needs the lock */
    private fun byKey(key: Int): RtcTransceiver? = all.firstOrNull { it.key == key }

    /**
     * The web view put the track for the line [expected] into the line [actual], as it knew better which one is free; [stays] is whether it has the first at
     * all
     */
    private fun moved(actual: Int, expected: Int, stays: Boolean) = lock.hold {
        // from here on, scripts say the line's own key
        run("settled($expected)")
        val from = byKey(expected)
        if (from == null || isOver) return@hold
        val sender = from.sender
        var to = byKey(actual)
        if (to == null) {
            to = line(actual, from.remoteTrack.kind, newId(), from.direction)
            to.sender = sender
            all += to
        } else {
            // it has none, but if it ever had, that one would be sent for good
            to.sender.track?.letGo()
            unseal(to.sender.cryptor)
            to.sender = sender
        }
        sender.transceiver = to
        to.direction = RtcDirection.of(sends = true, receives = to.direction.receives)
        if (!stays) {
            all -= from
            return@hold
        }
        from.sender = RtcSender(this, newId(), from, null, emptyList())
        from.direction = RtcDirection.of(sends = false, receives = from.direction.receives)
    }

    /** Takes over what [text] says of all lines, one in each of its own, and tells the app what the other side sends now */
    private fun follow(text: String) {
        val added = ArrayList<RtcTransceiver>()
        val removed = ArrayList<RtcTransceiver>()
        lock.hold {
            if (isOver) return
            val there = ArrayList<RtcTransceiver>()
            val it = Reader(text)
            while (!it.isDone) there += read(Reader(it.line()), added, removed)
            // an ended line isn't in the web view's list any more; one that this side just made isn't in it yet
            for (line in all()) {
                if (line in there || (line.mid == null && line.key > 0 && !line.isStopped)) continue
                if (!line.isStopped) end(line)
                if (line.remoteStreams != null) removed += line
                line.remoteStreams = null
                all -= line
            }
        }
        events.onLines(added, removed)
    }

    /** Takes over what [text] says of a line, which this returns; it's in [added] or [removed] if the other side began or stopped sending in it. Needs the lock. */
    private fun read(text: Reader, added: MutableList<RtcTransceiver>, removed: MutableList<RtcTransceiver>): RtcTransceiver {
        val key = text.number()
        val kind = text.word()
        val track = text.word()
        val direction = RtcDirection.of(text.word()) ?: RtcDirection.STOPPED
        val line =
            byKey(key) ?: line(key, kind, track, direction).also {
                it.sender = RtcSender(this, newId(), it, null, emptyList())
                all += it
            }
        line.mid = text.word().ifEmpty { null }
        val now = RtcDirection.of(text.word())
        line.currentDirection = now
        if (now?.sends == true) line.wasUsed = true
        line.takesTones = text.word() == "true"
        if (text.word() == "true" && !line.isStopped) end(line)
        val streams = if (text.word() == "true") ArrayList<String>() else null
        while (streams != null && !text.isDone) streams += text.word()
        val before = line.remoteStreams
        line.remoteStreams = streams
        if (streams != null && before == null) added += line
        if (streams == null && before != null) removed += line
        return line
    }

    /** The connection is closed or has failed: nothing is sent or received any more */
    fun end() = lock.hold {
        if (isOver) return@hold
        isOver = true
        for (it in all) {
            it.remoteTrack.end()
            // the senders still say which one they had
            it.sender.track?.letGo()
            unseal(it)
        }
    }

    private companion object {
        /** Why a connection that encrypts sends no tones, for the log */
        const val NO_TONES =
            "This connection encrypts, so it sends no dial tones: they can't be encrypted, and a call server in between could read them"

        /** Whether [it] is a tone, or the pause */
        fun isTone(it: Char): Boolean = it in '0'..'9' || it in 'A'..'D' || it in 'a'..'d' || it == '*' || it == '#' || it == ','

        /** How often the page tries again to set parameters, 200 ms apart, as WebRTC refuses them while there's a new description */
        const val TRIES = 25

        /** [encodings] as a list in a script */
        fun script(encodings: List<RtcEncoding>): String {
            val it = StringBuilder("[")
            for (one in encodings) it.append(one.script()).append(", ")
            return it.append("]").toString()
        }
    }
}
