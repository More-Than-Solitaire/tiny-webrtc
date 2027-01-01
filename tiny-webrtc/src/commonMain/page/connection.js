// One connection of the engine, after channels.js, clocks.js and lines.js, which have its channels and its lines. The app says when to do what, as with WebRTC itself; here it's only
// done, in order. [number] is what the app calls the connection.
function tell(type, value, key) {
  bridge.post(number + ' ' + type + ' ' + (key || 0) + '\n' + (value === undefined ? '' : value));
}
// so that channels.js calls the other side's channels -1, -2 and so on; the app calls its own 1, 2 and so on
main = true;
// also if it takes longer, as the page may only end after that
whenAtRest = (then) => {
  const waits = pc && rests(pc.getTransceivers(), true);
  if (waits) waits.then(then); else then();
};
// what the app was told last of both descriptions and of the link
const known = { local: '', remote: '', link: 'new', ice: 'new' };
// tells the app the descriptions that changed, with the candidates there are by now
function describe() {
  const say = (name, it) => {
    // before there's one, Chrome 69 has an empty one
    const text = it && it.type && it.sdp ? it.type + '\n' + (name === 'local' ? bounded(toApp(it.sdp)) : withTones(it.sdp)) : '';
    if (text === known[name]) return;
    known[name] = text;
    post(name, text);
  };
  say('local', pc.localDescription);
  say('remote', pc.remoteDescription);
}
// follows the link, whose state Chrome 69 only has as that of ICE
function follow() {
  const state = linkState();
  if (state !== known.link) {
    known.link = state;
    // before the app hears that it's connected, as it may send tones at once
    if (state === 'connected') followLines();
    post('connection', state);
  }
  // closing has to know about an outage
  if (lost() && !resending) recover();
}
function followIce() {
  const state = iceState();
  if (state !== known.ice) post('ice', known.ice = state);
}
function followAll() {
  if (pc.connectionState === 'closed') return;
  followIce();
  follow();
}
// whether an offer of the other side takes back this side's, as web views do from Chrome 80 on; Google's library only does if it's told to
let yields = false;
// the gathering state that the app was told last, and what ICE called itself in the candidates so far, which a restart changes
let phase;
const ufrags = new Set();
function gather(state) { if (state !== phase) post('gathering', phase = state); }
function start(configuration, rollsBack) {
  yields = rollsBack;
  // Web views from around 2019 lose messages with nothing in them. Chrome 100 is the oldest that's known not to.
  if (chromium < 100) post('losesEmpty');
  // Chrome 69 has the old kind of SDP otherwise; newer ones don't know this any more
  configuration.sdpSemantics = 'unified-plan';
  if (isSealed) {
    // Chrome 86 is the first that knows the rule below, and others ignore it, so there it would be sent and played as it is. Up to 108, frames can get lost on their way back from a worker.
    // WebKit doesn't know it either, and gets it from rule.js.
    if (!(chromium >= 109 || window.holdsBack) || !window.isSecureContext || !window.crypto || !crypto.subtle || !(window.RTCRtpScriptTransform || RTCRtpSender.prototype.createEncodedStreams)) {
      return fail(new Error("This web view can't encrypt audio and video"));
    }
    // the web view's own rule: nothing is sent or played of a line before its frames go through a script
    configuration.encodedInsertableStreams = true;
  }
  try {
    pc = new RTCPeerConnection(configuration);
    // Only covers.js has this. Without it, or if the web view gave that another object than its own, sound that isn't encrypted could be played without a word, so then this throws.
    if (isSealed) pc.guardAs(number);
  } catch (e) {
    pc = null;
    return fail(e);
  }
  pc.onsignalingstatechange = () => { isNeeded = false; describe(); post('signaling', pc.signalingState, running); };
  pc.addEventListener('iceconnectionstatechange', followIce);
  onLink(follow);
  pc.onicegatheringstatechange = () => { describe(); gather(pc.iceGatheringState); };
  pc.onicecandidate = (e) => {
    const it = e.candidate;
    // an empty one says that there are no more, which the gathering state does too
    if (!it || !it.candidate) return;
    describe();
    // Busy web views tell of the first candidate before that, today's too. One that comes late has nothing after it that would say `complete` again.
    if (ufrags.size < ufrags.add(it.usernameFragment).size) gather('gathering');
    post('candidate', [it.sdpMLineIndex, it.sdpMid, it.url || e.url || '', it.candidate].join('\n'));
  };
  pc.onicecandidateerror = (e) => post('unreachable', [e.address || '', e.port || 0, e.errorCode, e.url, e.errorText].join('\n'));
  // Chrome 69 and 74 say so for each track, and Google's library once until there's an offer
  pc.onnegotiationneeded = () => {
    if (!isNeeded) post('needed');
    isNeeded = true;
  };
  pc.ondatachannel = (e) => {
    // before the channel, whose observer may ask for it
    post('id', e.channel.id, arrived - 1);
    arrive(e.channel);
  };
}
// opens a channel of the app, not `open`, which would replace the browser's own
function openChannel(key, label, options) {
  let c;
  try { c = pc.createDataChannel(label, options); } catch (e) { return post('refused', e, key); }
  // what the app is told first
  c.addEventListener('open', () => post('id', c.id, key));
  use(c, key);
  // lowest() counts on these, though nothing here needs its answer
  if (options.negotiated) agreed.push(options.id);
}
// what the app wants done, one after another, and which of it is being done, or 0
let steps = Promise.resolve(), running = 0;
// Runs a step, which the app calls [id], and says how it went. The descriptions come first, as the app may ask for them right then.
function step(id, run) {
  steps = steps.then(() => whenSet(() => { running = id; return run(); })).then((it) => {
    running = 0;
    describe();
    followLines();
    heedUse();
    post('done', it && it.type ? it.type + '\n' + bounded(toApp(it.sdp)) : '', id);
  }).catch((e) => {
    running = 0;
    describe();
    followLines();
    heedUse();
    post('undone', e, id);
  });
}
// whether the next offer has to restart ICE, in web views from before Chrome 77, which can't be told
let restarts = false;
function restart() {
  if (pc.restartIce) return pc.restartIce();
  restarts = true;
  if (pc.signalingState === 'stable') post('needed');
}
// whether the app was told that a new offer is needed, and made none since
let isNeeded = false;
function offer(options) {
  isNeeded = false;
  const again = restarts;
  if (again) options.iceRestart = true;
  restarts = false;
  return pc.createOffer(options).catch((e) => { restarts = restarts || again; throw e; });
}
function answer() {
  isNeeded = false;
  return pc.createAnswer();
}
// sets this side's description, or the one WebRTC would make now if it's null, which web views only do themselves from Chrome 80 on
function setLocal(it) {
  if (it) return pc.setLocalDescription({ type: it.type, sdp: unbounded(toWeb(it.sdp)) });
  const answers = pc.signalingState === 'have-remote-offer' || pc.signalingState === 'have-local-pranswer';
  return (answers ? answer() : offer({})).then((made) => pc.setLocalDescription(made));
}
// The other side's descriptions of which the web view doesn't get to see all dial tones (see clocks.js), codecs or something else (`fits`), as the app gave them, the newest first. There are two at
// most: the one that counts, and an offer that can still be taken back.
const fitted = [];
const versionOf = (sdp) => (/^o=\S+ (\S+ \S+)/m.exec(sdp) || [])[1];
// the web view's text of such a description, with the tones and codecs that were left out, as the app looks for what it set
function withTones(sdp) {
  const given = fitted.find((it) => versionOf(it) === versionOf(sdp));
  if (!given) return sdp;
  const all = sections(given), numbers = (part) => /^(m=(?:audio|video) \S+ \S+ )([\d ]+)/.exec(part || '');
  return sections(sdp).map((part, i) => {
    const now = numbers(part), before = numbers(all[i]);
    if (!now || !before) return part;
    const left = now[2].split(' '), about = /^a=(?:rtpmap|fmtp|rtcp-fb):(\d+) .*\r?\n/gm;
    const missing = (all[i].match(about) || []).filter((line) => left.indexOf(line.split(/[: ]/)[1]) < 0).join('');
    let end = now[0].length;
    part.replace(about, (line, number, at) => { end = at + line.length; });
    return now[1] + before[2] + part.slice(now[0].length, end) + missing + part.slice(end);
  }).map((part, i) => fits.back(part, all[i])).join('');
}
function setRemote(it) {
  if (!yields && it.type === 'offer' && pc.signalingState === 'have-local-offer') throw 'Failed to set remote offer sdp: Called in wrong state: have-local-offer';
  // Chrome 69 refuses every description with this line, which Google's library and today's web views have in all their offers. It's about audio and video,
  // and a side that doesn't know it needn't answer it.
  if (chromium < 71) it.sdp = it.sdp.replace(/^a=extmap-allow-mixed\r?\n/gm, '');
  // first, as it throws if there's nothing in a line that can be encrypted
  const seen = fits.to(fitTones(it.sdp), isSealed), before = theirs;
  // channels.js reads from it how much the other side takes, which it wants to know as soon as a channel opens
  if (it.type !== 'rollback') theirs = it.sdp;
  if (seen !== it.sdp) {
    fitted.unshift(it.sdp);
    fitted.length = Math.min(2, fitted.length);
  }
  return pc.setRemoteDescription({ type: it.type, sdp: seen }).then(() => {
    // not every web view ends the channels that the other side turned down
    if (it.type === 'answer' && hasData(pc.localDescription.sdp)) dropChannels();
  }, (e) => { theirs = before; throw e; });
}
function addCandidate(it) {
  if (!pc.remoteDescription || !pc.remoteDescription.sdp) throw 'There is no description of the other side yet';
  // the mid decides where it belongs, but Chrome 74 goes by the index
  const index = pc.remoteDescription.sdp.split(/^m=/m).slice(1).findIndex((part) => part.split(/\r?\n/).indexOf('a=mid:' + it.sdpMid) >= 0);
  if (index >= 0) it.sdpMLineIndex = index;
  // Chrome 74 refuses the news that there are no more, and no web view needs it
  return pc.addIceCandidate(it).catch((e) => { if (it.candidate) throw e; });
}
// the last stats, as JSON, and what waits for newer ones
let stats = '[]', asked = Promise.resolve();
function listed(all) {
  const list = [];
  all.forEach((it) => list.push(it));
  return JSON.stringify(list);
}
function look() {
  asked = ask(pc).then((all) => { stats = listed(all); }).catch(() => {});
}
// Posts the stats of a line's sender or receiver as the answer to [question]; none if the line is gone or the connection closed
function tellLineStats(question, key, isSender) {
  const it = !ending && anyLine(key);
  const all = it ? ask(isSender ? it.t.sender : it.t.receiver).then(listed) : Promise.reject();
  all.catch(() => '[]').then((list) => tell('stats', list, question));
}
// Posts the stats as the answer to [question]. Once the app closed the connection, that's how it was then.
function tellStats(question) {
  if (!ending && pc) look();
  // running out of memory for this loses no message, so it goes past post
  asked.then(() => tell('stats', stats, question));
}
function close() {
  if (!pc) return post('shut');
  shared = true;
  endLines();
  // not in Chrome 69, where the connection mustn't end while it's asked (see `closes`)
  if (!closes.locksUp) look();
  shut();
}
// ends the connection though something may still wait to go out
function cut() {
  if (!pc) return;
  endLines();
  whenAnswered(() => pc.close());
}
const sendBytes = (key, base64, size) => send(key, decode(base64), size);
const configure = (it) => pc.setConfiguration(it);
return {
  // whether the app is closing it gracefully, so that a failure needn't cut what still waits to go out
  get closing() { return ending; },
  start, openChannel, send, sendBytes, closeChannel, step, restart, offer, answer, setLocal, setRemote, addCandidate, configure, tellStats, tellLineStats, close, cut,
  addTrack, settled, addTransceiver, setTrack, removeTrack, setStreams, setDirection, stopLine, hear, hushLine, shadeLine, watch, hearLines, setPlayout, setRecording, setParameters, preferCodecs, sendTones,
  senderOf, receiverOf, playedNow, startAgain, ask,
};
