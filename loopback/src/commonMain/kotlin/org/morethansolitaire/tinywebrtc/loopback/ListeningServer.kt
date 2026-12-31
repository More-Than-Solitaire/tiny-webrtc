package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import org.morethansolitaire.tinywebrtc.PageSetup
import org.morethansolitaire.tinywebrtc.PeerPage
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.ScriptPageListener
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What arrived at a [ListeningServer] in a while, in frames that weren't empty */
internal class Heard(
    /** Of sound, encrypted with a key the server has too */
    val audio: Int,
    /** Of pictures, encrypted the same way */
    val video: Int,
    /** Of either, which weren't, so that any server could play them */
    val plain: Int,
    /** The same since the start, also from between the times it was asked */
    val plainEver: Int,
) {
    override fun toString(): String = "$audio of sound, $video of pictures, $plain not encrypted, and $plainEver since the start"
}

/**
 * The other end of a connection as a server between two people is it, in [page]: it looks at every frame that arrives, and knows [SECRET], so that it
 * can say which ones were encrypted. It sends sound and pictures too, encrypted or not. What decrypts here isn't the library's, whose mistakes it would share.
 */
internal class ListeningServer(private val page: ScriptPage) {
    /** Completed once the page is there; what it's asked before that would be lost */
    private val loaded = CompletableDeferred<String>()

    /** What waits for the page to answer, by number */
    private val asked = MutableStateFlow(mapOf(0 to loaded))

    /** The number of the last question */
    private val questions = MutableStateFlow(0)

    init {
        page.load(
            "<!doctype html><meta http-equiv=\"Content-Security-Policy\" " +
                "content=\"default-src 'none'; script-src 'unsafe-inline'; worker-src blob:\">" +
                "<script>const TAP = ${inPage(TAP)};\n$SCRIPT</script>",
            PageSetup(plays = true, encrypts = true),
            object : ScriptPageListener {
                override fun onPosted(text: String) {
                    val (number, result, value) = text.split('\n', limit = 3)
                    val question = asked.getAndUpdate { it - number.toInt() }[number.toInt()]
                    if (result ==
                        "done"
                    ) {
                        question?.complete(value)
                    } else {
                        question?.completeExceptionally(IllegalStateException("The server failed: $value"))
                    }
                }

                override fun onGone(reason: String) {
                    asked.value.values.forEach { it.completeExceptionally(IllegalStateException("The server is gone: $reason")) }
                }
            },
        )
    }

    /** What [expression], or the promise it is, gives as text */
    private suspend fun ask(expression: String): String {
        within("the server's page") { loaded.await() }
        val number = questions.updateAndGet { it + 1 }
        val answer = CompletableDeferred<String>()
        asked.update { it + (number to answer) }
        page.run(
            "Promise.resolve().then(() => $expression).then((it) => tell($number, 'done', it), (e) => tell($number, 'failed', e + ' ' + (e && e.stack)))",
        )
        return within("the server's ${expression.take(20)}") { answer.await() }
    }

    /**
     * The answer to the library's first [offer], in which the server sends too. It only gets to see VP8, whose frames it can take apart: iOS answers with what
     * it's told to prefer, but sends what the offer has first.
     */
    suspend fun answer(offer: String): String = ask("take(${inPage(onlyWith("VP8", offer) ?: offer)})")

    /** A first offer with a line for sound and one for pictures, in which the server sends; the sound's is the one they share their way with */
    suspend fun offer(): String = ask("offerLines(['audio', 'video'])")

    /** The same with these [codecs] for pictures, the best first, of which it can only tell of VP8 whether it's encrypted */
    suspend fun offerLiking(codecs: List<String>): String =
        ask("(liked = [${codecs.joinToString { "'$it'" }}], offerLines(['audio', 'video']))")

    /** The answer to another offer of the library */
    suspend fun answerAgain(offer: String): String = ask("answerAgain(${inPage(onlyWith("VP8", offer) ?: offer)})")

    /** A first offer with the same lines as [offer], in which nobody sends yet */
    suspend fun offerSilence(): String = ask("offerSilence()")

    /** A new offer in which the server sends in the lines that are there already */
    suspend fun offerSound(): String = ask("offerSound()")

    /** Takes the library's answer to its offer */
    suspend fun accept(answer: String) = ask("pc.setRemoteDescription({ type: 'answer', sdp: ${inPage(answer)} })")

