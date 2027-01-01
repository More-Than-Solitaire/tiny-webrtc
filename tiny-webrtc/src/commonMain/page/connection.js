function tell(type, value, key) {
  bridge.post(number + ' ' + type + ' ' + (key || 0) + '\n' + (value === undefined ? '' : value));
}
main = true;
whenAtRest = (then) => {
  const waits = pc && rests(pc.getTransceivers(), true);
  if (waits) waits.then(then); else then();
};
const known = { local: '', remote: '', link: 'new', ice: 'new' };
function describe() {
  const say = (name, it) => {
    const text = it && it.type && it.sdp ? it.type + '\n' + (name === 'local' ? bounded(toApp(it.sdp)) : withTones(it.sdp)) : '';
    if (text === known[name]) return;
    known[name] = text;
    post(name, text);
  };
  say('local', pc.localDescription);
  say('remote', pc.remoteDescription);
}
function follow() {
  const state = linkState();
  if (state !== known.link) {
    known.link = state;
    if (state === 'connected') followLines();
    post('connection', state);
  }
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
let yields = false;
let phase;
const ufrags = new Set();
function gather(state) { if (state !== phase) post('gathering', phase = state); }
function start(configuration, rollsBack) {
  yields = rollsBack;
  if (chromium < 100) post('losesEmpty');
  configuration.sdpSemantics = 'unified-plan';
  if (isSealed) {
    if (!(chromium >= 109 || window.holdsBack) || !window.isSecureContext || !window.crypto || !crypto.subtle || !(window.RTCRtpScriptTransform || RTCRtpSender.prototype.createEncodedStreams)) {
      return fail(new Error("This web view can't encrypt audio and video"));
    }
    configuration.encodedInsertableStreams = true;
  }
  try {
    pc = new RTCPeerConnection(configuration);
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
    if (!it || !it.candidate) return;
    describe();
    if (ufrags.size < ufrags.add(it.usernameFragment).size) gather('gathering');
    post('candidate', [it.sdpMLineIndex, it.sdpMid, it.url || e.url || '', it.candidate].join('\n'));
  };
  pc.onicecandidateerror = (e) => post('unreachable', [e.address || '', e.port || 0, e.errorCode, e.url, e.errorText].join('\n'));
  pc.onnegotiationneeded = () => {
    if (!isNeeded) post('needed');
    isNeeded = true;
  };
  pc.ondatachannel = (e) => {
    post('id', e.channel.id, arrived - 1);
    arrive(e.channel);
  };
}
function openChannel(key, label, options) {
  let c;
  try { c = pc.createDataChannel(label, options); } catch (e) { return post('refused', e, key); }
  c.addEventListener('open', () => post('id', c.id, key));
  use(c, key);
  if (options.negotiated) agreed.push(options.id);
}
let steps = Promise.resolve(), running = 0;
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
let restarts = false;
function restart() {
  if (pc.restartIce) return pc.restartIce();
  restarts = true;
  if (pc.signalingState === 'stable') post('needed');
}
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
function setLocal(it) {
  if (it) return pc.setLocalDescription({ type: it.type, sdp: unbounded(toWeb(it.sdp)) });
  const answers = pc.signalingState === 'have-remote-offer' || pc.signalingState === 'have-local-pranswer';
  return (answers ? answer() : offer({})).then((made) => pc.setLocalDescription(made));
}
const fitted = [];
const versionOf = (sdp) => (/^o=\S+ (\S+ \S+)/m.exec(sdp) || [])[1];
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
  if (chromium < 71) it.sdp = it.sdp.replace(/^a=extmap-allow-mixed\r?\n/gm, '');
  const seen = fits.to(fitTones(it.sdp), isSealed), before = theirs;
  if (it.type !== 'rollback') theirs = it.sdp;
  if (seen !== it.sdp) {
    fitted.unshift(it.sdp);
    fitted.length = Math.min(2, fitted.length);
  }
  return pc.setRemoteDescription({ type: it.type, sdp: seen }).then(() => {
    if (it.type === 'answer' && hasData(pc.localDescription.sdp)) dropChannels();
  }, (e) => { theirs = before; throw e; });
}
function addCandidate(it) {
  if (!pc.remoteDescription || !pc.remoteDescription.sdp) throw 'There is no description of the other side yet';
  const index = pc.remoteDescription.sdp.split(/^m=/m).slice(1).findIndex((part) => part.split(/\r?\n/).indexOf('a=mid:' + it.sdpMid) >= 0);
  if (index >= 0) it.sdpMLineIndex = index;
  return pc.addIceCandidate(it).catch((e) => { if (it.candidate) throw e; });
}
let stats = '[]', asked = Promise.resolve();
function listed(all) {
  const list = [];
  all.forEach((it) => list.push(it));
  return JSON.stringify(list);
}
function look() {
  asked = ask(pc).then((all) => { stats = listed(all); }).catch(() => {});
}
function tellLineStats(question, key, isSender) {
  const it = !ending && anyLine(key);
  const all = it ? ask(isSender ? it.t.sender : it.t.receiver).then(listed) : Promise.reject();
  all.catch(() => '[]').then((list) => tell('stats', list, question));
}
function tellStats(question) {
  if (!ending && pc) look();
  asked.then(() => tell('stats', stats, question));
}
function close() {
  if (!pc) return post('shut');
  shared = true;
  endLines();
  if (!closes.locksUp) look();
  shut();
}
function cut() {
  if (!pc) return;
  endLines();
  whenAnswered(() => pc.close());
}
const sendBytes = (key, base64, size) => send(key, decode(base64), size);
const configure = (it) => pc.setConfiguration(it);
return {
  start, openChannel, send, sendBytes, closeChannel, step, restart, offer, answer, setLocal, setRemote, addCandidate, configure, tellStats, tellLineStats, close, cut,
  addTrack, settled, addTransceiver, setTrack, removeTrack, setStreams, setDirection, stopLine, hear, hushLine, shadeLine, watch, hearLines, setPlayout, setRecording, setParameters, preferCodecs, sendTones,
  senderOf, receiverOf, playedNow, startAgain, ask,
};
