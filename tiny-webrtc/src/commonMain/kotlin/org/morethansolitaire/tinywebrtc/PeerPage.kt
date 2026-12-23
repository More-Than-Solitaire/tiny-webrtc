package org.morethansolitaire.tinywebrtc

import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds

/** The page [PagePeerConnection] runs, and the scripts it takes */
internal object PeerPage {
    /** What the page's script calls the app: an object with `post` on Android, a message handler on iOS */
    const val BRIDGE_NAME = "TinyWebRtcBridge"

    /** What the page calls the main channel */
    const val MAIN = 0

    /** The script that sends what waits, closes the channels and then the connection, and posts `shut` */
    const val CLOSE = "shut()"

    /**
     * The line in this library's offers that says the main channel has the lowest id. Offers of others can't be relied on for that, and
     * WebRTC skips lines it doesn't know.
     */
    private const val MAIN_IS_FIRST = "a=tiny-webrtc-main-is-first"

    /** Something the page posted: what happened, in which channel (or [MAIN] if it's about none), and what it's about */
    class Event(val type: String, val channel: Int, val value: String)

    /** What the scripts below call */
    private val SCRIPT =
        """
        function tell(type, value, key) {
          const text = type + ' ' + (key || $MAIN) + '\n' + (value === undefined ? '' : value);
          if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
        }
        let full = false;
        // Android throws when the app has no memory left for a message
        function post(type, value, key) {
          if (full) return;
          try { tell(type, value, key); } catch (e) { overflow(); }
        }
        // Fails the connection for a message the app has no room for. What comes after it, from any channel, mustn't arrive as if
        // nothing were missing, not even that a channel closed; and telling the app can take a few tries, as that needs memory too.
        function overflow() {
          full = true;
          try { tell('failed', 'The app has no memory left for a message'); full = false; } catch (e) { later(100).then(overflow); }
        }
        const fail = (e) => post('failed', e);
        // spreading all the bytes at once overflows the stack
        function encode(buffer) {
          const bytes = new Uint8Array(buffer);
          let text = '';
          for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192));
          return btoa(text);
        }
        const decode = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
        // the channels there are, by what the app calls them
        const channels = new Map();
        // what opens the app's channels that can't be made yet
        const held = new Map();
        let pc, theirs = '', offering = false, main = false, ending = false, arrived = 0, largest = 0;
        // the largest message in the other side's SDP, for web views that don't say or, like Chrome 74, don't follow it; WebRTC assumes 65536 when it isn't there, and 0 is no limit
        function described() {
          const size = /^a=max-message-size:(\d+)/m.exec(theirs);
          return size ? Number(size[1]) || Infinity : 65536;
        }
        // the event fires once the buffer falls to the threshold, so halving it each time follows a long send down to 0
        function report(it) {
          const waiting = it.c.bufferedAmount;
          it.c.bufferedAmountLowThreshold = Math.floor(waiting / 2);
          post('sent', Math.max(0, it.taken - waiting), it.key);
        }
        function use(c, key) {
          const it = { c: c, key: key, taken: 0, waiting: 0, recent: 0, count: 0, before: 0, used: false, closing: false, early: null };
          it.gone = new Promise((done) => {
            it.end = () => { if (channels.delete(key)) post('closed', '', key); done(); };
          });
          channels.set(key, it);
          c.binaryType = 'arraybuffer';
          // a web view that doesn't say how much it can send itself sends 256 KB at most, and breaks up what's longer
          c.onopen = () => {
            post('open', Math.min((pc.sctp && pc.sctp.maxMessageSize) || 262144, described()), key);
            if (key === $MAIN) release();
            // see closeChannel
            if (it.closing) finishClosing(it);
          };
          // closing the connection right after can drop the channel's close, and the other side would wait for a timeout
          c.onclose = () => { if (it.closing) later(300).then(it.end); else it.end(); };
          c.onbufferedamountlow = () => report(it);
          c.onmessage = (e) => {
            if (typeof e.data === 'string') return post('text', e.data, key);
            let text;
            try { text = encode(e.data); } catch (error) { return overflow(); }
            post('bytes', text, key);
          };
        }
        // Takes a channel the other side opened. Its main one comes first, unless the network lost it and was quicker with another; ids start
        // at 0 or 1 and go up.
        function arrive(c) {
          const overtook = c.id > 1 && theirs.indexOf('$MAIN_IS_FIRST') >= 0;
          const key = main || overtook ? --arrived : $MAIN;
          if (key === $MAIN) main = true;
          // Chrome 74 has another name for the lifetime, and 65535 for no limit
          const old = c.maxPacketLifeTime === undefined;
          const limit = (n) => (n === null || n === undefined || (old && n === 65535) ? '' : n);
          const options = [c.ordered, limit(c.maxRetransmits), limit(old ? c.maxRetransmitTime : c.maxPacketLifeTime), c.label.length];
          post('channel', options.join('\n') + '\n' + c.label + c.protocol, key);
          use(c, key);
          // Web views like Chrome 124 say that it's open a moment before WebRTC has opened it, and drop what's sent until then without an error
          const it = channels.get(key);
          it.early = [];
          const flush = () => {
            const early = it.early;
            it.early = null;
            early.forEach((message) => put(it, message.data, message.size));
          };
          reallyOpen(c.id, 50).then(flush, flush);
        }
        // Returns once WebRTC says that the channel [id] isn't connecting any more, or after [tries] if it says nothing about it. That can take a
        // few, as what it says can be 50 ms old.
        function reallyOpen(id, tries) {
          return pc.getStats().then((stats) => {
            let state;
            // the second name is Chrome 74's
            stats.forEach((s) => { if (s.type === 'data-channel' && (s.dataChannelIdentifier === id || s.datachannelid === id)) state = s.state; });
            if (state === 'connecting' || (!state && tries > 0)) return later(10).then(() => reallyOpen(id, tries - 1));
          });
        }
        function open(key, label, options) {
          const make = () => { try { use(pc.createDataChannel(label, options), key); } catch (e) { post('refused', e, key); } };
          const first = channels.get($MAIN);
          // a channel that's made between the offer and the connection can take the lowest id before the main one has its own
          if (offering && first && first.c.readyState === 'connecting') held.set(key, make); else make();
        }
        // makes the channels that waited for the main one
        function release() {
          const all = Array.from(held.values());
          held.clear();
          all.forEach((make) => make());
        }
        // Tells the app about a candidate of this side, or that there are no more if it's null. A web view may say that too with an empty
        // one, for each part of the SDP, and the app needs it once.
        function found(candidate) {
          // join leaves out what's null or undefined
          const say = (index, ufrag, mid, text) => post('candidate', [index, ufrag, mid, text].join('\n'));
          if (candidate && candidate.candidate) say(candidate.sdpMLineIndex, candidate.usernameFragment, candidate.sdpMid, candidate.candidate);
          if (candidate) return;
          // says whose candidates end, as a later description of this side has its own
          const line = (name) => (new RegExp('^a=' + name + ':(.*)$', 'm').exec(pc.localDescription.sdp) || [])[1];
          say(0, line('ice-ufrag'), line('mid'), '');
        }
        // the other side's candidates that came before its description, as functions that add them
        let early = [];
        // Adds a candidate of the other side, which the app calls [number], now or once there's a description it can belong to
        function addCandidate(number, candidate) {
          const added = (e) => post('added', number + '\n' + (e || ''));
          // Chrome 74 refuses the news that there are no more, and no web view needs it
          const refused = (e) => added(candidate.candidate ? e : '');
          const add = () => {
            const sdp = pc.remoteDescription.sdp;
            const has = (text, line) => text.split(/\r?\n/).indexOf(line) >= 0;
            // Chrome takes one of another description without a word, and never uses it
            const ufrag = candidate.usernameFragment;
            if (ufrag && !has(sdp, 'a=ice-ufrag:' + ufrag)) return refused('It belongs to another description');
            // the mid decides where it belongs, but Chrome 74 goes by the index, and by 0 if there's none
            const index = sdp.split(/^m=/m).slice(1).findIndex((part) => has(part, 'a=mid:' + candidate.sdpMid));
            if (index >= 0) candidate.sdpMLineIndex = index;
            new Promise((done) => done(pc.addIceCandidate(candidate))).then(() => added(), refused);
          };
          if (pc.remoteDescription) add(); else early.push(add);
        }
        // adds the candidates that waited for the other side's description
        function addEarly() {
          early.forEach((add) => add());
          early = [];
        }
        function connect(configuration) {
          pc = new RTCPeerConnection(configuration);
          const describe = () => { if (pc.localDescription) post('sdp', pc.localDescription.sdp + (offering ? '$MAIN_IS_FIRST\r\n' : '')); };
          pc.onicecandidate = (e) => { describe(); found(e.candidate); };
          pc.onicegatheringstatechange = () => { if (pc.iceGatheringState === 'complete') { describe(); post('gathered'); } };
          pc.onconnectionstatechange = () => post('link', pc.connectionState);
          pc.ondatachannel = (e) => arrive(e.channel);
          return (description) => pc.setLocalDescription(description).then(() => { describe(); post('described'); });
        }
        function offer(configuration, label, options) {
          offering = main = true;
          try {
            const describe = connect(configuration);
            use(pc.createDataChannel(label, options), $MAIN);
            pc.createOffer().then(describe).catch(fail);
          } catch (e) { fail(e); }
        }
        function answer(configuration, sdp) {
          theirs = sdp;
          try {
            const describe = connect(configuration);
            pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => pc.createAnswer()).then(describe).catch(fail);
          } catch (e) { fail(e); }
        }
        function accept(sdp) {
          theirs = sdp;
          pc.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => { post('accepted'); addEarly(); }, (e) => post('rejected', e));
        }
        function send(key, data, size) {
          const it = channels.get(key);
          if (!it) return;
          it.used = true;
          if (it.early) it.early.push({ data: data, size: size }); else put(it, data, size);
        }
        function put(it, data, size) {
          if (it.c.readyState !== 'open') return;
          try { it.c.send(data); count(it, size); report(it); } catch (e) { post('refused', e, it.key); closeChannel(it.key); }
        }
        // counts a message, and those among the last 3 MB of its channel at least
        function count(it, size) {
          it.taken += size;
          it.recent += size;
          it.count++;
          if (it.recent > 3e6) { it.before = it.count; it.recent = it.count = 0; }
          largest = Math.max(largest, size);
        }
        const later = (ms) => new Promise((done) => setTimeout(done, ms));
        // how many bytes the connection has sent and received
        function traffic() {
          return pc.getStats().then((stats) => {
            const bytes = { sent: 0, received: 0 };
            stats.forEach((s) => { if (s.type === 'candidate-pair') { bytes.sent += s.bytesSent || 0; bytes.received += s.bytesReceived || 0; } });
            return bytes;
          });
        }
        // Waits until nothing more of a channel goes out. One that's closed before loses what was sent last, even with nothing buffered any
        // more: the last message in Chrome 159, and up to 2 MB before Chrome 125. [since] is what the connection had sent when the buffer
        // was empty. Says `sending` as long as something goes out, however slowly.
        function drained(it, since) {
          if (it.c.readyState !== 'open') return Promise.resolve();
          if (it.early) return later(10).then(() => drained(it));
          if (it.c.bufferedAmount > 0) {
            if (it.c.bufferedAmount !== it.waiting) post('sending');
            it.waiting = it.c.bufferedAmount;
            return later(50).then(() => drained(it));
          }
          return traffic().then((before) => later(250).then(traffic).then((after) => {
            const sent = after.sent - before.sent;
            const from = since === undefined ? before.sent : since;
            // Other channels may never be quiet, but they take turns, a message each. So what this one has left, a little over 2 MB at most, is out
            // once each of the others could have sent its largest message for every one of this. The rest is room for headers and resends.
            const others = channels.size - 1;
            const enough = others > 0 ? 3e6 * channels.size + (it.before + it.count) * largest * others : Infinity;
            // answering what the other side sends takes bytes too, but far fewer than it sends
            if (sent > 2000 + (after.received - before.received) / 5 && after.sent - from < enough) {
              post('sending');
              return drained(it, from);
            }
          }));
        }
        // closes a channel once what waits in it is out, and returns when it's gone
        function closeChannel(key) {
          if (held.delete(key)) return post('closed', '', key);
          const it = channels.get(key);
          if (!it || it.closing) return it && it.gone;
          it.closing = true;
          if (it.c.readyState !== 'connecting') {
            if (it.used) finishClosing(it); else it.c.close();
          } else if (key === $MAIN && offering && !ending) {
            // The other side would take the next channel for the main one, so this one still opens, and closes then. The app needn't wait for it.
            post('closed', '', key);
          } else {
            drop(it);
          }
          return it.gone;
        }
        // closes a channel once what waits in it is out
        function finishClosing(it) {
          const close = () => it.c.close();
          drained(it).then(close, close);
        }
        // closes a channel that hasn't opened, which some web views don't tell
        function drop(it) {
          it.c.close();
          it.c.onclose();
        }
        function shut() {
          const finish = () => { if (pc) pc.close(); post('shut'); };
          ending = true;
          held.clear();
          const first = channels.get($MAIN);
          if (first && first.closing && first.c.readyState === 'connecting') drop(first);
          // again, for channels that arrive meanwhile
          const next = () => (channels.size > 0 ? Promise.all(Array.from(channels.keys(), closeChannel)).then(next) : finish());
          if (pc) pc.onconnectionstatechange = () => { if (pc.connectionState === 'failed') finish(); };
          next();
        }
        // Posts how the connection is doing as the answer to [question]: both ends of the route, the round trip in seconds, bytes sent and
        // received, and a line with those of each channel; empty for what isn't known. Goes past post, as running out of memory for this
        // loses no message.
        function stats(question) {
          const known = (n) => (typeof n === 'number' ? n : '');
          pc.getStats().then((all) => {
            let transport = {};
            const lines = [];
            all.forEach((s) => {
              if (s.type === 'transport') transport = s;
              // one that's closed can have the id of another, and one that's open for the app can still be connecting here
              if (s.type !== 'data-channel' || s.state === 'closing' || s.state === 'closed') return;
              // Chrome 74 has another name for the id
              const id = s.dataChannelIdentifier === undefined ? s.datachannelid : s.dataChannelIdentifier;
              channels.forEach((it) => { if (it.c.id === id) lines.push([it.key, known(s.bytesSent), known(s.bytesReceived)].join(' ')); });
            });
            const pair = all.get(transport.selectedCandidatePairId) || {};
            const kind = (id) => (all.get(id) || {}).candidateType || '';
            const route = [kind(pair.localCandidateId), kind(pair.remoteCandidateId), known(pair.currentRoundTripTime)];
            return route.concat(known(transport.bytesSent), known(transport.bytesReceived), lines).join('\n');
          }).catch(() => '').then((text) => tell('stats', text, question));
        }
        """.trimIndent()

