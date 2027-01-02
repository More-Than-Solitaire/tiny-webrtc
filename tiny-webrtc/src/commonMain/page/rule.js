// Runs on iOS only, after pulse.js and cryptors.js, and right before covers.js. WebKit has nothing like Chrome's `encodedInsertableStreams`: it sends and plays the frames of a line as they are until they go through a
// script. So this gives connections that encrypt that rule: every line goes through the worker as soon as it exists, whether or not the app has a cryptor for it, and no description takes effect
// before that's sure. The worker lets nothing through without a cryptor. A sender whose worker ended never sent anything either, in 108 tries in iOS 26's simulator.
// what sends or receives through the worker for sure, and what's called once that's known of a line, by its number
const sureEnds = new WeakSet(), waiting = new Map();
isSure = (end) => sureEnds.has(end) && !!end.transform && !atRest.has(end);
// the senders that are brought to an end, which get nothing to send any more, each with those of its encodings that were on, who waits for it and whether nothing is on its way from it any more, and what's called
// with the number of frames that came in the worker so far, by the line
const atRest = new WeakMap(), counting = new Map();
// the connection and the line of each sender
const owners = new WeakMap();
// The lines that ended. In iOS 26, WebKit calls one that the app stopped only inactive, as if it could receive again, and then takes a transform for it that nothing goes through.
const endedLines = new WeakSet(), itsLine = RTCRtpTransceiver.prototype, wayOf = Object.getOwnPropertyDescriptor(itsLine, 'direction'), endLine = itsLine.stop;
itsLine.stop = function () {
  endedLines.add(this);
  return endLine.call(this);
};
Object.defineProperty(itsLine, 'direction', { configurable: true, enumerable: true, get() { return endedLines.has(this) ? 'stopped' : wayOf.get.call(this); }, set: wayOf.set });
// the connections that are held back; why the worker is gone, or null; how often it was asked for a sign of life since it last said anything; and how many ends wait for what it says, also of connections that failed already
const holding = new Set();
let gone = null, unanswered = 0, isWatched = false, calming = 0;
// ends it by covers.js, unless it's ending already
const endOnce = (pc, e) => { if (holding.delete(pc)) pc.end(e); };
// Marks a refusal that rule.js made before anything of the description reached WebRTC, so covers.js knows no line was lost and may wake again. WebKit's own refusals carry no mark, so a forgotten one errs on the safe side: the connection gives up.
const markBefore = (e) => { e.isBefore = true; return e; };
function endAll(reason) {
  gone = 'Encrypting failed: ' + reason;
  holding.forEach((pc) => endOnce(pc, new Error(gone)));
}
// Fails once the worker is gone, which WebKit doesn't say. If the system held the page, its timer can be due before the answer that waits.
function watchSeal() {
  holding.forEach((pc) => { if (pc.signalingState === 'closed') holding.delete(pc); });
  if (gone || isWatched || !(holding.size || calming)) return;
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
  } else if (type === 'came') {
    (counting.get(line) || []).forEach((done) => done(left));
    counting.delete(line);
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
// how many frames came in the worker from this sender so far, or -1 if it doesn't say; 0 once it's gone, as nothing comes back from there either
const cameFrom = (sender) => new Promise((done) => {
  const line = sealedLines.get(sender);
  if (gone) return done(0);
  counting.set(line, (counting.get(line) || []).concat(done));
  seal.postMessage(['count', line]);
  setTimeout(() => done(-1), 1000);
});
// The lines that were there when WebRTC refused an answer. It can have done a part of it by then, and has a line send that way, of which neither the line nor the stats say anything.
const halfSet = new WeakSet();
// Whether nothing can have come from a sender, as no description had its line send so far, and none that could is on its way. That no frame came doesn't say so: its first one may be in the encoder.
const isUnused = (sender) => { const [pc, t] = owners.get(sender) || []; return !!t && !t.currentDirection && !pc.setting && !halfSet.has(t); };
// Takes its track from a sender and turns its encoder off, and gives what it brought out and sent so far, '' if it's unused, or 'on' if that's nothing but it can't be turned off. WebRTC doesn't hand on what an
// encoder brings out after that. Fails once [who] doesn't wait for it any more, as it could take the track from a line that goes on.
const turnOff = (sender, who) => {
  const stillWaits = () => { if (!atRest.has(sender) || !atRest.get(sender).who.has(who)) throw new Error('Nobody waits for it'); };
  let isOver = false;
  stillWaits();
  return sender.replaceTrack(null).catch((e) => {
    // Something else that waited has ended the line or the connection meanwhile, and nothing can be told to it any more. WebKit may have another name for that if a description ended the line, or if the app closed the connection: a look every 50 ms would go on for good, so a closed owner counts as over here too.
    const [pc, t] = owners.get(sender) || [];
    if (e.name !== 'InvalidStateError' && !isEnded(t || {}) && !(pc && pc.signalingState === 'closed')) throw e;
    isOver = true;
  }).then(() => {
    stillWaits();
    if (isOver) return true;
    const all = sender.getParameters(), isOn = (all.encodings || []).filter((one) => one.active !== false), it = atRest.get(sender);
    it.wereOn = it.wereOn.concat(isOn.map((one) => all.encodings.indexOf(one)));
    isOn.forEach((one) => { one.active = false; });
    // some can't be told anything before the other side answered
    return isOn.length ? sender.setParameters(all).then(() => true, () => false) : true;
  }).then((isOff) => Promise.all([cameFrom(sender), isOver ? [] : sender.getStats()]).then(([came, stats]) => {
    let sum = came;
    if (came < 0) throw new Error("The worker doesn't answer");
    stats.forEach((it) => { if (it.type === 'outbound-rtp') sum += (it.framesEncoded || 0) + (it.packetsSent || 0); });
    if (isUnused(sender) && !sum) return '';
    if (!isOff && sum) throw new Error('It may still send');
    return isOff ? sum : 'on';
  }));
};
// When a line or its connection ends, WebKit first takes its frames off their way through the worker, and only then has the encoder stop. What that brings out in between goes out as it is: in iOS 26's simulator up to 0.4 s later, in
// one of seven lines. So nothing may come from a sender any more before that: it's at rest once four looks in a row, 50 ms apart, find no frame in the worker and nothing that was encoded or sent. After 3 s it isn't, unless [isPatient].
// One whose encoder can't be turned off has to bring out nothing for 1 s, as its first frame may still be on its way. What can't be brought to rest must not end. [who] tells this one from others that wait for the same.
function calm(all, isPatient, who) {
  const senders = all.filter((t) => !isEnded(t) && sealedLines.has(t.sender)).map((t) => t.sender), until = performance.now() + 3000;
  if (!senders.length) return null;
  senders.forEach((sender) => {
    if (!atRest.has(sender)) atRest.set(sender, { wereOn: [], who: new Set() });
    atRest.get(sender).who.add(who);
  });
  const over = (isOver) => {
    calming--;
    if (isOver) senders.forEach((sender) => { if (atRest.has(sender)) atRest.get(sender).isStill = true; });
    return isOver;
  };
  calming++;
  unanswered = isWatched ? unanswered : 0;
  watchSeal();
  const look = (before, times, since) => new Promise((done) => done(Promise.all(senders.map((sender) => turnOff(sender, who))))).then(String, () => null).then((now) => {
    const isSame = now !== null && now === before, same = isSame ? times + 1 : 0, from = isSame ? since : performance.now();
    // those that are unused need no second look
    if (/^,*$/.test(now) || (same > 2 && (!/on/.test(now) || performance.now() - from > 1000))) return true;
    return !isPatient && performance.now() > until ? false : new Promise((done) => setTimeout(done, 50)).then(() => look(now, same, from));
  });
  // WebKit may not answer at all
  return (isPatient ? look(null, 0, 0) : Promise.race([look(null, 0, 0), new Promise((done) => setTimeout(() => done(false), 4000))])).then(over);
}
// who waits for the lines that the app stopped, each of which can stay and be used again
const stopper = {};
rests = (all, isPatient) => calm(all, isPatient, isPatient ? {} : stopper);
// lets a line that stayed have tracks again, whose encodings are the caller's to turn on
goesOn = (t) => {
  const it = atRest.get(t.sender);
  if (it && it.who.delete(stopper) && !it.who.size) atRest.delete(t.sender);
};
// has these lines send again what the app wants, as they go on, but for those that something other than [who] still waits for
const wake = (all, who) => all.forEach((t) => {
  const it = atRest.get(t.sender);
  if (!it || !it.who.delete(who) || it.who.size) return;
  atRest.delete(t.sender);
  if (isEnded(t)) return;
  const now = t.sender.getParameters();
  (now.encodings || []).forEach((one, i) => { if (it.wereOn.indexOf(i) >= 0) one.active = true; });
  t.sender.setParameters(now).catch(() => {}).then(() => settleSender(t.sender)).catch(() => {});
});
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
// keptIn comes from covers.js, the layer that encrypts, which is always in the page with this script, right after it, and so is there by the time anything here calls keptIn.
// The other question, for WebRTC's own text: the mids of the lines that are surely turned down in it, as one that goes on can look as if it were too, and the other way round, see readAll.
const offIn = (sdp) => {
  const all = readAll(sdp), on = new Set(all.filter((one) => !one.isOff).map((one) => one.mid));
  return new Set(all.map((one) => one.mid).filter((mid) => !on.has(mid)));
};
// This side's offer [sdp] once an answer turned down its lines [gone], by their mids: WebRTC has none of them any more, so they can only be there as turned down.
const withoutLines = (sdp, gone) => sdp.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((mid) => gone.indexOf(mid) < 0).join(' '))
  .split(/^m=/m).map((part, i) => (i && gone.indexOf(midIn(part)) >= 0 ? part.replace(/^(\S+) \d+/, '$1 0') : part)).join('m=');
