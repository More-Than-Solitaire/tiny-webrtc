const sureEnds = new WeakSet(), waiting = new Map();
isSure = (end) => sureEnds.has(end) && !!end.transform && !atRest.has(end);
const atRest = new WeakMap(), counting = new Map();
const owners = new WeakMap();
const endedLines = new WeakSet(), itsLine = RTCRtpTransceiver.prototype, wayOf = Object.getOwnPropertyDescriptor(itsLine, 'direction'), endLine = itsLine.stop;
itsLine.stop = function () {
  endedLines.add(this);
  const own = owners.get(this.sender), pc = own && own[0];
  if (pc && pc.toStop && (pc.setting || pc.signalingState !== 'stable' || (this.mid !== null && (this.currentDirection === null || /recv/.test(this.currentDirection))))) {
    try { this.receiver.track.stop(); } catch (e) {}
    pc.toStop.add(this);
    return void pc.maybeNeeded();
  }
  return endLine.call(this);
};
Object.defineProperty(itsLine, 'direction', { configurable: true, enumerable: true, get() { return endedLines.has(this) ? 'stopped' : wayOf.get.call(this); }, set: wayOf.set });
const holding = new Set();
let gone = null, unanswered = 0, isWatched = false, calming = 0;
const endOnce = (pc, e) => { if (holding.delete(pc)) pc.end(e); };
const markBefore = (e) => { e.isBefore = true; return e; };
function endAll(reason) {
  gone = 'Encrypting failed: ' + reason;
  holding.forEach((pc) => endOnce(pc, new Error(gone)));
}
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
function placeOf(end) {
  if (!sealedLines.has(end)) sealedLines.set(end, ++sealedCount);
  return sealedLines.get(end);
}
function guard(end, sends) {
  const line = placeOf(end), sure = new Promise((done) => waiting.set(line, done));
  end.transform = new RTCRtpScriptTransform(seal, [line, sends]);
  return sure.then(() => {
    sureEnds.add(end);
    cryptors.forEach((it) => { if (it.end === end) settleOf(it); });
  });
}
const cameFrom = (sender) => new Promise((done) => {
  const line = sealedLines.get(sender);
  if (gone) return done(0);
  counting.set(line, (counting.get(line) || []).concat(done));
  seal.postMessage(['count', line]);
  setTimeout(() => done(-1), 1000);
});
const halfSet = new WeakSet();
const isUnused = (sender) => { const [pc, t] = owners.get(sender) || []; return !!t && !t.currentDirection && !pc.setting && !halfSet.has(t); };
const turnOff = (sender, who) => {
  const stillWaits = () => { if (!atRest.has(sender) || !atRest.get(sender).who.has(who)) throw new Error('Nobody waits for it'); };
  let isOver = false;
  stillWaits();
  return sender.replaceTrack(null).catch((e) => {
    const [pc, t] = owners.get(sender) || [];
    if (e.name !== 'InvalidStateError' && !isEnded(t || {}) && !(pc && pc.signalingState === 'closed')) throw e;
    isOver = true;
  }).then(() => {
    stillWaits();
    if (isOver) return true;
    const all = sender.getParameters(), isOn = (all.encodings || []).filter((one) => one.active !== false), it = atRest.get(sender);
    it.wereOn = it.wereOn.concat(isOn.map((one) => all.encodings.indexOf(one)));
    isOn.forEach((one) => { one.active = false; });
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
    if (/^,*$/.test(now) || (same > 2 && (!/on/.test(now) || performance.now() - from > 1000))) return true;
    return !isPatient && performance.now() > until ? false : new Promise((done) => setTimeout(done, 50)).then(() => look(now, same, from));
  });
  return (isPatient ? look(null, 0, 0) : Promise.race([look(null, 0, 0), new Promise((done) => setTimeout(() => done(false), 4000))])).then(over);
}
const stopper = {};
rests = (all, isPatient) => calm(all, isPatient, isPatient ? {} : stopper);
goesOn = (t) => {
  const it = atRest.get(t.sender);
  if (it && it.who.delete(stopper) && !it.who.size) atRest.delete(t.sender);
};
const wake = (all, who) => all.forEach((t) => {
  const it = atRest.get(t.sender);
  if (!it || !it.who.delete(who) || it.who.size) return;
  atRest.delete(t.sender);
  if (isEnded(t)) return;
  const now = t.sender.getParameters();
  (now.encodings || []).forEach((one, i) => { if (it.wereOn.indexOf(i) >= 0) one.active = true; });
  t.sender.setParameters(now).catch(() => {}).then(() => settleSender(t.sender)).catch(() => {});
});
const forgetCryptor = dropCryptor;
dropCryptor = (number) => {
  const end = (cryptors.get(number) || {}).end, line = sealedLines.get(end);
  forgetCryptor(number);
  if (line) sealedLines.set(end, line);
};
const canSeal = (it) => /\/(opus|red|telephone-event|vp8|vp9|h264|rtx|ulpfec|flexfec-03)$/i.test(it.mimeType);
function limitCodecs(t) {
  const set = t.setCodecPreferences.bind(t);
  t.setCodecPreferences = (list) => {
    const left = (list.length ? list : RTCRtpReceiver.getCapabilities(t.receiver.track.kind).codecs).filter(canSeal);
    if (!left.length) throw new Error("None of these codecs can be encrypted");
    set(left);
  };
  t.setCodecPreferences([]);
}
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
const offIn = (sdp) => {
  const all = readAll(sdp), on = new Set(all.filter((one) => !one.isOff).map((one) => one.mid));
  return new Set(all.map((one) => one.mid).filter((mid) => !on.has(mid)));
};
const withoutLines = (sdp, gone) => sdp.replace(/^a=group:BUNDLE.*/m, (line) => line.split(' ').filter((mid) => gone.indexOf(mid) < 0).join(' '))
  .split(/^m=/m).map((part, i) => (i && gone.indexOf(midIn(part)) >= 0 ? part.replace(/^(\S+) \d+/, '$1 0') : part)).join('m=');
