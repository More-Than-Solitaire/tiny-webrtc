// The offers and answers of this library's own connections. channels.js comes before it, with the channels and the variables both use.
function tell(type, value, key) {
  const text = type + ' ' + (key || $MAIN) + '\n' + (value === undefined ? '' : value);
  if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
}
// the line that tells the other side about the ids of the channels that aren't announced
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
// Ends a connection whose first description of the other side has nothing for this one: without any line in use no link ever comes up, and
// one with only audio or video is of no use to an app that has channels only.
function checkUse() {
  const media = extras.answering.length > 0;
  if (!usedLines(theirs).some((it) => media || isData(it))) throw 'The other side takes no data channels' + (media ? ', audio or video' : '');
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
  say('sdp', bounded(own.sdp) + (named ? '$MAIN_IS_FIRST\r\n' : '') + ids + answers);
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
let settings;
function connect(configuration) {
  each('connecting', configuration);
  settings = configuration;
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
    steps = Promise.all(each('offering')).then(() => pc.createOffer()).then((it) => pc.setLocalDescription(it)).then(() => made($MAIN)).catch(fail);
  } catch (e) { fail(e); }
}
// Whether a connection that answers this offer should have one way for all lines from the start. Up to Chrome 93, it would refuse all offers from the one on in which the first
// line has ended. The same web views then refuse an offer whose lines don't share a way, and have to take the first line themselves.
function sharesWay(sdp) {
  const all = sdp.split(/^m=/m).slice(1), shared = (/^a=group:BUNDLE (.*)/m.exec(sdp) || ['', ''])[1].trim().split(' ');
  return chromium < 94 && all.length === shared.length && /opus|VP8|webrtc-datachannel/i.test(all[0]);
}
function answer(configuration, sdp, all) {
  const refusal = stale(sdp);
  if (refusal) return fail(refusal);
  theirs = sdp;
  if (sharesWay(sdp)) configuration.bundlePolicy = 'max-bundle';
  try {
    connect(configuration);
    agree(all);
    post('data', hasData(sdp));
    dropChannels();
    steps = take(pc, 'offer', sdp).then(checkUse).then(createAnswer).then((it) => pc.setLocalDescription(it)).then(() => {
      each('answered');
      made($MAIN);
    }).catch(fail);
  } catch (e) { fail(e); }
}
// Gives the connection [to] the other side's description. Web views before Chrome 71 refuse it for a line that today's all have, and need no other
// for it.
function take(to, type, sdp) {
  const text = chromium < 71 ? sdp.replace(/^a=extmap-allow-mixed\r?\n/gm, '') : sdp;
  return to.setRemoteDescription({ type: type, sdp: to === pc ? prepare(text) : text });
}
// what a script for media makes of the other side's description for the web view, while [theirs] stays as it is; and a second look at an [offer] that the
// connection [trial] took, which refuses it with what it throws
let prepare = (sdp) => sdp, judge = () => null;
// answers the other side's offer, and turns down the media in it that this side doesn't want, which would arrive for nothing
function createAnswer() {
  // web views from before 2018 have neither
  const lines = pc.getTransceivers ? pc.getTransceivers() : [];
  lines.forEach((line) => { if (!line.stopped) line.direction = 'inactive'; });
  return Promise.all(each('answering', lines)).then(() => pc.createAnswer());
}
// the first offer or answer and all after it, one step after another, as an app can give up on one and go on with the next
let steps = Promise.resolve();
// Runs a step, which the app calls [number]. One that fails leaves the connection as it was.
function step(number, run) {
  steps = steps.then(run).catch((e) => post('rejected', e, number));
}
// whether the next offer has to restart ICE, and whether the one that waits for its answer does; null if none does
let restart = false, asked = null;
// this side's SDP from before the offer that waits for its answer, which web views only tell from Chrome 70 on
let agreedOn = '';
// notes it down, unless it's an offer, which leaves open who starts the encryption
function remember() {
  if (role(pc.localDescription.sdp)) agreedOn = pc.localDescription.sdp;
}
// Makes a new offer. One that waits for its answer goes out again as it is, as it may not have got there.
function offerAgain(number) {
  step(number, () => {
    if (pc.signalingState === 'have-local-offer') return made(number, current);
    const restarts = restart;
    restart = false;
    remember();
    return pc.createOffer({ iceRestart: restarts }).then((it) => pc.setLocalDescription(it)).then(() => {
      asked = { restarts: restarts };
      made(number);
      remind($REMIND_S);
    }, (e) => { restart = restart || restarts; throw e; });
  });
}
// The other side's offers that didn't count, as this side made one too, and its answers that weren't taken. Its next answer may have the same username
// fragment, so whether their candidates are of use only shows then.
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
    return attempt(sdp).then(() => own && undo()).then(() => {
      theirs = sdp;
      return take(pc, 'offer', sdp);
    }).then(createAnswer).then((it) => pc.setLocalDescription(it)).then(() => {
      // new candidates are what this side wanted too
      if (ufrags(sdp)[0] !== ufrags(before)[0]) restart = false;
      each('answered');
      made(number);
      taken(before);
    }, (e) => {
      theirs = before;
      const refuse = () => {
        // an answer to this side's offer may still have the same ones
        if (pc.signalingState === 'have-local-offer') outdone += sdp + '\n';
        else forget(sdp, theirs);
        each('refused');
        settle();
        throw e;
      };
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
    return attempt(sdp).then(() => {
      theirs = sdp;
      // before the web view closes the channels for it, which mustn't end the connection
      if (!before) post('data', hasData(sdp));
      return take(pc, 'answer', sdp);
    }).then(() => {
      asked = null;
      if (!before) {
        // the answer was taken, so there won't be a better one
        try { checkUse(); } catch (e) { return fail(e); }
        dropChannels();
      }
      each('answered');
      post('accepted', '', number);
      taken(before);
    }, (e) => {
      theirs = before;
      // the next answer may still have the same ones
      outdone += sdp + '\n';
      throw e;
    });
  });
}
// whether the side of an SDP starts the encryption, 'active', or the other one does, 'passive'; undefined if it leaves that open
const role = (sdp) => (/^a=setup:(active|passive)/m.exec(sdp.split(/^(?=m=)/m).filter((it) => !/^m=\S+ 0 /.test(it)).join('')) || [])[1];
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
  // WebRTC only finds out halfway, and trying it on another connection doesn't show it
  const own = role(pc && pc.localDescription ? pc.localDescription.sdp : '') || role(agreedOn);
  const agreed = role(theirs) || (own && (own === 'active' ? 'passive' : 'active'));
  if (agreed && (role(sdp) || agreed) !== agreed) return 'It changes which side starts the encryption';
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
// The other side's description [sdp] as an answer to this side's offer [own]. If it was an offer, it may send what this side doesn't take, or take
// what this one doesn't send, and web views from after Chrome 124 refuse such an answer.
function asAnswer(sdp, own) {
  const sends = (it) => !/^a=(recvonly|inactive)/m.test(it), takes = (it) => !/^a=(sendonly|inactive)/m.test(it);
  const mine = own.split(/^m=/m), setup = /^a=setup:active/m.test(agreedOn) ? 'passive' : 'active';
  return sdp.replace(/^a=setup:actpass/gm, 'a=setup:' + setup).split(/^m=/m).map((line, i) => {
    if (i === 0 || isData(line)) return line;
    const out = sends(line) && takes(mine[i]), back = takes(line) && sends(mine[i]);
    return line.replace(/^a=(sendrecv|sendonly|recvonly|inactive)\r?\n/m, '') + 'a=' + (out && back ? 'sendrecv' : out ? 'sendonly' : back ? 'recvonly' : 'inactive') + '\r\n';
  }).join('m=');
}
// what the other side's descriptions are tried on, or null before the first and after a bad one
let trial = null;
// Tries the other side's offer or answer on a connection of its own, as there may be no way back from a bad one: when WebRTC finds out halfway, that
// connection refuses every later description too. An answer does for an offer once it leaves open which side starts the encryption. The same connection
// takes one after another, as Chrome only allows some 500 in all pages of an app together, and may count closed ones for long.
function attempt(sdp) {
  const offer = sdp.replace(/^a=setup:(active|passive)/gm, 'a=setup:actpass');
  const end = () => { trial.close(); trial = null; };
  const examine = () => take(trial, 'offer', offer).then(() => judge(trial, offer));
  const afresh = () => {
    // no reason to refuse a description that may be good
    try { trial = new RTCPeerConnection({ sdpSemantics: 'unified-plan' }); } catch (e) { return Promise.resolve(); }
    return examine().catch((e) => { end(); throw e; });
  };
  // one that took others may refuse what doesn't go on from them
  return trial ? examine().catch(() => { end(); return afresh(); }) : afresh();
}
// Takes back this side's offer, as the other side's counts. The other side's last description answers the offer just as well as a rollback would take it
// back, as nothing changes with it. Web views from before 2020 have none, and in Chrome 159 the other side's video stands still after one.
function undo() {
  if (asked.restarts) restart = true;
  asked = null;
  say('undone');
  current = [];
  return take(pc, 'answer', asAnswer(theirs, pc.localDescription.sdp)).catch((e) => pc.setLocalDescription({ type: 'rollback' }).catch(() => { throw e; }));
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
// follows the link
function linked() {
  const state = linkState();
  if (state === 'connected') failed = 0;
  if (state === 'failed' && patience > 0) failed = failed || 1;
  // the channels that are left tell first that something may be lost
  if (state === 'closed' && channels.size > 0 && isOurs()) Promise.race([Promise.all(Array.from(channels.values(), (it) => it.gone)), later(3000)]).then(() => post('link', state));
  else post('link', failed && state === 'failed' ? 'disconnected' : state);
  // the side that offered first goes first, so that they needn't both
  if (lost() && !asked) remind(offering ? $FIRST_ASKS_S : $OTHER_ASKS_S);
  if (lost() && !resending) recover();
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
