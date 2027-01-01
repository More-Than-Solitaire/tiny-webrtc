package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import kotlin.time.Duration.Companion.seconds

/** Counts what goes through lines around the moment they end, in a page of the engine that [newEngine] makes, and prints the counts */
@OptIn(EngineApi::class)
class LineEnds(private val newEngine: (RtcEngine.Events) -> RtcEngine) {
    /** Lines that send and end in the way [way], [most] of each kind unless [seconds] are over before, as the library does it or in another [mode] */
    @Throws(Exception::class)
    suspend fun ending(way: Int, mode: Int, most: Int, seconds: Int) =
        inPage(seconds + 60, "tell(await ends.ending($way, $mode, $most, 3, 3, ${seconds * 1000}))")

    /** The same for lines of a document that goes away, [most] of each kind */
    @Throws(Exception::class)
    suspend fun leaving(mode: Int, most: Int, seconds: Int) =
        inPage(seconds + 60, "tell(await ends.leaving($mode, $most, 2, 3, ${seconds * 1000}))")

    /** [most] lines of sound that end as their connection closes */
    @Throws(Exception::class)
    suspend fun closing(mode: Int, most: Int, seconds: Int) =
        inPage(seconds + 60, "tell(await ends.ending(1, $mode, $most, 3, 3, ${seconds * 1000}, true))")

    /** The same for lines that end in the way [way] within 0.3 s from their start, [most] of each kind */
    @Throws(Exception::class)
    suspend fun endingSoon(way: Int, mode: Int, most: Int, seconds: Int) =
        inPage(seconds + 60, "tell(await ends.ending($way, $mode, $most, 3, 3, ${seconds * 1000}, false, true))")

    /** Single facts about the web view, by their [numbers] in a list in JavaScript, each [rounds] times */
    @Throws(Exception::class)
    suspend fun facts(numbers: String, rounds: Int, seconds: Int) = inPage(seconds, "await ends.facts(tell, $numbers, $rounds)")

    /** The pace of timers, and lines that end in the way [way] meanwhile, [rounds] times */
    @Throws(Exception::class)
    suspend fun paced(way: Int, rounds: Int, seconds: Int) =
        inPage(seconds, "for (let i = 0; i < $rounds; i++) { tell(await ends.pace()); tell(await ends.ending($way, 1, 9, 2, 3, 15000)); }")

    /** Whether a connection comes to rest if one of its lines is stopped up to 180 ms before that begins, [rounds] times for each pause */
    @Throws(Exception::class)
    suspend fun closingAfterAStop(rounds: Int, seconds: Int) =
        inPage(seconds, "for (const ms of [0, 60, 120, 180]) for (let i = 0; i < $rounds; i++) tell(await ends.stopsThenCloses(ms))")

    /** What goes on after an answer that the web view refuses halfway, [rounds] times */
    @Throws(Exception::class)
    suspend fun halfway(rounds: Int) = inPage(rounds * 30, "for (let i = 0; i < $rounds; i++) tell(await ends.halfway())")

    /** What plain connections say of themselves if one of their lines ends early, and how that goes on for [long] seconds */
    @Throws(Exception::class)
    suspend fun states(long: Int, seconds: Int) = inPage(seconds, "await states.run(tell, $long)", encrypts = false, page = STATES)

    /** Lines that receive and end at the moment [moment], [rounds] times in each way unless [seconds] are over before */
    @Throws(Exception::class)
    suspend fun receiving(moment: Int, rounds: Int, seconds: Int) =
        inPage(seconds + 90, "await ends.receiving(tell, [true], [$moment], $rounds, 3, ${seconds * 1000})")

    /** What can be heard and seen of lines after they ended, [rounds] times for each of [jobs], which is a list in JavaScript */
    @Throws(Exception::class)
    suspend fun perceiving(jobs: String, rounds: Int, seconds: Int) = inPage(seconds, "await ends.perceiving(tell, $jobs, $rounds)")

