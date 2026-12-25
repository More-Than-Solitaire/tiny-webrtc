function tell(type, value, key) {
  const text = type + ' ' + (key || $MAIN) + '\n' + (value === undefined ? '' : value);
  if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
}
let full = false;
// Android throws when the app has no memory left for a message
function post(type, value, key) {
  if (full) return;
  try { tell(type, value, key); } catch (e) { overflow(); }
}
// Fails the connection for a message the app has no room for. What comes after it, from any channel, mustn't arrive as if
// nothing were missing, not even that a channel closed; and telling the app can take a few tries, as that needs memory too.
function overflow() {
  full = true;
  try { tell('failed', 'The app has no memory left for a message'); full = false; } catch (e) { later(100).then(overflow); }
}
const fail = (e) => post('failed', e);
// spreading all the bytes at once overflows the stack
function encode(buffer) {
  const bytes = new Uint8Array(buffer);
  let text = '';
  for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192));
  return btoa(text);
}
const decode = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
// the channels there are, by what the app calls them
const channels = new Map();
// what opens the app's channels that can't be made yet
const held = new Map();
let pc, theirs = '', offering = false, named = false, main = false, ending = false, arrived = 0, largest = 0, handed = 0;
// the largest message in the other side's SDP, for web views that don't say or, like Chrome 74, don't follow it; WebRTC assumes 65536 when it isn't there, and 0 is no limit
function described() {
  const size = /^a=max-message-size:(\d+)/m.exec(theirs);
  return size ? Number(size[1]) || Infinity : 65536;
}
// the event fires once the buffer falls to the threshold, so halving it each time follows a long send down to 0
function report(it) {
  const waiting = it.c.bufferedAmount;
  it.c.bufferedAmountLowThreshold = Math.floor(waiting / 2);
  post('sent', Math.max(0, it.taken - waiting), it.key);
}
function use(c, key) {
  const it = { c: c, key: key, taken: 0, waiting: 0, recent: 0, count: 0, before: 0, used: false, closing: false, early: null, ready: false, settled: null };
  it.gone = new Promise((done) => {
    it.end = () => { if (channels.delete(key)) post('closed', '', key); done(); };
  });
  channels.set(key, it);
  c.binaryType = 'arraybuffer';
  // a web view that doesn't say how much it can send itself sends 256 KB at most, and breaks up what's longer
  c.onopen = () => {
    // The other side can be connected a second or more before this one, if a packet gets lost. WebRTC says that a channel is open all the same, but
    // only keeps what comes for it until then, and throws that away if the other side closes it first.
    it.settled = later($SETTLES_MS);
    const sctp = pc.sctp;
    if (sctp && sctp.state === 'connecting') sctp.addEventListener('statechange', () => { it.ready = it.ready || c.readyState === 'open'; });
    else it.ready = true;
    post('open', Math.min((pc.sctp && pc.sctp.maxMessageSize) || 262144, described()), key);
    if (key === $MAIN) release();
    // see closeChannel
    if (it.closing) finishClosing(it);
  };
  // closing the connection right after can drop the channel's close, and the other side would wait for a timeout
  c.onclose = () => {
    if (it.closing) return later(300).then(it.end);
    // without SCTP, one of the sides takes no channels, and nothing was sent
    const sctp = pc.sctp;
    if (!it.ready && sctp && sctp.state !== 'closed' && channels.delete(key)) post('refused', 'The other side closed it before this side was ready; what was sent in it may be lost', key);
    it.end();
  };
  c.onbufferedamountlow = () => report(it);
  c.onmessage = (e) => {
    it.ready = true;
    if (typeof e.data === 'string') return post('text', e.data, key);
    let text;
    try { text = encode(e.data); } catch (error) { return overflow(); }
    post('bytes', text, key);
  };
}
// the ids of the channels that aren't announced, and the line that tells the other side about them
const agreed = [];
let ids = '';
// Opens the channels whose ids both sides agreed on, each a key, a label and options. That's before there's any description, as WebRTC
// drops what comes for one that isn't open yet, without telling either side.
function agree(all) {
  (all || []).forEach((it) => {
    if (it[0] === $MAIN) main = true;
    use(pc.createDataChannel(it[1], it[2]), it[0]);
    agreed.push(it[2].id);
  });
}
// the lowest id WebRTC has for a channel of the side that uses [id]: one has the even ones, and the other the odd ones
function lowest(id) {
  let it = id % 2;
  while (agreed.indexOf(it) >= 0) it += 2;
  return it;
}
// Takes a channel the other side opened. Its main one comes first, unless the network lost it and was quicker with another; ids start
// at the lowest there is and go up.
function arrive(c) {
  const overtook = c.id > lowest(c.id) && theirs.indexOf('$MAIN_IS_FIRST') >= 0;
  const key = main || overtook ? --arrived : $MAIN;
  if (key === $MAIN) main = true;
  // Chrome 74 has another name for the lifetime, and 65535 for no limit
  const old = c.maxPacketLifeTime === undefined;
  const limit = (n) => (n === null || n === undefined || (old && n === 65535) ? '' : n);
  const options = [c.ordered, limit(c.maxRetransmits), limit(old ? c.maxRetransmitTime : c.maxPacketLifeTime), c.label.length];
  post('channel', options.join('\n') + '\n' + c.label + c.protocol, key);
  use(c, key);
  // Web views like Chrome 124 say that it's open a moment before WebRTC has opened it, and drop what's sent until then without an error. Chrome 69
  // and 74 don't drop it.
  if (closes.locksUp) return;
  const it = channels.get(key);
  it.early = [];
  const flush = () => {
    const early = it.early;
    it.early = null;
    early.forEach((message) => put(it, message.data, message.size));
  };
  reallyOpen(c.id, 50).then(flush, flush);
}
// Returns once WebRTC says that the channel [id] isn't connecting any more, or after [tries] if it says nothing about it. That can take a
// few, as what it says can be 50 ms old.
function reallyOpen(id, tries) {
  return ask(pc).then((stats) => {
    let state;
    // the second name is Chrome 74's
    stats.forEach((s) => { if (s.type === 'data-channel' && (s.dataChannelIdentifier === id || s.datachannelid === id)) state = s.state; });
    if (state === 'connecting' || (!state && tries > 0)) return later(10).then(() => reallyOpen(id, tries - 1));
  });
}
// whether a line of an SDP, from after its `m=`, is turned down or ended
const isOff = (line) => /^\S+ 0 /.test(line) && !/^a=bundle-only/m.test(line);
// the lines of an SDP that are in use
const usedLines = (sdp) => sdp.split(/^m=/m).slice(1).filter((it) => !isOff(it));
const isData = (line) => line.indexOf('application') === 0;
// whether an SDP has a line for channels that's in use
const hasData = (sdp) => usedLines(sdp).some(isData);
// Ends a connection whose first description of the other side has nothing for this one: without any line in use no link ever comes up, and
// one with only audio or video is of no use to an app that has channels only.
function checkUse() {
  const media = extras.answering.length > 0;
  if (!usedLines(theirs).some((it) => media || isData(it))) throw 'The other side takes no data channels' + (media ? ', audio or video' : '');
}
// ends this side's channels if the other side takes none, as not every web view does, and one would wait forever
function dropChannels() {
  if (hasData(theirs)) return;
  held.forEach((make, key) => post('refused', $NO_DATA, key));
  held.clear();
  channels.forEach((it) => drop(it));
}
// not `open`, which would replace the browser's own
function openChannel(key, label, options) {
  // before there's one, Chrome 69 has an empty one
  if ([pc.localDescription, pc.remoteDescription].some((it) => it && it.sdp && !hasData(it.sdp))) return post('refused', $NO_DATA, key);
  const make = () => { try { use(pc.createDataChannel(label, options), key); } catch (e) { post('refused', e, key); } };
  const first = channels.get($MAIN);
  // a channel that's made between the offer and the connection can take the lowest id before the main one has its own
  if (offering && first && first.c.readyState === 'connecting') held.set(key, make); else make();
}
// makes the channels that waited for the main one
function release() {
  const all = Array.from(held.values());
  held.clear();
  all.forEach((make) => make());
}
// the numbers the app gave to the steps that made this side's description, which want to know about it
let current = [];
const say = (type, value) => current.forEach((number) => post(type, value, number));
// the username fragments whose candidates are all found; an offer that keeps them has nothing to look for
const complete = [];
// the id of an SDP's session, and its version, which goes up with each description a side makes
const origin = (sdp) => (/^o=\S+ (\S+) (\S+)/m.exec(sdp) || []).slice(1);
// Whether this side still looks for candidates though it knows some for this username fragment. When the line that all share their way with
// ends, they get another way with the same one, and those there were are left in the line that ended.
function isMoving(sdp) {
  const first = (/^a=group:BUNDLE (\S+)/m.exec(sdp) || [])[1], line = sdp.split(/^m=/m).find((it) => it.split('\r\n').indexOf('a=mid:' + first) >= 0);
  return !!line && line.indexOf('a=candidate:') < 0 && sdp.indexOf('a=candidate:') >= 0;
}
// tells the app this side's description, with the candidates found so far
function describe() {
  const own = pc.localDescription;
  if (!own) return;
  const answers = own.type === 'answer' ? '$ANSWERS' + origin(theirs).join(' ') + '\r\n' : '';
  say('sdp', own.sdp + (named ? '$MAIN_IS_FIRST\r\n' : '') + ids + answers);
  if (complete.indexOf(ufrags(own.sdp)[0]) >= 0 && !isMoving(own.sdp)) say('gathered');
}
// Takes note that the step [number] made this side's description, or that it's about the one [others] made. Steps that still look for
// candidates of the description before it would wait forever.
function made(number, others) {
  if (!others) say('undone');
  current = (others || []).concat(number);
  describe();
  say('described');
}
// Tells the app about a candidate of this side, or that there are no more if it's null. A web view may say that too with an empty
// one, for each part of the SDP, and the app needs it once.
function found(candidate) {
  // join leaves out what's null or undefined
  const say = (index, ufrag, mid, text) => post('candidate', [index, ufrag, mid, text].join('\n'));
  if (candidate && candidate.candidate) say(candidate.sdpMLineIndex, candidate.usernameFragment, candidate.sdpMid, candidate.candidate);
  if (candidate) return;
  // says whose candidates end, as a later description of this side has its own
  const line = (name) => (new RegExp('^a=' + name + ':(.*)$', 'm').exec(pc.localDescription.sdp) || [])[1];
  say(0, line('ice-ufrag'), line('mid'), '');
}
const ufrags = (sdp) => sdp.match(/^a=ice-ufrag:.*$/gm) || [];
// those of the other side's earlier descriptions, and of offers of it that weren't taken
const past = [];
// the other side's candidates that came before the description they belong to, as functions that add them
let early = [];
// Adds a candidate of the other side, which the app calls [number], now or once there's a description it can belong to
function addCandidate(number, candidate) {
  const added = (e) => post('added', number + '\n' + (e || ''));
  // Chrome 74 refuses the news that there are no more, and no web view needs it
  const refused = (e) => added(candidate.candidate ? e : '');
  const add = () => {
    if (!pc.remoteDescription) return early.push(add);
    const sdp = pc.remoteDescription.sdp;
    const has = (text, line) => text.split(/\r?\n/).indexOf(line) >= 0;
    // Chrome takes one of another description without a word, and never uses it. It's only in the text for a page that leaves it out.
    const ufrag = candidate.usernameFragment || (/ ufrag (\S+)/.exec(candidate.candidate) || [])[1];
    const line = 'a=ice-ufrag:' + ufrag;
    if (ufrag && !has(sdp, line)) {
      if (past.indexOf(line) < 0) return early.push(add);
      return refused('It belongs to an earlier description, or to one that was refused');
    }
    // the mid decides where it belongs, but Chrome 74 goes by the index, and by 0 if there's none
    const index = sdp.split(/^m=/m).slice(1).findIndex((part) => has(part, 'a=mid:' + candidate.sdpMid));
    if (index >= 0) candidate.sdpMLineIndex = index;
    new Promise((done) => done(pc.addIceCandidate(candidate))).then(() => added(), refused);
  };
  // one that doesn't say which description it belongs to means the one that's on its way in
  steps.then(add);
}
// adds the candidates that waited for the description there is now, and refuses those that wait for none
function addEarly() {
  const all = early;
  early = [];
  all.forEach((add) => add());
}
function connect(configuration) {
  each('connecting', configuration);
  pc = new RTCPeerConnection(configuration);
  pc.onicecandidate = (e) => { describe(); found(e.candidate); };
  pc.onicegatheringstatechange = () => {
    if (pc.iceGatheringState !== 'complete' || !pc.localDescription) return;
    complete.push(ufrags(pc.localDescription.sdp)[0]);
    describe();
  };
  onLink(linked);
  pc.ondatachannel = (e) => arrive(e.channel);
}
function offer(configuration, label, options, line, others) {
  offering = true;
  // a connection without a main channel has no label for it
  named = main = label !== null;
  ids = line || '';
  try {
    connect(configuration);
    agree(others);
    if (named) use(pc.createDataChannel(label, options), $MAIN);
    each('offering');
    pc.createOffer().then((it) => pc.setLocalDescription(it)).then(() => made($MAIN)).catch(fail);
  } catch (e) { fail(e); }
}
function answer(configuration, sdp, all) {
  const refusal = stale(sdp);
  if (refusal) return fail(refusal);
  theirs = sdp;
  try {
    connect(configuration);
    agree(all);
    post('data', hasData(sdp));
    dropChannels();
    pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(checkUse).then(createAnswer).then((it) => pc.setLocalDescription(it)).then(() => {
      each('answered');
      made($MAIN);
    }).catch(fail);
  } catch (e) { fail(e); }
}
// What the script for media (media.js) and those after it do besides: before the connection is made, with its configuration; before the first
// offer; with the other side's next description, which one that returns a reason refuses; before an answer, with all the lines for media;
// once an answer is in place, or was refused after all; when the connection closes; and for the stats, a promise of lines for the app
const extras = { connecting: [], offering: [], checking: [], answering: [], answered: [], refused: [], closing: [], stats: [] };
const each = (when, what) => extras[when].forEach((it) => it(what));
// answers the other side's offer, and turns down the media in it that this side doesn't want, which would arrive for nothing
function createAnswer() {
  // web views from before 2018 have neither
  const lines = pc.getTransceivers ? pc.getTransceivers() : [];
  lines.forEach((line) => { if (!line.stopped) line.direction = 'inactive'; });
  each('answering', lines);
  return pc.createAnswer();
}
// what's after the first offer and answer, one step after another
let steps = Promise.resolve();
// Runs a step, which the app calls [number]. One that fails leaves the connection as it was.
function step(number, run) {
  steps = steps.then(run).catch((e) => post('rejected', e, number));
}
// whether the next offer has to restart ICE, and whether the one that waits for its answer does; null if none does
let restart = false, asked = null;
// this side's SDP from before the offer that waits for its answer, which web views only tell from Chrome 70 on
let agreedOn = '';
// Makes a new offer. One that waits for its answer goes out again as it is, as it may not have got there.
function offerAgain(number) {
  step(number, () => {
    if (pc.signalingState === 'have-local-offer') return made(number, current);
    const restarts = restart;
    restart = false;
    agreedOn = pc.localDescription.sdp;
    return pc.createOffer({ iceRestart: restarts }).then((it) => pc.setLocalDescription(it)).then(() => {
      asked = { restarts: restarts };
      made(number);
      remind($REMIND_S);
    }, (e) => { restart = restart || restarts; throw e; });
  });
}
// The other side's offers that didn't count, as this side made one too. It may answer that one with the same username fragment, so whether their
// candidates are of use only shows then.
let outdone = '';
// Answers a new offer. When both sides made one, each has to know which counts without asking: that of the side that offered first.
function answerAgain(number, sdp) {
  step(number, () => {
    const own = pc.signalingState === 'have-local-offer';
    const refusal = stale(sdp);
    if (refusal) {
      forget(sdp, theirs);
      throw refusal;
    }
    if (own && offering) {
      outdone += sdp + '\n';
      throw 'This side made an offer too, and that one counts';
    }
    const before = theirs;
    return (own ? undo(sdp) : Promise.resolve()).then(() => {
      theirs = sdp;
      return pc.setRemoteDescription({ type: 'offer', sdp: sdp });
    }).then(createAnswer).then((it) => pc.setLocalDescription(it)).then(() => {
      // new candidates are what this side wanted too
      if (ufrags(sdp)[0] !== ufrags(before)[0]) restart = false;
      each('answered');
      made(number);
      taken(before);
    }, (e) => {
      theirs = before;
      const refuse = () => { each('refused'); settle(); throw e; };
      return pc.signalingState === 'have-remote-offer' ? pc.setRemoteDescription({ type: 'rollback' }).then(refuse, refuse) : refuse();
    });
  });
}
function accept(number, sdp) {
  step(number, () => {
    const before = theirs;
    const offered = (/^$ANSWERS(.*)$/m.exec(sdp) || [])[1];
    let refusal = stale(sdp);
    if (pc.signalingState !== 'have-local-offer') refusal = 'There is no offer it could answer';
    // it would leave the two sides with candidates that don't fit
    else if (offered && offered !== origin(pc.localDescription.sdp).join(' ')) refusal = 'It answers another offer';
    else if (asked && asked.restarts && ufrags(sdp)[0] === ufrags(before)[0]) refusal = 'It answers an earlier offer';
    if (refusal) throw refusal;
    theirs = sdp;
    // before the web view closes the channels for it, which mustn't end the connection
    if (!before) post('data', hasData(sdp));
    return pc.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => {
      asked = null;
      if (!before) {
        // the answer was taken, so there won't be a better one
        try { checkUse(); } catch (e) { return fail(e); }
        dropChannels();
      }
      each('answered');
      post('accepted', '', number);
      taken(before);
    }, (e) => { theirs = before; throw e; });
  });
}
// Why [sdp] can't follow the other side's last description, or undefined if WebRTC may take it. WebRTC would take both, and lose the
// connection.
function stale(sdp) {
  const prints = (it) => it.match(/^a=fingerprint:.*$/gm) || [];
  const known = prints(theirs);
  const its = prints(sdp);
  if (known.length > 0 && its.length > 0 && !its.some((it) => known.indexOf(it) >= 0)) return 'It belongs to another connection';
  // some don't count their versions, so only one that went down says something
  const then = origin(theirs), now = origin(sdp);
  if (now[0] === then[0] && Number(now[1]) < Number(then[1])) return 'It was made before the last one';
  return extras.checking.map((it) => it(sdp)).find((it) => it);
}
// refuses the candidates of the other side's description [sdp], unless they belong to [kept] too
function forget(sdp, kept) {
  ufrags(sdp).forEach((it) => { if (ufrags(kept).indexOf(it) < 0) past.push(it); });
  addEarly();
}
// goes on after the other side's description replaced [before]
function taken(before) {
  forget(before + '\n' + outdone, theirs);
  outdone = '';
  remind($REMIND_S);
  settle();
}
// Takes back this side's offer, as the other side's [sdp] counts. That one is tried on another connection first: once this
// side's is gone, there's no way back from a bad one. The other side's last description answers the offer just as well as a rollback would take it
// back, as nothing changes with it. Web views from before 2020 have none, and in Chrome 159 the other side's video stands still after one.
function undo(sdp) {
  const trial = new RTCPeerConnection();
  return trial.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => trial.close(), (e) => { trial.close(); throw e; }).then(() => {
    if (asked.restarts) restart = true;
    asked = null;
    say('undone');
    current = [];
    const active = /^a=setup:active/m.test(agreedOn);
    const answer = theirs.replace(/^a=setup:actpass/gm, 'a=setup:' + (active ? 'passive' : 'active'));
    return pc.setRemoteDescription({ type: 'answer', sdp: answer }).catch((e) => pc.setLocalDescription({ type: 'rollback' }).catch(() => { throw e; }));
  });
}
// asks the app for an offer if one is needed and can be made
function settle() {
  if (restart && !ending && pc.signalingState === 'stable') post('needed');
}
function restartIce() {
  restart = true;
  settle();
}
// how long an ICE restart has to get a failed link back, how long it's been trying, and how long until the app is asked for an
// offer, all in s
let patience = 0, failed = 0, reminder = 0, watching = false;
// The state of the link. Web views from before 2019, such as Chrome 69, only tell that of ICE, which has other names for two of them.
function linkState() {
  return pc.connectionState || { checking: 'connecting', completed: 'connected' }[pc.iceConnectionState] || pc.iceConnectionState;
}
// has [follow] run whenever that changes, and nothing else
function onLink(follow) {
  if (pc.connectionState) pc.onconnectionstatechange = follow; else pc.oniceconnectionstatechange = follow;
}
// follows the link
function linked() {
  const state = linkState();
  if (state === 'connected') failed = 0;
  if (state === 'failed' && patience > 0) failed = failed || 1;
  post('link', failed && state === 'failed' ? 'disconnected' : state);
  // the side that offered first goes first, so that they needn't both
  if (lost() && !asked) remind(offering ? $FIRST_ASKS_S : $OTHER_ASKS_S);
  if (lost() && !resending) recover();
}
const lost = () => linkState() === 'disconnected' || linkState() === 'failed';
// for how many more seconds with a link something that was sent in an outage may still be waiting, as old web views can take long to try it again
let resending = 0;
// For how many seconds after an outage nothing going out says nothing. WebRTC takes the outage for the time an answer takes, and waits up to 3 times
// as long before it sends something again. A web view needs up to 6 s until it says that the link is down.
let deaf = 0;
const isDeaf = () => resending > $GIVE_UP_LATE_S - deaf;
// Counts those down once the link is back. Closing waits for them, though nothing goes out meanwhile; without a link, it doesn't.
function recover() {
  let down = 6;
  resending = $GIVE_UP_LATE_S;
  deaf = 3 * down;
  const tick = () => later(1000).then(() => {
    if (linkState() === 'closed') return;
    if (lost()) {
      resending = $GIVE_UP_LATE_S;
      deaf = Math.min(resending, 3 * ++down);
    } else {
      resending--;
    }
    if (ending && !lost()) post('sending');
    if (resending > 0) tick();
  });
  tick();
}
// Asks the app for an offer in [seconds], and again and again, for as long as the link is down or an offer isn't answered. Counts the
// seconds the page runs, as the system may have paused it.
function remind(seconds) {
  reminder = seconds;
  if (watching) return;
  watching = true;
  const tick = () => later(1000).then(() => {
    watching = !ending && (lost() || asked !== null || failed > 0);
    if (!watching) return;
    if (failed > 0 && failed++ >= patience) return post('link', 'failed');
    if ((lost() || asked) && --reminder <= 0) {
      reminder = $REMIND_S;
      if (!asked) restart = true;
      post('needed');
    }
    tick();
  });
  tick();
}
function send(key, data, size) {
  const it = channels.get(key);
  if (!it) return;
  it.used = true;
  if (it.early) it.early.push({ data: data, size: size }); else put(it, data, size);
}
function put(it, data, size) {
  if (it.c.readyState !== 'open') return;
  try { it.c.send(data); count(it, size); report(it); } catch (e) { post('refused', e, it.key); closeChannel(it.key); }
}
// counts a message, and those among the last 3 MB of its channel at least
function count(it, size) {
  it.taken += size;
  // an empty one counts too
  handed += size + 1;
  it.recent += size;
  it.count++;
  if (it.recent > 3e6) { it.before = it.count; it.recent = it.count = 0; }
  largest = Math.max(largest, size);
  if (closes.lull === 1 || clearing) return;
  clearing = true;
  clear();
}
const later = (ms) => new Promise((done) => setTimeout(done, ms));
// the questions for stats that aren't answered yet
const asking = new Set();
// asks [of], which is the connection or one of its receivers, for its stats
function ask(of) {
  const answer = of.getStats();
  const end = () => asking.delete(answer);
  asking.add(answer);
  answer.then(end, end);
  return answer;
}
// how many bytes the connection has sent and received, but for media, and whether it has some; and what the app had given it for its channels
function traffic() {
  return ask(pc).then((stats) => {
    const bytes = { sent: 0, received: 0, media: false, handed: handed };
    stats.forEach((s) => {
      // media is never quiet, and says nothing about the channels
      const sign = { 'candidate-pair': 1, 'outbound-rtp': -1, 'inbound-rtp': -1 }[s.type] || 0;
      if (sign < 0) bytes.media = true;
      bytes.sent += sign * ((s.bytesSent || 0) + (s.headerBytesSent || 0));
      bytes.received += sign * ((s.bytesReceived || 0) + (s.headerBytesReceived || 0));
    });
    return bytes;
  });
}
// How channels close, by the web view, whose Chrome has this version, or NaN in WebKit.
// `lull` is for how many quarters of a second nothing may go out until there's nothing left. WebRTC throws away what a channel that closes hasn't
// sent yet. Before Chrome 125, and in WebKit for all this page knows, that's up to 2 MB that aren't in the buffered amount. They can wait for a
// lost packet, which WebRTC only sends again every 3 s if it keeps getting lost.
// `giveUp` is how long the other side has to close a channel whose id was agreed on, in s, and `tells` whether it hears that something may be lost.
// Chrome 69 and 74 have an older SCTP that sends it all. Before Chrome 80 all of it is as it was in 0.4.0, though what's sent last in a channel with an
// id can get lost: with longer waits, Chrome 69 locked up more often, before the page stopped asking for stats then (see ROADMAP.md).
// `locksUp` is whether a connection mustn't end while it's asked for stats: in Chrome 69, no other of the app may work any more after that.
const chromium = Number((/Chrome\/(\d+)/.exec(navigator.userAgent) || [])[1]);
const closes = chromium < 80 ? { lull: 1, giveUp: $GIVE_UP_OLD_S, tells: false, locksUp: true } : { lull: chromium >= 125 ? 1 : 13, giveUp: $GIVE_UP_S, tells: true, locksUp: false };
// Whether something went out between two looks at the traffic, though it's only a packet that's sent again. That can't be told from media or from
// what other channels send, and says false then.
const again = (then, now) => !now.media && now.handed === then.handed && now.sent - then.sent > 1000 + now.received - then.received;
// what `handed` was when all of it was known to be out, and whether the page is finding that out
let cleared = 0, clearing = false;
// Looks whether everything is out once the app has sent nothing for a second, so that a channel that closes later needn't wait. [quiet] is the
// traffic at the first look, and the second is 4 s after it. Shortly after an outage, that says nothing.
function clear(quiet) {
  const last = handed;
  later(quiet ? 4000 : 1000).then(() => (handed === last && !isDeaf() ? traffic() : null)).then((now) => {
    if (!now || !quiet || again(quiet, now) || now.sent - quiet.sent > 32000 + (now.received - quiet.received) / 5) return clear(now);
    cleared = now.handed;
    clearing = false;
  }).catch(() => { clearing = false; });
}
// Waits until nothing more of a channel goes out. [since] is what the connection had sent when the buffer was empty, [quiet] its traffic when
// it fell silent, and [quarters] for how long it's been. Says `sending` as long as something goes out, however slowly.
function drained(it, since, quiet, quarters) {
  if (it.c.readyState !== 'open') return Promise.resolve();
  if (it.early) return later(10).then(() => drained(it));
  if (it.c.bufferedAmount > 0) {
    if (it.c.bufferedAmount !== it.waiting) post('sending');
    it.waiting = it.c.bufferedAmount;
    return later(50).then(() => drained(it));
  }
  return traffic().then((before) => later(250).then(traffic).then((after) => {
    const sent = after.sent - before.sent;
    const from = since === undefined ? before.sent : since;
    // Other channels may never be quiet, but they take turns, a message each. So what this one has left, a little over 2 MB at most, is out
    // once each of the others could have sent its largest message for every one of this. The rest is room for headers and resends.
    const others = channels.size - 1;
    const enough = others > 0 ? 3e6 * channels.size + (it.before + it.count) * largest * others : Infinity;
    // answering what the other side sends takes bytes too, but far fewer than it sends
    if (sent > 2000 + (after.received - before.received) / 5) {
      if (after.sent - from >= enough) return;
      post('sending');
      return drained(it, from);
    }
    if (closes.lull === 1 || !it.used || cleared === handed) return;
    // a packet that's sent again isn't worth a `sending`, which would go on forever if the other side hangs.
    const start = quiet || before;
    if (isDeaf() || again(start, after)) return drained(it, from);
    const silent = (quarters || 0) + 1;
    if (silent < closes.lull) return drained(it, from, start, silent);
  }));
}
// closes a channel once what waits in it is out, and returns when it's gone
function closeChannel(key) {
  if (held.delete(key)) return post('closed', '', key);
  const it = channels.get(key);
  if (!it || it.closing) return it && it.gone;
  it.closing = true;
  if (it.c.readyState !== 'connecting') {
    if (it.used) finishClosing(it); else closeOpen(it);
  } else if (!ending && (it.c.negotiated || (key === $MAIN && offering))) {
    // The other side would go on sending in a channel whose id both know, or take the next one for the main one. So this one still opens,
    // and closes then. The app needn't wait for it.
    post('closed', '', key);
  } else {
    drop(it);
  }
  return it.gone;
}
// closes a channel once what waits in it is out
function finishClosing(it) {
  const done = () => closeOpen(it);
  drained(it).then(() => it.settled).then(done, done);
}
// Closes a channel that's open. If its id was agreed on, the other side may never have opened it, and then WebRTC waits forever for
// that side to close it too.
function closeOpen(it) {
  it.c.close();
  if (it.c.negotiated) giveUp(it, closes.giveUp);
}
// whether what was sent in a channel may not have got there
let unsure = false;
// Ends a channel after [seconds] with a link. Without one, what was sent last may still be on its way, and old web views can take long
// to try it again once the link is back.
function giveUp(it, seconds) {
  later(1000).then(() => {
    if (channels.get(it.key) !== it) return;
    // the app would end the page 30 s after the last one, and timers can run late
    if (closes.tells && !lost()) post('sending');
    if (seconds > 1) return giveUp(it, lost() ? $GIVE_UP_LATE_S : seconds - 1);
    unsure = unsure || (closes.tells && it.used);
    it.end();
  });
}
// closes a channel that hasn't opened, which some web views don't tell
function drop(it) {
  it.c.close();
  it.c.onclose();
}
function shut() {
  // The other side takes a goodbye as a sign that it has everything. Without one it has a `failure`, once it notices.
  const end = () => { if (pc && !unsure) pc.close(); post('shut'); };
  // the app may end the page 500 ms after the last channel closed, answered or not
  const finish = () => {
    if (closes.locksUp && asking.size > 0) Promise.race([Promise.all(Array.from(asking, (it) => it.catch(() => {}))), later(400)]).then(end); else end();
  };
  ending = true;
  // nobody expects to be heard or seen after closing, though what was sent before may take a while
  each('closing');
  held.clear();
  channels.forEach((it) => { if (it.closing && it.c.readyState === 'connecting') drop(it); });
  // again, for channels that arrive meanwhile
  const next = () => (channels.size > 0 ? Promise.all(Array.from(channels.keys(), closeChannel)).then(next) : finish());
  if (pc) onLink(() => { if (linkState() === 'failed') finish(); else if (lost() && !resending) recover(); });
  next();
}
// Posts how the connection is doing as the answer to [question]: both ends of the route, the round trip in seconds, bytes sent and
// received, a line with those of each channel, and what audio.js has; empty for what isn't known. Goes past post, as running out of memory for this loses no message.
function stats(question) {
  const known = (n) => (typeof n === 'number' ? n : '');
  ask(pc).then((all) => {
    let transport = {};
    const lines = [];
    all.forEach((s) => {
      if (s.type === 'transport') transport = s;
      // one that's closed can have the id of another, and one that's open for the app can still be connecting here
      if (s.type !== 'data-channel' || s.state === 'closing' || s.state === 'closed') return;
      // Chrome 74 has another name for the id
      const id = s.dataChannelIdentifier === undefined ? s.datachannelid : s.dataChannelIdentifier;
      channels.forEach((it) => { if (it.c.id === id) lines.push([it.key, known(s.bytesSent), known(s.bytesReceived)].join(' ')); });
    });
    const pair = all.get(transport.selectedCandidatePairId) || {};
    const kind = (id) => (all.get(id) || {}).candidateType || '';
    const route = [kind(pair.localCandidateId), kind(pair.remoteCandidateId), known(pair.currentRoundTripTime)];
    const start = route.concat(known(transport.bytesSent), known(transport.bytesReceived), lines);
    return Promise.all(extras.stats.map((it) => it())).then((more) => start.concat(...more).join('\n'));
  }).catch(() => '').then((text) => tell('stats', text, question));
}
