// Runs on iOS only, after pulse.js and cryptors.js, and right before covers.js. WebKit has nothing like Chrome's `encodedInsertableStreams`: it sends and plays the frames of a line as they are until they go through a
// script. So this gives connections that encrypt that rule: every line goes through the worker as soon as it exists, whether or not the app has a cryptor for it, and no description takes effect
// before that's sure. The worker lets nothing through without a cryptor. A sender whose worker ended never sent anything either, in 108 tries in iOS 26's simulator.
// what sends or receives through the worker for sure, and what's called once that's known of a line, by its number
const sureEnds = new WeakSet(), waiting = new Map();
isSure = (end) => sureEnds.has(end) && !!end.transform;
// the connections that are held back; why the worker is gone, or null; and how often it was asked for a sign of life since it last said anything
const holding = new Set();
let gone = null, unanswered = 0, isWatched = false;
// ends it by covers.js, unless it's ending already
const endOnce = (pc, e) => { if (holding.delete(pc)) pc.end(e); };
function endAll(reason) {
  gone = 'Encrypting failed: ' + reason;
  holding.forEach((pc) => endOnce(pc, new Error(gone)));
}
// Fails once the worker is gone, which WebKit doesn't say. If the system held the page, its timer can be due before the answer that waits.
function watchSeal() {
  holding.forEach((pc) => { if (pc.signalingState === 'closed') holding.delete(pc); });
  if (isWatched || !holding.size) return;
  isWatched = true;
  setTimeout(() => {
    isWatched = false;
    if (unanswered === 2) return endAll("its worker doesn't answer");
    unanswered++;
    seal.postMessage(['echo', 0, 0]);
    watchSeal();
  }, $PULSE_MS);
}
const hearSeal = seal.onmessage, breakSeal = seal.onerror;
seal.onmessage = (e) => {
  const [type, line, left] = e.data;
  unanswered = 0;
  if (type === 'running') seal.postMessage(['echo', line, 1]);
  else if (type === 'echo') {
    // The worker says that a line runs before WebKit goes on with it. By the first answer after that, the page has told the worker to go on, and by the second, the worker has.
    if (left > 0) return seal.postMessage(['echo', line, left - 1]);
    if (waiting.has(line)) waiting.get(line)();
    waiting.delete(line);
  } else hearSeal(e);
};
seal.onerror = () => {
  breakSeal();
  endAll('its worker did');
};
// The place in the worker of what sends or receives, which cryptors can be given before anything goes through it. Without that, one would have it go through at once.
function placeOf(end) {
  if (!sealedLines.has(end)) sealedLines.set(end, ++sealedCount);
  return sealedLines.get(end);
}
// has what sends or receives go through the worker, and says when that's sure
function guard(end, sends) {
  const line = placeOf(end), sure = new Promise((done) => waiting.set(line, done));
  end.transform = new RTCRtpScriptTransform(seal, [line, sends]);
  return sure.then(() => {
    sureEnds.add(end);
    cryptors.forEach((it) => { if (it.end === end) settleOf(it); });
  });
}
// a line keeps its place in the worker without a cryptor, as another transform would be another moment to get right
const forgetCryptor = dropCryptor;
dropCryptor = (number) => {
  const end = (cryptors.get(number) || {}).end, line = sealedLines.get(end);
  forgetCryptor(number);
  if (line) sealedLines.set(end, line);
};
// the codecs that can be encrypted, and what goes along with them
const canSeal = (it) => /\/(opus|red|telephone-event|vp8|vp9|h264|rtx|ulpfec|flexfec-03)$/i.test(it.mimeType);
// has a line never offer another one, whatever the app prefers
function limitCodecs(t) {
  const set = t.setCodecPreferences.bind(t);
  t.setCodecPreferences = (list) => {
    const left = (list.length ? list : RTCRtpReceiver.getCapabilities(t.receiver.track.kind).codecs).filter(canSeal);
    if (!left.length) throw new Error("None of these codecs can be encrypted");
    set(left);
  };
  t.setCodecPreferences([]);
}
// The other side's lines without the codecs that can't be, as WebKit sends with any in there, whatever this side's own description has (see taller.js). The worker would drop those, and the call
// would stay silent. A line that has nothing else is refused, with its description.
function sealable(part) {
  const head = /^(m=(?:audio|video) (\S+) \S+) ([\d ]+)/.exec(part), names = {}, repeats = {};
  if (!head || (head[2] === '0' && !/^a=bundle-only/m.test(part))) return part;
  part.replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)/gm, (line, number, name) => { names[number] = name; });
  part.replace(/^a=fmtp:(\d+) apt=(\d+)/gm, (line, number, of) => { repeats[number] = of; });
  const stays = (number) => canSeal({ mimeType: '/' + names[number] }) && (!repeats[number] || canSeal({ mimeType: '/' + names[repeats[number]] }));
  const left = head[3].trim().split(' ').filter(stays);
  if (!left.some((number) => /^(opus|vp8|vp9|h264)$/i.test(names[number]))) throw new Error('One of its lines has no codec that can be encrypted');
  return head[1] + ' ' + left.join(' ') + part.slice(head[0].length).replace(/^a=(?:rtpmap|fmtp|rtcp-fb):(\d+) .*\r?\n?/gm, (line, number) => (stays(number) ? line : ''));
}
const fitAll = fits.to;
fits.to = (sdp, seals) => fitAll(seals ? sdp.split(/^(?=m=)/m).map(sealable).join('') : sdp);
// This side's offer [sdp] once an answer turned down its lines [gone], by their mids: WebRTC has none of them any more, so they can only be there as turned down.
const withoutLines = (sdp, gone) => sdp.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((mid) => gone.indexOf(mid) < 0).join(' '))
  .split(/^m=/m).map((part, i) => (i && gone.indexOf(midIn(part)) >= 0 ? part.replace(/^(\S+) \d+/, '$1 0') : part)).join('m=');