const withThem = (sdp, made, gone) => {
  const all = made.split(/^(?=m=)/m), group = (/^a=group:BUNDLE.*/m.exec(all[0]) || [])[0];
  return sdp.split(/^(?=m=)/m).map((part, i) => (i ? (gone.indexOf(midIn(part)) >= 0 && all[i] ? all[i] : part) : group ? part.replace(/^a=group:BUNDLE.*/m, () => group) : part)).join('');
};
const mute = (part) => {
  const ways = /^a=(?:sendrecv|sendonly|recvonly|inactive)[^\r\n]*/gm, way = (part.match(ways) || ['a=sendrecv']).pop(), less = /^a=sendrecv/.test(way) ? 'a=sendonly' : 'a=inactive';
  if (!/recv/.test(way)) return part;
  return part.search(ways) < 0 ? part + less + '\r\n' : part.replace(ways, less);
};
const isEnded = (t) => t.stopped || t.direction === 'stopped' || t.currentDirection === 'stopped';
const UnguardedConnection = window.RTCPeerConnection;
window.RTCPeerConnection = class extends UnguardedConnection {
  constructor(configuration) {
    super(configuration);
    Object.setPrototypeOf(this, new.target.prototype);
    if (!configuration.encodedInsertableStreams) return;
    if (gone) throw new Error(gone);
    this.guarded = new Map();
    this.deaf = new Set();
    this.offer = '';
    this.lost = [];
    this.isBetween = false;
    this.toStop = new Set();
    this.stopAfterAnswer = new Set();
    this.setting = 0;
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
  between(set) {
    return new Promise((done) => done(this.guardAll())).then(set).then(() => new Promise((done) => done(this.guardAll())).catch((e) => {
      endOnce(this, e);
      throw e;
    }));
  }
  during(isAnswer, set) {
    const over = () => { this.setting--; };
    this.setting++;
    return set().then(() => over(), (e) => {
      over();
      if (isAnswer) this.getTransceivers().forEach((t) => halfSet.add(t));
      throw e;
    });
  }
  ending(sdp, isAnswer, isOwn, set) {
    const kept = keptIn(sdp), lines = this.getTransceivers().filter((t) => t.mid !== null && !isEnded(t) && kept.indexOf(t.mid) < 0), mids = lines.map((t) => t.mid), who = {}, page = at(this.number);
    const named = midsIn({ sdp: sdp }), mayLose = (!isAnswer || this.signalingState === 'have-local-offer') && lines.some((t) => named.indexOf(t.mid) >= 0);
    const ended = (now) => {
      const kept = now ? keptIn(now.sdp) : mids;
      lines.forEach((t, i) => { if (t.mid !== mids[i] || kept.indexOf(mids[i]) < 0) endedLines.add(t); });
    };
    const give = () => this.during(isAnswer, () => this.between(() => set(ended)));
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
      ended(null);
      if (isOwn || !this.reached || !mayLose) goOn();
      throw e;
    });
  }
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
  createOffer(...args) {
    return super.createOffer(...args).then((it) => {
      if (!this.guarded) return it;
      const carries = (/^a=group:BUNDLE (\S+)/m.exec(it.sdp) || [])[1], named = midsIn({ sdp: it.sdp });
      const gone = Array.from(this.toStop).map((t) => t.mid).filter((mid) => mid !== null && mid !== carries && named.indexOf(mid) >= 0);
      return gone.length ? { type: it.type, sdp: withoutLines(it.sdp, gone) } : it;
    });
  }
  get localDescription() {
    const it = super.localDescription;
    if (!it || !this.deaf || !(this.deaf.size || this.lost.length)) return it;
    const sdp = it.type === 'offer' && this.lost.length && originIn(it.sdp) === originIn(this.offer) ? withThem(it.sdp, this.offer, this.lost) : it.sdp;
    return { type: it.type, sdp: eachLine(sdp, (part, mid) => (this.deaf.has(mid) ? part.replace(/^a=sendonly/m, 'a=sendrecv').replace(/^a=inactive/m, 'a=recvonly') : part)) };
  }
  isHeld(mid) {
    const lines = this.getTransceivers().filter((t) => t.mid === mid);
    return lines.length > 0 && lines.every((t) => !isEnded(t) && isSure(t.receiver));
  }
  endStop(t) {
    this.toStop.delete(t);
    this.stopAfterAnswer.delete(t);
    try { t.receiver.track.stop(); } catch (e) {}
    endLine.call(t);
  }
  endNameless() {
    if (this.setting === 0) Array.from(this.toStop).forEach((t) => { if (t.mid === null) this.endStop(t); });
  }
  maybeNeeded() {
    if (this.signalingState === 'stable' && this.onnegotiationneeded && Array.from(this.toStop).some((t) => t.mid !== null && !this.stopAfterAnswer.has(t))) this.onnegotiationneeded();
  }
  setOwn(it) {
    const kept = keptIn(it.sdp), maySend = (t) => t.mid !== null && !isEnded(t) && kept.indexOf(t.mid) < 0 && !(atRest.get(t.sender) || {}).isStill;
    if (it.sdp !== this.offer && this.getTransceivers().some(maySend)) return Promise.reject(new Error("It would end a line that didn't stop sending"));
    const shut = new Set(), before = this.deaf, sdp = eachLine(it.sdp, (part, mid) => {
      const less = this.isHeld(mid) ? part : mute(part);
      if (less !== part) shut.add(mid);
      return less;
    });
    this.deaf = new Set(Array.from(before).concat(Array.from(shut)));
    this.reached = true;
    return super.setLocalDescription({ type: it.type, sdp: shut.size ? sdp : it.sdp }).then(() => { this.deaf = shut; }, (e) => {
      this.deaf = before;
      throw e;
    });
  }
  setLocalDescription(it) {
    if (!this.guarded) return super.setLocalDescription(it);
    if (it.type === 'rollback') return Promise.reject(markBefore(new Error('A connection that encrypts takes no rollback')));
    const isOffer = it.type === 'offer';
    this.reached = false;
    const stopping = Array.from(this.toStop).filter((t) => t.mid !== null && midsIn({ sdp: it.sdp }).indexOf(t.mid) >= 0);
    return this.ending(it.sdp, !isOffer, true, (ended) => this.setOwn(it).then(() => {
      if (isOffer) this.offer = it.sdp;
      this.lost = [];
      ended(super.localDescription);
    })).then(() => this.during(false, () => {
      if (!isOffer || !Array.from(this.deaf).some((mid) => this.isHeld(mid))) return Promise.resolve();
      return this.setOwn(it).catch((e) => {
        endOnce(this, e);
        throw e;
      });
    }), (e) => { if (!this.reached) markBefore(e); throw e; }).then(() => {
      stopping.forEach((t) => (isOffer ? this.stopAfterAnswer.add(t) : this.endStop(t)));
      this.endNameless();
      this.maybeNeeded();
    });
  }
  get signalingState() {
    const it = super.signalingState;
    return this.isBetween && it === 'stable' ? 'have-local-offer' : it;
  }
  setRemoteDescription(it) {
    if (!this.guarded) return super.setRemoteDescription(it);
    if (it.type === 'rollback') return Promise.reject(markBefore(new Error('A connection that encrypts takes no rollback')));
    if (it.type === 'offer' && this.signalingState === 'have-local-offer') return Promise.reject(markBefore(new Error("A connection that encrypts can't take back its offer, which has to be answered first")));
    this.reached = false;
    return this.ending(it.sdp, it.type !== 'offer', false, (ended) => (it.type === 'pranswer' ? this.provisional(it.sdp, ended) : (this.reached = true, super.setRemoteDescription(it)).then(() => ended(super.remoteDescription))))
      .then(() => { if (it.type !== 'offer') Array.from(this.stopAfterAnswer).forEach((t) => this.endStop(t)); this.endNameless(); this.maybeNeeded(); })
      .catch((e) => { if (!this.reached) markBefore(e); throw e; });
  }
  provisional(sdp, ended) {
    this.isBetween = true;
    this.reached = true;
    return super.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => {
      const off = offIn(super.remoteDescription.sdp), names = this.getTransceivers().map((t) => t.mid);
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
    this.getTransceivers().forEach((t) => { if (!isEnded(t)) try { t.receiver.track.stop(); } catch (e) {} });
    super.close();
  }
};
window.holdsBack = true;