    /** A new offer that turns off the lines there were, and has others take their place */
    suspend fun offerOtherLines(): String = ask("offerOtherLines()")

    /** A new offer that ends the line for this [kind], audio or video, and has another one instead; that for audio is the one all share their way with */
    suspend fun offerInPlaceOf(kind: String): String = ask("offerInPlaceOf('$kind')")

    /** A new offer with one more line for this [kind], audio or video */
    suspend fun offerInAddition(kind: String): String = ask("offerLines(['$kind'])")

    /** The last offer once more, which the library refused */
    suspend fun offerAgain(): String = ask("offerAgain()")

    /** A first offer with a line for sound in which it sends silence, encrypted, and one in which it sends a tone, not encrypted */
    suspend fun offerSilenceAndATone(): String = ask("offerSilenceAndATone()")

    /** Has it send [what]: `encrypted`, `plain`, `foreign`, which is with a key nobody has, `broken`, which is anything at all, or `nothing` */
    suspend fun sends(what: String) = ask("spy.postMessage({ sends: '$what' })")

    /** What arrives within [time] from now on */
    suspend fun hears(time: Duration): Heard {
        ask("count()")
        delay(time)
        val (audio, video, plain, plainEver) = ask("count()").split(' ').map { it.toInt() }
        return Heard(audio, video, plain, plainEver)
    }

    /** Waits until something it can decrypt arrived of [kinds], and fails if anything arrives that isn't encrypted */
    suspend fun hearsOnlyEncrypted(what: String, audio: Boolean = true, video: Boolean = true) = within(what, limit = 40.seconds) {
        while (true) {
            val heard = hears(1.seconds)
            check(heard.plainEver == 0) { "It heard $heard during $what" }
            if ((heard.audio > 5 || !audio) && (heard.video > 5 || !video)) break
            delay(50.milliseconds)
        }
    }

    /** What it sent so far, and how what makes that is doing, to say why something didn't arrive */
    suspend fun state(): String = ask("state()")

    /** A JPEG of one color, which [turn] says, as an app would send it */
    suspend fun picture(turn: Int): ByteArray = drawnPicture { ask("picture($turn)") }

    /** Ends it */
    fun close() = page.close(0)

