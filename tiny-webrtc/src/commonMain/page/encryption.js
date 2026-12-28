// Goes after cryptor.js and the scripts for media in the pages of connections that encrypt it. What this can't encrypt isn't sent, and what it can't
// decrypt isn't played, whatever goes wrong.
let worker = null;
// The tracks that wait for the first key or for the worker to have their line, by what sends them, and whether there's a key. A phone whose first
// pictures were dropped instead never sent any more.
const kept = new Map();
let hasKey = false;
// the lines whose frames go through the worker, by the names they have there
const guarded = new Map();
const nameOf = (line) => Array.from(guarded.keys()).find((it) => guarded.get(it) === line);
// What sends or receives through the worker for sure, what's called once that's known of others, and a promise of it for each. That a transform is set isn't enough: in
// Safari, frames go out as they are until it got to the worker, back to the page and to the worker again.
const sure = new WeakSet(), confirmed = new Map(), taking = new Map();
const isGuarded = (end) => sure.has(end) && (!window.RTCRtpScriptTransform || !!end.transform);
// LiveKit's format has nothing for AV1, and leaves a byte readable that's sound itself in others than Opus, which RED only repeats
if (setups.video) without = /h265|av1/i;
if (players.audio) setups.audio = (line) => prefer(line, 'audio', (type) => /^audio\/(opus|red)$/i.test(type));
extras.connecting.push((configuration) => {
  // Where the web view knows this, it sends and plays nothing of a line that isn't guarded. Safari doesn't, and has nothing like it.
  configuration.encodedInsertableStreams = true;
  // Chrome 91 takes frames to a worker too, but loses those that come back, without a word. 109 is the first one that was tried and doesn't.
  if (!window.isSecureContext || !window.crypto || !crypto.subtle || !(window.RTCRtpScriptTransform || (chromium >= 109 && RTCRtpSender.prototype.createEncodedStreams))) {
    throw new Error("This web view can't encrypt audio and video");
  }
  // one step after another, as a key takes a while to make
  const code = 'const it = (' + cryptor + ')((...all) => postMessage(all)); let last = Promise.resolve();'
    + 'onmessage = (e) => { last = last.then(() => it[e.data[0]](...e.data.slice(1))).catch((x) => postMessage(["failed", "", String(x)])); };'
    + 'onrtctransform = (e) => it.run(...e.transformer.options, e.transformer);';
  worker = new Worker(URL.createObjectURL(new Blob([code], { type: 'text/javascript' })));
  worker.onmessage = (e) => heard(e.data[0], e.data[1], e.data[2]);
  worker.onerror = () => heard('failed', '', 'its worker did');
  watch();
});
extras.offering.push(guardLines);
// The lines of which every source goes through the worker. If a line's sources are named when it starts to receive, WebRTC only has those go through, and plays
// any other one a server sends in it as it is. If they aren't, it's all of them, also once some are named. So the web view doesn't get to see those of a line
// the first time. Later, that would interrupt it.
const covered = new WeakSet();
// whether it gets to see them all the same
let showsSources = false;
const uncovered = prepare;
prepare = (text) => {
  const sdp = uncovered(text);
  if (showsSources) return sdp;
  const known = pc.getTransceivers().filter((line) => !line.stopped && covered.has(line)).map((line) => line.mid);
  return sdp.split(/^m=/m).map((part, i) => {
    const isKnown = i === 0 || known.indexOf((/^a=mid:([^\r\n]*)/m.exec(part) || [])[1]) >= 0;
    return isKnown ? part : part.replace(/^a=ssrc(-group)?:.*\r?\n?/gm, '');
  }).join('m=');
};
// What the connection [to] made of the other side's description, for each line for sound or pictures: its mid, whether the other side sends in it, and whether
// a source is named. This is WebRTC's own text: a server can write one that WebRTC reads in another way than a script. What the server chose is in there as
// it was, also what a script takes for the end of a line, so it's only taken apart where WebRTC does.
function readBack(to) {
  const parts = [];
  to.remoteDescription.sdp.split('\r\n').forEach((text) => {
    if (text.indexOf('m=') === 0) parts.push({ isMedia: /^m=(audio|video) /.test(text), mid: null, sends: true, isNamed: false, isOff: isOff(text.slice(2)) });
    const part = parts[parts.length - 1];
    if (!part) return;
    if (text.indexOf('a=mid:') === 0) part.mid = text.slice(6);
    if (text === 'a=recvonly' || text === 'a=inactive') part.sends = false;
    if (text.indexOf('a=ssrc') === 0) part.isNamed = true;
    if (text === 'a=bundle-only') part.isOff = false;
  });
  // one that ended can still name them
  return parts.filter((part) => part.isMedia && !part.isOff);
}
const lineOf = (part) => pc.getTransceivers().find((line) => !line.stopped && line.mid === part.mid);
// refuses what the connection [to] took if a line in it has only some of its sources go through the worker
function examine(to) {
  const bad = readBack(to).find((part) => part.sends && part.isNamed && !covered.has(lineOf(part)));
  if (bad) throw new Error("It names the sources of the line " + bad.mid + " in a way that would let others be played without being decrypted");
}
const cover = () => readBack(pc).forEach((part) => {
  const line = lineOf(part);
  if (line && part.sends && !part.isNamed && isGuarded(line.receiver)) covered.add(line);
});
// what no honest side writes, and what a script and WebRTC take apart in different ways
extras.checking.push((sdp) => {
  if (/\r(?!\n)|[\u2028\u2029]/.test(sdp)) return 'It has odd line breaks';
  if (sdp.split(/^m=/m).some((part) => (part.match(/^a=mid:/gm) || []).length > 1)) return 'One of its lines has several names';
});
// before the connection gets to see it, which goes on as it was then
judge = (trial, offer) => trial.setRemoteDescription({ type: 'offer', sdp: prepare(offer) }).then(() => examine(trial));
// An offer then goes to the web view again with its sources, as some servers only tell the voices of several people apart by their sources. An answer can't, but it's only
// about this side's own lines, one for each kind.
extras.answering.push(() => {
  showsSources = true;
  const all = prepare(theirs);
  showsSources = false;
  const isChanged = prepare(theirs) !== all;
  examine(pc);
  return guardLines().then(() => {
    cover();
    return isChanged ? pc.setRemoteDescription({ type: 'offer', sdp: all }).then(() => examine(pc)) : null;
  });
});
extras.answered.push(() => {
  // an answer can't be taken back any more
  try { examine(pc); } catch (e) { return fail(e); }
  cover();
});
// the numbers of the codecs that both sides agreed on, for web views whose frames don't say the name
extras.answered.push(() => {
  const all = [];
  guarded.forEach((line) => {
    if (!line.stopped) [line.sender, line.receiver].forEach((end) => end.getParameters().codecs.forEach((it) => all.push([it.payloadType, it.mimeType.replace(/^\w+\//, '')])));
  });
  worker.postMessage(['codecs', all]);
});
let letGo;
const closing = new Promise((done) => { letGo = done; });
extras.closing.push(() => {
  if (worker) worker.terminate();
  // what waits for it mustn't go on recording
  letGo();
});
// the tracks of which the last frame could be decrypted
const readable = new Set();
if (players.audio) comesThrough = (key) => readable.has(key);
// how often the worker was asked for a sign of life since it last said anything
let unanswered = 0;
// Fails once the worker is gone, which not every web view says. If the system held the page, its timer can be due before the answer that waits.
function watch() {
  later($PULSE_MS).then(() => {
    if (ending) return;
    if (unanswered === 2) return heard('failed', '', "its worker doesn't answer");
    unanswered++;
    worker.postMessage(['echo', '', 0]);
    watch();
  });
}
// hears the worker
function heard(what, name, detail) {
  unanswered = 0;
  if (what === 'running') worker.postMessage(['echo', name, 1]);
  else if (what === 'echo') {
    // The worker says that a line runs before Safari goes on with it. By the first answer after that, the page has told the worker to go on, and by
    // the second, the worker has.
    if (detail > 0) worker.postMessage(['echo', name, detail - 1]); else if (confirmed.has(name)) confirmed.get(name)();
  } else if (what === 'ready') {
    if (detail) hasKey = true;
    if (hasKey) kept.forEach((track, sender) => { if (sure.has(sender)) sender.replaceTrack(track).catch(() => {}); });
    // the connection's first key is no step
    if (name) post('accepted', '', name);
  // about a track, and the app knows whether it still has that one
  } else if (what === 'decrypted') {
    if (detail === undefined) readable.delete(name);
    else {
      readable.add(name);
      if (players.audio) sounding.begin();
    }
    post('decrypted', name + ' ' + (detail === undefined ? '' : detail));
  } else if (what === 'failed') fail('Encrypting failed: ' + detail);
  // A line that can't go on sending, which nobody would see otherwise. One that just ended can say so before the web view does, during a step.
  else steps.then(() => { if (!guarded.get(name).stopped && !ending) fail('Encrypting failed: ' + detail); });
}
// Has everything that's sent and received in each line go through the worker, and says when that's sure. No offer or answer goes out before, and
// without one, WebRTC neither sends nor receives in a new line.
function guardLines() {
  return Promise.all(pc.getTransceivers().filter((line) => !line.stopped && !nameOf(line)).map((line) => {
    const name = String(guarded.size + 1);
    try {
      const both = [guard(line.sender, name, true), guard(line.receiver, name, false)];
      guarded.set(name, line);
      return Promise.all(both);
    } catch (e) {
      // it can't be tried again, as half of it may be done, so nothing goes on after this
      heard('failed', '', e);
      return new Promise(() => {});
    }
  }));
}
function guard(end, name, encrypts) {
  const both = name + (encrypts ? ' sends' : ' receives');
  if (window.RTCRtpScriptTransform) end.transform = new RTCRtpScriptTransform(worker, [name, encrypts, both]);
  else {
    const streams = end.createEncodedStreams();
    worker.postMessage(['run', name, encrypts, both, { readable: streams.readable, writable: streams.writable }], [streams.readable, streams.writable]);
  }
  later($WORKER_MS).then(() => { if (!sure.has(end) && !ending) heard('failed', '', "its worker didn't take a line"); });
  taking.set(end, new Promise((done) => {
    confirmed.set(both, () => {
      sure.add(end);
      done();
    });
  }));
  return taking.get(end);
}
// Every track this page sends goes this way, so that no script has to think of it. One for a line that the worker doesn't have yet waits for that, as an
// app can start to send at any time, and one without a key counts as sent.
const setTrack = window.RTCRtpSender && RTCRtpSender.prototype.replaceTrack;
if (setTrack) {
  RTCRtpSender.prototype.replaceTrack = function (track) {
    kept.delete(this);
    if (!track) return setTrack.call(this, null);
    if (!taking.has(this) || (sure.has(this) && !isGuarded(this))) return Promise.reject(new Error("It wouldn't be encrypted"));
    if (isGuarded(this) && hasKey) return setTrack.call(this, track);
    kept.set(this, track);
    if (sure.has(this)) return Promise.resolve();
    // unless another one took its place
    return Promise.race([taking.get(this), closing]).then(() => (sure.has(this) && kept.get(this) === track ? this.replaceTrack(track) : null));
  };
}
Object.keys(players).forEach((kind) => {
  const start = players[kind].start;
  players[kind].start = (it, isReused) => {
    if (!isGuarded(it.line.receiver)) return fail("What the other side sends wouldn't be decrypted");
    // the line can have had somebody else's track before, of which there may still be news
    worker.postMessage(['follow', nameOf(it.line), it.key]);
    start(it, isReused);
  };
});
// Makes [secret], in base64, the key [index], in place of the one before it, and encrypts with it if [isUsed]. As the step [number], or 0 for none,
// it's done once that's so. Nothing of it stays here.
function setKey(number, index, secret, isUsed) {
  const bytes = decode(secret);
  worker.postMessage(['key', number, index, bytes, isUsed], [bytes.buffer]);
}
function removeKey(number, index) {
  worker.postMessage(['remove', number, index]);
}
