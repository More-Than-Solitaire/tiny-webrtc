// Goes after cryptor.js and the scripts for media in the pages of connections that encrypt it. What this can't encrypt isn't sent, and what it can't
// decrypt isn't played, whatever goes wrong.
let worker = null, started = false;
// The tracks that wait for the first key, by what sends them, or null once there's one. A phone whose first pictures were dropped instead never
// sent any more.
let kept = new Map();
// The lines whose frames go through the worker, by the names they have there; and what sends or receives in them in web views that don't have
// the standard's way yet
const guarded = new Map(), piped = new WeakSet();
const isGuarded = (end) => !!end.transform || piped.has(end);
const nameOf = (line) => Array.from(guarded.keys()).find((it) => guarded.get(it) === line);
// LiveKit's format has nothing for AV1
if (setups.video) without = /h265|av1/i;
extras.connecting.push((configuration) => {
  // Where the web view knows this, it sends and plays nothing of a line that isn't guarded. Safari doesn't, and has nothing like it.
  configuration.encodedInsertableStreams = true;
  if (!window.isSecureContext || !window.crypto || !crypto.subtle || !(window.RTCRtpScriptTransform || (window.RTCRtpSender && RTCRtpSender.prototype.createEncodedStreams))) {
    throw new Error("This web view can't encrypt audio and video");
  }
  // one step after another, as a key takes a while to make
  const code = 'const it = (' + cryptor + ')((...all) => postMessage(all)); let last = Promise.resolve();'
    + 'onmessage = (e) => { last = last.then(() => it[e.data[0]](...e.data.slice(1))).catch((x) => postMessage(["failed", "", String(x)])); };'
    + 'onrtctransform = (e) => it.run(e.transformer.options[0], e.transformer.options[1], e.transformer); postMessage(["started"]);';
  worker = new Worker(URL.createObjectURL(new Blob([code], { type: 'text/javascript' })));
  worker.onmessage = (e) => heard(e.data[0], e.data[1], e.data[2]);
  worker.onerror = () => heard('failed', '', 'its worker did');
  later($WORKER_MS).then(() => { if (!started && !ending) heard('failed', '', "its worker didn't start"); });
});
extras.offering.push(guardLines);
extras.answering.push(guardLines);
// the numbers of the codecs, for web views whose frames don't say the name
extras.answered.push(() => {
  const all = {};
  [pc.remoteDescription, pc.localDescription].forEach((it) => {
    ((it && it.sdp) || '').replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)/gm, (_, number, name) => { all[number] = name; });
  });
  worker.postMessage(['codecs', all]);
});
extras.closing.push(() => worker.terminate());
// hears the worker
function heard(what, name, detail) {
  if (what === 'started') started = true;
  else if (what === 'ready') {
    const all = kept;
    kept = null;
    if (all) all.forEach((track, sender) => sender.replaceTrack(track).catch(() => {}));
  } else if (what === 'decrypted') {
    const it = [].concat(tracks.audio || [], tracks.video || []).find((track) => track.line === guarded.get(name));
    if (it) post('decrypted', it.key + ' ' + detail);
  } else if (what === 'failed') fail('Encrypting failed: ' + detail);
  // A line that can't go on sending, which nobody would see otherwise. One that just ended can say so before the web view does, during a step.
  else steps.then(() => { if (!guarded.get(name).stopped && !ending) fail('Encrypting failed: ' + detail); });
}
// has everything that's sent and received in each line go through the worker, before any of it is
function guardLines() {
  pc.getTransceivers().forEach((line) => {
    if (line.stopped || nameOf(line)) return;
    const name = String(guarded.size + 1);
    guard(line.sender, name, true);
    guard(line.receiver, name, false);
    guarded.set(name, line);
  });
}
function guard(end, name, encrypts) {
  if (window.RTCRtpScriptTransform) {
    end.transform = new RTCRtpScriptTransform(worker, [name, encrypts]);
    return;
  }
  const streams = end.createEncodedStreams();
  worker.postMessage(['run', name, encrypts, { readable: streams.readable, writable: streams.writable }], [streams.readable, streams.writable]);
  piped.add(end);
}
// Every track this page sends goes this way, so that no script has to think of it
const setTrack = window.RTCRtpSender && RTCRtpSender.prototype.replaceTrack;
if (setTrack) {
  RTCRtpSender.prototype.replaceTrack = function (track) {
    if (track && !isGuarded(this)) return Promise.reject(new Error("It wouldn't be encrypted"));
    if (!kept) return setTrack.call(this, track);
    if (track) kept.set(this, track); else kept.delete(this);
    return Promise.resolve();
  };
}
Object.keys(players).forEach((kind) => {
  const start = players[kind].start;
  players[kind].start = (it, isReused) => {
    if (!isGuarded(it.line.receiver)) return fail("What the other side sends wouldn't be decrypted");
    // the line can have had somebody else's track before
    worker.postMessage(['forget', nameOf(it.line)]);
    start(it, isReused);
  };
});
// Makes [secret], in base64, the key [index], in place of the one before it, and encrypts with it from then on if [isUsed]. Nothing of it stays here.
function setKey(index, secret, isUsed) {
  const bytes = decode(secret);
  worker.postMessage(['key', index, bytes, isUsed], [bytes.buffer]);
}
function removeKey(index) {
  worker.postMessage(['remove', index]);
}
