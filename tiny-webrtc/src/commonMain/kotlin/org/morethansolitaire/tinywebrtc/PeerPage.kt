package org.morethansolitaire.tinywebrtc

import kotlin.io.encoding.Base64

/** The page [PagePeerConnection] runs, and the scripts it takes */
internal object PeerPage {
    /** What the page's script calls the app: an object with `post` on Android, a message handler on iOS */
    const val BRIDGE_NAME = "TinyWebRtcBridge"

    /** The script that sends what waits, closes the channel and then the connection, and posts `shut` */
    const val CLOSE = "shut()"

    /** Something the page posted: what happened, and what it's about */
    class Event(val type: String, val value: String)

    /** What the scripts below call */
    private val SCRIPT =
        """
        function post(type, value) {
          const text = type + '\n' + (value === undefined ? '' : value);
          if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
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
        let pc, channel, theirs = '', taken = 0, waiting = 0;
        // the event fires once the buffer falls to the threshold, so halving it each time follows a long send down to 0
        function report() {
          const waiting = channel.bufferedAmount;
          channel.bufferedAmountLowThreshold = Math.floor(waiting / 2);
          post('sent', Math.max(0, taken - waiting));
        }
        // the largest message in the other side's SDP, for web views that don't say or, like Chrome 74, don't follow it; WebRTC assumes 65536 when it isn't there, and 0 is no limit
        function described() {
          const size = /^a=max-message-size:(\d+)/m.exec(theirs);
          return size ? Number(size[1]) || Infinity : 65536;
        }
        // Android throws when the app has no memory left for a message. Neither what comes after it nor the channel closing may reach the app
        // before the failure does, or it would look as if nothing were missing.
        function full() {
          channel.onmessage = channel.onclose = null;
          tellFull();
        }
        // this needs memory too, so it can take a few tries
        function tellFull() {
          try { fail('The app has no memory left for a message'); } catch (error) { later(100).then(tellFull); }
        }
        function use(c) {
          channel = c;
          channel.binaryType = 'arraybuffer';
          // a web view that doesn't say how much it can send itself sends 256 KB at most, and breaks up what's longer
          channel.onopen = () => post('open', Math.min((pc.sctp && pc.sctp.maxMessageSize) || 262144, described()));
          channel.onclose = () => post('closed');
          channel.onbufferedamountlow = report;
          channel.onmessage = (e) => {
            try { if (typeof e.data === 'string') post('text', e.data); else post('bytes', encode(e.data)); } catch (error) { full(); }
          };
        }
        function connect(configuration) {
          pc = new RTCPeerConnection(configuration);
          const describe = () => { if (pc.localDescription) post('sdp', pc.localDescription.sdp); };
          pc.onicecandidate = describe;
          pc.onicegatheringstatechange = () => { if (pc.iceGatheringState === 'complete') { describe(); post('gathered'); } };
          pc.onconnectionstatechange = () => post('link', pc.connectionState);
          return (description) => pc.setLocalDescription(description).then(() => { describe(); post('described'); });
        }
        function offer(configuration, label, options) {
          try {
            const describe = connect(configuration);
            use(pc.createDataChannel(label, options));
            pc.createOffer().then(describe).catch(fail);
          } catch (e) { fail(e); }
        }
        function answer(configuration, sdp) {
          theirs = sdp;
          try {
            const describe = connect(configuration);
            pc.ondatachannel = (e) => { if (channel) e.channel.close(); else use(e.channel); };
            pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => pc.createAnswer()).then(describe).catch(fail);
          } catch (e) { fail(e); }
        }
        function accept(sdp) {
          theirs = sdp;
          pc.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => post('accepted'), (e) => post('rejected', e));
        }
        function send(data, size) {
          if (channel.readyState !== 'open') return;
          try { channel.send(data); taken += size; report(); } catch (e) { fail(e); }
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
        // Waits until nothing more goes out. A channel that's closed before loses what was sent last, even with nothing buffered any more:
        // the last message in Chrome 159, and up to 2 MB before Chrome 125.
        function drained() {
          if (channel.readyState !== 'open') return Promise.resolve();
          if (channel.bufferedAmount > 0) {
            if (channel.bufferedAmount !== waiting) post('sending');
            waiting = channel.bufferedAmount;
            return later(50).then(drained);
          }
          return traffic().then((before) => later(250).then(traffic).then((after) => {
            const sent = after.sent - before.sent;
            // answering what the other side sends takes bytes too, but fewer than it sends
            if (sent > 2000 && sent > after.received - before.received) { post('sending'); return drained(); }
          }));
        }
        function shut() {
          const finish = () => { if (pc) pc.close(); post('shut'); };
          if (!channel || channel.readyState !== 'open') return finish();
          // closing the connection at once can drop the channel's close, and the other side would wait for a timeout
          channel.onclose = () => later(300).then(finish);
          pc.onconnectionstatechange = () => { if (pc.connectionState === 'failed') finish(); };
          const close = () => channel.close();
          if (taken > 0) drained().then(close, close); else close();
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

    /** The script that makes the channel and an offer */
    fun offer(config: PeerConfig): String = "offer(${configuration(config)}, ${quote(config.channel.label)}, ${options(config.channel)})"

    /** The script that answers the other side's offer [sdp] */
    fun answer(config: PeerConfig, sdp: String): String = "answer(${configuration(config)}, ${quote(sdp)})"

    /** The script that applies the other side's answer [sdp] */
    fun accept(sdp: String): String = "accept(${quote(sdp)})"

    /** The script that sends [text], [size] bytes long */
    fun send(text: String, size: Int): String = "send(${quote(text)}, $size)"

    /** The script that sends [bytes] */
    fun send(bytes: ByteArray): String = "send(decode(${quote(Base64.encode(bytes))}), ${bytes.size})"

    /** The event in [text], as the page's `post` wrote it */
    fun decode(text: String): Event = Event(text.substringBefore('\n'), text.substringAfter('\n', ""))

    /** The `RTCConfiguration` of [config] */
    private fun configuration(config: PeerConfig): String =
        config.iceServers.joinToString(prefix = "{ iceServers: [", postfix = "] }") { server ->
            listOfNotNull(
                "urls: [${server.urls.joinToString { quote(it) }}]",
                server.username?.let { "username: ${quote(it)}" },
                server.credential?.let { "credential: ${quote(it)}" },
            ).joinToString(prefix = "{ ", postfix = " }")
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
