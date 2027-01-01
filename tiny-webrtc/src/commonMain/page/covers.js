// In both APIs' pages once an app encrypts, before anything that makes a connection. What the web view keeps back until it goes through what decrypts is only what comes from the sources that it thinks of when it's told to: if a line has
// some that are named, that's those, and it plays any other one as it is. So each line has to start with none, which must be so before the other side is heard in it, and again whenever WebRTC makes the line anew.
// Whoever changes this: never decide from the other side's text what's safe to play, and measure sound and pictures in 109, 124, 133, 140 and the newest: by their source, a track that's turned off or on doesn't
// reach WebRTC in 133 and from 138 on, and lines have what holds back from the start in 145 and later.
const PlainConnection = window.RTCPeerConnection || class {};
// the mid in the part [part] of a description, or undefined
const midIn = (part) => (/^a=mid:([^\r\n]*)/m.exec(part) || [])[1];
// [text] without the line breaks at its end. A pattern for these would look at each one in the whole text and all that follow it, which takes an old web view minutes if there are many.
function trimmed(text) {
  let end = text.length;
  while (end && '\r\n'.indexOf(text[end - 1]) >= 0) end--;
  return text.slice(0, end);
}
// the text [sdp] with what [change] makes of each line for sound or pictures that isn't turned down, of which it gets the part and the mid
const eachLine = (sdp, change) => sdp.split(/^m=/m).map((part, i) => (
  i && /^(audio|video) /.test(part) && (!/^\S+ 0 /.test(part) || /^a=bundle-only/m.test(part)) ? change(trimmed(part) + '\r\n', midIn(part)) : part)).join('m=');