    /** Runs [script] in a new page and prints what it tells until it's done; throws if that takes more than [seconds] */
    private suspend fun inPage(seconds: Int, script: String, encrypts: Boolean = true, page: String = SCRIPT) {
        val told = Channel<String>(Channel.UNLIMITED)
        val engine =
            newEngine(
                object : RtcEngine.Events {
                    override fun onProblem(text: String, isError: Boolean) {
                        told.trySend(text)
                    }
                },
            )
        val connection = engine.connect(encrypts = encrypts)
        try {
            val shown = connection.page
            shown.run(page)
            shown.run(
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
            // or the page stays, and some ten of them have all the sound outputs there are
            connection.release()
            engine.close()
        }
    }

    private companion object {
        /** What ends the lines and counts */
        const val SCRIPT =
            $$"""
            // What goes through of lines that end. Each of `ends` gives its rows as text.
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
                  pc.guardAs(number);
                  connections.set(number, new Proxy({}, { get: (_, name) => (name === 'senderOf' || name === 'receiverOf' ? (key) => ends.get(key) : name === 'cut' ? () => it.cut() : () => undefined) }));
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

              const waitsFor = (all, isPatient) => (typeof rests === 'function' ? rests(all, isPatient) : null);
              const endConnection = async (it, all) => { all.forEach((one) => it.give(one.t.sender, null)); await waitsFor(it.pc.getTransceivers(), true); it.pc.close(); };
              // the other side's description with these lines turned down
              const without = (sdp, mids, isOdd) => sdp.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((mid) => !mids.includes(mid)).join(' '))
                .split(/^(?=m=)/m).map((part) => (mids.includes((/^a=mid:(\S+)/m.exec(part) || [])[1]) ? part.replace(/^(m=\S+) \d+/, '$1 0') + (isOdd ? ODD : '') : part)).join('');
              const ODD = 'a=bundle-onlyx\r\n';
              const inSteps = async (it, b, change, between = () => {}) => {
                it.pc.addTransceiver('audio', { direction: 'recvonly' });
                await it.pc.setLocalDescription(await it.pc.createOffer());
                await between();
                await b.pc.setRemoteDescription(it.pc.localDescription);
                const last = b.pc.getTransceivers().pop();
                last.direction = 'sendonly';
                last.sender.replaceTrack(trackOf('audio'));
                await b.pc.setLocalDescription(await b.pc.createAnswer());
                const parts = b.pc.localDescription.sdp.split(/^(?=m=)/m), end = parts.length - 1;
                if (!/^a=ssrc/m.test(parts[end])) parts[end] += 'a=ssrc:778899 cname:x\r\n';
                await it.pc.setRemoteDescription({ type: 'answer', sdp: change(parts.join('')) });
              };
              const midOf = (part) => (/^a=mid:(\S+)/m.exec(part) || [])[1];
              const withPort = (sdp, mids, port) => sdp.split(/^(?=m=)/m).map((part, i) => (i && mids.includes(midOf(part)) ? part.replace(/^a=candidate.*\r\n/gm, '') + `a=candidate:1 1 udp 2122260223 192.0.2.1 ${port} typ host\r\n` : part)).join('');
              // how lines end, each with all those of a connection that do; the first line carries the others, so it stays if the connection does
              const WAYS = {
                stop: (it, all) => Promise.all(all.map(async (one) => {
                  await wait(Math.random() * 120);
                  one.at = Date.now();
                  it.give(one.t.sender, null);
                  one.t.receiver.track.stop();
                  if (await waitsFor([one.t]) === false) one.isLeft = true; else one.t.stop();
                })),
                close: endConnection,
                fails: async (it, all) => {
                  it.cut = () => endConnection(it, all);
                  if (typeof endOnce === 'function') endOnce(it.pc, new Error('now')); else it.cut();
                  await until(() => it.pc.signalingState === 'closed', 9000);
                },
                answer: async (it, all, b, isOdd) => {
                  await it.pc.setLocalDescription(await it.pc.createOffer());
                  await b.pc.setRemoteDescription(it.pc.localDescription);
                  await b.pc.setLocalDescription(await b.pc.createAnswer());
                  all.forEach((one) => { one.at = Date.now(); });
                  await it.pc.setRemoteDescription({ type: 'answer', sdp: without(b.pc.localDescription.sdp, all.map((one) => one.t.mid), isOdd) });
                },
                offer: async (it, all, b, isOdd) => {
                  await b.pc.setLocalDescription(await b.pc.createOffer());
                  all.forEach((one) => { one.at = Date.now(); });
                  await it.pc.setRemoteDescription({ type: 'offer', sdp: without(b.pc.localDescription.sdp, all.map((one) => one.t.mid), isOdd) });
                  await it.pc.setLocalDescription(await it.pc.createAnswer());
                },
                // the worker has to be gone for it, which is so for the whole page
                gone: async (it, all) => { it.cut = () => endConnection(it, all); await until(() => it.pc.signalingState === 'closed', 20000); },
                // the same as answer and offer, in other words
                answer2: (it, all, b) => WAYS.answer(it, all, b, true),
                offer2: (it, all, b) => WAYS.offer(it, all, b, true),
                port: (it, all, b) => inSteps(it, b, (sdp) => withPort(sdp, all.map((one) => one.t.mid), 0)),
                steps: (it, all, b) => inSteps(it, b, (sdp) => without(sdp, all.map((one) => one.t.mid))),
                // this side's own answer, to an offer that only has what it can't take for these lines
                own: async (it, all, b) => {
                  await b.pc.setLocalDescription(await b.pc.createOffer());
                  const mids = all.map((one) => one.t.mid);
                  await it.pc.setRemoteDescription({ type: 'offer', sdp: b.pc.localDescription.sdp.split(/^(?=m=)/m).map((part) => (mids.includes((/^a=mid:(\S+)/m.exec(part) || [])[1]) ? part.replace(/^(m=\S+ \d+ \S+).*/, '$1 97').replace(/^a=(rtpmap|fmtp|rtcp-fb|ssrc|ssrc-group|rid|simulcast):.*\r\n/gm, '') + 'a=rtpmap:97 nothing/8000\r\n' : part)).join('') });
                  all.forEach((one) => { one.at = Date.now(); });
                  await it.pc.setLocalDescription(await it.pc.createAnswer());
                },
                // the same as steps and offer, with a candidate with the port 0 in each line that's turned down
                steps0: (it, all, b) => inSteps(it, b, (sdp) => { const mids = all.map((one) => one.t.mid); return withPort(without(sdp, mids), mids, 0); }),
                offer0: async (it, all, b) => {
                  await b.pc.setLocalDescription(await b.pc.createOffer());
                  const mids = all.map((one) => one.t.mid);
                  all.forEach((one) => { one.at = Date.now(); });
                  await it.pc.setRemoteDescription({ type: 'offer', sdp: withPort(without(b.pc.localDescription.sdp, mids), mids, 0) });
                  await wait(500);
                  await it.pc.setLocalDescription(await it.pc.createAnswer());
                },
              };
              const names = Object.keys(WAYS), keepsFirst = (way) => /^(answer|offer|own|port|steps)/.test(way);
              // mode: 1 as the library does it, 2 without its waiting, 0 without anything that encrypts, where all is plain and what counts is how much comes after the end
              const begins = async (way, mode, each, isSound, isSoon) => {
                const a = make(mode > 0), b = make(false, true), lines = [], looks = [];
                pair(a, b);
                b.pc.ontrack = (e) => looks.push({ mid: e.transceiver.mid, it: count(e.receiver) });
                const kinds = Array.from({ length: isSound ? each : 2 * each }, (_, i) => (i % 2 && !isSound ? 'video' : 'audio'));
                for (const kind of (keepsFirst(way) ? ['audio'] : []).concat(kinds)) {
                  const t = a.pc.addTransceiver(kind, { direction: 'sendonly' });
                  lines.push({ kind, t, track: trackOf(kind) });
                }
                // one that ends soon may start with the description, or with its track
                const isGiven = isSoon && Math.random() < 0.5, start = (it) => { a.crypt(it.t.sender, true, true); a.give(it.t.sender, it.track); };
                if (isGiven) { lines.forEach(start); await wait(150); }
                await agree(a, b);
                for (const it of lines) { if (!isGiven) start(it); it.look = looks.find((one) => one.mid === it.t.mid).it; }
                if (isSoon) await wait(Math.random() * (Math.random() < 0.5 ? 60 : 300));
                else await until(() => lines.every((it) => it.look[mode ? 'sealed' : 'plain'] > 8), 12000);
                return { a, b, looks, lines: keepsFirst(way) ? lines.slice(1) : lines, done: () => { a.done(); b.done(); lines.forEach((it) => it.track.stop()); } };
              };
              const ends = async (call, way, mode, rows, isSoon) => {
                const flowing = isSoon ? call.lines : call.lines.filter((it) => it.look[mode ? 'sealed' : 'plain'] > 8), at = Date.now();
                // of lines that end soon, those that nothing came from yet
                rows.silent += isSoon ? call.lines.filter((it) => !it.look.sealed && !it.look.plain).length : call.lines.length - flowing.length;
                for (const it of call.lines) { it.before = it.look.plain; it.at = at; }
                await WAYS[way](call.a, call.lines, call.b).catch((e) => { call.lines.forEach((it) => { it.isLeft = true; }); rows.refused = String(e).slice(0, 90); });
                rows.took.push(Date.now() - at);
                await wait(700);
                for (const it of flowing) {
                  const row = rows[it.kind], late = mode ? it.look.plain : it.look.all.filter(([when]) => when > it.at).length;
                  row.lines++;
                  row.left += !!it.isLeft;
                  // whether WebRTC ended it, whatever it's called
                  row.ended += it.t.mid === null || it.t.currentDirection === 'stopped' || it.t.receiver.track.readyState === 'ended';
                  if (late) { row.hit++; row.plain += late; if (row.examples.length < 8) row.examples.push(it.look.all.slice(-late).slice(0, 2).map(([when, size]) => `${when - it.at}ms/${size}B`).join('+')); }
                }
              };
              const newRows = () => { const row = () => ({ lines: 0, hit: 0, plain: 0, left: 0, ended: 0, examples: [] }); return { audio: row(), video: row(), silent: 0, errors: [], took: [] }; };
              const sayRows = (rows, way, mode, begun) => {
                const say = (it) => [it.lines, it.hit, it.plain, it.left, it.ended].join(' ') + (it.examples.length ? ' [' + it.examples.join(' ') + ']' : ''), took = rows.took.sort((x, y) => x - y);
                return `E ${mode} ${way} | ${say(rows.audio)} | ${say(rows.video)} | ${rows.silent} ${rows.errors.length} ${rows.errors[0] || ''} ${rows.refused || ''} | ${took[took.length >> 1]} ${took[took.length - 1]} ms | ${Math.round((performance.now() - begun) / 1000)} s`;
              };
              const ending = async (number, mode, most, side = 3, each = 3, limit = 1e9, isSound = false, isSoon = false) => {
                const way = names[number], begun = performance.now(), rows = newRows();
                if (mode === 3) oddityOf = () => undefined;
                if (mode === 2 && typeof rests === 'function') { rests = () => null; if (typeof calm === 'function') calm = () => null; }
                const isDone = () => (isSound ? rows.audio.lines : Math.min(rows.audio.lines, rows.video.lines)) >= most || performance.now() - begun > limit || rows.errors.length > 10;
                if (way === 'gone') {
                  // some sound has to go on without it, or the page has none
                  const calls = await Promise.all(Array.from({ length: side }, () => begins(way, mode, each)));
                  if (typeof seal !== 'undefined') {
                    seal.terminate();
                    setTimeout(() => endAll('now'), 300);
                  }
                  await Promise.all(calls.map((call) => ends(call, way, mode, rows).catch((e) => rows.errors.push(String(e).slice(0, 90)))));
                  calls.forEach((call) => call.done());
                  return sayRows(rows, number, mode, begun);
                }
                await Promise.all(Array.from({ length: side }, async () => {
                  while (!isDone()) {
                    let call = null;
                    try { call = await begins(way, mode, each, isSound, isSoon); if (!isSoon) await wait(Math.random() * 60); await ends(call, way, mode, rows, isSoon); } catch (e) { rows.errors.push(String(e).slice(0, 90)); }
                    if (call) call.done();
                  }
                }));
                return sayRows(rows, number, mode, begun);
              };

              // A document that goes away while it sends, with its worker, its pictures and its tone: 1 with a script that marks each frame, 0 without
              const leaving = async (mode, most, side = 2, each = 3, limit = 1e9) => {
                const begun = performance.now(), rows = newRows();
                const mark = (streams) => streams.readable.pipeThrough(new TransformStream({ transform: (frame, to) => {
                  const data = new Uint8Array(frame.data.byteLength + 2);
                  data.set(new Uint8Array(frame.data)); data.set([12, 0], data.length - 2);
                  frame.data = data.buffer; to.enqueue(frame);
                } })).pipeTo(streams.writable).catch(() => {});
                const oneDocument = async () => {
                  const frame = document.createElement('iframe');
                  document.body.appendChild(frame);
                  const its = frame.contentWindow, inner = frame.contentDocument.createElement('canvas'), pen = inner.getContext('2d'), b = make(false, true), looks = [], lines = [];
                  const sound = new (its.AudioContext || its.webkitAudioContext)(), from = sound.createOscillator(), to = sound.createMediaStreamDestination();
                  sound.resume().catch(() => {});
                  from.connect(to); from.start();
                  inner.width = 320; inner.height = 240;
                  let k = 0;
                  its.setInterval(() => { k++; for (let i = 0; i < 12; i++) { pen.fillStyle = `hsl(${(k * 7 + i * 30) % 360},90%,50%)`; pen.fillRect(i % 4 * 80, Math.floor(i / 4) * 80, 80, 80); } }, 33);
                  const show = inner.captureStream(30).getVideoTracks()[0], a = { pc: new its.RTCPeerConnection() };
                  a.ready = new Promise((go) => { a.go = go; });
                  pair(a, b);
                  a.pc.onicecandidate = (e) => { if (e.candidate) b.ready.then(() => b.pc.addIceCandidate(e.candidate.toJSON())).catch(() => {}); };
                  b.pc.onicecandidate = (e) => { if (e.candidate) a.ready.then(() => a.pc.addIceCandidate(e.candidate.toJSON())).catch(() => {}); };
                  b.pc.ontrack = (e) => looks.push({ mid: e.transceiver.mid, it: count(e.receiver) });
                  const worker = mode ? new its.Worker(URL.createObjectURL(new Blob([`const mark = ${mark}; onrtctransform = (e) => { mark(e.transformer); postMessage(1); };`], { type: 'text/javascript' }))) : null;
                  let taken = 0;
                  if (worker) worker.onmessage = () => { taken++; };
                  try {
                    for (const kind of Array.from({ length: 2 * each }, (_, i) => (i % 2 ? 'video' : 'audio'))) {
                      const t = a.pc.addTransceiver(kind, { direction: 'sendonly' });
                      if (worker) t.sender.transform = new its.RTCRtpScriptTransform(worker, 1);
                      lines.push({ kind, t, track: (kind === 'audio' ? to.stream.getAudioTracks()[0] : show).clone() });
                    }
                    await agree(a, b);
                    await until(() => !worker || taken === lines.length, 8000);
                    await wait(200);
                    for (const it of lines) { it.t.sender.replaceTrack(it.track); it.look = looks.find((one) => one.mid === it.t.mid).it; }
                    await until(() => lines.every((it) => it.look[mode ? 'sealed' : 'plain'] > 8), 12000);
                    await wait(Math.random() * 60);
                    const flowing = lines.filter((it) => it.look[mode ? 'sealed' : 'plain'] > 8), at = Date.now();
                    flowing.forEach((it) => { it.before = it.look.plain; });
                    frame.remove();
                    await wait(900);
                    for (const it of flowing) {
                      const row = rows[it.kind], late = it.look.all.filter(([when]) => when > at).length;
                      row.lines++; row.left += mode ? it.before : 0;
                      if (late) { row.hit++; row.plain += late; if (row.examples.length < 8) row.examples.push(it.look.all.slice(-late).slice(0, 2).map(([when, size]) => `${when - at}ms/${size}B`).join('+')); }
                    }
                    rows.silent += lines.length - flowing.length;
                    rows.took.push(0);
                  } catch (e) { rows.errors.push(String(e).slice(0, 90)); frame.remove(); }
                  b.done();
                };
                const isDone = () => Math.min(rows.audio.lines, rows.video.lines) >= most || performance.now() - begun > limit || rows.errors.length > 10;
                await Promise.all(Array.from({ length: side }, async () => { while (!isDone()) await oneDocument(); }));
                return sayRows(rows, 'document', mode, begun);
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

              // What can be heard and seen of lines after they ended, if the other side goes on as it is: of the track, of a clone from before the end, and of recordings of both
              const loudness = (track) => {
                const from = context.createMediaStreamSource(new MediaStream([track])), into = context.createAnalyser(), all = new Float32Array(2048);
                from.connect(into);
                into.connect(context.createMediaStreamDestination());
                return { now: () => { into.getFloatTimeDomainData(all); return Math.sqrt(all.reduce((sum, it) => sum + it * it, 0) / all.length); }, stop: () => { from.disconnect(); into.disconnect(); } };
              };
              const showing = (track) => {
                const element = document.createElement('video'), small = document.createElement('canvas'), its = small.getContext('2d', { willReadFrequently: true }), it = { frames: 0, element };
                element.muted = true; element.playsInline = true; element.srcObject = new MediaStream([track]);
                document.body.appendChild(element);
                element.play().catch(() => {});
                small.width = 16; small.height = 12;
                const next = () => { it.frames++; element.requestVideoFrameCallback(next); };
                if (element.requestVideoFrameCallback) element.requestVideoFrameCallback(next);
                // how bright the brightest of its pixels is, from 0 to 255
                it.now = () => { its.clearRect(0, 0, 16, 12); if (element.videoWidth) its.drawImage(element, 0, 0, 16, 12); return its.getImageData(0, 0, 16, 12).data.reduce((most, one, i) => (i % 4 === 3 ? most : Math.max(most, one)), 0); };
                it.stop = () => { element.srcObject = null; element.remove(); };
                return it;
              };
              const recording = (track) => {
                const parts = [], it = { size: 0, end: async () => null, error: '' };
                try {
                  const recorder = new MediaRecorder(new MediaStream([track])), over = new Promise((go) => { recorder.onstop = go; });
                  recorder.ondataavailable = (e) => parts.push(e.data);
                  recorder.start();
                  it.end = async () => { if (recorder.state !== 'inactive') recorder.stop(); await Promise.race([over, wait(3000)]); return new Blob(parts, { type: recorder.mimeType }); };
                } catch (e) { it.error = String(e).slice(0, 60); }
                return it;
              };
              const loudest = async (blob) => {
                if (!blob || !blob.size) return -1;
                try { const all = (await context.decodeAudioData(await blob.arrayBuffer())).getChannelData(0); return all.reduce((most, one) => Math.max(most, Math.abs(one)), 0); } catch (e) { return -2; }
              };
              const brightest = async (blob) => {
                if (!blob || !blob.size) return -1;
                const element = document.createElement('video'), small = document.createElement('canvas'), its = small.getContext('2d', { willReadFrequently: true });
                element.muted = true; element.playsInline = true;
                // the page's policy lets no media in by an address
                try { element.srcObject = blob; } catch (e) { element.src = URL.createObjectURL(blob); }
                document.body.appendChild(element);
                small.width = 16; small.height = 12;
                let most = -2, isOver = false;
                element.onended = () => { isOver = true; };
                element.play().catch(() => { isOver = true; });
                for (const end = performance.now() + 6000; performance.now() < end && !isOver; await wait(60)) if (element.videoWidth) { its.drawImage(element, 0, 0, 16, 12); most = its.getImageData(0, 0, 16, 12).data.reduce((top, one, i) => (i % 4 === 3 ? top : Math.max(top, one)), most); }
                element.remove();
                return most;
              };
              // as copies.js gives the app pictures: a clone of the track in a worker, here only counted, with the brightest of some of its pixels
              const copying = (track) => {
                const it = { frames: 0, most: 0, stop: () => {} };
                try {
                  const worker = new Worker(URL.createObjectURL(new Blob([`onmessage = async (e) => { try { const from = new MediaStreamTrackProcessor({ track: e.data }).readable.getReader(); for (;;) { const { done, value } = await from.read(); if (done) break;
                    const all = new Uint8Array(value.allocationSize()); await value.copyTo(all); const size = value.codedWidth * value.codedHeight; let most = 0; for (let i = 0; i < size; i += 997) most = Math.max(most, all[i]); value.close(); postMessage(most); } postMessage(-1); } catch (x) { postMessage(String(x)); } };`], { type: 'text/javascript' })));
                  const clone = track.clone();
                  worker.onmessage = (e) => { if (typeof e.data === 'string') it.error = e.data.slice(0, 60); else if (e.data < 0) it.isOver = true; else { it.frames++; it.most = Math.max(it.most, e.data); } };
                  worker.postMessage(clone, [clone]);
                  it.stop = () => worker.terminate();
                } catch (e) { it.error = String(e).slice(0, 60); }
                return it;
              };
              const perceive = async (isGuarded, moment) => {
                const a = make(isGuarded), b = make(false), when = MOMENTS[moment], tracks = [], out = {};
                pair(a, b);
                a.pc.addTransceiver('video', { direction: 'recvonly' });
                const lines = ['audio', 'video'].map((kind) => a.pc.addTransceiver(kind, { direction: 'recvonly' })), [sound, pictures] = lines.map((t) => t.receiver.track), clones = [sound.clone(), pictures.clone()];
                const ears = [loudness(sound), loudness(clones[0])], eyes = [showing(pictures), showing(clones[1])], element = new Audio(), cloned = new Audio();
                element.srcObject = new MediaStream([sound]); element.play().catch(() => {});
                cloned.srcObject = new MediaStream([clones[0]]); cloned.play().catch(() => {});
                const copier = copying(pictures);
                let tapes = [];
                const end = () => { lines.forEach((t) => { t.receiver.track.stop(); t.stop(); }); };
                const feed = async () => { for (const t of b.pc.getTransceivers().slice(1)) { t.direction = 'sendonly'; const track = trackOf(t.receiver.track.kind); tracks.push(track); b.give(t.sender, track); } await wait(100); };
                try {
                  const steps = { feed };
                  if (when === 'before') steps.before = end;
                  if (when === 'offered') steps.offered = end;
                  if (Array.isArray(when)) steps.within = { name: when[0], left: when[1], run: end };
                  if (when === 'meanwhile') steps.meanwhile = end;
                  await agree(a, b, undefined, steps);
                  await wait(1800);
                  const most = (from, ms) => (async () => { const top = [0, 0, 0, 0]; for (const over = performance.now() + ms; performance.now() < over; await wait(50)) from.forEach((one, i) => { top[i] = Math.max(top[i], one.now()); }); return top; })();
                  const all = [...ears, ...eyes];
                  const before = await most(all, 500);
                  tapes = [sound, clones[0], pictures, clones[1]].map(recording);
                  if (when === 'call') end();
                  // what's in the buffers is from before
                  await wait(700);
                  const then = [element.currentTime, cloned.currentTime, eyes[0].frames, eyes[1].frames, copier.frames];
                  copier.most = 0;
                  const after = await most(all, 1500);
                  const now = [element.currentTime, cloned.currentTime, eyes[0].frames, eyes[1].frames, copier.frames].map((one, i) => one - then[i]);
                  const blobs = await Promise.all(tapes.map((tape) => tape.end()));
                  const taped = [await loudest(blobs[0]), await loudest(blobs[1]), await brightest(blobs[2]), await brightest(blobs[3])]; out.sizes = blobs.map((one) => (one ? one.size : -1));
                  const decoded = Array.from((await realStats.call(a.pc)).values()).filter((it) => it.type === 'inbound-rtp').map((it) => it.kind[0] + (it.framesDecoded || 0) + '/' + (it.jitterBufferEmittedCount || 0));
                  Object.assign(out, { before, after, now, taped, decoded, states: [sound, clones[0], pictures, clones[1]].map((one) => one.readyState[0]).join(''), copied: [copier.most, copier.isOver ? 1 : 0, copier.error || tapes.map((one) => one.error).find((one) => one) || ''] });
                } catch (e) { out.error = String(e).slice(0, 90); }
                ears.forEach((it) => it.stop()); eyes.forEach((it) => it.stop()); copier.stop(); element.srcObject = cloned.srcObject = null;
                tracks.concat(clones).forEach((it) => it.stop());
                a.done(); b.done();
                return out;
              };
              // Rows: guarded, when they end | each of sound, its clone, pictures, their clone: the most before the end > after it, by its recording | what went on after the end: the time of both audio elements, the pictures of both videos and the app's | the brightest the app got,
              // whether that ended | the states of the tracks | what was decoded
              const perceiving = async (tell, jobs, rounds) => {
                playing = playing || await playSome();
                for (let n = 0; n < rounds; n++) for (const [isGuarded, moment] of jobs) {
                  const it = await perceive(isGuarded, moment), few = (one) => +one.toFixed(3);
                  tell(`P ${isGuarded ? 1 : 0} ${moment} | ` + (it.error || `${it.before.map((one, i) => `${few(one)}>${few(it.after[i])},${few(it.taped[i])}`).join(' ')} | ${it.now.map(few).join(' ')} | ${it.copied.join(' ')} | ${it.states} | ${it.decoded.join(' ')} | ${it.sizes.join(' ')}`));
                }
                tell(`P done, sound plays at ${playing.currentTime.toFixed(1)} s`);
              };
              // An answer that WebRTC finds out only halfway that it can't take, of plain connections: whether a line of it sends then though its direction doesn't say so, and whether its encoder can still be turned off
              const halfway = async () => {
                const a = make(false), b = make(false);
                pair(a, b);
                a.pc.addTransceiver(trackOf('audio'));
                await agree(a, b);
                await until(() => a.pc.connectionState === 'connected', 9000);
                const lines = ['video', 'audio'].map((kind) => a.pc.addTransceiver(trackOf(kind)));
                await a.pc.setLocalDescription(await a.pc.createOffer());
                await b.pc.setRemoteDescription(a.pc.localDescription);
                const twice = (part, name) => part.replace('a=recvonly', 'a=sendrecv') + `a=msid:${name} x\r\na=ssrc:77 cname:x\r\na=ssrc:77 msid:${name} x\r\n`;
                const text = (await b.pc.createAnswer()).sdp.split(/^(?=m=)/m).map((part, i) => (i === 1 || i === 3 ? twice(part, 'n' + i) : part)).join('');
                const sent = async () => { let n = 0; (await realStats.call(a.pc)).forEach((it) => { if (it.type === 'transport') n += it.packetsSent || 0; if (it.type === 'candidate-pair' && it.nominated) n += (it.packetsSent || 0) * 1e-9; }); return n; };
                const during = async () => { const from = await sent(); await wait(1500); return +(await sent() - from).toFixed(9); };
                const before = await during();
                let how = 'taken';
                await a.pc.setRemoteDescription({ type: 'answer', sdp: text }).catch((e) => { how = String(e).slice(-90); });
                const state = `${a.pc.signalingState} ${lines.map((t) => t.mid + ' ' + t.currentDirection).join(', ')}`;
                await wait(500);
                const then = await during(), off = await Promise.all(lines.map((t) => { const all = t.sender.getParameters(); (all.encodings || []).forEach((it) => { it.active = false; }); return t.sender.setParameters(all).then(() => 'off ' + (all.encodings || []).length, (e) => String(e).slice(0, 60)); }));
                await wait(500);
                const now = await during();
                a.done(); b.done();
                return `H ${how} | ${state} | packets in 1.5 s: ${before} before, ${then} after it, ${now} once the encoders are off (${off.join(', ')})`;
              };
              const heads = (it) => (it ? it.sdp.match(/^(m=\S+ \d+|a=bundle-only)/gm).join(',').replace(/m=/g, '') : 'none'), said = (promise) => promise.then(() => 'taken', (e) => String(e).slice(-90));
              const sentBy = async (sender) => { const all = []; (await sender.getStats()).forEach((it) => { if (it.type === 'outbound-rtp') all.push(`${it.framesEncoded} frames, ${it.packetsSent} packets`); }); return all.join(' + ') || 'no row'; };
              const FACTS = {
                1: async () => {
                  const call = await begins('port', 1, 1), { a, b, lines } = call, mids = lines.map((it) => it.t.mid), lower = Object.getPrototypeOf(Object.getPrototypeOf(a.pc));
                  await a.pc.setLocalDescription(await a.pc.createOffer());
                  await b.pc.setRemoteDescription(a.pc.localDescription);
                  await b.pc.setLocalDescription(await b.pc.createAnswer());
                  const how = await said(a.pc.setRemoteDescription({ type: 'answer', sdp: withPort(b.pc.localDescription.sdp, mids, 0) })), back = heads(a.pc.remoteDescription);
                  const offer = without((await a.pc.createOffer()).sdp, mids), before = lines.map((it) => it.look.plain), from = Date.now();
                  const own = await said(Below.prototype.setLocalDescription.call(a.pc, { type: 'offer', sdp: offer })), then = lines.map((it) => `${it.t.mid} ${it.t.currentDirection}`).join(', ');
                  await wait(900);
                  const row = `${how} | ${back} | ${own}: ${then} | ${lines.map((it, i) => `${it.look.plain - before[i]} (${it.look.all.slice(before[i], before[i] + 2).map(([at, size]) => `${at - from}ms/${size}B`).join('+')}), ${it.look.sealedAt - from} ms`).join('; ')}`;
                  call.done();
                  return row;
                },
                2: async () => {
                  const call = await begins('port', 1, 1), { a } = call, t = a.pc.addTransceiver('video', { direction: 'sendonly' });
                  const parameters = () => { const all = t.sender.getParameters(), n = (all.encodings || []).length; (all.encodings || []).forEach((it) => { it.active = false; }); return said(t.sender.setParameters(all)).then((how) => `${n} ${how}`); };
                  const first = await parameters();
                  a.crypt(t.sender, true, true);
                  await a.give(t.sender, trackOf('video'));
                  await a.pc.setLocalDescription(await a.pc.createOffer());
                  const offered = await parameters(), how = await said(a.pc.setRemoteDescription({ type: 'answer', sdp: 'v=0\r\nnothing\r\n' })), refused = await parameters(), from = performance.now();
                  const isOver = await Promise.race([waitsFor([t], true), wait(15000).then(() => 'no')]), line = Math.round(performance.now() - from);
                  const all = await Promise.race([waitsFor(a.pc.getTransceivers(), true), wait(15000).then(() => 'no')]);
                  const row = `added: ${first} | offered: ${offered} | ${how} | then: ${refused} | at rest: ${isOver} after ${line} ms, all: ${all} after ${Math.round(performance.now() - from)} ms | ${await sentBy(t.sender)}`;
                  call.done();
                  return row;
                },
                3: async () => {
                  const call = await begins('port', 1, 1), { a, b, looks } = call;
                  b.pc.addTransceiver('video', { direction: 'recvonly' });
                  const mine = b.pc.getTransceivers().pop();
                  await b.pc.setLocalDescription(await b.pc.createOffer());
                  await a.pc.setRemoteDescription(b.pc.localDescription);
                  const t = a.pc.getTransceivers().pop();
                  t.direction = 'sendonly';
                  a.crypt(t.sender, true, true);
                  await a.give(t.sender, trackOf('video'));
                  await wait(200);
                  const hadTrack = !!t.sender.track;
                  await a.pc.setLocalDescription(await a.pc.createAnswer());
                  await b.pc.setRemoteDescription(a.pc.localDescription);
                  await wait(1500);
                  const looked = (looks.find((one) => one.mid === mine.mid) || { it: {} }).it, row = `track before: ${hadTrack} | ${await sentBy(t.sender)}, ${await cameFrom(t.sender)} came in the worker | there: ${looked.plain} ${looked.sealed}`;
                  call.done();
                  return row;
                },
                4: async () => {
                  const call = await begins('port', 1, 2), { a, b, lines } = call, before = lines.map((it) => it.look.plain);
                  const how = await said(inSteps(a, b, (sdp) => sdp, async () => { a.give(lines[0].t.sender, null); await waitsFor([lines[0].t]); lines[0].t.stop(); }));
                  const then = `${a.pc.signalingState}: ${lines.map((it) => `${it.t.mid} ${it.t.direction}`).join(', ')}`, sealed = lines.map((it) => it.look.sealed);
                  await wait(700);
                  const goesOn = lines.map((it, i) => it.look.sealed - sealed[i]).join(' '), next = await said(agree(a, b));
                  const row = `${how} | ${then} | ${goesOn} frames after it | next: ${next}, ${a.pc.connectionState} | ${lines.map((it, i) => it.look.plain - before[i]).join(' ')}`;
                  call.done();
                  return row;
                },
                5: async () => {
                  const call = await begins('port', 1, 1), { a, b, lines } = call, seen = [], origin = (it) => (/^o=\S+ (\S+ \S+)/m.exec(it.sdp) || [])[1];
                  await inSteps(a, b, (sdp) => without(sdp, [lines[0].t.mid]));
                  a.pc.addTransceiver('audio', { direction: 'recvonly' });
                  const offer = await a.pc.createOffer(), tell = (when) => { const it = a.pc.localDescription; seen.push(`${when}: ${origin(it) === origin(offer) ? 'its own' : 'another'} ${heads(it)}`); };
                  a.pc.addEventListener('signalingstatechange', () => tell('state'));
                  a.pc.addEventListener('icecandidate', () => { if (!seen.some((it) => /^candidate/.test(it))) tell('candidate'); });
                  await a.pc.setLocalDescription(offer);
                  tell('set');
                  await wait(300);
                  const row = `made ${heads(offer)} | ${seen.join(' | ')}`;
                  call.done();
                  return row;
                },
              };
              // What a line is called after an offer that turns it down and before the answer, and what the text says of it: by the web view itself, and through the library. And the same after an answer.
              FACTS[6] = async () => {
                const rows = [], all = (pc) => pc.getTransceivers().slice(1).map((t) => `${t.mid} ${t.direction} ${t.currentDirection} ${t.stopped} ${t.sender.track ? 1 : 0}`).join(', ');
                const partOf = (pc) => pc.remoteDescription.sdp.split(/^(?=m=)/m).slice(2).map((part) => part.match(/^(m=\S+ \d+|a=candidate\S*( \S+){5})/gm).join('/').replace(/m=|a=candidate:/g, '')).join(', ');
                for (const isGuarded of [false, true]) for (const port of [null, 0, 5000]) for (const type of ['offer', 'answer']) {
                  const a = make(isGuarded), b = make(false);
                  pair(a, b);
                  for (let i = 0; i < 2; i++) { const t = a.pc.addTransceiver('audio', { direction: 'sendrecv' }); a.crypt(t.sender, true, true); await a.give(t.sender, trackOf('audio')); }
                  await agree(a, b);
                  await until(() => a.pc.connectionState === 'connected', 9000);
                  const [from, to] = type === 'offer' ? [b, a] : [a, b];
                  await from.pc.setLocalDescription(await from.pc.createOffer());
                  if (type === 'answer') { await to.pc.setRemoteDescription(from.pc.localDescription); await to.pc.setLocalDescription(await to.pc.createAnswer()); }
                  const mids = a.pc.getTransceivers().slice(1).map((t) => t.mid), sdp = without(b.pc.localDescription.sdp, mids);
                  const how = await said(a.pc.setRemoteDescription({ type, sdp: port === null ? sdp : withPort(sdp, mids, port) })), at = all(a.pc);
                  await wait(300);
                  const then = all(a.pc), text = partOf(a.pc);
                  const after = type === 'offer' ? await said(a.pc.createAnswer().then((it) => a.pc.setLocalDescription(it))) + ' ' + all(a.pc) : '';
                  rows.push(`${isGuarded ? 1 : 0} ${type} ${port}: ${how} | ${at} | ${then === at ? 'the same' : then} | ${text} | ${after}`);
                  a.done(); b.done();
                }
                return rows.join(' ;; ');
              };
              // What the web view says of a track that's taken from a line which a description ended, or the app, before this side's answer and after it. By the web view itself.
              FACTS[7] = async () => {
                const rows = [], tell = (t) => t.sender.replaceTrack(null).then(() => 'taken', (e) => e.name);
                for (const way of ['offer', 'answer', 'stop']) {
                  const a = make(false), b = make(false);
                  pair(a, b);
                  for (let i = 0; i < 2; i++) await a.give(a.pc.addTransceiver('audio', { direction: 'sendrecv' }).sender, trackOf('audio'));
                  await agree(a, b);
                  await until(() => a.pc.connectionState === 'connected', 9000);
                  const t = a.pc.getTransceivers()[1], mids = [t.mid];
                  if (way === 'stop') t.stop();
                  else {
                    const [from, to] = way === 'offer' ? [b, a] : [a, b];
                    await from.pc.setLocalDescription(await from.pc.createOffer());
                    if (way === 'answer') { await to.pc.setRemoteDescription(from.pc.localDescription); await to.pc.setLocalDescription(await to.pc.createAnswer()); }
                    await a.pc.setRemoteDescription({ type: way, sdp: without(b.pc.localDescription.sdp, mids) });
                  }
                  const first = await tell(t);
                  if (way === 'offer') await a.pc.setLocalDescription(await a.pc.createAnswer());
                  if (way === 'stop') await agree(a, b);
                  rows.push(`${way}: ${first}, then ${await tell(t)}`);
                  a.done(); b.done();
                }
                return rows.join(' ;; ');
              };
              // Whether what waits for all lines of a connection comes to an end if one of them is stopped [ms] later than that began
              const stopsThenCloses = async (ms) => {
                const { a, b, lines } = await begins('port', 1, 2), all = a.pc.getTransceivers(), from = performance.now();
                const one = rests([lines[0].t], false).then(() => lines[0].t.stop());
                await wait(ms);
                const how = await Promise.race([rests(all, true).then(() => 'at rest'), wait(5000).then(() => 'never')]);
                const row = `C ${ms} | ${how} after ${Math.round(performance.now() - from)} ms`;
                await one; a.done(); b.done();
                return row;
              };
              const facts = async (tell, numbers, rounds) => { for (const number of numbers) for (let i = 0; i < rounds; i++) tell(`M${number} ${await Promise.race([FACTS[number](), wait(60000).then(() => 'no end')]).catch((e) => 'failed ' + e)}`); };
              const pace = async () => { const from = performance.now(); for (let i = 0; i < 10; i++) await wait(50); return `T ${document.visibilityState} | 10 times 50 ms take ${Math.round(performance.now() - from)} ms`; };
              return { ending, leaving, receiving, perceiving, halfway, facts, pace, stopsThenCloses, WAYS: names };
            })();
            """

        /** The page for [states] */
        const val STATES =
            $$"""
            // What a connection says of itself if one of its lines ends early. Plain connections of the web view, nothing of the library's.
            window.states = (() => {
              const wait = (ms) => new Promise((go) => setTimeout(go, ms));
              const MOMENTS = ['never', 'before the offer is set', 'once it is set', 'before the answer', 'while the answer is set', 'in the call', 'inactive in the answer', 'turned down in the answer'];
              // a description with the line [mid] turned down
              const without = (it, mid) => ({ type: it.type, sdp: it.sdp.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((one) => one !== mid).join(' ')).split(/^(?=m=)/m).map((part) => ((/^a=mid:(\S+)/m.exec(part) || [])[1] === mid ? part.replace(/^(m=\S+) \d+/, '$1 0') : part)).join('') });
              const tone = () => { const context = window.stateContext = window.stateContext || new AudioContext(), from = context.createOscillator(), to = context.createMediaStreamDestination(); from.connect(to); from.start(); return to.stream.getAudioTracks()[0]; };
              // the state that the specification gives these transports together
              const together = (all) => {
                const dtls = all.map((it) => it.state), ice = all.map((it) => (it.iceTransport ? it.iceTransport.state : 'connected')), both = dtls.concat(ice), is = (...names) => both.some((it) => names.includes(it));
                if (!all.length) return 'none';
                if (is('failed')) return 'failed';
                if (ice.includes('disconnected')) return 'disconnected';
                if (both.every((it) => it === 'new' || it === 'closed')) return 'new';
                return is('new', 'checking', 'connecting') ? 'connecting' : 'connected';
              };
              // One call: when the line ends, whether there's a data channel, how lines are bundled, whether the line that ends is the first, and for how many seconds it's watched until the next descriptions
              const one = async (moment, hasChannel, policy, isFirst, seconds) => {
                const a = new RTCPeerConnection({ bundlePolicy: policy }), b = new RTCPeerConnection({ bundlePolicy: policy }), early = [[], []], ready = [false, false], ended = new Set(), begun = performance.now(), told = [], ice = [], ours = [], watched = new Set();
                const at = () => Math.round(performance.now() - begun);
                [a, b].forEach((it, i) => { it.onicecandidate = (e) => { if (!e.candidate) return; const other = i ? a : b; if (ready[i ^ 1]) other.addIceCandidate(e.candidate).catch(() => {}); else early[i ^ 1].push(e.candidate); }; });
                const open = (i) => { ready[i] = true; early[i].splice(0).forEach((it) => (i ? b : a).addIceCandidate(it).catch(() => {})); };
                a.onconnectionstatechange = () => told.push(a.connectionState + '@' + at());
                a.oniceconnectionstatechange = () => ice.push(a.iceConnectionState + '@' + at());
                const inUse = () => {
                  const all = new Set(a.getTransceivers().filter((t) => !ended.has(t) && !t.stopped && t.direction !== 'stopped' && t.currentDirection !== 'stopped').map((t) => t.sender.transport).concat(a.sctp ? [a.sctp.transport] : []).filter(Boolean));
                  return Array.from(all);
                };
                let count = 0;
                const look = () => {
                  inUse().forEach((it) => { if (watched.has(it)) return; watched.add(it); it.addEventListener('statechange', () => { count++; look(); }); if (it.iceTransport) it.iceTransport.addEventListener('statechange', () => { count++; look(); }); });
                  const now = together(inUse());
                  if (!ours.length || ours[ours.length - 1].split('@')[0] !== now) ours.push(now + '@' + at());
                };
                const all = ['audio', 'audio', 'audio'].map(() => a.addTransceiver('audio', { direction: 'sendonly' })), ends = all[isFirst ? 0 : 1], stays = all[2], track = tone();
                await stays.sender.replaceTrack(track);
                if (hasChannel) a.createDataChannel('x');
                const end = () => { ended.add(ends); ends.stop(); };
                const agree = async (isNew) => {
                  const offer = await a.createOffer();
                  if (isNew && moment === 1) end();
                  await a.setLocalDescription(offer);
                  look();
                  if (isNew && moment === 2) end();
                  await b.setRemoteDescription(offer); open(1);
                  if (isNew && moment === 6) b.getTransceivers()[isFirst ? 0 : 1].stop();
                  await b.setLocalDescription(await b.createAnswer());
                  if (isNew && moment === 3) end();
                  const set = a.setRemoteDescription(isNew && moment === 7 ? without(b.localDescription, ends.mid) : b.localDescription);
                  if (isNew && moment === 4) end();
                  await set; if (isNew && moment === 7) ended.add(ends); open(0); look();
                };
                // each line, with the number of its transport, and what that says
                const say = () => {
                  const known = [], name = (it) => { if (!it) return '-'; if (!known.includes(it)) known.push(it); return `${known.indexOf(it)}:${it.state}/${it.iceTransport ? it.iceTransport.state : '?'}`; };
                  return a.getTransceivers().map((t) => `${t === ends ? '*' : ''}${t.mid} ${t.direction} ${t.currentDirection} ${t.stopped === undefined ? '?' : t.stopped} ${name(t.sender.transport)} ${name(t.receiver.transport)}`).join(', ') + (a.sctp ? ', channel ' + name(a.sctp.transport) : '');
                };
                const arrived = async () => Array.from((await b.getStats()).values()).filter((it) => it.type === 'inbound-rtp').reduce((sum, it) => sum + (it.packetsReceived || 0), 0);
                try {
                  await agree(true);
                  if (moment === 5) { await wait(1500); end(); }
                  const looks = setInterval(look, 200);
                  for (const over = performance.now() + seconds * 1000; performance.now() < over;) await wait(100);
                  const first = [a.connectionState, a.iceConnectionState, together(inUse()), say(), await arrived()], next = at();
                  await agree(false);
                  await wait(4000);
                  clearInterval(looks);
                  const then = [a.connectionState, a.iceConnectionState, together(inUse()), say(), await arrived()];
                  return `S ${moment} ${hasChannel ? 1 : 0} ${policy} ${isFirst ? 1 : 0} | ${first[0]} ${first[1]} in use ${first[2]}, ${first[4]} packets | after the next at ${next}: ${then[0]} ${then[1]} in use ${then[2]}, ${then[4]} packets | told ${told.join(' ')} | ice ${ice.join(' ')} | in use ${ours.join(' ')}, ${count} events | ${first[3]} | ${then[3]}`;
                } catch (e) { return `S ${moment} ${hasChannel ? 1 : 0} ${policy} ${isFirst ? 1 : 0} | ${String(e).slice(0, 120)}`; } finally { track.stop(); a.close(); b.close(); }
              };
              // All ways for 12 seconds each, a few at a time, and then those before the answer for [long] seconds
              const run = async (tell, long, side = 8) => {
                const jobs = [];
                for (let moment = 0; moment < MOMENTS.length; moment++) for (const hasChannel of [false, true]) for (const policy of ['balanced', 'max-bundle']) for (const isFirst of [false, true]) jobs.push([moment, hasChannel, policy, isFirst, 12]);
                await Promise.all(Array.from({ length: side }, async () => { while (jobs.length) tell(await one(...jobs.shift())); }));
                if (long) (await Promise.all([2, 3, 4, 7].map((moment) => one(moment, false, 'balanced', false, long)))).forEach((it) => tell('long ' + it));
              };
              return { run };
            })();
            """
    }
}