    companion object {
        /** What everybody's first key is made from, with the index 0 */
        const val SECRET = "a secret nobody may see"

        /** What the next key is made from, with the index 1 */
        const val NEXT_SECRET = "another one, for later on"

        /** What it does with frames, in a worker as iOS has no other way */
        private val TAP =
            """
            const keys = [], heard = { audio: 0, video: 0, plain: 0, plainEver: 0 }, spoken = { audio: 0, video: 0 };
            let sends = 'encrypted';
            const make = async (text) => crypto.subtle.deriveKey({ name: 'PBKDF2', salt: new TextEncoder().encode('LKFrameEncryptionKey'), hash: 'SHA-256', iterations: 100000 },
              await crypto.subtle.importKey('raw', new TextEncoder().encode(text), 'PBKDF2', false, ['deriveKey']), { name: 'AES-GCM', length: 128 }, false, ['encrypt', 'decrypt']);
            const ready = (async () => { keys[0] = await make('$SECRET'); keys[1] = await make('$NEXT_SECRET'); keys[2] = await make('nobody has this one'); })();
            // of sound and of VP8, the only codec it takes
            const readable = (frame) => !('type' in frame) ? 1 : frame.type === 'key' ? 10 : 3;
            async function listen(frame) {
              const data = new Uint8Array(frame.data), start = readable(frame), key = keys[data[data.length - 1]];
              try {
                await crypto.subtle.decrypt({ name: 'AES-GCM', iv: data.slice(-14, -2), additionalData: data.slice(0, start) }, key, data.slice(start, -14));
                heard['type' in frame ? 'video' : 'audio']++;
              } catch (e) { heard.plain++; heard.plainEver++; }
            }
            async function speak(frame, to, isPlain) {
              spoken['type' in frame ? 'video' : 'audio']++;
              if (sends === 'nothing') return;
              const data = new Uint8Array(frame.data), start = readable(frame), head = data.slice(0, start);
              if (sends === 'broken') {
                // of any length, with a start as it should be so that it gets through WebRTC, and an end that looks right half of the time
                const all = new Uint8Array(start + Math.floor(Math.random() * 60));
                crypto.getRandomValues(all);
                all.set(head);
                if (Math.random() < 0.5 && all.length > start + 2) all.set([12, Math.floor(Math.random() * 20)], all.length - 2);
                frame.data = all.buffer;
              } else if (sends !== 'plain' && !isPlain) {
                const index = sends === 'foreign' ? 2 : 0, iv = crypto.getRandomValues(new Uint8Array(12));
                const body = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: head }, keys[index], data.slice(start)));
                frame.data = new Uint8Array([...head, ...body, ...iv, 12, index]).buffer;
              }
              to.enqueue(frame);
            }
            const run = ({ listens, isPlain, readable, writable }) => readable.pipeThrough(new TransformStream({ async transform(frame, to) {
              await ready;
              if (frame.data.byteLength) await (listens ? listen(frame) : speak(frame, to, isPlain));
            } })).pipeTo(writable).catch(() => {});
            onrtctransform = (e) => run({ ...e.transformer.options, readable: e.transformer.readable, writable: e.transformer.writable });
            onmessage = (e) => {
              if (e.data.sends) sends = e.data.sends;
              if (e.data.readable) run(e.data);
              if (e.data.asks) postMessage('sent ' + spoken.audio + ' frames of sound and ' + spoken.video + ' of pictures');
              if (e.data.counts) { postMessage([heard.audio, heard.video, heard.plain, heard.plainEver].join(' ')); heard.audio = heard.video = heard.plain = 0; }
            };
            """.trimIndent()

        /** The page's functions */
        private val SCRIPT =
            """
            const tell = (number, result, value) => {
              const text = number + '\n' + result + '\n' + (value === undefined ? '' : value);
              if (window.${PeerPage.BRIDGE_NAME}) ${PeerPage.BRIDGE_NAME}.post(text); else webkit.messageHandlers.${PeerPage.BRIDGE_NAME}.postMessage(text);
            };
            const spy = new Worker(URL.createObjectURL(new Blob([TAP], { type: 'text/javascript' })));
            const askSpy = (it) => new Promise((done) => { spy.onmessage = (e) => done(e.data); spy.postMessage(it); });
            const count = () => askSpy({ counts: true });
            // what makes its sound and pictures, which a web view may end once nothing else has them
            const makers = [];
            const state = async () => [await askSpy({ asks: true })].concat(makers.map((it) => it.state).filter((it) => it), pc.connectionState, (await codecs())).join(', ');
            const codecs = async () => { const all = []; (await pc.getStats()).forEach((it) => { if (it.type === 'codec') all.push(it.mimeType); }); return all.join(' and '); };
            const isStandard = !!window.RTCRtpScriptTransform;
            // with the new way too, as Chrome 142 and 144 otherwise ignore a transform that a line gets once it's in use
            const pc = new RTCPeerConnection({ encodedInsertableStreams: true });
            const tapped = [];
            function tap(end, listens, isPlain = false) {
              if (tapped.includes(end)) return;
              tapped.push(end);
              if (isStandard) { end.transform = new RTCRtpScriptTransform(spy, { listens, isPlain }); return; }
              const { readable, writable } = end.createEncodedStreams();
              spy.postMessage({ listens, isPlain, readable, writable }, [readable, writable]);
            }
            pc.ontrack = (e) => tap(e.receiver, true);
            const colors = (canvas, turn) => {
              const pen = canvas.getContext('2d');
              pen.fillStyle = 'hsl(' + turn * 40 % 360 + ', 90%, 50%)';
              pen.fillRect(0, 0, canvas.width, canvas.height);
            };
            const canvas = (width, height) => Object.assign(document.createElement('canvas'), { width, height });
            const picture = (turn) => { const it = canvas(320, 240); colors(it, turn); return it.toDataURL('image/jpeg').split(',')[1]; };
            const own = {
              video: () => { const it = canvas(160, 120); let turn = 0; colors(it, 0); makers.push(it); setInterval(() => colors(it, turn++), 50); return it.captureStream(20).getVideoTracks()[0]; },
              audio: (volume = 0.1) => {
                const it = new (window.AudioContext || webkitAudioContext)(), from = it.createOscillator(), quiet = it.createGain(), to = it.createMediaStreamDestination();
                quiet.gain.value = volume; from.connect(quiet); quiet.connect(to); from.start(); it.resume().catch(() => {}); makers.push(it, from, quiet, to);
                return to.stream.getAudioTracks()[0];
              },
            };
            const send = async (line) => { tap(line.sender, false); line.direction = 'sendrecv'; await line.sender.replaceTrack(own[line.receiver.track.kind]()); };
            // the codecs its lines for pictures have, the best first
            let liked = ['VP8'];
            const prefer = (line) => {
              const all = RTCRtpReceiver.getCapabilities('video').codecs;
              if (line.receiver.track.kind === 'video') line.setCodecPreferences([].concat(...liked.map((name) => all.filter((it) => it.mimeType === 'video/' + name))));
            };
            // some 2 seconds are enough within one device
            const described = async () => { for (let i = 0; i < 40 && pc.iceGatheringState !== 'complete'; i++) await new Promise((done) => setTimeout(done, 50)); return pc.localDescription.sdp; };
            async function take(sdp) {
              await pc.setRemoteDescription({ type: 'offer', sdp });
              for (const line of pc.getTransceivers()) await send(line);
              await pc.setLocalDescription(await pc.createAnswer());
              return described();
            }
            async function answerAgain(sdp) {
              await pc.setRemoteDescription({ type: 'offer', sdp });
              await pc.setLocalDescription(await pc.createAnswer());
              return described();
            }
            async function offerOtherLines() {
              for (const line of pc.getTransceivers()) { if (!line.stopped) line.direction = 'inactive'; }
              return offerLines(['audio', 'video']);
            }
            async function offerSilence() {
              for (const kind of ['audio', 'video']) prefer(pc.addTransceiver(kind, { direction: 'inactive' }));
              await pc.setLocalDescription(await pc.createOffer());
              return described();
            }
            async function offerSound() {
              for (const line of pc.getTransceivers()) await send(line);
              await pc.setLocalDescription(await pc.createOffer());
              return described();
            }
            async function offerAgain() {
              await pc.setLocalDescription({ type: 'rollback' });
              await pc.setLocalDescription(await pc.createOffer());
              return described();
            }
            async function offerSilenceAndATone() {
              for (const [volume, isPlain] of [[0, false], [0.3, true]]) {
                const line = pc.addTransceiver('audio', { direction: 'sendonly' });
                tap(line.sender, false, isPlain);
                await line.sender.replaceTrack(own.audio(volume));
              }
              await pc.setLocalDescription(await pc.createOffer());
              return described();
            }
            async function offerInPlaceOf(kind) {
              pc.getTransceivers().find((line) => !line.stopped && line.receiver.track.kind === kind).stop();
              return offerLines([kind]);
            }
            async function offerLines(kinds) {
              for (const kind of kinds) { const line = pc.addTransceiver(kind); prefer(line); await send(line); }
              await pc.setLocalDescription(await pc.createOffer());
              return described();
            }
            tell(0, 'done');
            """.trimIndent()
    }
}