// a line in which the other side sends nothing, but for that as in [part]
const quiet = (part) => part.replace(/^a=(sendrecv|sendonly|recvonly|inactive)\r?\n/gm, '') + (/^a=(sendonly|inactive)/m.test(part) ? 'a=inactive\r\n' : 'a=recvonly\r\n');
// one with a track that nobody has; WebRTC refuses a description in which two lines have the same
const tracked = (part) => part + 'a=msid:- ' + crypto.randomUUID() + '\r\n';
// one without its tracks and streams
const nameless = (part) => part.replace(/^a=msid:.*\r?\n/gm, '');
// One without its sources. Some servers only say there what stream and track it is, and a track keeps the id that it starts with. Without any, WebRTC wouldn't let go of what it began to play before.
const unnamed = (part) => {
  const text = (/^a=msid:/m.test(part) ? part : part.replace(/^a=ssrc:\d+ msid:/m, 'a=msid:')).replace(/^a=ssrc(-group)?:.*\r?\n/gm, '');
  return /^a=msid:/m.test(text) ? text : tracked(text);
};
// the numbers of the sources that a text names
const sourcesIn = (sdp) => (sdp.match(/^a=ssrc:\d+/gm) || []).map((it) => Number(it.slice(7)));
// the part of an offer of this side, but with it receiving too
const receiving = (part) => part.replace(/^a=sendonly\r\n/gm, 'a=sendrecv\r\n').replace(/^a=inactive\r\n/gm, 'a=recvonly\r\n');
// the same without it receiving
const unreceiving = (part) => part.replace(/^a=sendrecv\r\n/gm, 'a=sendonly\r\n').replace(/^a=recvonly\r\n/gm, 'a=inactive\r\n');
// what a description's text says it is: WebRTC gives each offer and answer another number, and what it adds later, as candidates, changes nothing of that; the name and the address beside it are always WebRTC's own in what it gives back
const originIn = (sdp) => (/^o=\S+ (\S+ \S+)/m.exec(sdp) || [])[1];
// the mid of each line of a description, or undefined for one without
const midsIn = (it) => ((it || {}).sdp || '').split(/^m=/m).slice(1).map(midIn);
// What a connection made of a side's description, whose text [sdp] is WebRTC's own: for each line its mid, whether it's for sound or pictures, whether it's sound, whether it's turned down, whether that side sends in it, and whether a source and a track are
// named. A server can write a text that WebRTC reads in another way than a script. What the server chose is in there as it was, also what a script takes for the end of a line, so it's only taken apart where WebRTC does.
function readAll(sdp) {
  const parts = [];
  sdp.split('\r\n').forEach((text) => {
    if (text.indexOf('m=') === 0) parts.push({ isMedia: /^m=(audio|video) /.test(text), isSound: /^m=audio /.test(text), mid: null, sends: true, isNamed: false, hasTrack: false, isOff: /^m=\S+ 0 /.test(text) });
    const part = parts[parts.length - 1];
    if (!part) return;
    if (text.indexOf('a=mid:') === 0) part.mid = text.slice(6);
    if (text === 'a=recvonly' || text === 'a=inactive') part.sends = false;
    if (text.indexOf('a=ssrc') === 0) part.isNamed = true;
    if (text.indexOf('a=msid:') === 0) part.hasTrack = true;
    // a line in use has the port of one of its candidates, which can be 0 as well
    if (text === 'a=bundle-only' || /^a=candidate:\S+ \d+ udp \S+ \S+ 0 /i.test(text)) part.isOff = false;
  });
  return parts;
}
// the same of the lines for sound and pictures only
const readBack = (sdp) => readAll(sdp).filter((part) => part.isMedia);
// The lines that the scripts go by, and how each has to be written: as in its RFC, with nothing but spaces after that. WebRTC reads some others too, and not as a script does: to it, `a=mid::0` is the name 0, and `a=recvonlyx` is nothing.
// So whoever reads another one in a script has to add it here.
const readHere = /^(m=|a=((mid|msid|ssrc|ssrc-group|group)([: ]|$)|sendrecv|sendonly|recvonly|inactive|bundle-only))/;
const wellWritten = new RegExp('^(m=[^\\s:]+ (0|[1-9]\\d*) \\S+ .*|a=(mid:[^\\s:]+|(sendrecv|sendonly|recvonly|inactive|bundle-only) *|msid:[^\\s:]\\S*( \\S+)? *'
  + '|ssrc:(0|[1-9]\\d*) [^\\s:]+:.*|ssrc-group:[^\\s:]+( \\d+)+ *|group:[^\\s:]+( \\S+)* *))$');
