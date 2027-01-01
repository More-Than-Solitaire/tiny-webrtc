package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import kotlin.time.Duration.Companion.seconds

/** Counts what goes through lines around the moment they end, in a page of the engine that [newEngine] makes, and prints the counts */
@OptIn(EngineApi::class)
class LineEnds(private val newEngine: (RtcEngine.Events) -> RtcEngine) {
    /** Lines that send and end in the way [way], [most] of each kind unless [seconds] are over before, with what the library does or [without][isHeld] */
    @Throws(Exception::class)
    suspend fun sending(way: Int, isHeld: Boolean, most: Int, seconds: Int) {
        val isClose = way > 4
        // a page can only make some 500 connections
        repeat(2) {
            inPage(
                seconds / 2 + 60,
                "tell(await ends.sending(ends.WAYS[$way], $isHeld, ${most / 2}, ${if (isClose) 4 else 2}, 3, ${seconds * 500}))",
            )
        }
    }

    /** Lines that receive and end at the moment [moment], [rounds] times in each way unless [seconds] are over before; also [without the library][isAlsoAlone] */
    @Throws(Exception::class)
    suspend fun receiving(moment: Int, rounds: Int, isAlsoAlone: Boolean, seconds: Int) = inPage(
        seconds + 60,
        "await ends.receiving(tell, ${if (isAlsoAlone) "[true, false]" else "[true]"}, [$moment], $rounds, 3, ${seconds * 1000})",
    )

    /** Runs [script] in a new page and prints what it tells until it's done; throws if that takes more than [seconds] */
    private suspend fun inPage(seconds: Int, script: String) {
        val told = Channel<String>(Channel.UNLIMITED)
        val engine =
            newEngine(
                object : RtcEngine.Events {
                    override fun onProblem(text: String, isError: Boolean) {
                        told.trySend(text)
                    }
                },
            )
        try {
            val page = engine.connect(encrypts = true).page
            page.run(SCRIPT)
            page.run(
                "(async () => { const tell = (it) => tellFactory('limitRefused', it); try { $script; } catch (e) { tell('failed ' + e); } tell('over'); })()",
            )
            withTimeoutOrNull(seconds.seconds) {
                for (it in told) {
                    val text = it.substringAfter("weren't limited: ")
                    if (text == "over") break
                    println("Counted: $text")
                }
            } ?: error("It took too long")
        } finally {
            engine.close()
        }
    }