    /** The page that runs [start] as soon as it loads, which is [offer] or [answer] */
    fun html(start: String): String =
        """
        |<!doctype html>
        |<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'">
        |<script>
        |$SCRIPT
        |$start
        |</script>
        """.trimMargin()

    /** The script that makes the main channel and an offer */
    fun offer(config: PeerConfig): String = "offer(${configuration(config)}, ${quote(config.channel.label)}, ${options(config.channel)})"

    /** The script that answers the other side's offer [sdp] */
    fun answer(config: PeerConfig, sdp: String): String = "answer(${configuration(config)}, ${quote(sdp)})"

    /** The script that applies the other side's answer [sdp] */
    fun accept(sdp: String): String = "accept(${quote(sdp)})"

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
    fun open(key: Int, channel: ChannelConfig): String = "open($key, ${quote(channel.label)}, ${options(channel)})"

    /** The script that sends [text], [size] bytes long, in the channel [key] */
    fun send(key: Int, text: String, size: Int): String = "send($key, ${quote(text)}, $size)"

    /** The script that sends [bytes] in the channel [key] */
    fun send(key: Int, bytes: ByteArray): String = "send($key, decode(${quote(Base64.encode(bytes))}), ${bytes.size})"

    /** The script that closes the channel [key] once what waits in it is out */
    fun close(key: Int): String = "closeChannel($key)"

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

    /** How the connection is doing, from the [value] of a `stats` event, with [channels] by what the page calls them */
    fun stats(value: String, channels: Map<Int, DataChannel>): ConnectionStats {
        val lines = value.split('\n')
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

    /** The `RTCConfiguration` of [config] */
    private fun configuration(config: PeerConfig): String {
        val policy = if (config.iceTransportPolicy == IceTransportPolicy.RELAY) ", iceTransportPolicy: \"relay\"" else ""
        return config.iceServers.joinToString(prefix = "{ iceServers: [", postfix = "]$policy }") { server ->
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
    ).joinToString(prefix = "{ ", postfix = " }")

    /** [text] as a JavaScript string that can't end itself, its line or, with `<`, the page's script element */
    private fun quote(text: String): String = buildString(text.length + 2) {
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