/** [sdp] with no codec for video but [name] in any line, or null if none has that */
internal fun onlyWith(name: String, sdp: String): String? {
    val number = Regex("""a=rtpmap:(\d+) (\S+)/""")
    val about = Regex("""a=(rtpmap|fmtp|rtcp-fb):(\d+) """)
    var isThere = false
    val parts =
        sdp.split("\r\nm=").map { part ->
            val lines = part.split("\r\n")
            val kept = lines.mapNotNull { number.find(it)?.destructured }.filter { (_, codec) -> codec == name }.map { (n) -> n }
            // a line that ended may have nothing any more
            if (!part.startsWith("video") || kept.isEmpty()) return@map part
            isThere = true
            val head = lines[0].split(' ').take(3) + kept
            val rest = lines.drop(1).filter { line -> about.find(line)?.let { it.groupValues[2] in kept } ?: true }
            (listOf(head.joinToString(" ")) + rest).joinToString("\r\n")
        }
    return if (isThere) parts.joinToString("\r\nm=") else null
}

/** [sdp] with its last [count] lines turned down */
internal fun withoutLast(count: Int, sdp: String): String {
    val parts = sdp.split(Regex("(?m)^(?=m=)")).toMutableList()
    for (i in parts.size - count until parts.size) {
        val mid = Regex("a=mid:(\\S+)").find(parts[i])!!.groupValues[1]
        parts[0] = parts[0].replace(Regex("(a=group:BUNDLE.*) $mid\\b"), "$1")
        parts[i] = parts[i].replace(Regex("^(m=\\S+) \\d+"), "$1 0").replace(Regex("(?m)^a=(ssrc|ssrc-group|msid|candidate):.*\r?\n"), "")
    }
    return parts.joinToString("")
}