// why such a description is refused, or undefined: what no honest side writes, and what a script and WebRTC take apart in different ways
function oddityOf(sdp) {
  if (/\r(?!\n)|[\0\u2028\u2029]/.test(sdp)) return 'It has odd line breaks';
  // WebRTC takes none, but those at the end are left out above
  if (/^\r?\n|\n\r?\n/.test(trimmed(sdp))) return 'It has empty lines';
  const odd = sdp.split(/\r?\n/).find((line) => readHere.test(line) && !wellWritten.test(line));
  if (odd !== undefined) return 'One of its lines is written in an odd way: ' + odd.slice(0, 100);
  const parts = sdp.split(/^m=/m), all = (part, what) => new Set(part.match(what) || []).size;
  if (parts.some((part) => (part.match(/^a=mid:/gm) || []).length > 1)) return 'One of its lines has several names';
  // WebRTC goes by the last one
  if (parts.some((part) => all(part, /^a=(sendrecv|sendonly|recvonly|inactive)/gm) > 1)) return 'One of its lines has several directions';
}
// The mids of the lines that a description plainly keeps, as WebRTC reads it and a script too: each is in there once, by nothing but its name, and with a port, or with the word that stands for one. Whatever else a server writes there can end a
// line, in words that only look as if they didn't. So whoever asks takes every line that isn't among these for one that may end.
function keptIn(sdp) {
  const names = new Map(), kept = [];
  sdp.split(/^m=/m).slice(1).forEach((part) => {
    const all = part.match(/^a=mid.*/gm) || [], name = (/^a=mid:([^: \r]+)\r?$/.exec(all[0]) || [])[1];
    all.forEach((line) => { const one = line.replace(/\r$/, '').replace(/^.*[: ]/, ''); names.set(one, (names.get(one) || 0) + 1); });
    if (all.length === 1 && name && (/^(audio|video|application) [1-9]\d* /.test(part) || (/^(audio|video|application) 0 /.test(part) && /^a=bundle-only\r?$/m.test(part)))) kept.push(name);
  });
  return kept.filter((mid) => names.get(mid) === 1);
}
// Has WebRTC look again at what keeps the sound of these lines back. As long as a line has no source, it only does when the track is turned off or on, and everything that comes in it from then on is kept back, whatever is named.
const lookAgain = (lines) => lines.forEach((t) => {
  const track = t.receiver.track, kind = Object.getPrototypeOf(track), is = Reflect.get(kind, 'enabled', track);
  Reflect.set(kind, 'enabled', !is, track);
  Reflect.set(kind, 'enabled', is, track);
});
// Has nobody hear the tracks of these lines, until what this gives is called. What the page chooses for them meanwhile counts from then on. A clone of a track goes on as it was, so nobody may clone one of these before the description
// is done.
function hush(pc, lines) {
  const all = lines.map((t) => {
    const track = t.receiver.track;
    // In some versions, WebRTC doesn't hear of the track, only of how loud the page plays it. A line that nothing plays yet is silent, as Chrome gives each track the volume 0 until then.
    pc.hushLine(t, true);
    let is = track.enabled;
    track.enabled = false;
    Object.defineProperty(track, 'enabled', { configurable: true, get: () => is, set: (it) => { is = it; } });
    return track;
  });
  return () => all.forEach((track, i) => {
    const is = track.enabled;
    delete track.enabled;
    // one that the app stopped meanwhile would be heard again
    if (track.readyState !== 'ended' && lines[i].direction !== 'stopped') track.enabled = is;
    pc.hushLine(lines[i], false);
  });
}
// WebKit can't go on from a provisional answer. It has none of its own that keeps anything back either, so all lines this side offers go through what decrypts before that, see encryption.js and rule.js.
const goesOnFromProvisional = /Chrome\//.test(navigator.userAgent);
// whether an answer can have several steps, which rule.js, before this, has WebKit do in another way
const hasSteps = goesOnFromProvisional || !!window.holdsBack;
window.RTCPeerConnection = class extends PlainConnection {
  constructor(configuration) {
    super(configuration);
    if (!configuration.encodedInsertableStreams) return;
    // the lines, as transceivers, in which nothing is played as it is, whatever is named from then on; there's no such thing in a connection that doesn't encrypt
    this.covered = new Set();
    // the mids of the lines in which this side doesn't receive, whatever WebRTC is told, by the offer that has them, as the one before is shown until WebRTC has the next
    this.shut = new Map();
    // for lines for sound, by their mids, the numbers of the sources that the other side named last, and the names of sources, tracks and streams that WebRTC isn't told for now, see settle
    this.sources = new Map();
    this.untold = new Map();
    // the mids of those of which it was told a name last
    this.named = new Set();
    // nobody but this class gives it provisional answers, and nobody else has to know
    this.addEventListener('signalingstatechange', (e) => { if (super.signalingState === 'have-remote-pranswer') e.stopImmediatePropagation(); });
  }
  // What the page calls it, which begins none that can't do this. A page that knows better replaces the next three.
  guardAs(number) { this.number = number; }
  // ends the connection, as half of a description is there, which the app can't know
  end(e) {
    const it = at(this.number);
    // the app closed it meanwhile, or it ended already: rule.js's endOnce and this class's giveUp can both reach here for one failure, and the first reason is the true one
    if (!it || this.ended) return;
    this.ended = true;
    bridge.post(this.number + ' failed 0\n' + e);
    // the app is already closing; cutting now would drop what still waits to go out
    if (!it.closing) it.cut();
  }
  // has the lines there are go through what decrypts, where the web view doesn't keep them back by itself
  guardLines() {}
  // has the page play this line with no volume, or as the app wants again
  hushLine(t, isSilent) {
    const it = at(this.number);
    if (it) it.hushLine(t, isSilent);
  }
  // does `end`, and takes no description any more, as one can wait already and closing can take a moment
  giveUp(e) {
    this.hasFailed = true;
    this.end(e);
  }
  get signalingState() {
    const it = super.signalingState;
    return it === 'have-remote-pranswer' ? 'have-local-offer' : it;
  }
  // the ones in this side's description [it], if it has any
  shutIn(it) { return (it && this.shut && this.shut.get(originIn(it.sdp))) || []; }
  // as the app gave it
  get localDescription() {
    const it = super.localDescription, shut = this.shutIn(it);
    return shut.length ? { type: it.type, sdp: eachLine(it.sdp, (part, mid) => (shut.indexOf(mid) >= 0 ? unreceiving(part) : part)) } : it;
  }
  // What the app gave, from when WebRTC has a part of it until it has all, as the app can ask or be told at any time: candidates come meanwhile. Until WebRTC has any, it's the one before.
  get remoteDescription() {
    const it = super.remoteDescription;
    if (this.toldBy && (it || {}).sdp !== this.before) return this.toldBy;
    if (!it || !this.covered || !this.untold.size) return it;
    return { type: it.type, sdp: eachLine(it.sdp, (part, mid) => (this.untold.has(mid) ? nameless(part) + this.untold.get(mid) : part)) };
  }
  // none for a line without a name, which others can have none of yet either; one that the app stopped has its name until both sides know
  lineOf(mid) {
    const all = mid ? this.getTransceivers().filter((t) => t.mid === mid) : [];
    return all.find((t) => t.direction !== 'stopped') || all[0];
  }
  isStopped(mid) { return (this.lineOf(mid) || {}).direction === 'stopped'; }
  // Whether this side's own description [sdp] turns a line down that's in use. WebRTC takes such a one without an error, and makes the line anew without what encrypts once it's on again, so the other side's is then played as it is. createOffer and createAnswer keep every line in use, so only one the app changed this way is among these. A line the app stopped, a new one without a mid yet, and a place a new line took over aren't in use. Only offers need this: an answer that turns a line down stops it for good, and a later offer makes it as a new line, which is kept back.
  ownTurnsDown(sdp) {
    const all = midsIn({ sdp: sdp }), kept = keptIn(sdp);
    return this.getTransceivers().some((t) => t.mid !== null && t.direction !== 'stopped' && all.indexOf(t.mid) >= 0 && kept.indexOf(t.mid) < 0);
  }
  // Why [it] is refused, or undefined. Taking back an offer makes lines anew, and in some versions nothing has their sound kept back then.
  refusal(it, isTheirs) {
    if (this.hasFailed) return 'The connection failed';
    if (it.type !== 'offer' && it.type !== 'answer') return 'A connection that encrypts takes no ' + it.type;
    if (isTheirs && it.type === 'offer' && this.signalingState === 'have-local-offer') return "A connection that encrypts can't take back its offer, which has to be answered first";
    if (isTheirs) return oddityOf(it.sdp);
  }
  setLocalDescription(it) {
    if (!this.covered) return super.setLocalDescription(it);
    const refusal = this.refusal(it, false);
    if (refusal) return Promise.reject(new Error(refusal));
    if (it.type === 'offer' && this.ownTurnsDown(it.sdp)) return Promise.reject(new Error("A connection that encrypts can't set an offer that turns a line in use down: WebRTC would make it anew without what encrypts"));
    // A new line can be heard as soon as there's an answer, and WebRTC no longer looks once the app stopped it. So where turning a track off reaches it, it looks now, and what the app stops until then is stopped right after.
    // Elsewhere, in 133 and from 138 to 144, what comes in a line stopped between now and the answer is decoded, but with the volume 0, and the app gets none of it.
    const lines = this.getTransceivers().filter((t) => !this.covered.has(t)), stopped = [];
    lines.forEach((t) => { t.stop = () => { stopped.push(t); }; });
    const goOn = () => {
      lines.forEach((t) => { delete t.stop; });
      if (this.signalingState === 'closed') return;
      lookAgain(lines);
      stopped.forEach((t) => t.stop());
    };
    // an offer can be set again, and refused then
    const name = originIn(it.sdp), before = this.shut.get(name), shut = [];
    this.shut.set(name, shut);
    // WebRTC is told that this side receives in every new line for sound, which neither the app nor the other side hears of. Otherwise, Chrome 144 and later refuse the first step of an answer, and up to 144, a line without that step plays what comes
    // from when the app has it receive until there's an answer. Not in those for pictures, which need none of it: WebRTC refuses an offer to receive a codec that the device can only encode, and only checks that where this side receives.
    const given = !goesOnFromProvisional || it.type !== 'offer' ? it.sdp : eachLine(it.sdp, (part, mid) => {
      if (!/^a=(sendonly|inactive)\r\n/m.test(part)) return part;
      shut.push(mid);
      return /^audio/.test(part) && !this.covered.has(this.lineOf(mid)) ? receiving(part) : part;
    });
    return super.setLocalDescription({ type: it.type, sdp: given }).then(goOn, (e) => {
      this.shut.set(name, before);
      goOn();
      throw e;
    });
  }
  // gives the mids of those of these lines in which WebRTC has sound from another source than the ones [named] there
  strays(named) {
    return this.getStats().catch(() => []).then((all) => {
      const mids = new Set();
      all.forEach((s) => { if (s.type === 'inbound-rtp' && (named.get(s.mid) || []).length && named.get(s.mid).indexOf(s.ssrc) < 0) mids.add(s.mid); });
      return mids;
    });
  }
  setRemoteDescription(it) {
    if (!this.covered) return super.setRemoteDescription(it);
    // it's asked before WebRTC knows of any of this
    const strays = this.sources.size ? this.strays(this.sources) : Promise.resolve(new Set());
    const take = () => {
      const refusal = this.refusal(it, true);
      return refusal ? Promise.reject(new Error(refusal)) : this.takeSafely(it, strays);
    };
    // Whether an offer is refused is only judged once nothing waits any more. An answer doesn't wait: the app could stop a new line meanwhile, and 133 and 138 to 144 decode what comes in it then, see setLocalDescription.
    return this.sources.size && it.type === 'offer' ? strays.then(take) : take();
  }
  // Whether WebRTC could leave a line that's in use without what encrypts and decrypts if it refuses this description of the other side's. Up to 146, by its source, it takes the lines one by one, and if it refuses one, it keeps what it did
  // for those before it: one that's turned down has lost its channel then, and gets a new one with the next description, which knows nothing of that. Only the other side's is asked about here: a refused own one sets a lasting error, so WebRTC takes no others after it, and an accepted own one that turns a line down is refused before WebRTC takes it, see ownTurnsDown.
  mayLose(sdp, isOffer) {
    // It looks at none of the lines of an answer that it isn't waiting for. What's asked here is still so when it gets there, and nothing of this side's waits behind it, as the page gives it one description after another: the next one only
    // once it's done with the one before (`steps` in connection.js and peer.js).
    if (!isOffer && this.signalingState !== 'have-local-offer') return false;
    const all = midsIn({ sdp: sdp }), kept = keptIn(sdp);
    return this.getTransceivers().some((t) => t.mid !== null && t.direction !== 'stopped' && all.indexOf(t.mid) >= 0 && kept.indexOf(t.mid) < 0);
  }
  // does what setRemoteDescription is for, with one that isn't refused; [strays] is a promise of the lines in which there was sound that nobody named
  takeSafely(it, strays) {
    // the lines without a mid get the one that WebRTC gives them
    const mids = [midsIn(super.localDescription), midsIn(super.remoteDescription)];
    const sdp = it.sdp.split(/^m=/m).map((part, i) => {
      const mid = i && midIn(part) === undefined && (mids[0][i - 1] || mids[1][i - 1]);
      return mid ? trimmed(part) + '\r\na=mid:' + mid + '\r\n' : part;
    }).join('m=');
    const isOffer = it.type === 'offer', isStepwise = isOffer || goesOnFromProvisional, mayLose = this.mayLose(sdp, isOffer);
    const isNew = (mid) => !this.covered.has(this.lineOf(mid));
    // the new ones in which this side doesn't receive
    const shut = isOffer ? [] : this.shutIn(super.localDescription).filter(isNew), isShut = (mid) => shut.indexOf(mid) >= 0;
    const read = () => readBack(super.remoteDescription.sdp);
    // For lines for sound, by their mids: all numbers, the names of the sources of those that may stay silent if nothing else is done, and of those of which WebRTC isn't told them.
    const sources = new Map(), unsure = new Map(), untold = new Map(), changed = new Set(), late = new Set();
    eachLine(sdp, (part, mid) => {
      if (!hasSteps || !/^audio/.test(part)) return;
      const had = (!isNew(mid) && this.sources.get(mid)) || [], now = sourcesIn(part);
      sources.set(mid, now.length ? now : had);
      const wasUntold = this.untold.has(mid);
      if (wasUntold || now.some((one) => had.indexOf(one) < 0)) changed.add(mid);
      if (now.length && !isNew(mid) && !this.named.has(mid) && !this.untold.has(mid)) late.add(mid);
      const names = () => part.match(/^a=(ssrc|msid).*/gm).map((text) => text.replace(/\r?$/, '\r\n')).join('');
      if (had.length && now.length) unsure.set(mid, names());
      // they stay out until nobody hears the line, see settle
      if (wasUntold && unsure.has(mid)) untold.set(mid, unsure.get(mid));
    });
    let bringsNames = false;
    if (hasSteps) eachLine(sdp, (part, mid) => { bringsNames = bringsNames || (isNew(mid) && sourcesIn(part).length > 0); });
    // The server may not know yet that the app stopped a line, which it can do at any time, so this is made anew when it's given. What such a line names isn't kept back any more, unlike what nobody named.
    const real = () => eachLine(sdp, (part, mid) => {
      if (this.isStopped(mid)) return unnamed(quiet(part));
      if (isShut(mid) && (/^a=(ssrc|msid)/m.test(part) || !/^a=(recvonly|inactive)/m.test(part))) return nameless(unnamed(quiet(part)));
      return untold.has(mid) || (isNew(mid) && !isStepwise) ? unnamed(part) : part;
    });
    const silent = eachLine(real(), (part, mid) => (isNew(mid) ? unnamed(quiet(part)) : part));
    // WebRTC only keeps back the sound of sources without a name once it's told that somebody sends without one. Turning the track off and on does that too, but not in every version.
    // An offer only takes a line that the app added if it's one in which the other side also receives, and an answer in which it does although this side doesn't send is refused with the first step.
    const isTold = (part, mid) => isNew(mid) && goesOnFromProvisional && /^audio/.test(part);
    const bare = eachLine(silent, (part, mid) => (!isTold(part, mid) ? part : (isOffer ? part : tracked(nameless(part))).replace(/^a=recvonly\r\n/gm, 'a=sendrecv\r\n').replace(/^a=inactive\r\n/gm, 'a=sendonly\r\n')));
    // WebRTC does nothing for a line that ended while no source was named, if none is named again. So there's one first in those that the app stopped before the answer.
    const named = isOffer ? bare : eachLine(bare, (part, mid) => (isTold(part, mid) && this.isStopped(mid) ? part + 'a=ssrc:' + crypto.getRandomValues(new Uint32Array(1))[0] + ' cname:-\r\n' : part));
    // Sound gets no source at all here: one that goes again would take the way back from what decrypts along, which all sources of a line share, and a server that already sends would never be heard.
    const made = eachLine(silent, (part, mid) => (!isNew(mid) ? part : /^audio/.test(part) ? nameless(part) : part + 'a=ssrc:' + crypto.getRandomValues(new Uint32Array(1))[0] + ' cname:-\r\n'));
    // fails if anything could be played as it is in a line for which [isSafe] is false
    const check = (isSafe) => read().forEach((one) => {
      if (!one.isOff && !isSafe(one, this.lineOf(one.mid))) throw new Error('What comes in the line ' + one.mid + ' could be played without being decrypted');
    });
    let isIn = false;
    const give = (type, sdp) => super.setRemoteDescription({ type: type, sdp: sdp }).then(() => {
      isIn = true;
      // one in which nobody sends keeps what it had
      read().forEach((one) => { if (one.isSound && one.isNamed) this.named.add(one.mid); else if (one.hasTrack) this.named.delete(one.mid); });
    });
    const type = isOffer ? 'offer' : 'pranswer';
    // New lines come without sources first, so that all of them are kept back, and then as if nobody sent, or with one that nobody sends from. Only that has WebRTC let go of what it may have begun to play in the moment before.
    // An answer has WebRTC play new lines from the first step on, and the page may be busy between them, so it's given all at once. Nothing of the server's is only in the first, or WebRTC could refuse that and take the next.
    const cover = () => {
      const given = (isOffer ? [bare] : named === bare ? [bare, made] : [named, bare, made]).map((sdp) => give(type, sdp));
      const noted = given[isOffer ? 0 : given.length - 2].then(() => this.guardLines()).then(() => {
        const lines = read().filter((one) => !one.isOff && one.sends === (one.isSound && goesOnFromProvisional) && !one.isNamed && one.hasTrack).map((one) => this.lineOf(one.mid)).filter((t) => t && !this.covered.has(t));
        // an offer only makes them with its first step
        const made = lines.filter((t) => unheard.indexOf(t) < 0);
        unheard.push(...made);
        ends.push(hush(this, made));
        lookAgain(lines);
        return lines;
      });
      noted.catch(() => {});
      // one can be refused before WebRTC has taken those before it, and only then it's known that it has a part
      return Promise.all(given.map((one) => one.catch(() => {}))).then(() => Promise.all(given)).then(() => noted).then((lines) => (isOffer ? give(type, made) : Promise.resolve()).then(() => read().forEach((one) => {
        const t = this.lineOf(one.mid);
        // for one that was stopped meanwhile, none of this may have had an effect
        if ((one.isSound ? !one.isNamed && !one.hasTrack : one.isNamed) && !one.sends && lines.indexOf(t) >= 0 && t.direction !== 'stopped') this.covered.add(t);
      }))).then(() => check((one, t) => this.covered.has(t) || this.isStopped(one.mid)));
    };
    // Gives it a text in which all lines are safe by now, and looks at once whether they are.
    const goOn = (kind, text) => {
      const stopped = this.getTransceivers().filter((t) => t.direction === 'stopped');
      return give(kind, text).then(() => {
        if (!isStepwise) read().forEach((one) => { if (!one.isOff && !one.isNamed && this.lineOf(one.mid)) this.covered.add(this.lineOf(one.mid)); });
        check((one, t) => (stopped.indexOf(t) >= 0 ? !one.isNamed : !one.sends || this.covered.has(t)));
      });
    };
    // All sources of a line for sound share one way back from what decrypts. The newest has it, and any that ends takes it along. So once a new one came before WebRTC was told, or the old one still sends after that, the line would stay
    // silent. Without the names, WebRTC plays whatever is the newest, but it can only tell by the packets which line they're for, and not everybody's say so. So it's told the names, unless one that isn't among them is seen to come in.
    // WebRTC forgets those without a name as soon as it's told one, and the others when it no longer is. A pause would do that too, but then it takes no packet for the line any more that doesn't say so.
    const settle = () => {
      const unname = (mids) => {
        unsure.forEach((names, mid) => { if (mids.has(mid)) untold.set(mid, names); });
        return goOn(type, real());
      };
      const name = (mids) => {
        mids.forEach((it, mid) => untold.delete(mid));
        return goOn(type, real());
      };
      // takes the names of these lines out, puts them in again, and does what [then] does, while nobody hears them
      const rename = (mids, then) => {
        const unhush = hush(this, Array.from(mids.keys(), (mid) => this.lineOf(mid)).filter((t) => t && t.direction !== 'stopped' && unheard.indexOf(t) < 0));
        return unname(mids).then(() => name(mids)).then(() => then && then(mids)).then(unhush, (e) => {
          // otherwise the connection ends
          if (!isIn) unhush();
          throw e;
        });
      };
      // those found stay without their names while it looks after the others, whose old sources may only send again later
      const look = (times) => (!times || untold.size === unsure.size ? undefined : new Promise((done) => setTimeout(done, 50)).then(() => this.strays(sources)).then((all) => {
        const found = new Set(Array.from(all).filter((mid) => unsure.has(mid) && !untold.has(mid)));
        return (found.size ? rename(found, unname) : Promise.resolve()).then(() => look(times - 1));
      }));
      // once another line carries them all, packets have to say anew which line they're for
      const carrier = (text) => (/^a=group:BUNDLE (\S+)/m.exec(text) || [])[1];
      return rename(unsure).then(() => look(carrier(sdp) === carrier(this.before) ? 3 : 0));
    };
    this.before = (super.remoteDescription || {}).sdp;
    this.toldBy = it;
    // Nobody hears these until all is there. Up to 144, what comes between the first steps of an answer is played in new lines: the busier the device is, the longer. And WebRTC has one volume for the source that's named and one
    // for all others. It sets the second as long as there's no name, and then leaves it as it is, whatever the app does to the track. So it has to be 0 by the time a name comes, or sound that nobody named would be heard in
    // a line that the app muted or stopped.
    const unheard = !isStepwise ? [] : this.getTransceivers().filter((t) => !this.covered.has(t) || late.has(t.mid)), ends = [hush(this, unheard)], unhush = () => ends.forEach((end) => end());
    // In WebKit a new line comes without sources first too, and all of them are kept back once it's there. It needs their names right after that, or it would stay silent if packets don't say which line they're for.
    const begin = () => (isStepwise ? (made !== bare ? cover() : Promise.resolve()) : bringsNames ? goOn(type, real()) : Promise.resolve());
    return begin().then(() => strays).then((all) => {
      unsure.forEach((names, mid) => { if (!all.has(mid) && !changed.has(mid)) unsure.delete(mid); });
      return unsure.size && settle();
    }).then(() => goOn(it.type, real())).then(() => {
      this.toldBy = null;
      this.sources = sources;
      this.untold = untold;
      unhush();
    }, (e) => {
      this.toldBy = null;
      // first, as what's refused may not be kept back. isIn: a step was already taken, so any refusal gives up. Otherwise one that rule.js made before WebRTC saw the description (isBefore) loses no line and wakes its own lines; any other, WebKit's own included, gives up.
      if (isIn) this.giveUp(e);
      else if (mayLose && !e.isBefore) this.giveUp(new Error("A refused offer or answer turned a line down, and that line could go on without being encrypted: " + e));
      unhush();
      throw e;
    });
  }
};