// the other way round: WebRTC's own text [sdp] of such an offer, with these lines as the app made them in [made]
const withThem = (sdp, made, gone) => {
  const all = made.split(/^(?=m=)/m), group = (/^a=group:BUNDLE.*/m.exec(all[0]) || [])[0];
  return sdp.split(/^(?=m=)/m).map((part, i) => (i ? (gone.indexOf(midIn(part)) >= 0 && all[i] ? all[i] : part) : group ? part.replace(/^a=group:BUNDLE.*/m, () => group) : part)).join('');
};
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
    // the text of its last offer, the lines that are only in WebRTC's as turned down, by their mids, and whether that's about to be there again, see provisional
    this.offer = '';
    this.lost = [];
    this.isBetween = false;
    // how many descriptions are on their way, which may have lines send
    this.setting = 0;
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
      owners.set(t.sender, [this, t]);
      all.push(this.through(t.sender, true));
      if (t.mid === null) placeOf(t.receiver);
      else all.push(this.through(t.receiver, false));
    });
    return Promise.all(all);
  }
  through(end, sends) {
    if (!this.guarded.has(end)) {
      this.guarded.set(end, guard(end, sends));
      setTimeout(() => { if (!sureEnds.has(end)) endOnce(this, new Error("Encrypting failed: its worker didn't take a line")); }, $WORKER_MS);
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
  // does [set], which sets a description: an answer, or an offer
  during(isAnswer, set) {
    const over = () => { this.setting--; };
    this.setting++;
    return set().then(() => over(), (e) => {
      over();
      if (isAnswer) this.getTransceivers().forEach((t) => halfSet.add(t));
      throw e;
    });
  }
  // Does [set], which sets a description with the text [sdp], once nothing is on its way any more from the lines that may end with it. What it's given has to be called as soon as it's set, with what WebRTC made of the text.
  // Fails if they don't come to rest, and then they go on.
  ending(sdp, isAnswer, isOwn, set) {
    const kept = keptIn(sdp), lines = this.getTransceivers().filter((t) => t.mid !== null && !isEnded(t) && kept.indexOf(t.mid) < 0), mids = lines.map((t) => t.mid), who = {}, page = at(this.number);
    // covers.js gives up a call only when a refused description names a line in use that it would turn down, which it asks before the state moves on. rule.js leaves only those lines shaded for it, by the same question of its own, since covers.js may not wrap this connection (the tests run rule.js alone): a line is at stake only if this side waits for an answer or it's an offer, and the description names one of these lines. Any other refusal wakes them, so none is left silent for good in a call that goes on.
    // covers.js asks mayLose of the text in which it has already given the nameless lines their mids (takeSafely), and hands that same text down to here, so the names this reads are the names it asked about: both name the same lines and answer mayLose alike.
    const named = midsIn({ sdp: sdp }), mayLose = (!isAnswer || this.signalingState === 'have-local-offer') && lines.some((t) => named.indexOf(t.mid) >= 0);
    // WebKit calls one that ended only inactive, but it has no name any more, or only until the answer if an offer ended it. What's at rest here is over in doubt: WebRTC's text can look as if it went on, see readAll.
    const ended = (now) => {
      const kept = now ? keptIn(now.sdp) : mids;
      lines.forEach((t, i) => { if (t.mid !== mids[i] || kept.indexOf(mids[i]) < 0) endedLines.add(t); });
    };
    const give = () => this.during(isAnswer, () => this.between(() => set(ended)));
    // What comes in them isn't held back any more once they end, which the page only hears of later. So nobody hears or sees them from here on.
    const shade = (is) => { if (page) lines.forEach((t) => { if (!isEnded(t)) page.shadeLine(t, is); }); };
    const waits = calm(lines, false, who);
    if (!waits) return give();
    shade(true);
    const goOn = () => {
      wake(lines.filter((t) => !isEnded(t)), who);
      shade(false);
    };
    return waits.then((isOver) => {
      if (!isOver) throw new Error("A line that it turns down didn't stop sending");
      return give();
    }).then(goOn, (e) => {
      // WebRTC can have ended some before it refused the rest
      ended(null);
      // a description of the other side that WebKit itself refused (so it reached WebRTC) and that may lose a line (mayLose) is one covers.js is about to give up on: leave those lines at rest and shaded, not woken. Everything else wakes and goes on: this side's own (isOwn), since covers.js doesn't give up on an own refusal, so a line left shaded would be silent for good -- an own answer that turns a line down while this side's offer is open (have-local-offer) is refused by WebRTC for the wrong state and has mayLose; a refusal rule.js made before WebRTC saw it (not reached); and any that loses no line.
      if (isOwn || !this.reached || !mayLose) goOn();
      throw e;
    });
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
    if (!it || !this.deaf || !(this.deaf.size || this.lost.length)) return it;
    // the next offer can be there already, before the page hears that it's set
    const sdp = it.type === 'offer' && this.lost.length && originIn(it.sdp) === originIn(this.offer) ? withThem(it.sdp, this.offer, this.lost) : it.sdp;
    return { type: it.type, sdp: eachLine(sdp, (part, mid) => (this.deaf.has(mid) ? part.replace(/^a=sendonly/m, 'a=sendrecv').replace(/^a=inactive/m, 'a=recvonly') : part)) };
  }
  // whether all that comes in the line [mid] goes through the worker for sure right now
  isHeld(mid) {
    const lines = this.getTransceivers().filter((t) => t.mid === mid);
    return lines.length > 0 && lines.every((t) => !isEnded(t) && isSure(t.receiver));
  }
  // Sets a description of this side, in which a line only receives if it's held right now. Whatever one lacks that for, nothing comes in it, such as in one that the app stopped before WebRTC had it.
  // And whoever made its text, it ends no line that may still send. One that WebRTC has already ended what it does.
  setOwn(it) {
    const kept = keptIn(it.sdp), maySend = (t) => t.mid !== null && !isEnded(t) && kept.indexOf(t.mid) < 0 && !(atRest.get(t.sender) || {}).isStill;
    if (it.sdp !== this.offer && this.getTransceivers().some(maySend)) return Promise.reject(new Error("It would end a line that didn't stop sending"));
    const shut = new Set(), before = this.deaf, sdp = eachLine(it.sdp, (part, mid) => {
      const less = this.isHeld(mid) ? part : mute(part);
      if (less !== part) shut.add(mid);
      return less;
    });
    // until it's set, the page may still see the one before
    this.deaf = new Set(Array.from(before).concat(Array.from(shut)));
    // from here WebRTC has the description, so a refusal of it is its own
    this.reached = true;
    return super.setLocalDescription({ type: it.type, sdp: shut.size ? sdp : it.sdp }).then(() => { this.deaf = shut; }, (e) => {
      this.deaf = before;
      throw e;
    });
  }
  setLocalDescription(it) {
    if (!this.guarded) return super.setLocalDescription(it);
    // A rollback takes a line's name away, which ending() would read as its end and never turn its encoder back on. covers.js refuses one first, but this holds without it too.
    if (it.type === 'rollback') return Promise.reject(markBefore(new Error('A connection that encrypts takes no rollback')));
    const isOffer = it.type === 'offer';
    this.reached = false;
    return this.ending(it.sdp, !isOffer, true, (ended) => this.setOwn(it).then(() => {
      // one that WebRTC refuses leaves the one before
      if (isOffer) this.offer = it.sdp;
      this.lost = [];
      ended(super.localDescription);
    })).then(() => this.during(false, () => {
      // What comes in a line is played from its offer on, also before the answer. So a new one receives nothing until it's held, and then the same offer is set once more.
      if (!isOffer || !Array.from(this.deaf).some((mid) => this.isHeld(mid))) return Promise.resolve();
      return this.setOwn(it).catch((e) => {
        // half of an offer can't stay
        endOnce(this, e);
        throw e;
      });
    }), (e) => { if (!this.reached) markBefore(e); throw e; });
  }
  get signalingState() {
    const it = super.signalingState;
    return this.isBetween && it === 'stable' ? 'have-local-offer' : it;
  }
  setRemoteDescription(it) {
    if (!this.guarded) return super.setRemoteDescription(it);
    // A rollback, and the other side's offer while this side's own is still open (which makes WebRTC roll this side's back), take a line's name away, which ending() would read as its end. covers.js refuses both first, but this holds without it too.
    if (it.type === 'rollback') return Promise.reject(markBefore(new Error('A connection that encrypts takes no rollback')));
    if (it.type === 'offer' && this.signalingState === 'have-local-offer') return Promise.reject(markBefore(new Error("A connection that encrypts can't take back its offer, which has to be answered first")));
    this.reached = false;
    return this.ending(it.sdp, it.type !== 'offer', false, (ended) => (it.type === 'pranswer' ? this.provisional(it.sdp, ended) : (this.reached = true, super.setRemoteDescription(it)).then(() => ended(super.remoteDescription))))
      // isBefore says only that nothing of this reached WebRTC. A description WebKit itself refused did reach it, and a line it turned down may have lost its channel: covers.js gives up, offer or answer alike, since the other side can put the line back without what encrypts in its next description (an answer leaves the state at have-local-offer, so another answer is all it takes).
      .catch((e) => { if (!this.reached) markBefore(e); throw e; });
  }
  // WebKit can't go on from a provisional answer, so this one is final, and then the same offer is there again. Nobody else hears of the moment between, in which nothing of the call changes.
  provisional(sdp, ended) {
    this.isBetween = true;
    // from here WebRTC has the description, so a refusal of it is its own
    this.reached = true;
    return super.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => {
      const off = offIn(super.remoteDescription.sdp), names = this.getTransceivers().map((t) => t.mid);
      // an answer takes the name of a line that it ends, whatever the text looks like, and so does one that was refused halfway
      readBack(this.offer).forEach((one) => { if (names.indexOf(one.mid) < 0) off.add(one.mid); });
      ended(super.remoteDescription);
      this.lost = (this.offer.match(/^a=mid:[^\r\n]+/gm) || []).map((line) => line.slice(6)).filter((mid) => off.has(mid));
      return this.setOwn({ type: 'offer', sdp: withoutLines(this.offer, this.lost) }).catch((e) => {
        endOnce(this, e);
        throw e;
      });
    }).then(() => { this.isBetween = false; }, (e) => {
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