    private companion object {
        /** What ends the lines and counts */
        const val SCRIPT =
            $$"""
            window.ends = (() => {
              const Below = typeof UnguardedConnection !== 'undefined' ? UnguardedConnection : PlainConnection;
              const hasStreams = 'createEncodedStreams' in RTCRtpReceiver.prototype && /Chrome/.test(navigator.userAgent);
              const wait = (ms) => new Promise((go) => setTimeout(go, ms));
              const until = async (is, ms) => { for (const end = performance.now() + ms; performance.now() < end; await wait(20)) if (is()) return true; return false; };
              const canvas = document.createElement('canvas'), pen = canvas.getContext('2d');
              canvas.width = 320; canvas.height = 240;
              const all = RTCRtpTransceiver.prototype, prefer = all.setCodecPreferences, isVp8 = (it) => /vp8/i.test(it.mimeType);
              if (prefer) all.setCodecPreferences = function (list) { prefer.call(this, list.filter(isVp8).concat(list.filter((it) => !isVp8(it)))); };
              let n = 0;
              setInterval(() => { for (let i = 0; i < 12; i++) { pen.fillStyle = `hsl(${(n * 7 + i * 30) % 360},90%,50%)`; pen.fillRect(i % 4 * 80, Math.floor(i / 4) * 80, 80, 80); } n++; }, 33);
              const picture = canvas.captureStream(30).getVideoTracks()[0];
              const context = new (window.AudioContext || window.webkitAudioContext)(), tone = context.createOscillator(), out = context.createMediaStreamDestination();
              context.resume().catch(() => {});
              tone.frequency.value = 440; tone.connect(out); tone.start();
              const trackOf = (kind) => (kind === 'audio' ? out.stream.getAudioTracks()[0] : picture).clone();
              // one that encrypts ends with 12 and the number of its key, which is 0 here
              const look = (id, streams, tell) => streams.readable.pipeThrough(new TransformStream({ transform: (frame, to) => {
                const data = new Uint8Array(frame.data), size = data.length;
                if (size) tell([id, data[size - 2] === 12 && data[size - 1] === 0 ? 1 : 0, size, Date.now()]);
                to.enqueue(frame);
              } })).pipeTo(streams.writable).catch(() => {});
              const seen = new Map();
              const take = ([id, isSealed, size, at]) => { const it = seen.get(id); if (!it) return; if (isSealed) { it.sealed++; it.sealedAt = at; } else { it.plain++; it.all.push([at, size]); } };
              let eye = null;
              if (!hasStreams) {
                eye = new Worker(URL.createObjectURL(new Blob(['const look = ' + look + '; onrtctransform = (e) => look(e.transformer.options, e.transformer, (it) => postMessage(it));'], { type: 'text/javascript' })));
                eye.onmessage = (e) => take(e.data);
              }
              let ids = 0;
              const count = (receiver) => {
                const id = ++ids, it = { plain: 0, sealed: 0, sealedAt: 0, all: [] };
                seen.set(id, it);
                if (hasStreams) look(id, receiver.createEncodedStreams(), take); else receiver.transform = new RTCRtpScriptTransform(eye, id);
                return it;
              };
              const rules = () => ({ salt: new Uint8Array(16), window: 0, tolerance: -1, trailer: [], drops: false });
              let numbers = 5000, crypts = 5000;
              // a connection of the library's, or one below all that it does
              const make = (isGuarded, counts) => {
                const number = ++numbers, ends = new Map(), pc = isGuarded ? new RTCPeerConnection({ encodedInsertableStreams: true }) : new Below(counts && hasStreams ? { encodedInsertableStreams: true } : {});
                const it = { pc, number, isGuarded, mine: [], ready: null };
                it.ready = new Promise((go) => { it.go = go; });
                pc.onicecandidate = (e) => { if (e.candidate && it.other) it.other.ready.then(() => it.other.pc.addIceCandidate(e.candidate)).catch(() => {}); };
                if (isGuarded) {
                  sealed.add(number);
                  connections.set(number, new Proxy({}, { get: (_, name) => (name === 'senderOf' || name === 'receiverOf' ? (key) => ends.get(key) : () => undefined) }));
                }
                it.crypt = (end, sends, key) => {
                  if (!isGuarded) return;
                  const name = ends.size + 1, crypt = ++crypts;
                  ends.set(name, end);
                  addCryptor(crypt, number, name, sends, rules());
                  if (key) setCryptorKey(crypt, 0, 'c29tZXRoaW5n');
                  turnCryptor(crypt, true);
                  it.mine.push(crypt);
                };
                it.give = (sender, track) => (isGuarded ? gives(sender, track, number) : sender.replaceTrack(track)).catch(() => {});
                it.done = () => { try { pc.close(); } catch (e) { /* it's closed */ } it.mine.forEach((one) => dropCryptor(one)); connections.delete(number); };
                return it;
              };
              const pair = (a, b) => { a.other = b; b.other = a; };
              const agree = async (a, b, told = (sdp) => sdp, steps = {}) => {
                const offer = await a.pc.createOffer();
                if (steps.before) steps.before();
                if (steps.within) a.pc.onceDone = steps.within;
                await a.pc.setLocalDescription(offer);
                if (steps.offered) steps.offered();
                await b.pc.setRemoteDescription(offer);
                b.go();
                if (steps.feed) await steps.feed(offer);
                const answer = await b.pc.createAnswer();
                await b.pc.setLocalDescription(answer);
                const set = a.pc.setRemoteDescription({ type: 'answer', sdp: told(answer.sdp) });
                if (steps.meanwhile) steps.meanwhile();
                await set;
                a.go();
              };
              // right after one of the web view's own calls, whichever step of the library's that was
              const own = Below.prototype, realStats = own.getStats;
              ['setLocalDescription', 'setRemoteDescription'].forEach((name) => {
                const real = own[name];
                own[name] = function (...all) {
                  return real.apply(this, all).then((it) => {
                    const then = this.onceDone;
                    if (then && then.name === name && --then.left === 0) { this.onceDone = null; then.run(); }
                    return it;
                  });
                };
              });

              // how a sending line ends: as the library does it for the app, and only the web view's own call
              const WAYS = {
                'stop, as the library does': (it, t) => { it.give(t.sender, null); t.receiver.track.stop(); t.stop(); },
                'stop alone': (it, t) => t.stop(),
                removeTrack: (it, t) => { it.pc.removeTrack(t.sender); it.give(t.sender, null); },
                'replaceTrack(null)': (it, t) => it.give(t.sender, null),
                'the track ends': (it, t, track) => track.stop(),
                'close, as the library does': (it, t, track, all) => { all.forEach((one) => it.give(one.t.sender, null)); it.pc.close(); },
                'close alone': (it) => it.pc.close(),
              };
              const isClose = (way) => /^close/.test(way);
              const oneBatch = async (way, isGuarded, rows, each) => {
                const a = make(isGuarded), b = make(false, true), lines = [], looks = [];
                pair(a, b);
                b.pc.ontrack = (e) => looks.push({ mid: e.transceiver.mid, it: count(e.receiver) });
                for (const kind of Array.from({ length: 2 * each }, (_, i) => (i % 2 ? 'video' : 'audio'))) {
                  const t = a.pc.addTransceiver(kind, { direction: 'sendonly' });
                  lines.push({ kind, t, track: trackOf(kind) });
                }
                try {
                  await agree(a, b);
                  for (const it of lines) { a.crypt(it.t.sender, true, true); a.give(it.t.sender, it.track); it.look = looks.find((one) => one.mid === it.t.mid).it; }
                  await until(() => lines.every((it) => it.look[isGuarded ? 'sealed' : 'plain'] > 8), 12000);
                  await wait(Math.random() * 60);
                  const flowing = lines.filter((it) => it.look[isGuarded ? 'sealed' : 'plain'] > 8);
                  const end = (it) => { it.before = it.look.plain; it.sealedBefore = it.look.sealed; it.at = Date.now(); };
                  if (isClose(way)) { lines.forEach(end); WAYS[way](a, null, null, lines); } else for (const it of lines) { end(it); WAYS[way](a, it.t, it.track); await wait(Math.random() * 40); }
                  await wait(400);
                  for (const it of flowing) {
                    const row = rows[it.kind];
                    row.lines++;
                    row.sealedLater += it.look.sealed - it.sealedBefore;
                    if (isGuarded) row.early += it.before;
                    const late = it.look.plain - it.before;
                    if (late) { row.hit++; row.plain += late; if (row.examples.length < 8) row.examples.push(it.look.all.slice(-late).slice(0, 2).map(([at, size]) => `${at - it.at}ms/${size}B`).join('+')); }
                  }
                  rows.silent += lines.length - flowing.length;
                } catch (e) { rows.errors.push(String(e).slice(0, 90)); }
                a.done(); b.done();
                lines.forEach((it) => it.track.stop());
              };
              const sending = async (way, isGuarded, most, side = 4, each = 3, limit = 1e9) => {
                const begun = performance.now();
                const row = () => ({ lines: 0, hit: 0, plain: 0, early: 0, sealedLater: 0, examples: [] }), rows = { audio: row(), video: row(), silent: 0, errors: [] };
                let rounds = 0;
                // a close ends all lines at once, so it's the closes that count there
                const isDone = () => (isClose(way) ? rounds >= most : Math.min(rows.audio.lines, rows.video.lines) >= most) || performance.now() - begun > limit || rounds > most * 2 || rows.errors.length > 20;
                await Promise.all(Array.from({ length: side }, async () => { while (!isDone()) { rounds++; await oneBatch(way, isGuarded, rows, isClose(way) ? 1 : each); } }));
                const say = (it) => [it.lines, it.hit, it.plain, it.early, it.sealedLater].join(' ') + (it.examples.length ? ' [' + it.examples.join(' ') + ']' : '');
                return `S ${isGuarded ? 1 : 0} ${Object.keys(WAYS).indexOf(way)} | ${say(rows.audio)} | ${say(rows.video)} | ${rows.silent} ${rows.errors.length} ${rows.errors[0] || ''} | ${Math.round((performance.now() - begun) / 1000)} s`;
              };

              // something has to play, or the web view takes no sound out of its buffers
              let playing = null;
              const playSome = async () => {
                const a = make(false), b = make(false), element = new Audio();
                pair(a, b);
                b.pc.ontrack = (e) => { element.srcObject = new MediaStream([e.track]); element.play().catch(() => {}); };
                a.pc.addTransceiver(trackOf('audio'), { direction: 'sendonly' });
                await agree(a, b);
                await until(() => element.currentTime > 0.3, 8000);
                return element;
              };
              const FIELDS = ['packetsReceived', 'jitterBufferEmittedCount', 'totalSamplesReceived', 'concealedSamples', 'silentConcealedSamples', 'totalAudioEnergy', 'framesReceived', 'framesDecoded'];
              // when the lines end: in the app's own code, or right after that call of the web view's, which is the library's second and third step; 7 is never
              const MOMENTS = ['before', ['setLocalDescription', 1], 'offered', 'meanwhile', 'call', ['setRemoteDescription', 1], ['setLocalDescription', 3], 'never'];
              // what the other side sends: 0 as it is, 1 what there's no key for, 2 nothing
              const receive = async (isGuarded, kind, moment, isAgreed, isOther) => {
                const a = make(isGuarded), b = make(kind === 1), most = new Map(), when = MOMENTS[moment];
                pair(a, b);
                let atEnd = null, atNext = null, isOver = false, hasEnded = false;
                const gather = async () => {
                  const all = await realStats.call(a.pc);
                  all.forEach((it) => {
                    // the first line stays, and has nothing in it
                    if (it.type !== 'inbound-rtp') return;
                    const name = `${it.kind} ${it.ssrc}`, now = most.get(name) || { kind: it.kind };
                    FIELDS.forEach((one) => { now[one] = Math.max(now[one] || 0, it[one] || 0); });
                    most.set(name, now);
                  });
                };
                const sum = (kind) => FIELDS.map((one) => Array.from(most.values()).filter((it) => it.kind === kind).reduce((all, it) => all + (it[one] || 0), 0));
                const both = () => [sum('audio'), sum('video')], tracks = [];
                try {
                  a.pc.addTransceiver('video', { direction: 'recvonly' });
                  const lines = ['audio', 'video'].map((kind) => a.pc.addTransceiver(kind, { direction: 'recvonly' }));
                  const end = () => { hasEnded = true; lines.forEach((t) => { t.receiver.track.stop(); t.stop(); }); atEnd = both(); };
                  const feed = async () => {
                    for (const t of b.pc.getTransceivers().slice(1)) {
                      t.direction = 'sendonly';
                      const track = kind === 2 ? null : trackOf(t.receiver.track.kind);
                      if (track) tracks.push(track);
                      b.crypt(t.sender, true, true);
                      b.give(t.sender, track);
                    }
                    await wait(100);
                  };
                  const steps = { feed };
                  if (when === 'before') steps.before = end;
                  if (Array.isArray(when)) steps.within = { name: when[0], left: when[1], run: end };
                  if (when === 'offered') steps.offered = end;
                  if (when === 'meanwhile') steps.meanwhile = end;
                  const gathers = (async () => { while (!isOver) { await gather().catch(() => {}); await wait(25); } })();
                  const number = (it, i) => +it % 1e9 + 7 + i;
                  const others = (sdp) => (!isOther ? sdp : sdp.split(/^(?=m=)/m).map((part, i) => part.replace(/^a=ssrc:(\d+)/gm, (_, it) => 'a=ssrc:' + number(it, i))
                    .replace(/^a=ssrc-group:(\S+) ([\d ]+)/gm, (_, type, list) => `a=ssrc-group:${type} ${list.trim().split(' ').map((it) => number(it, i)).join(' ')}`)).join(''));
                  await agree(a, b, others, steps);
                  if (isGuarded && !hasEnded) lines.forEach((t) => a.crypt(t.receiver, false, false));
                  if (when === 'call') { await until(() => sum('audio')[0] > 30 || kind === 2 && a.pc.connectionState === 'connected', 8000); await wait(600); await gather(); end(); }
                  await wait(isAgreed ? 2000 : 5000);
                  await gather();
                  atNext = both();
                  if (isAgreed) { await agree(a, b); await wait(2000); await gather(); }
                  isOver = true;
                  await gathers;
                } catch (e) { isOver = true; a.done(); b.done(); tracks.forEach((it) => it.stop()); return { error: String(e).slice(0, 120) }; }
                tracks.forEach((it) => it.stop());
                const state = a.pc.connectionState, all = both();
                a.done(); b.done();
                return { state, hasEnded, atEnd, atNext, all };
              };
              const round = (it) => it.map((one) => (Number.isInteger(one) ? one : +one.toFixed(4)));
              // Rows: guarded, what's sent, when, agreed again, other names | how many, connected, ended, with samples, with samples that came from a packet, with samples that weren't made up, with pictures
              // | the sums of sound, of pictures | those of a few rounds with samples: by the end of the lines, by the next descriptions, and in all
              const receiving = async (tell, sides = [true, false], moments = [0, 1, 2, 3, 4, 5, 6, 7], rounds = 1, side = 4, limit = 1e9) => {
                playing = playing || await playSome();
                const jobs = [], rows = new Map(), begun = performance.now();
                for (let n = 0; n < rounds; n++) for (const moment of moments) for (const isAgreed of [true, false]) for (const isOther of [false, true]) for (const isGuarded of sides) for (const kind of [0, 1, 2]) {
                  // the library's own steps
                  if (isGuarded || (moment !== 5 && moment !== 6)) jobs.push([isGuarded, kind, moment, isAgreed, isOther]);
                }
                await Promise.all(Array.from({ length: side }, async () => {
                  while (jobs.length && performance.now() - begun < limit) {
                    const job = jobs.shift(), name = job.map(Number).join(' '), it = await receive(...job);
                    if (!rows.has(name)) rows.set(name, { n: 0, connected: 0, ended: 0, any: 0, emitted: 0, real: 0, seen: 0, sound: FIELDS.map(() => 0), pictures: FIELDS.map(() => 0), few: [], errors: [] });
                    const row = rows.get(name);
                    row.n++;
                    if (it.error) { row.errors.push(it.error); continue; }
                    const [sound, pictures] = it.all;
                    row.connected += it.state === 'connected'; row.ended += it.hasEnded; row.any += sound[2] > 0; row.emitted += sound[1] > 0; row.real += sound[2] > sound[3]; row.seen += pictures[7] > 0;
                    sound.forEach((one, i) => { row.sound[i] += one; });
                    pictures.forEach((one, i) => { row.pictures[i] += one; });
                    if ((sound[2] > 0 || pictures[7] > 0) && row.few.length < 3) row.few.push([it.atEnd ? round(it.atEnd[0].slice(0, 6)).join(',') + ';' + it.atEnd[1][7] : '-', round(it.atNext[0].slice(0, 6)).join(',') + ';' + it.atNext[1][7], round(sound.slice(0, 6)).join(',') + ';' + pictures[7]].join(' > '));
                  }
                }));
                Array.from(rows.keys()).sort().forEach((name) => {
                  const it = rows.get(name);
                  tell(`R ${name} | ${[it.n, it.connected, it.ended, it.any, it.emitted, it.real, it.seen].join(' ')} | ${round(it.sound.slice(0, 6)).join(' ')} | ${[it.pictures[0], it.pictures[6], it.pictures[7]].join(' ')} | ${it.few.join(' / ')}${it.errors.length ? ' | ' + it.errors.length + ' ' + it.errors[0] : ''}`);
                });
                tell(`R done, ${jobs.length} left, sound plays at ${playing.currentTime.toFixed(1)} s, ${Math.round((performance.now() - begun) / 1000)} s`);
              };
              return { sending, receiving, WAYS: Object.keys(WAYS) };
            })();
            """
    }
}