// A line of this side in which nothing is received: every direction it has is without that, or the one it would have by itself.
const mute = (part) => {
  const ways = /^a=(?:sendrecv|sendonly|recvonly|inactive)[^\r\n]*/gm, way = (part.match(ways) || ['a=sendrecv']).pop(), less = /^a=sendrecv/.test(way) ? 'a=sendonly' : 'a=inactive';
  if (!/recv/.test(way)) return part;
  return part.search(ways) < 0 ? part + less + '\r\n' : part.replace(ways, less);
};
const isEnded = (t) => t.stopped || t.direction === 'stopped' || t.currentDirection === 'stopped';
const UnguardedConnection = window.RTCPeerConnection;
// Goes below covers.js, whose steps take effect here and which ends the connection: each only does once every line there is goes through the worker for sure, and is only done once those it brought do.
window.RTCPeerConnection = class extends UnguardedConnection {
  constructor(configuration) {
    super(configuration);
    // for a web view that gives back a plain connection to a class of a script
    Object.setPrototypeOf(this, new.target.prototype);
    if (!configuration.encodedInsertableStreams) return;
    if (gone) throw new Error(gone);
    // each sender and receiver, with what's done once it goes through the worker for sure
    this.guarded = new Map();
    // the lines that receive nothing though this side's description says so, by their mid
    this.deaf = new Set();
    // the text of its last offer, and whether that's about to be there again, see provisional
    this.offer = '';
    this.isBetween = false;
    // each candidate the page was told of, as WebKit tells of them all again when it's given an offer a second time
    const told = new Set();
    this.addEventListener('icecandidate', (e) => {
      const it = e.candidate, what = it && it.candidate && [it.sdpMid, it.usernameFragment, it.candidate].join(' ');
      if (what && told.size === told.add(what).size) e.stopImmediatePropagation();
    });
    ['signalingstatechange', 'negotiationneeded'].forEach((type) => this.addEventListener(type, (e) => { if (this.isBetween) e.stopImmediatePropagation(); }));
    holding.add(this);
    unanswered = isWatched ? unanswered : 0;
    watchSeal();
  }
  // A receiver only once its line has a name, as it's in WebRTC then: what WebRTC makes later doesn't get to know what decrypts, but for the sources that are named.
  guardAll() {
    const all = [];
    this.getTransceivers().filter((t) => !isEnded(t)).forEach((t) => {
      if (!this.guarded.has(t.sender)) limitCodecs(t);
      all.push(this.through(t.sender, true));
      if (t.mid === null) placeOf(t.receiver);
      else all.push(this.through(t.receiver, false));
    });
    return Promise.all(all);
  }
  through(end, sends) {
    if (!this.guarded.has(end)) {
      this.guarded.set(end, guard(end, sends));
      setTimeout(() => { if (!isSure(end)) endOnce(this, new Error("Encrypting failed: its worker didn't take a line")); }, $WORKER_MS);
    }
    return this.guarded.get(end);
  }
  // does [set], after which the page can't go back, once every line that's there before and after it goes through the worker for sure
  between(set) {
    return new Promise((done) => done(this.guardAll())).then(set).then(() => new Promise((done) => done(this.guardAll())).catch((e) => {
      // it's there already, which the page can't know
      endOnce(this, e);
      throw e;
    }));
  }
  // for a line that the page made, which it can go on with at once
  begun(it) {
    if (this.guarded) try { this.guardAll(); } catch (e) { endOnce(this, e); }
    return it;
  }
  addTrack(track, stream) { return this.begun(super.addTrack(track, stream)); }
  addTransceiver(what, init) {
    if (this.guarded && mixesSizes && init.sendEncodings && init.sendEncodings.length > 1) {
      const size = (it) => it.scaleResolutionDownBy || 1;
      init.sendEncodings = [init.sendEncodings.reduce((most, it) => (size(it) < size(most) ? it : most))];
      bridge.post(this.number + ' gaveUp\niOS before 17.2 mixes several sizes up when they are encrypted, so only the largest is sent');
    }
    return this.begun(super.addTransceiver(what, init));
  }
  // The app may ask for it or be told of it, with a candidate, while its offer is only half there. It's WebRTC's own text, but with the directions that the app's offer has.
  get localDescription() {
    const it = super.localDescription;
    if (!it || !this.deaf || !this.deaf.size) return it;
    return { type: it.type, sdp: eachLine(it.sdp, (part, mid) => (this.deaf.has(mid) ? part.replace(/^a=sendonly/m, 'a=sendrecv').replace(/^a=inactive/m, 'a=recvonly') : part)) };
  }
  // whether all that comes in the line [mid] goes through the worker for sure right now
  isHeld(mid) {
    const lines = this.getTransceivers().filter((t) => t.mid === mid);
    return lines.length > 0 && lines.every((t) => isSure(t.receiver));
  }
  // Sets a description of this side, in which a line only receives if it's held right now. Whatever one lacks that for, nothing comes in it, such as in one that the app stopped before WebRTC had it.
  setOwn(it) {
    const shut = new Set(), before = this.deaf, sdp = eachLine(it.sdp, (part, mid) => {
      const less = this.isHeld(mid) ? part : mute(part);
      if (less !== part) shut.add(mid);
      return less;
    });
    // until it's set, the page may still see the one before
    this.deaf = new Set(Array.from(before).concat(Array.from(shut)));
    return super.setLocalDescription({ type: it.type, sdp: shut.size ? sdp : it.sdp }).then(() => { this.deaf = shut; }, (e) => {
      this.deaf = before;
      throw e;
    });
  }
  setLocalDescription(it) {
    if (!this.guarded) return super.setLocalDescription(it);
    if (it.type === 'offer') this.offer = it.sdp;
    return this.between(() => this.setOwn(it)).then(() => {
      // What comes in a line is played from its offer on, also before the answer. So a new one receives nothing until it's held, and then the same offer is set once more.
      if (it.type !== 'offer' || !Array.from(this.deaf).some((mid) => this.isHeld(mid))) return;
      return this.setOwn(it).catch((e) => {
        // half of an offer can't stay
        endOnce(this, e);
        throw e;
      });
    });
  }
  get signalingState() {
    const it = super.signalingState;
    return this.isBetween && it === 'stable' ? 'have-local-offer' : it;
  }
  setRemoteDescription(it) {
    const set = () => super.setRemoteDescription(it);
    if (!this.guarded) return set();
    return this.between(it.type === 'pranswer' ? () => this.provisional(it.sdp) : set);
  }
  // WebKit can't go on from a provisional answer, so this one is final, and then the same offer is there again. Nobody else hears of the moment between, in which nothing of the call changes.
  provisional(sdp) {
    const gone = sdp.split(/^m=/m).slice(1).filter((part) => /^\S+ 0 /.test(part) && !/^a=bundle-only/m.test(part)).map(midIn);
    this.isBetween = true;
    return super.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => this.setOwn({ type: 'offer', sdp: withoutLines(this.offer, gone) }).catch((e) => {
      endOnce(this, e);
      throw e;
    })).then(() => { this.isBetween = false; }, (e) => {
      this.isBetween = false;
      throw e;
    });
  }
  close() {
    holding.delete(this);
    super.close();
  }
};
// last, as nothing encrypts without all of this
window.holdsBack = true;
