// A connection's channels: what comes and goes in them, and how they close without losing any of it. peer.js comes after it, with this library's own
// offers and answers, and with `tell`, which hands something to the app.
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
  const it = { c: c, key: key, taken: 0, waiting: 0, recent: 0, count: 0, before: 0, used: false, closing: false, early: [], waits: false, ready: false, settled: null, heard: 0, tells: 'onclosing' in c, closingAt: NaN, broke: false };
  it.gone = new Promise((done) => {
    it.end = () => { if (channels.delete(key)) post('closed', '', key); done(); };
  });
  channels.set(key, it);
  c.binaryType = 'arraybuffer';
  const take = (data) => {
    if (typeof data === 'string') return post('text', data, key);
    let text;
    try { text = encode(data); } catch (error) { return overflow(); }
    post('bytes', text, key);
  };
  // Chrome 74 can hand over the first message before it says that the channel is open. The app gets it after that, as it couldn't answer before.
  let waiting = [];
  const pass = () => { const all = waiting || []; waiting = null; all.forEach(take); };
  // a web view that doesn't say how much it can send itself sends 256 KB at most, and breaks up what's longer
  c.onopen = () => {
    // The other side can be connected a second or more before this one, if a packet gets lost. WebRTC says that a channel is open all the same, but
    // only keeps what comes for it until then, and throws that away if the other side closes it first.
    it.settled = later($SETTLES_MS);
    const sctp = pc.sctp;
    if (sctp && sctp.state === 'connecting') {
      // Once the channel closes, being connected proves nothing any more. A web view can get connected without saying so, so it's looked up as well.
      const look = () => { it.ready = it.ready || (sctp.state === 'connected' && c.readyState === 'open'); };
      const lookAgain = () => { look(); if (!it.ready && c.readyState === 'open') later($LOOKS_MS).then(lookAgain); };
      sctp.addEventListener('statechange', look);
      lookAgain();
    } else it.ready = true;
    post('open', Math.min((pc.sctp && pc.sctp.maxMessageSize) || 262144, described()), key);
    pass();
    if (key === $MAIN) release();
    // see closeChannel
    if (it.closing) finishClosing(it);
  };
  // The other side closes its channels before the connection, so this one is `closing` for a while. If it ends the connection without that, both events come at once.
  c.onclosing = () => { it.closingAt = performance.now(); };
  c.onerror = () => { it.broke = true; };
  // closing the connection right after can drop the channel's close, and the other side would wait for a timeout
  c.onclose = () => {
    // it may never say that it was open
    pass();
    if (it.closing) return later(300).then(it.end);
    // without SCTP, one of the sides takes no channels, and nothing was sent; but it also ends that way for a channel that was open
    const sctp = pc.sctp, inUse = sctp && (sctp.state !== 'closed' || it.settled);
    const torn = !!it.settled && isTorn(it);
    const end = () => {
      if (!it.ready && inUse && channels.delete(key)) post('refused', 'The other side closed it before this side was ready; what was sent in it may be lost', key);
      if (torn && channels.delete(key)) post('refused', 'The other side ended before it closed this channel; what it sent last may be lost', key);
      it.end();
    };
    // nothing came in one that never opened
    if (!closes.late || !it.settled) return end();
    // The app can't send any more, but may still get messages. Without `ready`, there may be a failure to tell first.
    if (it.ready && !torn) post('closing', '', key);
    const listen = (heard) => later(closes.late).then(() => (it.heard === heard ? end() : listen(it.heard)));
    listen(it.heard);
  };
  c.onbufferedamountlow = () => { report(it); pump(); };
  c.onmessage = (e) => {
    it.ready = true;
    it.heard++;
    if (waiting) waiting.push(e.data); else take(e.data);
  };
}
// whether the other side is this library, which marks what it makes
const isOurs = () => theirs.indexOf('$MAIN_IS_FIRST') >= 0 || theirs.indexOf('$ANSWERS') >= 0;
// Whether the other side ended the connection without closing a channel first, as this library only does if it gave up or its app is gone. If only its last answer
// got lost, the channel was `closing` before. Others often end like that, and web views from before 2020 don't tell enough.
function isTorn(it) {
  return it.tells && isOurs() && !(performance.now() - it.closingAt >= $HEARS_MS) && (it.broke || (!!pc.sctp && pc.sctp.state === 'closed'));
}
// the ids of the channels that aren't announced
const agreed = [];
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
  it.waits = true;
  const flush = () => { it.waits = false; pump(); };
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
// ends this side's channels if the other side takes none, as not every web view does, and one would wait forever
function dropChannels() {
  if (hasData(theirs)) return;
  held.forEach((make, key) => post('refused', $NO_DATA, key));
  held.clear();
  channels.forEach((it) => drop(it));
}
// makes the channels that waited for the main one
function release() {
  const all = Array.from(held.values());
  held.clear();
  all.forEach((make) => make());
}
// What the script for media (media.js) and those after it do besides: before the connection is made, with its configuration; before the first
// offer, which waits for a promise; with the other side's next description, which one that returns a reason refuses; before an answer, with all
// the lines for media, which waits too;
// once an answer is in place, or was refused after all; when the connection closes; and for the stats, a promise of lines for the app
const extras = { connecting: [], offering: [], checking: [], answering: [], answered: [], refused: [], closing: [], stats: [] };
const each = (when, what) => extras[when].map((it) => it(what));
// The state of the link, which lines.js corrects. Web views from before 2019, such as Chrome 69, only tell that of ICE, which has other names for two of them.
let linkState = () => pc.connectionState || { checking: 'connecting', completed: 'connected' }[pc.iceConnectionState] || pc.iceConnectionState;
// has [follow] run whenever that changes, and nothing else
function onLink(follow) {
  if (pc.connectionState) pc.onconnectionstatechange = follow; else pc.oniceconnectionstatechange = follow;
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
    if (ending && !lost()) more();
    if (resending > 0) tick();
  });
  tick();
}
function send(key, data, size) {
  const it = channels.get(key);
  if (!it) return;
  it.used = true;
  if (!it.waits && !takesTurns) return put(it, data, size);
  it.early.push({ data: data, size: size });
  pump();
}
// Channels take turns in web views whose SCTP can stop for good otherwise: that of Chrome 78 to 99 and iOS before 16.4 (seen in Chrome 83 to 99). All
// channels share its 256 KB. It takes a message of which only a part fits, and sends nothing of another channel until it has the rest. WebRTC hands that over
// once `spare` bytes are free, which is never if the other channels' messages fill too much. So once all of them could have more in there than is safe, only
// one goes on, the `owner` of the turn, until there's little left.
// `inside` is how many bytes of the channels it may still have had to send at the last look, and got since, as they count on the wire, `slack` by how much that can
// be too many, `base` the traffic at that look, and `quickest` the shortest round trip so far, in ms, or 0. `isDue` is whether a channel waits for its turn, and
// `looking` whether the page waits until there's little left.
let inside = 0, slack = 0, base = { sent: 0, received: 0 }, quickest = 0, owner = null, isDue = false, looking = false;
// how many bytes of all channels wait for the SCTP
const allWaiting = () => Array.from(channels.values()).reduce((sum, it) => sum + it.c.bufferedAmount, 0);
// Hands over what waits in the page, as far as it may, a message of each channel in turn.
function pump() {
  if (looking) return;
  let more = true, stuck;
  while (more) {
    more = false;
    stuck = null;
    channels.forEach((it) => {
      if (it.early.length === 0 || it.waits) return;
      const size = it.early[0].size, cost = size * 1.06 + 30;
      if (takesTurns && it.c.readyState === 'open') {
        if (it.c.bufferedAmount > $AHEAD) return;
        if (it !== owner && inside + cost > $SAFE - spare) { stuck = stuck || it; return; }
        inside += cost;
        // a message that's given up after a while may never go out
        slack += it.c.maxPacketLifeTime === null && it.c.maxRetransmits === null ? size * 0.01 + 25 : cost;
      }
      more = true;
      put(it, it.early.shift().data, size);
    });
    // not while another one may have a message begun
    if (!more && stuck && !owner && allWaiting() <= stuck.c.bufferedAmount) { owner = stuck; more = true; }
  }
  if (!stuck || isDue) return;
  isDue = true;
  empty(performance.now() + (allWaiting() > 0 ? $TURN_MS + 10 * quickest : 0));
}
// Ends the turn from [end] on, in ms, once the SCTP has little left to send. It never has more than what fits into it, and what went out within the last round trip still
// takes room there, as nobody can have confirmed it. Counting from there, what's lost and sent again, which looks like more, can't add up from turn to turn.
// Waiting for silence each time would be slow, as the old SCTP begins with a few packets after that.
function empty(end) {
  // how much may be left, the traffic at the looks of the last round trip, when something last went out, in ms, and when the SCTP had taken all
  let left = Infinity, since, from;
  const seen = [];
  const look = () => {
    looking = performance.now() >= end;
    const waiting = allWaiting(), asked = Date.now(), last = seen[seen.length - 1];
    traffic().then((now) => {
      // but for what answers the other side, which is up to a tenth of what that sends
      const out = (then, part) => now.sent - then.sent - (now.received - then.received) / part;
      // nothing goes out either while the system has stopped the app
      if (!last || now.at - last.at > 3000) since = now.at; else if (out(last, 10) > 600) since = now.at;
      if (last) left -= Math.max(0, out(last, 20));
      seen.push(now);
      if (now.quickest > 0) quickest = Math.min(quickest || now.quickest, now.quickest);
      while (seen[0].made < now.made - quickest) seen.shift();
      // What the web view says can be from before this look. WebRTC may have the rest of a message that it has begun, and doesn't count it.
      if (looking && now.made >= asked) left = Math.min(left, $ROOM + (waiting + largest) * 1.06 - out(seen[0], 20));
      if (waiting > 0 || !from) from = now.at;
      const still = now.at - since, isCounted = inside - slack - out(base, 20) < $LEFT;
      // room for some messages of others, before the next one goes on
      const isLittle = left < $SAFE - spare - $LEFT;
      // It had less in it if it falls silent, but it's also silent for a while if much is lost at once. With much else on the line, it may never look silent.
      const isSilent = (isCounted && still > 60 + 1.5 * now.delay) || (still > quietEnough() && !lost() && !isDeaf());
      const isOut = isSilent || now.at - from > (isCounted ? 3000 : 30000);
      if (!looking || (!isLittle && (waiting > 0 || !isOut))) return later(looking ? 10 : 50).then(look);
      inside = slack = isLittle ? left : $LEFT;
      base = now;
      // it's the last one now
      if (owner && channels.delete(owner.key)) channels.set(owner.key, owner);
      owner = null;
      isDue = looking = false;
      pump();
    }).catch(() => { isDue = looking = false; });
  };
  look();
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
// when the app closed the connection, and when the page last asked for more time, in ms; and whether it had too much of it
let endedAt = 0, askedAt = 0, isTooLong = false;
// asks for more time for what still goes out once the app closed the connection
function more() {
  if (isTooLong) return;
  askedAt = performance.now();
  post('sending');
}
const later = (ms) => new Promise((done) => setTimeout(done, ms));
// the questions for stats that aren't answered yet, and whether there may be no more of them, as the connection is about to end
const asking = new Set();
let asksNoMore = false;
// whether the app was asked for more time just now
let holds = false;
// asks [of], which is the connection or one of its receivers, for its stats
function ask(of) {
  if (asksNoMore) return Promise.reject(new Error('The connection is closed'));
  const answer = of.getStats();
  const end = () => asking.delete(answer);
  asking.add(answer);
  answer.then(end, end);
  return answer;
}
// Has the app keep a page that's ending until it's answered (see `closes`), as ending it any sooner locks up the others too. Chrome 69 can take many
// seconds while it plays much.
function hold() {
  if (!closes.locksUp || holds || asking.size === 0) return;
  holds = true;
  post('asking');
  later(10000).then(() => { holds = false; hold(); });
}
// calls [then], which can end a line, once nothing is being set about a sender any more, and returns what that does; only senders.js sets anything
let whenSet = (then) => then();
// calls [then], which ends the connection; connection.js has more to wait for
let whenAtRest = (then) => then();
// calls [end], which ends the connection, once that locks nothing up
function whenAnswered(end) {
  if (!closes.locksUp) return whenAtRest(() => whenSet(end));
  asksNoMore = true;
  if (asking.size === 0) return whenSet(end);
  hold();
  Promise.all(Array.from(asking, (it) => it.catch(() => {}))).then(() => whenSet(end));
}
// the traffic at the last look, when something last came by that, and when something was last sent, in ms
let last = null, heardAt = 0, sentAt = 0;
// For how long nothing had been sent until something was sent again, in ms. WebRTC waits twice as long each time a packet gets lost.
let pause = 0;
// when much last got through, in ms, and the traffic some 3 and 6 s ago to tell that by
let gotAt = 0, marks = [];
// takes note of the traffic [now]
function note(now) {
  if (!last || now.received > last.received) heardAt = now.at;
  now.calm = now.at - heardAt >= 500;
  // looks that are due are less than 8 s apart, unless the system stopped the app meanwhile, and nothing went out then
  if (!last || now.handed !== last.handed || now.at - last.at > 8000) {
    sentAt = now.at;
  } else if (again(last, now)) {
    // a long one counts less and less once much goes out again
    pause = Math.max(now.at - sentAt, pause * 0.9);
    sentAt = now.at;
  }
  last = now;
  // On a line that lets only small packets through, the same large one is sent every 3 s or less often, and old web views send a small one with it, which is answered.
  if (marks.length > 0 && now.received > marks[0].received && now.sent - marks[0].sent > 4500 + (now.received - marks[0].received) / 5) {
    gotAt = now.at;
    marks = [];
  }
  if (marks.length === 0 || now.at - marks[marks.length - 1].at > 3000) marks = marks.slice(-1).concat(now);
}
// for how long nothing may go out until it's certain that nothing is left, in ms; WebRTC never waits longer than a minute
const quietEnough = () => Math.min(65000, Math.max(250 * closes.lull, 2.5 * pause));
// how many bytes the connection has sent and received, but for media, and whether it has some; what the app had given it for its channels; and when that was
function traffic() {
  return ask(pc).then((stats) => {
    const bytes = { sent: 0, received: 0, media: false, handed: handed, at: performance.now(), calm: false, made: 0, delay: 0, quickest: 0 };
    stats.forEach((s) => {
      // media is never quiet, and says nothing about the channels
      const sign = { 'candidate-pair': 1, 'outbound-rtp': -1, 'inbound-rtp': -1 }[s.type] || 0;
      if (sign < 0) bytes.media = true;
      if (sign > 0) {
        const delay = (s.currentRoundTripTime || 0) * 1000;
        bytes.made = s.timestamp;
        bytes.delay = Math.max(bytes.delay, delay);
        // a pair that isn't used may not have one
        if (delay > 0) bytes.quickest = Math.min(bytes.quickest || delay, delay);
      }
      bytes.sent += sign * ((s.bytesSent || 0) + (s.headerBytesSent || 0));
      bytes.received += sign * ((s.bytesReceived || 0) + (s.headerBytesReceived || 0));
    });
    note(bytes);
    return bytes;
  });
}
// How channels close, by the web view, whose Chrome has this version, or NaN in WebKit.
// `lull` is for how many quarters of a second nothing may go out until there's nothing left. WebRTC throws away what a channel that closes hasn't
// sent yet. Before Chrome 125, and in WebKit for all this page knows, that's up to 2 MB that aren't in the buffered amount. They can wait for a
// lost packet, which WebRTC only sends again every 3 s if it keeps getting lost. From Chrome 146 on, a channel that closes while one is still lost never
// closes if the other side has a WebRTC from before Chrome 144: it repeats its question under the same number, and that side its first answer (see ROADMAP.md).
// `giveUp` is how long the other side has to close a channel whose id was agreed on, in s, and `tells` whether it hears that something may be lost.
// Chrome 69 and 74 have an older SCTP that sends it all. Before Chrome 80 all of it is as it was in 0.4.0, though what's sent last in a channel with an
// id can get lost: with longer waits, Chrome 69 locked up more often, before the page stopped asking for stats then (see ROADMAP.md).
// `late` is for how long nothing may come in a channel that the other side closed until it's over, in ms, or 0 to end it at once. If that side closes right
// after sending, Chrome 115 to 143 can tell of the end first and hand over the last messages after it, up to 17 ms later when it was measured. 144 doesn't.
// `locksUp` is whether a connection mustn't end while it's asked for stats: in Chrome 69, it waits for the answer on the very thread that has to give it, and no
// page of the app runs any script after that.
const chromium = Number((/Chrome\/(\d+)/.exec(navigator.userAgent) || [])[1]);
const closes = chromium < 80 ? { lull: 1, giveUp: $GIVE_UP_OLD_S, tells: false, late: 0, locksUp: true } : { lull: chromium >= 125 && chromium < 146 ? 1 : 13, giveUp: $GIVE_UP_S, tells: true, late: chromium >= 144 ? 0 : 300, locksUp: false };
// Whether large messages arrive whole here. The SCTP that Chrome had before 100 and iOS before 16.4 hands over what's larger than 64 KB in parts, and another message can get in between, in
// any channel: then one gets the start of the other, or the start is lost, and nobody is told. iOS's page is told by its system (WKWebViewScriptPage.kt), as an app can change what the web view calls itself.
const keepsWhole = window.getsWhole === undefined ? chromium >= 100 : window.getsWhole;
// whether channels take turns, see `inside`
const takesTurns = !keepsWhole && !(chromium < 78);
// how many bytes have to be free in an old SCTP until WebRTC hands over more
const spare = chromium >= 86 ? 65536 : 131072;
// the line with which the web view itself said how much it takes, if it was too much
let ownSize = '';
const inSize = (sdp, change) => sdp.split(/^(?=m=)/m).map((part) => (isData(part.slice(2)) ? part.replace(/^a=max-message-size:(\d+)/m, change) : part)).join('');
// This side's description for the other side, which keeps to the size in it. Without the line it's 64 KB anyway, and 0 is no limit.
const bounded = (sdp) => (keepsWhole ? sdp : inSize(sdp, (line, size) => {
  if (size > 0 && size <= $LARGEST_WHOLE) return line;
  ownSize = line;
  return 'a=max-message-size:$LARGEST_WHOLE';
}));
// the other way round, for the web view, as it would send no more than that itself
const unbounded = (sdp) => (ownSize ? inSize(sdp, (line, size) => (size === '$LARGEST_WHOLE' ? ownSize : line)) : sdp);
// Whether something went out between two looks at the traffic, though it's only a packet that's sent again. That can't be told from media or from
// what other channels send, and says false then. A small one can also be the answer to what the other side sent, up to 200 ms later, unless it was [calm] by then.
const again = (then, now, calm = then.calm) => {
  const sent = now.sent - then.sent, received = now.received - then.received;
  return !now.media && now.handed === then.handed && (sent > 1000 + received || (calm && sent > 0 && received === 0));
};
// what `handed` was when all of it was known to be out, and whether the page is finding that out
let cleared = 0, clearing = false;
// Looks whether everything is out once the app has sent nothing for a second, so that a channel that closes later needn't wait. [quiet] is the
// traffic at the first look, and the second is 4 s after it. Shortly after an outage, that says nothing.
function clear(quiet) {
  const last = handed;
  later(quiet ? 4000 : 1000).then(() => (handed === last && !isDeaf() ? traffic() : null)).then((now) => {
    if (!now || !quiet || again(quiet, now, true) || now.sent - quiet.sent > 32000 + (now.received - quiet.received) / 5) return clear(now);
    if (now.at - sentAt < quietEnough()) return clear(quiet);
    cleared = now.handed;
    if (allWaiting() === 0) { inside = slack = 0; base = now; }
    clearing = false;
    pause = 0;
  }).catch(() => { clearing = false; });
}
// Waits until nothing more of a channel goes out. [since] is what the connection had sent when the buffer was empty, [quiet] its traffic when
// it fell silent, and [silent] for how long it's been, in ms. Says `sending` as long as something goes out, however slowly.
function drained(it, since, quiet, silent = 0) {
  if (it.c.readyState !== 'open') return Promise.resolve();
  if (it.waits || it.early.length > 0) return later(10).then(() => drained(it));
  if (it.c.bufferedAmount > 0) {
    if (it.c.bufferedAmount !== it.waiting) more();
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
      more();
      return drained(it, from);
    }
    if (closes.lull === 1 || !it.used || cleared === handed) return;
    // a packet that's sent again isn't worth a `sending`, which would go on forever if the other side hangs.
    const start = quiet || before;
    if (isDeaf() || again(start, after) || again(before, after)) return drained(it, from);
    // no look counts for more than a second, as the system may have stopped the app meanwhile, and nothing went out then
    const now = silent + Math.min(after.at - before.at, 1000);
    if (now < quietEnough()) return drained(it, from, start, now);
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
// Whether what was sent in a channel may not have got there, and whether the page has other connections and goes on after this one.
let unsure = false, shared = false;
// Ends a channel after [seconds] with a link. Without one, what was sent last may still be on its way, and old web views can take long
// to try it again once the link is back.
function giveUp(it, seconds) {
  later(1000).then(() => {
    if (channels.get(it.key) !== it) return;
    // the app would end the page 30 s after the last one, and timers can run late
    if (closes.tells && !lost()) more();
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
// Closes the channels and then the connection, and says `shut`, on which the app ends the page. If that's to be [soon], it gives up after so many ms.
function shut(soon) {
  let isOver = false, first = null;
  // The other side takes a goodbye as a sign that it has everything. Without one it has a `failure`, once it notices.
  const end = () => { if (pc && (!unsure || shared)) pc.close(); post('shut'); };
  // the app may end the page 500 ms after the last channel closed, answered or not
  const finish = () => {
    if (isOver) return;
    isOver = true;
    whenAnswered(end);
  };
  ending = true;
  endedAt = askedAt = performance.now();
  // the app can't tell how long a busy page takes until it runs this, so the page looks at the time itself
  if (soon) later(soon).then(() => { unsure = unsure || !isOver; finish(); });
  // Asks for more time for as long as something gets through, however slowly, or may be sent again. Gives up a moment before the app ends the page.
  const stay = () => (isOver ? Promise.reject() : traffic()).then((now) => {
    if (isOver) return;
    first = first || now;
    // a line that's fast enough may take as long as it needs
    isTooLong = now.at - endedAt > $LONGEST_MS && now.sent - first.sent < $SLOW * (now.at - first.at);
    if (now.at - Math.max(gotAt, endedAt) < quietEnough()) more();
    if (now.at - askedAt < $GIVE_UP_CLOSING_MS) return later(2000).then(stay);
    if (handed > cleared || isDue) post('gaveUp', 'A closed connection was given up, as nothing went out any more or it took too long; what was sent last may be lost');
    unsure = true;
    finish();
  }).catch(() => {});
  // nobody expects to be heard or seen after closing, though what was sent before may take a while
  each('closing');
  held.clear();
  channels.forEach((it) => { if (it.closing && it.c.readyState === 'connecting') drop(it); });
  // again, for channels that arrive meanwhile
  const next = () => (channels.size > 0 ? Promise.all(Array.from(channels.keys(), closeChannel)).then(next) : finish());
  if (pc) onLink(() => { if (linkState() === 'failed') finish(); else if (lost() && !resending) recover(); });
  next();
  // most are closed by then, and Chrome 69 is better not asked for more than it takes
  if (pc) later(5000).then(stay);
}
