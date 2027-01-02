// A connection's lines for audio and video, after channels.js, tracks.js and cameras.js and before connection.js. A line is a transceiver: the app calls those it makes 1, 2 and so on, and
// those the other side's offers make -1, -2 and so on.
// Each has the transceiver, a stream of its own to know it by before it has a mid, the app's ids for what it sends, the app's track in it, the one of those that's sent now,
// what's played, whether it's on, and how loud.
const lines = new Map();
let theirLines = 0, isOver = false, linesTold = '';
// whether this connection may send the microphone and play, which an app can turn off for all of its lines
let mayRecord = true, mayPlay = true;
// Lines whose sender the app still calls by another key, by that: it hears a moment later that its track went into another line than it expected. What it does with the
// track until then has to reach it all the same, above all what stops it.
const moved = new Map();
const senderLine = (key) => moved.get(key) || lines.get(key);
const anyLine = (key) => lines.get(key) || moved.get(key);
// the app knows by now
const settled = (key) => { moved.delete(key); };
const lineOf = (t) => Array.from(lines.values()).find((it) => it.t === t);
const kindOf = (t) => t.receiver.track.kind;
// Lines that the app ended and the web view can't: for the app they're over, and in the descriptions they stay, inactive. Each with what the other side sent in it then.
const resting = new Map();
// Those that the app ended and that wait until they can (see `whenSet`): over for the app as well, though the web view doesn't know yet
const stopping = new Set();
const isStopped = (t) => resting.has(t) || stopping.has(t) || t.stopped || t.direction === 'stopped' || t.currentDirection === 'stopped';
// whether all that this connection sends and plays has to go through cryptors.js, which is so before it's made; functions here call tracks [number] too
const isSealed = sealed.has(number);
// The transports of the lines that go on and of the channels, or null if the web view counts no other. WebKit also counts that of a line which ended before the answer, when each still had its own: nothing uses it any more, so the
// connection would say "connecting" for good, or whatever it was in then.
function inUse() {
  const all = new Set(pc.sctp && pc.sctp.transport ? [pc.sctp.transport] : []), over = [];
  pc.getTransceivers().forEach((t) => {
    const it = t.sender.transport;
    if (it && stopping.has(t)) over.push(it); else if (it) all.add(it);
  });
  return all.size && over.some((it) => !all.has(it)) ? Array.from(all) : null;
}
// the state of all that are in these ones together, as WebRTC's specification has it
function sumOf(states) {
  const is = (...some) => states.some((it) => some.indexOf(it) >= 0);
  if (is('failed') || is('disconnected')) return is('failed') ? 'failed' : 'disconnected';
  if (!is('checking', 'connecting', 'connected', 'completed')) return 'new';
  if (is('new', 'checking', 'connecting')) return 'connecting';
  return is('connected') ? 'connected' : 'completed';
}
const ownState = linkState;
linkState = () => {
  const all = pc.connectionState && pc.connectionState !== 'closed' && inUse(), now = all && sumOf(all.map((it) => it.state).concat(all.map((it) => it.iceTransport.state)));
  // only ICE can be completed
  return now ? (now === 'completed' ? 'connected' : now) : ownState();
};
// the same for ICE alone
function iceState() {
  const all = pc.iceConnectionState !== 'closed' && inUse(), now = all && sumOf(all.map((it) => it.iceTransport.state));
  return now ? (now === 'connecting' ? 'checking' : now) : pc.iceConnectionState;
}
// has connection.js hear of each change of those transports, as the web view may tell of none
const heeded = new WeakSet();
function heedUse() {
  const all = inUse();
  if (!all) return;
  all.forEach((it) => {
    if (heeded.has(it)) return;
    heeded.add(it);
    [it.iceTransport, it].forEach((one) => one.addEventListener('statechange', followAll));
  });
  followAll();
}
function addLine(key, t, stream, ids) {
  const it = { key: key, t: t, stream: stream, ids: ids, silent: null, track: null, uses: null, audio: null, isOn: true, isHushed: false, isShaded: false, volume: 1, watched: false, awaits: false, received: undefined, isSeen: false, dtmf: null };
  // gives the sender the microphone's track, or what it has without one
  it.give = (live) => {
    const track = live || (it.track ? it.silent = it.silent || placeholder(kindOf(t)) : null);
    gives(t.sender, track, number).catch(() => {
      // the line ended just now, so nothing may be recorded for it
      if (live && it.uses && given(it.uses) === live) leave(it);
    });
  };
  lines.set(key, it);
  leaveOut(t);
  return it;
}
// Leaves out H.265 on iOS, as taller.js does in the other side's descriptions. An iOS web view that sends H.264 can change to it, and in the simulator it then never sent a
// whole picture, without which the others can't be shown; see video.js.
function leaveOut(t) {
  if (chromium || kindOf(t) !== 'video' || !t.setCodecPreferences) return;
  t.setCodecPreferences(codecsOf(RTCRtpReceiver, 'video').codecs.filter((one) => !/h265/i.test(one.mimeType)));
}
// The app's track [number] in a line for it: one that's free, or a new one. The web view decides which, as Google's library does, and the app is told
// if it took another, and whether there's one by the name of [key] at all.
function addTrack(key, number, id, streams) {
  if (!pc) return;
  const stream = new MediaStream(), silent = placeholder(tracks.get(number).source ? 'video' : 'audio');
  let t = null;
  try {
    const sender = pc.addTrack(silent, stream);
    t = pc.getTransceivers().find((it) => it.sender === sender);
    // the web view takes it for a free one, but for the app it's over
    if (isStopped(t)) {
      t = null;
      pc.removeTrack(sender);
    }
  } catch (e) {
    // newer ones refuse to take one that the app stopped, and look for no other
  }
  t = t || pc.addTransceiver(silent, { streams: [stream] });
  const it = lineOf(t) || addLine(lines.has(key) ? --theirLines : key, t);
  it.stream = stream;
  it.silent = silent;
  it.ids = { track: id, streams: streams };
  it.track = tracks.get(number);
  if (it.key !== key && moved.get(key) !== it) {
    moved.set(key, it);
    post('sender', it.key + ' ' + lines.has(key), key);
  }
  settleLine(it);
  // also if one that was taken out of it a moment ago is only gone now
  if (!it.uses || !it.uses.live) it.give(null);
}
// a new line for [number], or for a track that comes later if it's null
function addTransceiver(key, kind, number, id, streams, direction, encodings) {
  if (!pc) return;
  const stream = new MediaStream(), silent = number === null ? null : placeholder(kind);
  const init = { direction: direction, streams: [stream] };
  // no limit is null for the app, and 0 for the web view if it gets that
  encodings.forEach((one) => Object.keys(one).forEach((name) => { if (one[name] === null) delete one[name]; }));
  const t = pc.addTransceiver(silent || kind, encodings.length > 0 ? Object.assign({ sendEncodings: encodings }, init) : init);
  const it = addLine(key, t, stream, { track: id, streams: streams });
  it.silent = silent;
  it.track = number === null ? null : tracks.get(number);
  settleLine(it);
  // the web view has it already, past what gives tracks
  if (isSealed && silent && (!it.uses || !it.uses.live)) it.give(null);
}
// puts the app's track [number] into a line in place of the one before, or none if it's null
function setTrack(key, number) {
  const it = senderLine(key);
  if (!it) return;
  leave(it);
  it.track = number === null ? null : tracks.get(number);
  settleLine(it);
  if (!it.uses) it.give(null);
}
function removeTrack(key) {
  const it = senderLine(key);
  if (!it) return;
  // first, as WebRTC does nothing about a sender that has no track any more, and the other side would never hear of it
  pc.removeTrack(it.t.sender);
  it.track = null;
  leave(it);
}
function setStreams(key, streams) {
  const it = senderLine(key);
  if (!it) return;
  // a line that the other side offered has none yet, and its track keeps the id that the web view gave it
  it.ids = { track: it.ids && it.ids.track, streams: streams };
  // the web view knows nothing of it
  if (pc.signalingState === 'stable') post('needed');
}
function setDirection(key, direction) {
  const it = anyLine(key);
  if (it && !isStopped(it.t)) it.t.direction = direction;
}
// Whether the others share the way of [t]. Up to Chrome 93, none of them could go on once it ends, and the connection would refuse all offers from then on.
const carriesOthers = (t) => chromium < 94 && t.mid === (/^a=group:BUNDLE (\S+)/m.exec((pc.localDescription || {}).sdp) || [])[1];
// Ends a line, or has it rest if the web view can't: none before Chrome 88, and not that one
function stopLine(key) {
  const it = anyLine(key);
  if (!it) return;
  it.track = null;
  leave(it);
  if (it.t.stop && !carriesOthers(it.t)) {
    const waits = rests([it.t]);
    stopping.add(it.t);
    if (waits) {
      // its track ends here too, before the wait: a shaded line keeps its last picture back, but its sound was still heard otherwise. The line may still have to stay; the other side takes a new track in it for a fresh one, see fresh.
      shade(it, true);
      it.t.receiver.track.stop();
      // the next step waits for it, as its offer would still have the line otherwise
      return steps = steps.then(() => waits).then((isOver) => (isOver ? whenSet(() => it.t.stop()) : rest(it))).catch(() => {});
    }
    // nothing is heard any more, though the line may only end in a moment
    it.t.receiver.track.stop();
    // the next step waits for the same, and later, so it knows that the line ended
    return whenSet(() => { it.t.stop(); heedUse(); });
  }
  rest(it);
}
// has a line stay that's over for the app
function rest(it) {
  resting.set(it.t, sentIn(theirPart(it.t)));
  stopping.delete(it.t);
  it.t.direction = 'inactive';
  it.give(null);
}
// calls [then] once no description is on its way
const inTurn = (then) => steps.then(then);
// Makes a line that rests a new one if the other side sends another track in it now, as for that side it's a free one. The one from before may still be there, and doesn't count.
function renew(before, t) {
  const now = sentIn(theirPart(t));
  if (!now || now === before) return;
  // the app still has the one before
  if (lineOf(t)) return resting.set(t, now);
  resting.delete(t);
  goesOn(t);
  // nothing that the app chose for the one before counts
  t.direction = 'recvonly';
  t.receiver.track.enabled = true;
  if (t.setCodecPreferences) t.setCodecPreferences([]);
  // a web view without encodings has nothing to forget
  tune(t.sender, (all) => all.encodings.forEach((one) => {
    one.active = true;
    delete one.maxBitrate;
    delete one.maxFramerate;
    delete one.scaleResolutionDownBy;
  }), 0, inTurn).catch(() => {});
}
// stops sending in a line what's sent there now
function leave(it) {
  const before = it.uses;
  if (!before) return;
  it.uses = null;
  before.users.delete(it.give);
  it.give(null);
  settle(before);
}
// Sends the app's track in a line if both sides agreed on that, and nothing otherwise. Before, the microphone isn't open. A camera is, if the app opened it, so its pictures are
// there as soon as WebRTC may send them.
function settleLine(it) {
  const isVideo = kindOf(it.t) === 'video';
  const sends = !isOver && !isStopped(it.t) && (isVideo || (mayRecord && /send/.test(it.t.currentDirection || '')));
  const now = sends && it.track && tracks.get(it.track.number) === it.track ? it.track : null;
  if (now === it.uses) return;
  leave(it);
  if (!now) return;
  it.uses = now;
  now.users.add(it.give);
  if (now.live) it.give(given(now));
  settle(now);
}
const sections = (sdp) => sdp.split(/^(?=m=)/m);
const midOf = (part) => (/^a=mid:([^\r\n]*)/m.exec(part) || [])[1];
// what the other side's last description says about a line, or undefined
const theirPart = (t) => t.mid === null ? undefined : sections((pc.remoteDescription || {}).sdp || '').slice(1).find((part) => midOf(part) === t.mid);
// the id of the track that the other side sends in this part of its description, '-' if it doesn't say, or '' if there's none
const sentIn = (part) => part && !isOff(part.slice(2)) && !/^a=(recvonly|inactive)/m.test(part) ? (/^a=(?:ssrc:\d+ )?msid:\S+ (\S+)/m.exec(part) || ['', '-'])[1] : '';
// Plays what a line receives, or nothing any more. If the system paused it, there's another try when the app is back on screen.
function playLine(it, receives) {
  if (receives && it.received === false && it.watched && !it.awaits) countPackets(it).then((before) => awaitPackets(it, 'again', before)).catch(() => {});
  it.received = receives;
  if (kindOf(it.t) === 'video') return seeLine(it, receives);
  if (receives && !it.audio) {
    it.audio = new Audio();
    it.audio.srcObject = new MediaStream([it.t.receiver.track]);
    hearLine(it);
  } else if (!receives && it.audio) {
    it.audio.pause();
    it.audio.srcObject = null;
    it.audio = null;
  }
  resumeLine(it);
}
// Has what a line receives be there for the app's views and sinks, or not any more; it's shown until there's something else.
function seeLine(it, receives) {
  const name = number + '/' + it.key;
  receives = receives && !it.isShaded;
  if (receives === it.isSeen) return;
  it.isSeen = receives;
  setFeed(name, receives ? it.t.receiver.track : null);
}
const resumeLine = (it) => {
  if (!it.audio) return;
  if (it.audio.paused && (!window.isMyTurn || isMyTurn(it.audio))) it.audio.play().catch(() => {});
  // see audio.js
  sounding.begin();
};
const resumeAll = () => lines.forEach(resumeLine);
// the receivers of what should be heard now
const playedNow = () => Array.from(lines.values()).filter((it) => it.audio && !it.audio.paused && (!isSealed || isReadable(it.t.receiver))).map((it) => it.t.receiver);
// gives what plays new streams, which find an output if there's one; how loud it is stays as it was
function startAgain() {
  lines.forEach((it) => { if (it.audio) it.audio.srcObject = null; });
  later(200).then(() => {
    lines.forEach((it) => { if (it.audio && !it.audio.srcObject) it.audio.srcObject = new MediaStream([it.t.receiver.track]); });
    resumeAll();
  });
}
document.addEventListener('visibilitychange', resumeAll);
function hearLine(it) {
  // one that ends is already off, and would be heard again until the other side knows
  const isOn = it.isOn && !isStopped(it.t) && !it.isShaded;
  it.t.receiver.track.enabled = isOn;
  if (!it.audio) return;
  playAt(it.audio, it.t.receiver.track, Math.min(1, it.volume), noOutput || !mayPlay || it.volume === 0 || !isOn || it.isHushed);
}
// has nobody hear the line [t] for now, see covers.js
function hushLine(t, isSilent) {
  const it = lineOf(t);
  if (!it) return;
  it.isHushed = isSilent;
  hearLine(it);
}
// Has nobody hear, see or get anything of a line, as it may end at any moment, and what comes in it isn't held back any more then. Or has it be there again, if it didn't.
function shade(it, is) {
  it.isShaded = is;
  if (kindOf(it.t) === 'video') {
    if (is) {
      // the last picture stays, and nothing is copied for the app from here on
      it.isSeen = false;
      dropFeed(number + '/' + it.key);
      if (window.copies) copies.check(number + '/' + it.key);
    } else seeLine(it, !!it.received);
  }
  hearLine(it);
}
// the same by its transceiver, see rule.js
function shadeLine(t, is) {
  const it = lineOf(t);
  if (it) shade(it, is);
}
const hearLines = () => lines.forEach(hearLine);
function setPlayout(is) {
  mayPlay = is;
  hearLines();
}
function setRecording(is) {
  mayRecord = is;
  lines.forEach(settleLine);
}
// turns what a line receives on or off, and makes it as loud as [volume], from 0 to 1
function hear(key, isOn, volume) {
  const it = anyLine(key);
  if (!it) return;
  it.isOn = isOn;
  it.volume = volume;
  hearLine(it);
}
// tells when something arrives in a line, the first time and whenever it receives again after it didn't
function watch(key) {
  const it = anyLine(key);
  if (!it || it.watched) return;
  it.watched = true;
  awaitPackets(it, 'first', 0);
}
// what arrived in a line so far, in packets
const countPackets = (it) => ask(it.t.receiver).then((all) => {
  let count = 0;
  all.forEach((s) => { if (s.type === 'inbound-rtp') count += s.packetsReceived || 0; });
  return count;
});
// says so once there are more than [before]
function awaitPackets(it, which, before) {
  it.awaits = true;
  const look = () => {
    if (isOver || isStopped(it.t)) return;
    countPackets(it).then((count) => {
      if (count <= before) return later(200).then(look);
      it.awaits = false;
      post('arrives', which, it.key);
    }).catch(() => later(200).then(look));
  };
  look();
}
// Follows the lines once a description is set, and tells the app what they are now if anything changed, one after another with a space between what's said of each. Not as soon as the signaling state changes: in Chrome 69, the lines
// only know after that what goes through them.
function followLines() {
  // while covers.js gives the web view a description in steps, its lines aren't yet what they will be, and this comes again after that
  if (isOver || pc.toldBy) return;
  resting.forEach(renew);
  // one that rests is gone once both sides know, and WebKit still has one that ended, but without its mid
  const all = pc.getTransceivers().filter((t) => (resting.has(t) ? t.currentDirection !== 'inactive' : t.mid !== null || !isStopped(t))), offered = /^have-remote/.test(pc.signalingState);
  const about = new Map(sections((pc.remoteDescription && pc.remoteDescription.sdp) || '').slice(1).map((part) => [midOf(part), part]));
  const now = [];
  let isQuiet = false;
  all.forEach((t) => {
    const it = lineOf(t) || addLine(--theirLines, t), part = t.mid === null ? null : about.get(t.mid), over = isStopped(t);
    const sent = !over && sentIn(part);
    // the other side's offer counts before it's answered, as in Google's library
    const receives = !!sent && (offered || /recv/.test(t.currentDirection || ''));
    playLine(it, receives);
    settleLine(it);
    // they'd go past what encrypts
    const dtmf = isSealed ? null : t.sender.dtmf, tones = !!dtmf && dtmf.canInsertDTMF;
    if (dtmf && !tones && !over && /send/.test(t.currentDirection || '')) isQuiet = true;
    now.push([it.key, kindOf(t), t.receiver.track.id, t.direction, t.mid || '', t.currentDirection || '', tones, !!over, receives].concat(receives ? streamsIn(part) : []).join(' '));
  });
  // those that ended aren't in the list any more
  lines.forEach((it, key) => {
    if (all.indexOf(it.t) >= 0) return;
    leave(it);
    playLine(it, false);
    lines.delete(key);
    dropFeed(number + '/' + key);
  });
  const told = now.join('\n');
  if (told !== linesTold) post('lines', linesTold = told);
  if (isQuiet && linkState() === 'connected') awaitTones(); else tonesTries = 0;
}
// WebRTC only takes tones a moment after the connection is up, and doesn't say when. It never does if the other side doesn't know them, so this gives up after 5 s.
let tonesTries = 0, awaitsTones = false;
function awaitTones() {
  if (awaitsTones) return;
  awaitsTones = true;
  later(tonesTries < 10 ? 20 : 250).then(() => {
    awaitsTones = false;
    if (++tonesTries < 30) followLines(); else tonesTries = 0;
  });
}
// the ids of the streams that the other side says its track in this part of its description is in
function streamsIn(part) {
  const all = (part.match(/^a=msid:[^ \r\n]+/gm) || []).map((it) => it.slice(7));
  if (all.length === 0) {
    const old = /^a=ssrc:\d+ msid:([^ \r\n]+)/m.exec(part);
    if (old) all.push(old[1]);
  }
  return Array.from(new Set(all)).filter((it) => it !== '-');
}
// The app chooses the ids of its tracks and streams, and finds people by them on the other side, but a web view chooses its own. So the descriptions the app gets have its
// ids, and before the web view gets one back, its own are put there again.
const ID_LINES = /^a=(?:msid:|ssrc:\d+ (?:msid|mslabel|label):).*\r?\n/gm;
// what the web view wrote about ids in each line last, by the mid
const written = new Map();
function toApp(sdp) {
  const all = [];
  return sections(sdp).map((part, i) => {
    if (i === 0) return part;
    const mid = midOf(part), found = part.match(ID_LINES) || [];
    written.set(mid, found);
    const it = Array.from(lines.values()).find((one) => one.t.mid === mid || (one.stream && found.some((line) => line.indexOf('msid:' + one.stream.id + ' ') >= 0)));
    if (!it || !it.ids) return part;
    const id = it.ids.track || (/msid:\S+ (\S+)/.exec(found.join('')) || [])[1], streams = it.ids.streams.length > 0 ? it.ids.streams : ['-'];
    it.ids.streams.forEach((stream) => { if (all.indexOf(stream) < 0) all.push(stream); });
    let isFirst = true;
    return part.replace(ID_LINES, (line) => {
      const ssrc = /^a=ssrc:(\d+) (\w+):/.exec(line);
      if (ssrc) return 'a=ssrc:' + ssrc[1] + ' ' + ssrc[2] + ':' + { msid: streams[0] + ' ' + id, mslabel: streams[0], label: id }[ssrc[2]] + '\r\n';
      const mine = isFirst ? streams.map((stream) => 'a=msid:' + stream + ' ' + id + '\r\n').join('') : '';
      isFirst = false;
      return mine;
    });
  }).join('').replace(/^a=msid-semantic:.*$/m, () => 'a=msid-semantic: WMS' + all.map((it) => ' ' + it).join(''));
}
// the other way round, whatever else the app changed
function toWeb(sdp) {
  const about = (line) => (/^a=ssrc:\d+ \w+:/.exec(line) || ['a=msid:'])[0];
  return sections(sdp).map((part, i) => {
    const before = i > 0 && written.get(midOf(part));
    if (!before) return part;
    const done = new Set();
    return part.replace(ID_LINES, (line) => {
      const what = about(line);
      if (done.has(what)) return '';
      done.add(what);
      return before.filter((it) => about(it) === what).join('');
    });
  }).join('');
}
// stops all sound at once, as the app closes the connection or it failed
function endLines() {
  isOver = true;
  document.removeEventListener('visibilitychange', resumeAll);
  lines.forEach((it, key) => {
    leave(it);
    playLine(it, false);
    dropFeed(number + '/' + key);
  });
}
// Sets how a line's track is sent, as the app wants it. WebRTC refuses it while there's a new description, so it's tried again then.
function setParameters(key, wants, tries) {
  // looked up only now, as the key can mean another line later
  const it = senderLine(key);
  if (it) tune(it.t.sender, (now) => {
    // it may have waited, and may not start while the line or the connection ends
    if (isOver || isStopped(it.t)) throw new TypeError();
    // Chrome 69 and 74 have none before there's an answer
    if (!now.encodings || now.encodings.length === 0) now.encodings = wants.encodings.map(() => ({}));
    wants.encodings.forEach((one, i) => {
      const to = now.encodings[i];
      if (!to) return;
      Object.keys(one).forEach((name) => { if (one[name] === null) delete to[name]; else to[name] = one[name]; });
    });
    if (wants.degradationPreference) now.degradationPreference = wants.degradationPreference;
  }, tries, inTurn).catch((e) => {
    // nothing is sent any more, so it doesn't matter how
    if (!isOver && !isStopped(it.t)) post('parameters', e, key);
  });
}
// Has the next description name only these codecs for a line, each by its type and its parameters, in this order, or all if there are none. The web view wants those that it said
// itself. On iOS, H.265 is as if the app hadn't said it, so that no line is left with it alone, which the web view then can't use.
function preferCodecs(key, wants) {
  if (!chromium) wants = wants.filter((one) => !/h265/i.test(one[0]));
  const it = anyLine(key);
  if (!it || isOver || isStopped(it.t)) return;
  const kind = kindOf(it.t), all = codecsOf(RTCRtpSender, kind).codecs.concat(codecsOf(RTCRtpReceiver, kind).codecs);
  const text = (line) => (line || '').split(';').map((one) => one.trim()).sort().join(';');
  const chosen = wants.map((one) => all.find((its) => its.mimeType.toLowerCase() === one[0].toLowerCase() && text(its.sdpFmtpLine) === text(one[1])));
  new Promise((done) => {
    if (chosen.some((one) => !one)) throw new Error('There is no such codec');
    done(it.t.setCodecPreferences(chosen));
    if (chosen.length === 0) leaveOut(it.t);
  }).catch((e) => post('preferences', e, key));
}
// Sends tones in a line for audio, and says which still wait after each. A connection in `sealed` sends none, as they'd go past what encrypts.
function sendTones(key, tones, duration, gap) {
  const it = senderLine(key), dtmf = it && !isSealed && it.t.sender.dtmf;
  if (!dtmf || !dtmf.canInsertDTMF) return;
  // Chrome 69 throws away the object with its listener in the middle of the tones if nobody holds it, and the app would never hear that they're over
  it.dtmf = dtmf;
  dtmf.ontonechange = () => post('tones', dtmf.toneBuffer, it.key);
  dtmf.insertDTMF(tones, duration, gap);
}
// the sender or the receiver of a line, for whatever has to work on it
const senderOf = (key) => senderLine(key).t.sender;
const receiverOf = (key) => anyLine(key).t.receiver;
