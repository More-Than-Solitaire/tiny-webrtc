// Tests of what holds the engine's connections back on iOS until all goes through what encrypts (page/rule.js), with a model of WebKit: a line's frames go out and are played as they are until
// its script has them, which takes the page and its worker a few messages, and WebRTC plays the sources that nobody named past the script if others were named first. What the model does was
// measured in iOS 26's simulator. Run with `node --test tiny-webrtc/src/pageTest/rule.test.mjs`.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { after, test } from 'node:test';
import vm from 'node:vm';
import { FakeMedia, own, page } from './engine.mjs';
import { script } from './script.mjs';

const RULE = `${own('pulse')}\n${script('cryptor', 'PeerPage')}\n${own('cryptors')}\n${script('rule', 'PeerPage')}\n${own('covers')}`;

/** The same numbers for the same seed, from 0 to 1 */
const chance = (seed) => () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };

/** The other side's description, with a line for each of `parts`: its mid, its direction, and the sources it names */
const theirs = (version, ...parts) => `v=0\r\no=- 1 ${version} IN IP4 127.0.0.1\r\n` + parts.map(([mid, direction, ...sources]) => `m=audio 9 UDP 111\r\na=mid:${mid}\r\na=${direction}\r\na=rtpmap:111 opus/48000/2\r\n`
  + (direction.startsWith('send') ? `a=msid:them ${mid}\r\n` : '') + sources.map((it) => `a=ssrc:${it} cname:them\r\n`).join('')).join('');

/**
 * What WebRTC makes of a description, as webrtc_sdp.cc in iOS 26's WebKit does it, and not as the page's scripts do: its lines end with a line feed, an attribute counts if its name is followed by nothing, a colon or a space,
 * a name's value comes after the first colons, however many there are, and its last one counts. Throws for what WebRTC refuses.
 */
function understood(sdp) {
  const parts = [], lines = sdp.split('\n');
  if (lines.pop() !== '') throw new Error('The last line has no end');
  const has = (line, name) => line.startsWith(name, 2) && ['', ':', ' '].includes(line.charAt(2 + name.length));
  for (const whole of lines) {
    const line = whole.endsWith('\r') ? whole.slice(0, -1) : whole;
    if (line.length < 3 || !/^[a-z]=/.test(line) || (line[0] !== 's' && line[2] === ' ')) throw new Error(`Expect line: ${line}`);
    if (line.startsWith('m=')) {
      const [kind, port, protocol, ...formats] = line.slice(2).split(' ');
      if (!formats.length || !/^[+-]?\d+$/.test(port) || Number(port) > 65535 || Number(port) < 0) throw new Error(`The port number is invalid: ${line}`);
      parts.push({ kind, hasNoPort: port === '0', protocol, mid: '', isBundleOnly: false, direction: 'sendrecv', sources: [], hasTrack: false, codecs: [] });
      continue;
    }
    const part = parts.at(-1);
    if (!part || line[0] !== 'a') continue;
    if (has(line, 'mid')) {
      const at = line.indexOf(':');
      if (at < 0 || !line.slice(0, at).endsWith('mid')) throw new Error(`Failed to get the value of attribute: ${line}`);
      const value = line.slice(at).replace(/^:+/, '');
      if (!/^[!#-'*+\-.0-9A-Z^-~]*$/.test(value)) throw new Error(`Illegal character found in the value of mid: ${line}`);
      part.mid = value;
    } else if (has(line, 'bundle-only')) part.isBundleOnly = true;
    else if (has(line, 'ssrc')) part.sources.push(line);
    else if (has(line, 'msid')) part.hasTrack = true;
    else if (has(line, 'rtpmap')) part.codecs.push(line.split(' ')[1]);
    for (const way of ['sendrecv', 'sendonly', 'recvonly', 'inactive']) if (has(line, way)) part.direction = way;
  }
  parts.forEach((part) => { part.isOff = part.hasNoPort && !part.isBundleOnly; });
  return parts;
}
/** What `remoteDescription` has of a text, which WebRTC writes anew: names and `bundle-only` as it understood them, and the port of the candidate for UDP that it would use first in the line itself, also if that's 0. One that's turned down has the port 0, whatever its candidates. */
function rewritten(sdp) {
  const parts = understood(sdp), ported = (text) => text.replace(/^m=(\S+) \d+/, (head, kind) => { const ports = text.match(/^a=candidate:\S+ 1 udp \S+ \S+ \d+/gim); return ports ? `m=${kind} ${ports.pop().split(' ').pop()}` : head; });
  return sdp.split(/^(?=m=)/m).map((text, i) => (i && !parts[i - 1].isOff ? ported(text) : text)).map((text, i) => {
    const part = parts[i - 1], odd = /^a=(mid(?!:[^: \r\n]+\r?$)|bundle-only(?!\r?$))/m;
    if (!part || !odd.test(text)) return text;
    const rest = text.replace(/^a=(mid|bundle-only)(?=[: \r\n]).*\r?\n/gm, '');
    return `${rest}a=mid:${part.mid}\r\n${part.isBundleOnly && part.hasNoPort ? 'a=bundle-only\r\n' : ''}`;
  }).join('');
}

/** WebRTC as WebKit has it; `web` is the page and the worker around it */
class WebKit extends FakeMedia {
  keepsEnded = true;
  /** The number of the last description it made, as each has its own */
  version = 0;
  describe(...all) { return super.describe(...all).replace('v=0\r\n', `v=0\r\no=- 7 ${++this.version} IN IP4 127.0.0.1\r\n`); }
  constructor(web) { super(); this.web = web; web.connections.push(this); }
  /** What ICE calls itself, which a restart changes */
  ufrag = 'me';
  /** Who hears of candidates before the page's own handler */
  hearers = [];
  /** The same for its states */
  watchers = [];
  addEventListener(type, it) { if (type === 'icecandidate') this.hearers.push(it); else if (type === 'signalingstatechange') this.watchers.push(it); }
  change(state) {
    let isOver = false;
    this.state = state;
    const e = { stopImmediatePropagation: () => { isOver = true; } };
    for (const it of [...this.watchers, () => this.onsignalingstatechange?.()]) if (!isOver) it(e);
  }
  tellsCandidate(candidate) {
    let isOver = false;
    const e = { candidate, stopImmediatePropagation: () => { isOver = true; } };
    for (const it of [...this.hearers, (one) => this.onicecandidate?.(one)]) if (!isOver) it(e);
  }
  line(...all) {
    const it = super.line(...all), web = this.web, limits = [];
    // whether every source goes through the script, whether WebRTC has a channel for the line, whether a source was named, and whether it hears one that nobody named
    // What ends for good takes its sender off its way through the script first, so nothing may be on its way to it then. What an encoder brings out after its track is gone comes in the next moments; that it's told to be off
    // doesn't help here, which is the worst case.
    const { sender } = it, give = sender.replaceTrack, ends = () => this.endsLine(it);
    // `lasts` is until when its encoder brings out something that it had already, `nextAt` when that's next, and `goesAnyway` whether WebRTC has it send though the description that said so was refused
    Object.assign(sender, { encodings: [{ active: true }, { active: false }], lasts: 0, nextAt: 0, goesAnyway: false, encoded: 0, came: 0, sent: 0, sentAt: [] });
    sender.replaceTrack = async function (track) {
      // the web view does one after the other
      if (web.hangs) await web.hangs;
      // it takes none for a line or a connection that ended
      if (way === 'stopped' || web.connections.some((one) => one.state === 'closed' && one.lines.includes(it))) throw Object.assign(new Error('It ended'), { name: (it.hasEnded && !isStopping && web.saysOfEnded) || 'InvalidStateError' });
      // also the very first one, which no number tells of yet
      if (!track && (this.isGoing || (web.isBeginning && web.connections[0].isSending(it)))) {
        // in iOS 26's simulator up to 0.4 s
        this.lasts = web.now + (web.late ?? Math.floor(web.random() * 400));
        this.nextAt = Math.min(this.lasts, web.now + web.random() * 120);
      }
      if (!track) this.isGoing = false;
      await give.call(this, track);
    };
    sender.setParameters = async (now) => { if (web.keepsOn || (web.keepsNew && it.currentDirection === null)) throw new Error('InvalidStateError'); sender.encodings = now.encodings; };
    // nothing is in there of a line that no description had send, also if it does
    sender.getStats = async () => new Map(it.currentDirection === null ? [] : [['out', { type: 'outbound-rtp', ...(web.isSound ? {} : { framesEncoded: sender.encoded }), packetsSent: sender.sent }]]);
    // a browser's own property is below the track, so that it's there again once a script's is gone
    const { track } = it.receiver;
    let isOn = track.enabled ?? true;
    delete track.enabled;
    Object.setPrototypeOf(track, Object.create(Object.getPrototypeOf(track), { enabled: { get: () => isOn, set: (to) => { isOn = to; } } }));
    // before 2026, WebKit calls one that ended only inactive
    let way = it.direction, isStopping = false;
    delete it.direction;
    Object.setPrototypeOf(it, web.Line.prototype);
    Object.assign(web.lineOf(it), { get: () => (way === 'stopped' && !web.tellsEnd ? 'inactive' : way), stop: () => { if (way === 'stopped') return; isStopping = true; it.receiver.isScripted = false; if (/recv/.test(it.currentDirection ?? '')) this.leaks().forEach((what) => web.leaked.add(what)); else ends(); way = 'stopped'; },
      // one that ended stays so, and only for one that the app stopped WebKit says it
      set: (to) => { if (way !== 'stopped') way = to; else if (isStopping && to !== 'stopped') throw Object.assign(new Error('It ended'), { name: 'InvalidStateError' }); } });
    Object.assign(it, { all: false, isThere: false, isNamed: false, hears: false, limits, setCodecPreferences: (list) => { limits.push(list.map((one) => one.mimeType)); } });
    for (const end of [it.sender, it.receiver]) {
      let transform = null;
      end.isScripted = false;
      end.getParameters = () => ({ codecs: [], encodings: (end.encodings || []).map((one) => ({ ...one })) });
      Object.defineProperty(end, 'transform', {
        get: () => transform,
        set: (to) => {
          if (web.refuses) throw new Error('InvalidStateError');
          // a second one takes the place of the first at a moment nobody knows
          end.isScripted = false;
          transform = to;
          web.transforms++;
          web.toWorker.push({ start: end, options: to.options });
        },
      });
    }
    return it;
  }
  /** The script has [end]: WebRTC gives its channel what isn't named from then on, if there's a channel, and none that it makes later */
  has(end) {
    const it = this.lines.find((one) => one.receiver === end);
    // one that ended takes it, but nothing goes through it
    end.isScripted = end.transform !== null && !(it && it.hasEnded);
    if (!end.isScripted) return;
    if (it && it.isThere && !it.isNamed) it.all = true;
  }
  /** The other side sends in a line from now on, and names a source for that or not; only the latter has WebRTC hand on again what it goes through */
  opens(it, isNamed) { it.isNamed = isNamed; if (!isNamed && it.receiver.isScripted) it.all = true; if (it.receiver.track.stopped) { it.receiver.track.stopped = false; it.receiver.track.enabled = true; it.receiver.isScripted = it.receiver.transform !== null; } }
  /** What an answer can't take is turned down in it: a codec that only has the right name */
  async createAnswer() {
    const it = await super.createAnswer(), theirs = understood(this.remote.sdp);
    const isUseless = (mid) => { const { codecs } = theirs.find((part) => part.mid === mid) ?? { codecs: [] }; return codecs.length > 0 && !codecs.some((codec) => codec === 'opus/48000/2'); };
    return { type: it.type, sdp: it.sdp.split(/^(?=m=)/m).map((part) => (isUseless(/^a=mid:(\S+)/m.exec(part)?.[1]) ? part.replace('m=audio 9', 'm=audio 0') : part)).join('') };
  }
  /** Only an offer does, and not for what it turns down */
  makes(mid, it) { return it.type === 'offer' && understood(it.sdp).some((part) => part.mid === mid && !part.isOff); }
  /** The lines that a description turns down, as WebRTC reads it */
  turnedDown(parts) { return parts.filter((part) => part.isOff).map((part) => this.lines.find((one) => part.mid && one.mid === part.mid)).filter((one) => one); }
  /** A line that only the app stopped keeps its name until a description has it turned down, as in Chrome 159 */
  agree() {
    const names = this.lines.map((one) => [one, one.mid]);
    super.agree();
    names.forEach(([one, mid]) => { one.mid = mid; });
  }
  /** What's left of lines that a description turned down: they end before WebKit says so, which it does in another way before 2026. After an offer, they have their names until the answer, as in Chrome 159. */
  over(off, hasNames) { off.forEach((one) => Object.assign(one, { direction: 'stopped', stopped: this.web.tellsEnd, currentDirection: this.web.tellsEnd ? 'stopped' : null, ...(hasNames ? {} : { mid: null, next: null }) })); }
  async setLocalDescription(it) {
    if (this.web.refusesOwn && this.web.refusesOwn(it)) throw new Error('Not like this');
    // WebRTC checks the state before any line, as it does for a remote answer below: an answer is taken only while the other side's offer is open, so an own one given while this side's own offer is still open is refused at once, for the wrong state
    if (it.type === 'answer' && !/^have-(remote-offer|local-pranswer)$/.test(this.state)) throw new Error(`Called in wrong state: ${this.state}`);
    (this.own = this.own ?? []).push(it);
    // its own answer ends lines too, and so does its offer, where they have their mids by now
    this.lines.forEach((one) => { one.mid = one.mid ?? one.next ?? null; });
    const parts = understood(it.sdp), off = this.turnedDown(parts);
    // a line that an answer ended is gone, and can't be offered again
    if (it.type === 'offer' && parts.some((part) => /^(audio|video)$/.test(part.kind) && !part.isOff && !this.lines.some((one) => one.mid === part.mid))) throw new Error('Transceiver not found based on m-line index');
    off.forEach((one) => { one.was = one.mid; this.turnsDown(one); });
    // an answer has none but the lines of the offer
    const others = it.type === 'answer' ? this.lines.filter((one) => one.mid === null) : [];
    // the same state again is no event
    const change = this.change;
    if (it.type === 'offer' && this.state === 'have-local-offer') this.change = () => {};
    try { await super.setLocalDescription(it); } finally { this.change = change; }
    this.lines.forEach((one) => { one.was = one.mid ?? one.was; });
    // one that ended is played until an offer no longer has it
    if (it.type === 'offer') this.lines.filter((one) => one.mid === null).forEach((one) => { one.hears = false; });
    // it tells of all candidates again with each offer, also with the same one
    if (it.type === 'offer') this.tellsCandidate({ candidate: 'candidate:1', sdpMid: this.lines[0].mid, sdpMLineIndex: 0, usernameFragment: this.ufrag });
    others.forEach((one) => { one.mid = null; });
    // what comes in a line is heard from here on, also before there's an answer
    for (const part of understood(it.sdp)) {
      const line = this.lines.find((one) => one.mid === part.mid);
      if (line) Object.assign(line, { isThere: true, hears: /^(sendrecv|recvonly)$/.test(part.direction) });
    }
    this.over(off);
    if (it.type === 'answer') this.isConnected = true;
    this.web.after?.('setLocalDescription');
  }
  async setRemoteDescription(it) {
    this.set = (this.set ?? []).concat(it);
    if (this.web.takes && !this.web.takes(it)) throw new Error('Not like this');
    if (it.sdp.includes('refused')) throw new Error('Not an SDP');
    const parts = understood(it.sdp);
    // WebRTC checks the state before it looks at any line, so an answer it isn't waiting for loses nothing: it's refused at once, before any halfway. (super refuses it too, at the end, but the halfway below would touch lines first.)
    if (it.type !== 'offer' && !/^have-(local-offer|remote-pranswer)$/.test(this.state)) throw new Error(`Called in wrong state: ${this.state}`);
    // it finds out only once it has done a part of it, and nothing says so: the lines before that may have ended
    if (it.sdp.includes('a=halfway')) {
      // Up to 146 WebKit keeps what it did for the lines before the one it refuses, and nothing for those after it: only the lines whose m= comes before a=halfway lose a channel. A line it turned down there keeps its name, direction and track; only its channel is gone. Nothing is played or sent in the meantime: a later description with the line on gives it a new channel without the transform (lostChannel), and only then does it send once something starts it and play what comes at once. Read in WebKit's source (7623).
      const reached = (it.sdp.slice(0, it.sdp.indexOf('a=halfway')).match(/^m=/gm) || []).length;
      const gone = this.turnedDown(parts.slice(0, reached));
      gone.forEach((one) => {
        one.isTurnedDown = one.isTurnedDown || (!one.hasEnded && one.isThere);
        one.lostChannel = true;
        if (it.type === 'answer') one.sender.goesAnyway = /send/.test(one.direction) && /recv/.test(parts.find((part) => part.mid === one.mid)?.direction ?? '');
      });
      throw new Error('Failed to set remote answer sdp');
    }
    // what an answer agrees to sends before the page can see that it does
    if (this.web.holdsAnswer && it.type === 'answer') {
      this.lines.forEach((one) => { one.sender.goesAnyway = /send/.test(one.direction) && /recv/.test(parts.find((part) => part.mid === one.mid)?.direction ?? ''); });
      await this.web.holdsAnswer;
      this.lines.forEach((one) => { one.sender.goesAnyway = false; });
      if (this.state === 'closed') throw new Error('InvalidStateError');
    }
    const state = this.state;
    // the same state again is no event
    const change = this.change;
    if (it.type === 'offer' && state === 'have-remote-offer') this.change = () => {};
    // lines that this side added take the other side's
    if (it.type === 'offer') for (const { mid } of parts) {
      const free = this.lines.find((one) => one.mid === null && !one.stopped && one.sender.track !== undefined && one.isAdded);
      if (free && !this.lines.some((one) => one.mid === mid)) free.mid = mid;
    }
    // those that it turns down end at once
    const off = this.turnedDown(parts);
    off.forEach((one) => this.turnsDown(one));
    const before = this.lines.slice();
    try { await super.setRemoteDescription({ type: it.type, sdp: rewritten(it.sdp) }); } finally { this.change = change; }
    // none begins with a part that's turned down
    this.lines = this.lines.filter((one) => before.includes(one) || !parts.some((part) => part.mid === one.mid && part.isOff));
    this.lines.forEach((one) => { one.was = one.mid ?? one.was; });
    for (const part of parts) {
      // also one that ended with this
      const line = this.lines.find((one) => one.mid === part.mid) ?? this.lines.find((one) => one.was === part.mid);
      if (line) line.isThere = true;
      // a line whose channel a halfway refusal took gets a new one here, without the transform, so it sends and plays as it is until the page scripts it again
      if (line && line.lostChannel && !part.isOff && !off.includes(line)) { line.lostChannel = false; line.sender.isScripted = line.receiver.isScripted = false; }
      if (line && !part.isOff && !off.includes(line) && part.direction.startsWith('send')) this.opens(line, part.sources.length > 0);
    }
    this.over(off, it.type === 'offer');
    if (it.type === 'answer') this.isConnected = true;
    if (this.web.reads) this.remote = { type: it.type, sdp: this.web.reads(it.sdp) };
    this.web.after?.('setRemoteDescription');
  }
  /** A line ends with a description. The page hears of it later, and until then what comes in it is played if the page doesn't keep it silent. */
  turnsDown(it) {
    // one that WebRTC never had a channel for doesn't get one with this
    it.isTurnedDown = it.isTurnedDown || (!it.hasEnded && it.isThere);
    this.endsLine(it);
    this.leaks().forEach((what) => this.web.leaked.add(what));
  }
  /** A line ends for good */
  endsLine(it) {
    if (it.hasEnded) return;
    if (this.isLate(it.sender) || this.isSending(it)) this.web.leaked.add('sent at its end');
    it.hasEnded = true;
    it.receiver.isScripted = false;
  }
  /** Whether an encoder may still bring out something: what it had already, or its last frame again, which it does at any moment as long as nobody turned it off */
  isLate(sender) { return sender.lasts > this.web.now || (!sender.track && sender.encoded > 0 && sender.encodings.some((one) => one.active)); }
  isSending(it) { return !!it.sender.track && !it.hasEnded && (it.sender.goesAnyway || /send/.test(it.currentDirection ?? '')) && this.state !== 'closed'; }
  /** The encoders bring out a frame each, whose packets go out some moments later */
  encodes() {
    this.lines.forEach((it) => {
      const isDue = (at) => at <= this.web.now && !this.web.sendsNot;
      it.sender.sent += 2 * it.sender.sentAt.filter(isDue).length;
      it.sender.sentAt = it.sender.sentAt.filter((at) => !isDue(at));
      const { sender } = it, sends = this.isSending(it) && !this.web.isBeginning;
      if (this.web.isBusy) return;
      if (!sends && !(this.isLate(sender) && this.web.now >= sender.nextAt)) return;
      // what an encoder still has comes with pauses in between
      if (sends) sender.isGoing = true; else sender.nextAt = this.web.now + this.web.random() * 120;
      sender.encoded++;
      sender.sentAt.push(this.web.now + this.web.random() * 30);
      if (sender.isScripted) sender.came++;
    });
  }
  addTransceiver(what, init) { if (this.web.adds) this.web.adds(init); return super.addTransceiver(what, init); }
  addTrack(...all) { const sender = super.addTrack(...all); this.lines.find((it) => it.sender === sender).isAdded = true; return sender; }
  close() { this.lines.forEach((it) => this.endsLine(it)); super.close(); this.state = 'closed'; }
  /** What goes out or is played as it is right now */
  leaks() {
    if (this.signalingState === 'closed') return [];
    return this.lines.flatMap((it) => [
      /send/.test(it.currentDirection ?? '') && it.sender.track && !it.sender.isScripted ? 'sent' : null,
      /recv/.test(it.currentDirection ?? '') && !it.receiver.isScripted && !it.hasEnded ? 'played' : null,
      this.isConnected && it.hears && !it.all ? 'played beside it' : null,
      // what decrypts is gone then, and what comes is decoded as it is until the next descriptions are agreed on
      it.isTurnedDown && !it.receiver.track.stopped && it.receiver.track.enabled !== false ? 'heard once it ended' : null,
    ].filter((what) => what));
  }
}

// a page whose worker says nothing any more waits for it, and this process with it
const pages = [];
after(() => pages.forEach((it) => it.js("typeof endAll === 'function' && endAll('the tests are over')")));

/** The engine's page on iOS with the connection 1, which encrypts, and 2, which doesn't; `change` makes something else of the rule, and `old` is iOS before 17.2 */
function webkit({ change = (it) => it, seed = 1, old = false, tellsEnd = false, isBeginning = false, codecs = ['opus', 'G722', 'red', 'CN'] } = {}) {
  const web = { connections: [], toWorker: [], toPage: [], transforms: 0, now: 1000, clock: [], timers: [], leaked: new Set(), isAlive: true, told: [], tellsEnd, isBeginning };
  const itsState = new WeakMap(), random = web.random = chance(seed);
  web.lineOf = (line) => { if (!itsState.has(line)) itsState.set(line, {}); return itsState.get(line); };
  web.Line = class {
    get direction() { return web.lineOf(this).get(); }
    set direction(to) { web.lineOf(this).set(to); }
    stop() { web.lineOf(this).stop(); }
  };
  const it = page({ chrome: 'none', connection: class extends FakeMedia { constructor() { super(); return new WebKit(web); } } });
  const { context } = it;
  let worker;
  Object.assign(context, {
    // it gives a script's class a plain one, which is the worst it could do
    RTCPeerConnection: Object.assign(function () { return new WebKit(web); }, { prototype: WebKit.prototype }), isSecureContext: true, crypto: { subtle: {}, randomUUID, getRandomValues: (all) => all.fill(4_000_000_000) }, Blob: class { constructor([text]) { web.text = text; } }, URL: { createObjectURL: () => 'blob:' }, RTCRtpSender: class {},
    RTCRtpReceiver: { getCapabilities: () => ({ codecs: codecs.map((name) => ({ mimeType: `audio/${name}` })) }) },
    RTCRtpTransceiver: web.Line,
    RTCRtpScriptTransform: class { constructor(_, options) { this.options = options; } },
    Worker: class { constructor() { worker = this; } postMessage(message) { web.toWorker.push(message); } },
    performance: { now: () => web.now },
    // the page has a time of its own, which goes on with what it does, so that what takes long there doesn't here
    setTimeout: (what, ms = 0) => { if (ms < 5000) web.clock.push({ what, at: web.now + (web.delays ? web.delays(ms) : ms) }); else web.timers.push({ what, ms }); },
  });
  it.js('window = globalThis; newTrack(7, {}, true); newTrack(8, {}, true); connections.clear(); sealed.add(1)');
  web.connections.length = 0;
  it.posts.length = 0;
  pages.push(it);
  context.navigator.userAgent = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15';
  it.js(`const mixesSizes = ${old};\n${change(RULE)}`);
  it.js('begin(1, {}, true); begin(2, {}, true)');
  const works = (one) => {
    if (one.start) {
      web.toPage.push(['running', one.options[0]]);
      web.toPage.push({ ready: one.start });
    } else if (one.go) web.connections.forEach((it) => { if (it.lines.some((line) => line.sender === one.go || line.receiver === one.go)) it.has(one.go); });
    else if (one[0] === 'echo') web.toPage.push(one);
    else if (one[0] === 'count') {
      // an encoder that takes longer than some looks
      if (web.busyFor && !--web.busyFor) web.isBusy = false;
      if (web.isSilent) return;
      const from = web.connections.flatMap((it) => it.lines).find((line) => line.sender.transform?.options[0] === one[1]);
      web.toPage.push(['came', one[1], from ? from.sender.came : 0]);
    }
    else {
      web.told.push(one.filter((part) => typeof part !== 'object').join(' '));
      if (one[0] === 'turn') web.toPage.push(['turned', one[1], one[2]]);
      if (one[0] === 'key') web.toPage.push(['key', one[1], one[2]]);
    }
  };
  /** Takes one message, and looks at what goes out before and after that */
  const next = async () => {
    const queues = [web.isAlive ? web.toWorker : [], web.toPage].filter((all) => all.length), all = queues[Math.floor(random() * queues.length)];
    if (all) {
      const one = all.shift();
      if (all === web.toWorker) works(one); else if (one.ready) web.toWorker.push({ go: one.ready }); else worker.onmessage({ data: one });
    }
    for (let i = Math.floor(random() * 3); i >= 0; i--) await null;
    // now and then the page does all it can before anybody takes the next message
    if (random() < 0.15) await new Promise(setImmediate);
    // a page that's busy has its timers late
    web.now += random() * (all ? 2 : 12);
    const due = web.clock.filter((one) => one.at <= web.now).sort((one, other) => one.at - other.at);
    web.clock = web.clock.filter((one) => one.at > web.now);
    for (const one of due) { one.what(); await null; }
    web.connections[0].encodes();
    web.connections[0].leaks().forEach((what) => web.leaked.add(what));
    return !!all || due.length > 0;
  };
  // until nothing happens any more, or only what comes again and again or is there in case nothing does
  const flow = async () => { for (let quiet = 0; quiet < 25;) { quiet = (await next()) ? 0 : quiet + 1; if (quiet) await new Promise(setImmediate); } };
  /** Lets the page have so much of its time, in ms, or until something is so */
  const passes = async (ms, is = () => false) => { for (const end = web.now + ms; web.now < end && !is();) { await next(); if (random() < 0.05) await new Promise(setImmediate); } };
  let steps = 100;
  return Object.assign(it, {
    web, flow, next, passes, random,
    first: web.connections[0], other: web.connections[1],
    breaks: () => worker.onerror(),
    /** Begins a step of a connection, and returns its number */
    begins: (what, number = 1) => { it.js(`at(${number}).step(${++steps}, () => at(${number}).${what})`); return steps; },
    /** Does a step, and returns how it went */
    async does(what, number = 1) {
      const step = this.begins(what, number);
      await flow();
      return this.posts.filter((post) => new RegExp(`^${number} (un)?done ${step}\n`).test(post)).map((post) => post.replace(` ${step}\n`, ' ').slice(2).split('\n')[0])[0];
    },
    /** Runs the timers that wait, once */
    due: async () => { web.timers.splice(0).forEach(({ what }) => what()); await flow(); },
    cryptor: (number, key, sends) => it.js(`addCryptor(${number}, 1, ${key}, ${sends}, { salt: [], window: 0, tolerance: -1, trailer: [], drops: false }); setCryptorKey(${number}, 0, 'AAAA'); turnCryptor(${number}, true)`),
  });
}
/** The directions of all lines in a description */
const directionsOf = (sdp) => sdp.match(/^a=(sendrecv|sendonly|recvonly|inactive)/gm);
const remote = (type, sdp) => `setRemote(${JSON.stringify({ type, sdp })})`;

/** A call with all that can go wrong in it, whose steps come while the worker is anywhere */
async function call(it) {
  const { random } = it, does = async (...all) => { for (const one of all) { it.begins(one); for (let i = random() * 4; i > 0; i--) await it.next(); } };
  // a short one, whose answer comes at once
  if (random() < 0.25) {
    await does('setLocal(null)', remote('answer', theirs(1, ['0', 'sendrecv', 5])), remote('offer', theirs(2, ['0', 'sendrecv', 6], ['b', 'sendonly', 7])), 'setLocal(null)');
    return it.flow();
  }
  // one in which this side only sends at first
  if (random() < 0.3) {
    await it.flow();
    it.js("at(1).setDirection(1, 'sendonly')");
    await does('setLocal(null)', remote('answer', theirs(1, ['0', 'recvonly'])));
    await it.flow();
    it.js("at(1).setDirection(1, 'sendrecv')");
    await does(remote('offer', theirs(3, ['0', 'sendrecv', 6], ['b', 'sendonly', 7])), 'setLocal(null)');
    return it.flow();
  }
  if (random() < 0.8) it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await does(remote('offer', theirs(2, ['a', 'sendrecv', 7], ['b', 'sendonly', 5], ['c', 'sendonly'])));
  if (random() < 0.5) it.cryptor(5, it.js("at(1).senderOf(1) ? 1 : 1"), true);
  await does('setLocal(null)');
  if (random() < 0.5) await it.flow();
  await does(remote('offer', theirs(3, ['a', 'sendrecv', 8], ['b', 'inactive'], ['c', 'sendonly', 9], ['d', 'sendonly', 11])), 'setLocal(null)');
  it.js("at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', [])");
  await does('setLocal(null)');
  await it.flow();
  const mid = it.first.lines.find((line) => !line.stopped && line.direction === 'sendrecv' && !['a', 'b', 'c', 'd'].includes(line.mid))?.mid;
  await does(remote('answer', theirs(4, ['a', 'sendrecv', 12], ['b', 'sendonly', 13], ['c', 'inactive'], ['d', 'sendonly', 14], ...(mid ? [[mid, 'sendrecv', 15]] : []))));
  await it.flow();
}

test('in calls of all kinds, nothing goes out or is played as it is, whenever the worker takes a line', async () => {
  for (let seed = 1; seed <= 400; seed++) {
    const it = webkit({ seed: seed * 7919 });
    if (seed % 3) it.js("at(1).addTrack(1, 7, 'mic', ['me'])"); else it.js("at(1).addTransceiver(1, 'audio', 7, 'mic', ['me'], 'sendrecv', [])");
    await call(it);
    assert.deepEqual([Array.from(it.web.leaked), it.posts.filter((one) => /^1 (failed|undone)/.test(one)), it.first.signalingState], [[], [], 'stable'], `seed ${seed}`);
    assert.ok(it.first.lines.filter((line) => !line.stopped).length >= 2, `seed ${seed}`);
  }
});

test('the same calls let something through if any part of the rule is missing', async () => {
  const without = {
    'a description waits for the worker': [/new Promise\(\(done\) => done\(this\.guardAll\(\)\)\)/g, 'Promise.resolve(this.guardAll() && null)'],
    'the worker answers twice': ["seal.postMessage(['echo', line, 1])", "seal.postMessage(['echo', line, 0])"],
    'answers name nothing in new lines, and receivers wait for WebRTC': [/isNew\(mid\) && !isStepwise \? unnamed\(part\) : part|if \(t\.mid === null\) placeOf\(t\.receiver\);\s+else (?=all\.push)/g, (all) => (all.startsWith('is') ? 'part' : '')],
    'receivers wait for WebRTC': [/if \(t\.mid === null\) placeOf\(t\.receiver\);\s+else (?=all\.push)/, ''],
    'new lines of this side receive nothing at first': ['const less = this.isHeld(mid) ? part : mute(part);', 'const less = part;'],
    'offers name nothing at first': ['(isStepwise ? (made !== bare ? cover()', '(isStepwise ? (false ? cover()'],
    'a line has one transform for good': ['if (line) sealedLines.set(end, line);', ''],
  };
  for (const [what, [from, to]] of Object.entries(without)) {
    const leaked = new Set();
    for (let seed = 1; seed <= 400 && !leaked.size; seed++) {
      const it = webkit({ seed: seed * 7919, change: (text) => [[from, to], ['if (!one.isOff && !isSafe(', 'if (false && !isSafe(']].reduce((now, [one, other]) => {
        const next = now.replace(one, other);
        assert.notEqual(next, now, `${what} isn't written like that any more`);
        return next;
      }, text) });
      it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
      await call(it);
      if (what.includes('for good')) {
        it.cryptor(9, 1, true);
        await it.flow();
        it.js('dropCryptor(9)');
        it.cryptor(10, 1, true);
        for (let i = 0; i < 9; i++) await it.next();
        if (it.first.lines.some((line) => line.sender.transform && !line.sender.isScripted)) leaked.add('sent');
      }
      it.web.leaked.forEach((one) => leaked.add(one));
    }
    assert.ok(leaked.size > 0, what);
  }
});

test('the app sees each description as the other side wrote it, and none of the steps in between', async () => {
  const it = webkit(), given = theirs(1, ['a', 'sendrecv', 5], ['b', 'sendonly', 6, 7]);
  const step = it.begins(remote('offer', given));
  for (let i = 0; i < 300 && !it.posts.some((one) => one.startsWith(`1 done ${step}`)); i++) {
    const inside = it.first.signalingState;
    assert.ok(it.js('at(1)') && !it.posts.some((one) => /^1 remote/.test(one) && !one.includes(given)), inside);
    await it.next();
  }
  await it.flow();
  // it did take three
  assert.deepEqual(it.first.set.map(({ sdp }) => sdp.includes('a=ssrc')), [false, false, true]);
  assert.deepEqual(it.posts.filter((one) => /^1 (remote|signaling|lines|done)/.test(one)).map((one) => one.split('\n')[0].split(' ')[1]), ['remote', 'signaling', 'lines', 'done']);
  assert.equal(it.last('remote'), `offer\n${given}`);
  assert.match(it.last('lines'), /^-1 audio .*\n-2 audio /);
  // it takes nothing back
  await it.does('setLocal(null)');
  await it.does('setLocal(null)');
  assert.match(await it.does(remote('offer', theirs(2, ['a', 'sendrecv', 5]))), /^undone .*can't take back its offer/);
});

test('the app sees its offer as it made it from the start, though a new line receives nothing at first', async () => {
  const it = webkit(), directions = (sdp) => sdp.match(/^a=(sendrecv|sendonly|recvonly|inactive)/gm);
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', []); at(1).addTransceiver(3, 'audio', 8, 'more', [], 'sendonly', [])");
  const step = it.begins('setLocal(null)'), wanted = ['a=sendrecv', 'a=recvonly', 'a=sendonly'];
  let halves = 0;
  for (let i = 0; i < 400 && !it.posts.some((one) => one.startsWith(`1 done ${step}`)); i++) {
    if ((it.first.own ?? []).length === 1) halves++;
    // by whatever way it asks
    if (it.first.localDescription) assert.deepEqual(directions(it.first.localDescription.sdp), wanted);
    await it.next();
  }
  await it.flow();
  assert.ok(halves > 0);
  assert.deepEqual(it.first.own.map(({ sdp }) => directions(sdp)), [['a=sendonly', 'a=inactive', 'a=sendonly'], wanted]);
  const told = it.posts.filter((one) => /^1 (local|signaling|candidate|done|failed|undone) /.test(one));
  assert.deepEqual(told.map((one) => one.split(' ')[1]), ['local', 'signaling', 'candidate', 'done']);
  assert.deepEqual(directions(told[0]), wanted);
  // a later one without new lines takes one step, and so does an answer
  await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendonly', 6], ['2', 'recvonly'])));
  await it.does('setLocal(null)');
  // WebKit has the same offer again after the first step of an answer with new lines
  assert.deepEqual([it.first.own.length, it.first.own[2].sdp], [4, it.first.own[1].sdp]);
  // one with a new line changes nothing in those that are there
  await it.does(remote('answer', theirs(2, ['0', 'sendrecv', 5], ['1', 'sendonly', 6], ['2', 'recvonly'])));
  it.js("at(1).addTransceiver(4, 'audio', 0, '', [], 'recvonly', [])");
  await it.does('setLocal(null)');
  assert.deepEqual(it.first.own.slice(4).map(({ sdp }) => directions(sdp)), [[...wanted, 'a=inactive'], [...wanted, 'a=recvonly']]);
  // and another way through the network has another candidate, though it looks like the one before
  const candidates = () => it.posts.filter((one) => one.startsWith('1 candidate ')).length, before = candidates();
  await it.does(remote('answer', theirs(3, ['0', 'sendrecv', 5], ['1', 'sendonly', 6], ['2', 'recvonly'], ['3', 'sendonly', 7])));
  it.first.ufrag = 'me again';
  await it.does('setLocal(null)');
  assert.deepEqual([before, candidates()], [1, 2]);
});

/** When the page stops a line that it offers, past all that waits: what the connection does in between is known by how often its descriptions were set */
const MOMENTS = {
  'before its offer is set': null,
  'between the two steps of its offer': ['setLocalDescription', 1],
  'before the answer': ['setLocalDescription', 2],
  'after the first step of the answer, before its offer is there again': ['setRemoteDescription', 1],
  'once its offer is there again': ['setLocalDescription', 3],
  'after the answer': ['setRemoteDescription', 2],
};

test('a line that is stopped plays nothing as it is, whenever that is, and the call goes on', async () => {
  for (const [when, at] of Object.entries(MOMENTS)) {
    for (const direction of ['recvonly', 'sendrecv', 'recvonly in a call that goes on']) {
      for (let seed = 1; seed <= 20; seed++) {
        // as the app does it, which covers.js puts off while a description is set, and past that
        const isPast = seed % 2 > 0, it = webkit({ seed: seed * 7919 }), pc = it.first, about = `${when}, ${direction}, seed ${seed}`;
        const way = direction.split(' ')[0];
        it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
        if (way !== direction) {
          await it.does('setLocal(null)');
          await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5])));
          pc.own.length = 0;
        }
        it.js(`at(1).addTransceiver(2, 'audio', ${way === 'sendrecv' ? 8 : 0}, '', [], '${way}', []); at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])`);
        const offer = (await pc.createOffer({})).sdp, line = pc.lines[1], stop = () => (isPast ? Object.getPrototypeOf(line).stop.call(line) : line.stop());
        if (!at) stop();
        else {
          let count = 0;
          it.web.after = (what) => { if (what === at[0] && ++count === at[1]) stop(); };
        }
        assert.equal(await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: offer })})`), 'done ', about);
        // the other side gets the offer as the app made it, and can answer it as it is
        assert.deepEqual(directionsOf(it.last('local')), ['a=sendrecv', `a=${way}`, 'a=recvonly'], about);
        if (!at || (isPast && at[1] === 1 && at[0] === 'setLocalDescription')) {
          assert.ok(pc.own.every(({ sdp }) => directionsOf(sdp)[1] === (way === 'sendrecv' ? 'a=sendonly' : 'a=inactive')), about);
        }
        assert.equal(await it.does(remote('answer', theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['2', 'sendonly', 7]))), 'done ', about);
        await it.flow();
        assert.deepEqual([Array.from(it.web.leaked), pc.signalingState, it.posts.filter((one) => /^1 (failed|undone)/.test(one))], [[], 'stable', []], about);
        // later lines are heard, also if one takes the place of that
        it.js("at(1).addTransceiver(4, 'audio', 0, '', [], 'recvonly', [])");
        assert.equal(await it.does('setLocal(null)'), 'done ', about);
        const last = pc.lines[pc.lines.length - 1];
        assert.equal(await it.does(remote('answer', theirs(3, ['0', 'sendrecv', 5], ['2', 'sendonly', 7], [last.mid, 'sendonly', 9]))), 'done ', about);
        assert.deepEqual([last.hears, last.all, last.receiver.isScripted, line.hears, Array.from(it.web.leaked), pc.signalingState], [true, true, true, false, [], 'stable'], about);
      }
    }
  }
});

test('a line that is stopped is played as it is if any step takes the offer as it was made', async () => {
  const without = {
    'the second step of an offer': ['return this.setOwn(it).catch(', 'return super.setLocalDescription(it).catch('],
    'the offer that is there again': ["this.setOwn({ type: 'offer'", "super.setLocalDescription({ type: 'offer'"],
  };
  for (const [what, [from, to]] of Object.entries(without)) {
    const leaked = new Set();
    for (let seed = 1; seed <= 20; seed++) {
      const it = webkit({ seed: seed * 7919, change: (text) => { assert.ok(text.includes(from), what); return text.replace(from, to); } });
      // in a call that goes on, as nothing comes before the first answer; the other new line is what the second step is for
      it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
      await it.does('setLocal(null)');
      await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5])));
      it.js("at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', []); at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
      const offer = (await it.first.createOffer({})).sdp;
      it.first.lines[1].stop();
      await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: offer })})`);
      assert.deepEqual([what, Array.from(it.web.leaked)], [what, what.startsWith('the second') ? ['played beside it'] : []]);
      await it.does(remote('answer', theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['2', 'sendonly', 7])));
      it.web.leaked.forEach((one) => leaked.add(one));
    }
    assert.ok(leaked.has('played beside it'), what);
  }
});

test('a line without a word about its direction would receive, so that is held back too', async () => {
  const it = webkit(), less = (part) => it.js(`mute(${JSON.stringify(part)})`), line = 'audio 9 UDP 111\r\na=mid:0\r\n';
  assert.equal(less(line), `${line}a=sendonly\r\n`);
  // the last one counts
  assert.equal(less(`${line}a=inactive\r\na=recvonly\r\n`), `${line}a=inactive\r\na=inactive\r\n`);
  assert.equal(less(`${line}a=sendonly\r\n`), `${line}a=sendonly\r\n`);
});

test('sound goes on in the same call when an answer names another source, of which the app and the other side see no step', async () => {
  const MIDS = ['0', '1'], it = webkit();
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', [])");
  await it.does('setLocal(null)');
  const answer = (version, ...sources) => theirs(version, ...MIDS.map((mid, i) => [mid, i ? 'sendonly' : 'sendrecv', sources[i]]));
  assert.equal(await it.does(remote('answer', answer(1, 5, 6))), 'done ');
  // the first names none until all of them are kept back
  assert.deepEqual(it.first.set.map(({ type, sdp }) => [type, sdp.includes('a=ssrc')]), [['answer', false], ['answer', true]]);
  assert.equal(it.last('remote'), `answer\n${answer(1, 5, 6)}`);
  for (let version = 2; version < 5; version++) {
    await it.does('setLocal(null)');
    const offer = it.first.own[it.first.own.length - 1].sdp, asked = it.first.own.length, given = answer(version, 5, 100 + version);
    it.first.set.length = it.posts.length = 0;
    const step = it.begins(remote('answer', given));
    for (let i = 0; i < 600 && !it.posts.some((one) => one.startsWith(`1 done ${step}`)); i++) {
      if (it.js('at(1) && connections.get(1).pc ? connections.get(1).pc.signalingState : 0') === 'stable') assert.equal(it.first.set[it.first.set.length - 1].sdp, given);
      await it.next();
    }
    await it.flow();
    // WebKit never gets a provisional one, and has the same offer again after each but the last
    assert.ok(it.first.set.length > 1);
    assert.deepEqual([it.first.set.filter(({ type }) => type !== 'answer'), it.first.own.slice(asked).map(({ sdp }) => sdp)], [[], it.first.set.slice(1).map(() => offer)]);
    assert.equal(it.first.set[0].sdp.includes(`a=ssrc:${100 + version}`), false);
    assert.equal(it.first.set[it.first.set.length - 1].sdp, given);
    assert.deepEqual(it.posts.filter((one) => /^1 (local|remote|signaling|candidate|negotiation\w*|done|failed|undone) ?/.test(one)).map((one) => one.split('\n')[0].split(' ')[1]), ['remote', 'signaling', 'done']);
    assert.deepEqual(Array.from(it.web.leaked), []);
  }
});

test('a line that the answer turns down is turned down in the offer that WebKit gets again, and one that it does not take again ends the connection', async () => {
  for (const isRefused of [false, true]) {
    const it = webkit();
    it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', [])");
    await it.does('setLocal(null)');
    await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendonly', 6])));
    await it.does('setLocal(null)');
    const asked = it.first.own.length;
    if (isRefused) it.web.refusesOwn = () => true;
    const how = await it.does(remote('answer', theirs(2, ['0', 'sendrecv', 9], ['1', 'inactive']).replace(/m=audio 9 (UDP 111\r\na=mid:1)/, 'm=audio 0 $1')));
    if (isRefused) assert.deepEqual([/^undone /.test(how), it.first.signalingState, it.last('failed')], [true, 'closed', 'Error: Not like this']);
    else assert.deepEqual([how, it.first.own.slice(asked).map(({ sdp }) => sdp.match(/^m=audio \d+/gm))[0]], ['done ', ['m=audio 9', 'm=audio 0']]);
  }
});

test('an offer that WebRTC refuses at once leaves the connection as it was, and one that it refuses halfway ends it', async () => {
  for (const refused of [0, 1]) {
    const it = webkit();
    let given = 0;
    it.web.refusesOwn = () => given++ === refused;
    it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
    assert.match(await it.does('setLocal(null)'), /^undone /);
    assert.equal(it.first.signalingState, refused ? 'closed' : 'stable');
    assert.equal(it.posts.some((one) => /^1 failed .*\n.*Not like this/.test(one)), !!refused);
    // nobody hears of the direction that was only there in between
    assert.ok(!it.posts.some((one) => /a=sendonly/.test(one)));
    if (!refused) assert.equal(await it.does('setLocal(null)'), 'done ');
  }
});

test('a rollback is refused on its own, without covers.js, and the line that would have lost its name keeps it', async () => {
  // As the engine ships it covers.js refuses a rollback first. Here the connection is built as the loopback test's careless side has it — ALONE over
  // rule.js: covers.js is still loaded, but the connection's class extends the one below it, so it never runs covers.js. rule.js must refuse it by
  // itself; otherwise ending() reads the line's lost name as its end and leaves its encoder off.
  // end() is a no-op only so the shared clean-up's endAll() does not trip on a connection built below covers.js, which is where end() lives; the loopback test's ALONE has none, as it never reaches that path.
  const alone = (text) => `${text}\nwindow.RTCPeerConnection = class extends PlainConnection { guardAs() {} end() {} };`;
  const it = webkit({ change: alone });
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  assert.equal(await it.does('setLocal(null)'), 'done ');
  assert.match(await it.does(`setLocal(${JSON.stringify({ type: 'rollback', sdp: '' })})`), /^undone .*takes no rollback/);
  // the offer stands and the line is untouched, so it still sends once it is answered
  assert.deepEqual([it.first.signalingState, it.first.lines[0].direction, it.first.lines[0].stopped ?? false], ['have-local-offer', 'sendrecv', false]);
});

test('one that WebRTC refuses leaves the connection as it was, and one that it refuses halfway ends it', async () => {
  const it = webkit();
  assert.match(await it.does(remote('offer', `${theirs(1, ['a', 'sendrecv', 5])}a=refused\r\n`)), /^undone /);
  assert.deepEqual([it.first.signalingState, it.posts.filter((one) => /^1 (failed|remote|signaling)/.test(one))], ['stable', []]);
  assert.equal(await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), 'done ');
  const other = webkit();
  other.web.takes = ({ sdp }) => !sdp.includes('a=ssrc');
  assert.match(await other.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), /^undone /);
  assert.deepEqual([other.first.signalingState, other.last('failed')], ['closed', 'Error: Not like this']);
});

test('a description that WebRTC reads in another way than the script ends the connection', async () => {
  // WebKit names a source all the same
  const it = webkit();
  it.web.reads = (sdp) => sdp.replace('a=recvonly\r\n', 'a=recvonly\r\na=ssrc:9 cname:x\r\n');
  assert.match(await it.does(remote('offer', theirs(1, ['a', 'sendrecv']))), /^undone /);
  assert.match(it.last('failed'), /What comes in the line a could be played/);
  assert.equal(it.first.signalingState, 'closed');
  const odd = webkit();
  assert.match(await odd.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]).replace('a=mid:a', 'a=mid:a\r\na=mid:b'))), /^undone /);
  assert.equal(odd.first.set, undefined);
});

test('once the worker is gone, every connection that encrypts fails, also if nothing says so, and others go on', async () => {
  for (const how of ['silent', 'error']) {
    const it = webkit();
    it.js("at(1).addTrack(1, 7, 'mic', ['me']); sealed.add(3); begin(3, {}, true)");
    await it.does('setLocal(null)');
    // it's asked again and again as long as it answers
    for (let i = 0; i < 5; i++) await it.due();
    assert.ok(!it.posts.some((one) => / failed /.test(one)));
    if (how === 'error') it.breaks(); else {
      it.web.isAlive = false;
      await it.due();
      await it.due();
      assert.ok(!it.posts.some((one) => / failed /.test(one)));
      await it.due();
    }
    assert.deepEqual(it.posts.filter((one) => /^\d failed /.test(one)).map((one) => one[0]), ['1', '3']);
    assert.match(it.last('failed'), /Encrypting failed: its worker/);
    await until(it, () => it.web.connections.filter((one) => one.signalingState === 'closed').length === 2);
    assert.deepEqual(it.web.connections.map((one) => one.signalingState), ['closed', 'have-local-offer', 'closed'].map((state, i) => (i === 1 ? 'stable' : state)));
    // and there's no new one that would stay silent
    it.js('sealed.add(4); begin(4, {}, true); begin(5, {}, true)');
    assert.deepEqual([it.posts.some((one) => /^4 failed /.test(one)), it.posts.some((one) => /^5 failed /.test(one))], [true, false]);
  }
});

/** Goes on until something is so, or for 20 s of the page's time */
async function until(it, is, what) { await it.passes(20_000, is); assert.ok(is(), what); await it.flow(); }

/** A call in which two lines send and a third one of the other side's only receives, and the mids of all three */
async function sendingCall(how) {
  const it = webkit(how);
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', [])");
  it.cryptor(5, 1, true);
  it.cryptor(6, 2, true);
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])));
  await it.flow();
  assert.deepEqual(it.first.lines.map((line) => [!!line.sender.track, line.sender.encoded > 0]), [[true, !it.web.isBeginning], [true, !it.web.isBeginning]]);
  return it;
}
/** The lines of a description, of which the second is turned down */
const withoutSecond = (version, direction = 'sendrecv') => theirs(version, ['0', direction, 5], ['1', 'inactive']).replace(/m=audio 9(?= UDP 111\r\na=mid:1)/, 'm=audio 0');
const isClosed = (it) => it.first.signalingState === 'closed', hasEnded = (it) => it.first.lines.length < 2 || !!it.first.lines[1].hasEnded;
// Ended for the app: at once when it stops a line, before a description ends it in WebKit (hasEnded). The app's own view of the line is stopped, though the worker still holds it for WebRTC.
const endedForApp = (it, i = 1) => { const line = it.first.lines[i]; return !line || line.direction === 'stopped' || !!line.hasEnded; };

/** Every way in which a line or a connection ends for good: what has it do so, and whether the app's side of it is over. A line the app stops is over for the app at once; WebKit ends it only once a description turns it down, see endedInWebKit. */
const ENDS = {
  'the app stops a line': [(it) => it.js('at(1).stopLine(2)'), endedForApp],
  'the app stops a line while a description is set': [(it) => { it.begins('setLocal(null)'); it.js('at(1).stopLine(2)'); }, endedForApp],
  'the app closes the connection': [(it) => it.js('at(1).close()'), (it) => isClosed(it) && it.posts.some((one) => one.startsWith('1 shut'))],
  'the app closes it right after it stopped a line': [(it) => it.js('at(1).stopLine(2); at(1).close()'), isClosed],
  'an answer turns a line down': [(it) => { it.begins('setLocal(null)'); it.begins(remote('answer', withoutSecond(2))); }, hasEnded],
  'the first step of an answer turns a line down': [(it) => {
    it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
    it.begins('setLocal(null)');
    it.begins(remote('answer', withoutSecond(2) + theirs(2, ['2', 'sendonly', 9]).slice(theirs(2).length)));
  }, (it) => hasEnded(it) && it.first.signalingState === 'stable'],
  'an offer turns a line down': [(it) => { it.begins(remote('offer', withoutSecond(2))); it.begins('setLocal(null)'); }, hasEnded],
  'the worker says that it failed': [(it) => it.breaks(), isClosed],
  'the worker is gone without a word': [(it) => { it.web.isAlive = false; it.js("endAll('it is gone')"); }, isClosed],
  'the worker does not take another line': [(it) => { it.js("endOnce(at(1).senderOf(1) && Array.from(holding)[0], new Error('not taken'))"); }, isClosed],
};
// Whether this end keeps the line's worker on: a line the app stops keeps it until a description turns it down, so what the encoder still brings out is held, not sent as it is. When its sender waits first, even one stopped mid-description keeps its worker, as the offer that's set has it as the app made it, deaf; a close or a description that turns a line down ends the worker, and an unrested sender may send at its end.
const held = (way) => /stops a line/.test(way);

test('whatever ends a line or a connection for good, nothing is on its way out of it any more by then', async () => {
  for (const [what, [ends, isOver]] of Object.entries(ENDS)) {
    await Promise.all(Array.from({ length: 12 }, async (_, i) => {
      const it = await sendingCall({ seed: (i + 1) * 7919, tellsEnd: i % 2 > 0 });
      ends(it);
      await until(it, () => isOver(it), `${what} ${i}`);
      assert.deepEqual([what, i, Array.from(it.web.leaked)], [what, i, []]);
      // the other line goes on in a call that does
      if (!isClosed(it)) assert.ok(it.first.lines[0].sender.track && !it.posts.some((one) => /^1 (failed|undone)/.test(one)), what);
    }));
  }
});

test('the same ends let something out if they do not wait, or only for the track', async () => {
  const without = {
    'the waiting': ['function calm(all, isPatient, who) {', 'function calm(all, isPatient, who) {\n  return null;'],
    'the looks': ['if (/^,*$/.test(now) || ', 'if (now !== null || '],
  };
  for (const [what, [from, to]] of Object.entries(without)) {
    for (const [end, [ends, isOver]] of Object.entries(ENDS)) {
      const leaked = new Set();
      await Promise.all(Array.from({ length: 12 }, async (_, i) => {
        const it = await sendingCall({ seed: (i + 1) * 7919, change: (text) => { assert.ok(text.includes(from), what); return text.replace(from, to); } });
        it.web.late = 400;
        ends(it);
        await until(it, () => isOver(it), `${end} without ${what}`);
        it.web.leaked.forEach((one) => leaked.add(one));
      }));
      // a bare stop keeps its worker, so nothing goes out as it is even when the sender didn't wait; one stopped mid-description, with no wait, runs ahead of that description, which turns it down and ends the worker; any other end lets it
      const lets = end !== 'the app stops a line' && !(end === 'the app stops a line while a description is set' && what !== 'the waiting');
      assert.equal(leaked.has('sent at its end'), lets, `${end} without ${what}`);
    }
  }
});

test('a line whose encoder does not stop is not ended, whatever wants it to, and the call goes on', async () => {
  const starts = async (ends) => { const it = await sendingCall(); it.web.late = Infinity; ends(it); return it; };
  const [stopped, answered, closed] = await Promise.all([ENDS['the app stops a line'], ENDS['an answer turns a line down'], ENDS['the app closes the connection']].map(async ([ends]) => {
    const it = await starts(ends);
    await it.passes(4500);
    assert.deepEqual([Array.from(it.web.leaked), it.first.lines[1].hasEnded ?? false, it.first.lines[1].sender.isScripted], [[], false, true]);
    return it;
  }));
  // it stays in the descriptions, and neither sends nor receives
  assert.deepEqual([stopped.first.lines[1].direction, stopped.first.lines[1].sender.track], ['inactive', null]);
  assert.equal(await stopped.does('setLocal(null)'), 'done ');
  // the page can't go back, but nothing is lost: what it can't take is refused, and the line sends again
  assert.ok(answered.posts.some((one) => /^1 undone .*\n.*didn't stop sending/.test(one)));
  assert.deepEqual([!!answered.first.lines[1].sender.track, answered.first.lines[1].sender.encodings.map((one) => one.active), answered.first.signalingState], [true, [true, false], 'have-local-offer']);
  assert.ok(!closed.posts.some((one) => one.startsWith('1 shut')));
});

/** The rule as it is but for a change, which has to find what it changes */
const but = (from, to) => (text) => { assert.ok(text.includes(from), from); return text.replace(from, to); };

test('a line that ends right after its start is not ended while its first frame is encoded', async () => {
  const ends = async (way, seed, change = (it) => it) => {
    const it = await sendingCall({ seed, change, isBeginning: true });
    Object.assign(it.web, { late: 400, isBusy: true, busyFor: 3 });
    ENDS[way][0](it);
    await until(it, () => ENDS[way][1](it), way);
    return Array.from(it.web.leaked);
  };
  const ways = Object.keys(ENDS).filter((way) => !/worker|first step/.test(way));
  for (const way of ways) {
    for (let seed = 1; seed < 9; seed++) assert.deepEqual([way, await ends(way, seed * 7919)], [way, []]);
    // if what never sent anything was at rest at once, whether or not it was agreed to; a line the app stops holds it in the worker, so nothing goes out as it is
    assert.deepEqual([way, await ends(way, 7919, but('isUnused(sender) && !sum', '!sum'))], [way, held(way) ? [] : ['sent at its end']]);
  }
});

test('a line does not end as long as the worker does not say how many frames came', async () => {
  const ends = async (change) => {
    const it = await sendingCall({ change });
    // one was encoded, nothing was sent yet, and the next one is on its way
    Object.assign(it.web, { late: 4000, isSilent: true, sendsNot: true, isBusy: true });
    Object.assign(it.first.lines[1].sender, { encoded: 1, sent: 0, sentAt: [] });
    it.js('at(1).stopLine(2)');
    await it.passes(2500);
    return endedForApp(it);
  };
  assert.deepEqual(await Promise.all([ends((it) => it), ends((text) => but('isUnused(sender) && !sum', '!sum')(but('if (came < 0) throw', 'if (came < -1) throw')(text)))]), [false, true]);
});

test('a connection that failed still closes if the worker falls silent after that', async () => {
  const closes = async (change) => {
    const it = await sendingCall({ change });
    it.js("endOnce(Array.from(holding)[0], new Error('not taken'))");
    it.web.isAlive = false;
    for (let i = 0; i < 5; i++) { await it.passes(120); await it.due(); }
    return until(it, () => isClosed(it), '').then(() => true, () => false);
  };
  assert.deepEqual(await Promise.all([closes((it) => it), closes(but('(holding.size || calming)', 'holding.size'))]), [true, false]);
});

test('a connection closes though one of its lines ends while that waits, and who waits for the same hears of it', async () => {
  const closes = async (first, ms, then, change) => {
    const it = await sendingCall({ change }), { sender } = it.first.lines[0], real = sender.replaceTrack;
    let asked = 0;
    it.web.late = 0;
    sender.replaceTrack = function (...all) { asked++; return real.apply(this, all); };
    it.js(first);
    await it.passes(ms);
    it.js(then);
    await it.passes(5000, () => isClosed(it));
    await it.passes(500);
    const before = asked;
    await it.passes(1000);
    return [isClosed(it), asked === before, Array.from(it.web.leaked)];
  };
  const all = (change) => Promise.all([closes('at(1).stopLine(2)', 100, 'at(1).close()', change), closes('at(1).close()', 180, 'calm([owners.get(at(1).senderOf(1))[1]], true, {})', change)]);
  assert.deepEqual(await all(), [[true, true, []], [true, true, []]]);
  // if what the web view says of them then was a failure like any other; a line the app stops keeps its place until a description turns it down, so turning its sender off raises nothing for this to swallow, and the connection still closes
  assert.deepEqual(await all(but("if (e.name !== 'InvalidStateError' && !isEnded(t || {}) && !(pc && pc.signalingState === 'closed')) throw e;", 'throw e;')), [[true, true, []], [true, false, []]]);
});

test('a connection closes while an offer ends one of its lines, whatever the web view says of that line then', async () => {
  const closed = async (name, change) => (await Promise.all([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12].map(async (one) => {
    const it = await sendingCall({ seed: one * 7919, tellsEnd: one % 2 > 0, change });
    it.web.saysOfEnded = name;
    it.begins(remote('offer', withoutSecond(2)));
    await it.passes(one * 25);
    it.js('at(1).close()');
    await it.passes(8000, () => isClosed(it));
    assert.deepEqual(Array.from(it.web.leaked), []);
    return isClosed(it);
  }))).filter((it) => it).length;
  assert.deepEqual(await Promise.all([closed('InvalidStateError'), closed('InvalidModificationError')]), [12, 12]);
});

test('a wait ends after the connection closed, even where the web view renames the error and left the line with its direction', async () => {
  // The connection closes while a line it didn't turn down still waits to come to rest, so the line keeps its direction (not stopped), and WebKit names the replaceTrack error after the close in its own way. A patient wait on such a line would look every 50 ms for good unless a closed owner counts as over.
  const waits = async (change) => {
    const it = await sendingCall({ change });
    const { sender } = it.first.lines[0], real = sender.replaceTrack;
    let asked = 0;
    sender.replaceTrack = function (...a) { asked++; return real.apply(this, a); };
    it.web.saysOfEnded = 'InvalidModificationError';
    it.js('owners.get(at(1).senderOf(1))[0].close()');
    it.js('calm([owners.get(at(1).senderOf(1))[1]], true, {})');
    await it.passes(1000);
    const before = asked;
    await it.passes(1000);
    return asked === before;
  };
  assert.equal(await waits(), true);
  // without counting a closed owner as over, the look goes on for good
  assert.equal(await waits(but(" && !(pc && pc.signalingState === 'closed')", '')), false);
});

test('what was still on its way at the limit takes nothing from a line that goes on, and a connection that closes meanwhile does', async () => {
  const late = async () => {
    const it = await sendingCall(), { sender } = it.first.lines[1];
    let goOn;
    it.web.hangs = new Promise((done) => { goOn = done; });
    ENDS['an answer turns a line down'][0](it);
    await it.passes(5000, () => it.posts.some((one) => /didn't stop sending/.test(one)));
    assert.ok(it.posts.some((one) => /didn't stop sending/.test(one)));
    goOn();
    await it.passes(400);
    assert.deepEqual([!!sender.track, sender.encodings.map((one) => one.active), it.first.lines[1].hasEnded ?? false], [true, [true, false], false]);
  };
  const closed = async () => {
    const it = await sendingCall();
    it.web.late = Infinity;
    ENDS['an answer turns a line down'][0](it);
    await it.passes(300);
    it.js('at(1).close()');
    await it.passes(6000, () => it.posts.some((one) => /didn't stop sending/.test(one)));
    // now the encoder is done
    it.first.lines.forEach((one) => { one.sender.lasts = 0; });
    it.web.late = 0;
    await it.passes(3000, () => isClosed(it));
    assert.ok(isClosed(it));
    assert.deepEqual(Array.from(it.web.leaked), []);
  };
  await Promise.all([late(), closed()]);
});

test('a line that the other side turned down is over for the page, whatever WebKit calls it', async () => {
  for (const way of ['an answer turns a line down', 'the first step of an answer turns a line down', 'an offer turns a line down']) {
    const it = await sendingCall(), line = it.first.lines[1];
    ENDS[way][0](it);
    await until(it, () => line.hasEnded, way);
    await it.flow();
    assert.deepEqual([way, line.direction], [way, 'stopped']);
  }
});

test('whatever a server writes, no line that WebRTC ends is taken for one that it keeps, and honest ones are kept', () => {
  const it = webkit(), kept = (sdp) => Array.from(it.js(`keptIn(${JSON.stringify(sdp)})`)), random = chance(7), some = (...all) => all[Math.floor(random() * all.length)];
  const honest = `${theirs(1, ['0', 'sendrecv', 5], ['a-b', 'inactive'])}m=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\na=mid:data\r\nm=video 0 UDP 96\r\na=mid:3\r\na=bundle-only\r\nm=video 0 UDP 96\r\na=mid:4\r\n`;
  assert.deepEqual(kept(honest), ['0', 'a-b', 'data', '3']);
  assert.deepEqual(kept(honest.replaceAll('\r\n', '\n')), ['0', 'a-b', 'data', '3']);
  // a name that's there twice says nothing of either
  assert.deepEqual(kept(theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['1', 'sendrecv', 7])), ['0']);
  let ended = 0;
  for (let i = 0; i < 20_000; i++) {
    const sdp = `v=0\r\n${Array.from({ length: 2 }, () => `m=audio ${some('0', '9', '00', '+0', '-0', '0 ')} UDP 111\r\n${Array.from({ length: 1 + Math.floor(random() * 3) }, () => some('a=mid:1', 'a=mid::1', 'a=mid mid:1', 'a=mid:x', 'a=mid: 1', 'a=MID:1', 'a=mid:2',
      'a=bundle-only', 'a=bundle-onlyx', 'a=bundle-only:', 'a=bundle-only x', 'a=x a=bundle-only', 'a=sendrecv', 'b=mid:1') + some('\r\n', '\r\n', '\n')).join('')}`).join('')}`;
    let parts;
    try { parts = understood(sdp); } catch (e) { continue; }
    const left = parts.filter((part) => !part.isOff).map((part) => part.mid), gone = kept(sdp).filter((mid) => !left.includes(mid));
    ended += parts.some((part) => part.isOff);
    assert.deepEqual(gone, [], sdp);
  }
  assert.ok(ended > 3000);
});

/** Ways to turn the second line down that WebRTC understands, and that a script can take for something else */
const ODD = {
  'another word that begins like bundle-only': (sdp) => `${sdp}a=bundle-onlyx\r\n`,
  'two colons': (sdp) => sdp.replace('a=mid:1\r\n', 'a=mid::1\r\n'),
  'a space and the name again': (sdp) => sdp.replace('a=mid:1\r\n', 'a=mid mid:1\r\n'),
  'another name before that': (sdp) => sdp.replace('a=mid:1\r\n', 'a=mid:x\r\na=mid mid:1\r\n'),
  'the name of the line twice, in two lines': (sdp) => `${sdp}m=audio 0 UDP 111\r\na=mid:1\r\na=inactive\r\n`,
};

test('a line that is turned down in words that only WebRTC understands does not end while something is on its way', async () => {
  // what the refusal misses still has to wait
  for (const change of [(it) => it, but('if (isTheirs) return oddityOf(it.sdp);', '')]) {
    for (const [what, odd] of Object.entries(ODD)) {
      assert.ok(understood(odd(withoutSecond(2))).some((part) => part.mid === '1' && part.isOff), what);
      for (const way of ['answer', 'offer']) {
        await Promise.all(Array.from({ length: 6 }, async (_, i) => {
          const it = await sendingCall({ seed: (i + 1) * 7919, change });
          if (way === 'answer') await it.does('setLocal(null)');
          await it.does(remote(way, odd(withoutSecond(2))));
          assert.deepEqual([what, way, i, Array.from(it.web.leaked)], [what, way, i, []]);
        }));
      }
    }
  }
});

test('a description with an odd name or word is refused, and the call goes on', async () => {
  for (const text of [...Object.values(ODD).slice(0, 4), (sdp) => `${sdp}a=x\0\r\n`, (sdp) => `${sdp}a=bundle-only:x\r\n`].map((odd) => odd(withoutSecond(2)))) {
    const it = await sendingCall();
    await it.does('setLocal(null)');
    assert.match(await it.does(remote('answer', text)), /^undone .*odd/);
    assert.equal(await it.does(remote('answer', theirs(3, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]))), 'done ');
    assert.ok(it.first.lines[1].sender.track && !hasEnded(it));
  }
});

/** An offer whose second line has nothing but a codec that can't be used, though its name is right */
const useless = (version) => theirs(version, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]).replace(/(a=mid:1\r\n[^]*?)opus\/48000\/2/, '$1opus/8000');

test("a line that this side's own answer turns down does not end while something is on its way", async () => {
  await Promise.all(Array.from({ length: 12 }, async (_, i) => {
    const it = await sendingCall({ seed: (i + 1) * 7919, tellsEnd: i % 2 > 0 });
    assert.equal(await it.does(remote('offer', useless(2))), 'done ');
    assert.equal(await it.does('setLocal(null)'), 'done ');
    assert.match(it.first.own.at(-1).sdp, /m=audio 0 /);
    assert.deepEqual([i, hasEnded(it), it.first.lines[1].direction, Array.from(it.web.leaked)], [i, true, 'stopped', []]);
    assert.ok(it.first.lines[0].sender.track);
  }));
  // one that doesn't come to rest keeps its line, and the app hears that its answer wasn't taken
  const it = await sendingCall();
  it.web.late = Infinity;
  await it.does(remote('offer', useless(2)));
  const step = it.begins('setLocal(null)');
  await it.passes(6000, () => it.posts.some((one) => one.startsWith(`1 undone ${step}\n`)));
  await it.passes(300);
  assert.match(it.posts.find((one) => one.startsWith(`1 undone ${step}\n`)) ?? '', /didn't stop sending/);
  assert.deepEqual([hasEnded(it), !!it.first.lines[1].sender.track, it.first.signalingState, Array.from(it.web.leaked)], [false, true, 'have-remote-offer', []]);
});

test('a line that did not come to rest sends and is heard again once the other side takes it for something new', async () => {
  const it = await sendingCall(), line = it.first.lines[1];
  it.web.late = Infinity;
  it.js('at(1).stopLine(2)');
  // nobody hears it from here on
  assert.ok(line.receiver.track.stopped || line.receiver.track.enabled === false);
  await it.passes(6000, () => line.direction === 'inactive');
  assert.deepEqual([line.direction, hasEnded(it)], ['inactive', false]);
  line.sender.lasts = it.web.late = 0;
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(2, ['0', 'sendrecv', 5], ['1', 'inactive'])));
  assert.equal(await it.does(remote('offer', theirs(3, ['0', 'sendrecv', 5], ['1', 'sendrecv', 9]).replace('a=msid:them 1', 'a=msid:them another'))), 'done ');
  // a new one for the app, by another number
  const told = it.last('lines').split('\n').map((one) => one.split(' ')).find((one) => one[4] === '1'), key = told[0];
  assert.ok(Number(key) < 0 && told[7] === 'false', told.join(' '));
  it.js(`at(1).setDirection(${key}, 'sendrecv'); at(1).setTrack(${key}, 8)`);
  it.cryptor(9, key, true);
  it.cryptor(10, key, false);
  assert.equal(await it.does('setLocal(null)'), 'done ');
  await it.flow();
  assert.deepEqual([!!line.sender.track, line.sender.encodings[0].active, !!line.receiver.track.stopped, line.receiver.track.enabled, Array.from(it.web.leaked)], [true, true, false, true, []]);
});

test('after an answer that WebRTC refused halfway, a line that no description had send is not taken for unused', async () => {
  const ends = async (way, seed, change, keepsNew = false) => {
    const it = webkit({ seed, change, isBeginning: true });
    it.web.keepsNew = keepsNew;
    it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
    it.cryptor(5, 1, true);
    await it.does('setLocal(null)');
    await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5])));
    it.js("at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', [])");
    // pictures are there before WebRTC may send them
    it.first.lines[1].receiver.track.kind = 'video';
    it.cryptor(6, 2, true);
    await it.does('setLocal(null)');
    Object.assign(it.web, { late: 400, isBusy: true, busyFor: keepsNew ? 10 : 3 });
    assert.match(await it.does(remote('answer', `${theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])}a=halfway\r\n`)), /^undone /);
    assert.deepEqual([!!it.first.lines[1].sender.track, it.first.lines[1].currentDirection], [true, null]);
    it.js(way === 'stop' ? 'at(1).stopLine(2)' : 'at(1).close()');
    // one that brought something out and can't be turned off doesn't end
    if (keepsNew) await it.passes(4500, () => isClosed(it)); else await until(it, () => (way === 'stop' ? endedForApp(it) : isClosed(it)), way);
    return Array.from(it.web.leaked);
  };
  for (const way of ['stop', 'close']) for (let seed = 1; seed < 7; seed++) assert.deepEqual([way, seed, await ends(way, seed * 7919), await ends(way, seed * 7919, undefined, true)], [way, seed, [], []]);
  // if an encoder that can't be turned off was at rest as soon as others, or only a bit later
  for (const change of [but('!/on/.test(now) || ', '!/off/.test(now) || '), but('from > 1000', 'from > 300')]) {
    const leaked = await Promise.all(Array.from({ length: 12 }, (_, i) => ends('close', (i + 1) * 7919, change, true)));
    assert.ok(leaked.some((all) => all.includes('sent at its end')), String(leaked.length));
  }
});

test('a line that was added before a refused answer keeps neither itself nor the connection from ending, also if it can not be turned off', async () => {
  for (const way of ['stop', 'close']) {
    const it = await sendingCall();
    it.web.keepsNew = true;
    it.js("at(1).addTransceiver(3, 'audio', 8, 'new', [], 'sendrecv', [])");
    it.cryptor(7, 3, true);
    await it.does('setLocal(null)');
    assert.match(await it.does(remote('answer', `${theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['2', 'sendrecv', 9])}a=refused\r\n`)), /^undone /);
    const from = it.web.now;
    it.js(way === 'stop' ? 'at(1).stopLine(3)' : 'at(1).close()');
    await until(it, () => (way === 'stop' ? endedForApp(it, 2) : isClosed(it)), way);
    assert.ok(it.web.now - from > 1000 && it.web.now - from < 3000, `${way}: ${it.web.now - from}`);
    assert.deepEqual(Array.from(it.web.leaked), []);
  }
});

test('a line that an answer has send does not end while that answer is set, as if it were unused', async () => {
  const ends = async (wait, seed, change) => {
    const it = await sendingCall({ seed, change });
    let goOn;
    it.js("at(1).addTransceiver(3, 'audio', 8, 'new', [], 'sendrecv', [])");
    it.first.lines[2].receiver.track.kind = 'video';
    it.cryptor(7, 3, true);
    await it.does('setLocal(null)');
    Object.assign(it.web, { holdsAnswer: new Promise((done) => { goOn = done; }), isBeginning: true, late: 400, isBusy: true, busyFor: 3 });
    const given = it.first.set.length;
    it.begins(remote('answer', theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['2', 'sendrecv', 9])));
    await it.passes(2000, () => it.first.set.length > given && it.first.lines[2].sender.goesAnyway);
    assert.ok(it.first.lines[2].sender.goesAnyway);
    it.js('at(1).stopLine(3)');
    await it.passes(wait);
    goOn();
    await until(it, () => endedForApp(it, 2), 'ended');
    return Array.from(it.web.leaked);
  };
  const seeds = Array.from({ length: 12 }, (_, i) => i + 1);
  assert.deepEqual(await Promise.all(seeds.map((seed) => ends(seed % 3 * 60, seed * 7919))), seeds.map(() => []));
  // even taken for unused while the answer is set, which would rest its sender, the line keeps its worker until a description turns it down, so nothing of it is sent as it is
  assert.deepEqual((await Promise.all(seeds.map((seed) => ends(60, seed * 7919, but(' && !pc.setting', ''))))).flat(), []);
});

test('a line whose encoder can not be turned off does not end once it brought something out, and one that is turned off does', async () => {
  const ends = async (keepsOn, change) => {
    const it = await sendingCall({ change });
    it.web.keepsOn = keepsOn;
    it.js('at(1).stopLine(2)');
    await it.passes(4500, () => endedForApp(it));
    return [endedForApp(it), Array.from(it.web.leaked)];
  };
  assert.deepEqual(await Promise.all([ends(false), ends(true)]), [[true, []], [false, []]]);
  // if nobody turned it off, or that didn't matter
  assert.deepEqual(await ends(false, but('isOn.forEach((one) => { one.active = false; });', '')), [false, []]);
  // its worker stays on until a description turns the line down, so what the encoder still brings out is held, not sent as it is
  assert.deepEqual(await ends(true, but("if (!isOff && sum) throw new Error('It may still send');", '')), [true, []]);
});

test('a line does not end as long as packets of it go out, whatever else the web view tells of it', async () => {
  const ends = async (change) => {
    const it = await sendingCall({ change });
    // nothing of it comes in the worker, and of sound WebKit counts no frames
    Object.assign(it.web, { isSound: true, late: 4000 });
    it.js('at(1).stopLine(2)');
    it.first.lines[1].sender.isScripted = false;
    await it.passes(2500);
    return endedForApp(it);
  };
  assert.deepEqual(await Promise.all([ends(), ends(but(' + (it.packetsSent || 0)', ''))]), [false, true]);
});

test('a line that comes to rest gets no track meanwhile, whatever the app gives it, and the one it gave last if the line goes on', async () => {
  const gives = async (late, change) => {
    const it = await sendingCall({ change }), { sender } = it.first.lines[1], real = sender.replaceTrack;
    let given = 0;
    it.web.late = late;
    sender.replaceTrack = function (track) { if (track) given++; return real.call(this, track); };
    ENDS['an answer turns a line down'][0](it);
    await it.passes(300, () => !sender.track);
    assert.ok(!sender.track);
    for (let i = 0; i < 10 && !hasEnded(it); i++) { it.js(`at(1).setTrack(2, ${7 + i % 2})`); await it.passes(20); }
    const meanwhile = given;
    await it.passes(4500, () => hasEnded(it) || it.posts.some((one) => /didn't stop sending/.test(one)));
    await it.passes(200);
    return [meanwhile, hasEnded(it), !!sender.track, Array.from(it.web.leaked)];
  };
  assert.deepEqual(await Promise.all([gives(300), gives(Infinity)]), [[0, true, false, []], [0, false, true, []]]);
  // if a line that comes to rest was ready to send
  assert.ok((await gives(300, but(' && !atRest.has(end);', ';')))[0] > 0);
});

test('a look that comes late takes nothing from a line that goes on by then', async () => {
  const sends = async (change) => {
    const it = await sendingCall({ change }), { sender } = it.first.lines[1];
    it.web.late = Infinity;
    ENDS['an answer turns a line down'][0](it);
    await it.passes(2000);
    // the next timer for a look is due long after the one for the limit
    it.web.delays = (ms) => (ms === 50 ? 4000 : ms);
    await it.passes(4000, () => it.posts.some((one) => /didn't stop sending/.test(one)));
    await it.passes(200);
    assert.ok(sender.track);
    it.web.delays = null;
    await it.passes(4000);
    return !!sender.track;
  };
  assert.deepEqual(await Promise.all([sends(), sends(but("throw new Error('Nobody waits for it');", ';'))]), [true, false]);
});

test('a line goes on only once nobody waits any more for it to come to rest', async () => {
  const it = await sendingCall();
  it.context.line = it.first.lines[1];
  it.js('calm([line], false, {}); rests([line], false); goesOn(line)');
  assert.ok(it.js('atRest.has(line.sender)'));
  const other = await sendingCall();
  other.context.line = other.first.lines[1];
  other.js('rests([line], false); goesOn(line)');
  assert.ok(!other.js('atRest.has(line.sender)'));
});

/** An answer in steps that keeps the second line, in which there's a candidate with this port, which WebRTC writes into the line */
const withCandidate = (version, port) => theirs(version, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['2', 'sendonly', 9]).replace('a=mid:1\r\n', `a=mid:1\r\na=candidate:1 1 udp 2122260223 192.0.2.1 ${port} typ host\r\n`);
/** The rule if it took every line with the port 0 for one that's over */
const byPort = but('filter((mid) => !on.has(mid))', 'filter((mid) => keptIn(sdp).indexOf(mid) < 0)');

test('a line that goes on is not ended because the other side has a candidate with the port 0', async () => {
  const gives = async (seed, port, change) => {
    const it = await sendingCall({ seed: seed * 7919, change }), { sender } = it.first.lines[1], taken = [], real = sender.replaceTrack;
    sender.replaceTrack = function (track) { if (!track) taken.push(seed); return real.call(this, track); };
    it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
    await it.does('setLocal(null)');
    const how = await it.does(remote('answer', withCandidate(2, port)));
    await it.passes(300);
    return [it, how, taken.length];
  };
  for (const port of [0, 5000]) {
    await Promise.all(Array.from({ length: 12 }, async (_, i) => {
      const [it, how, taken] = await gives(i + 1, port);
      assert.match(it.first.remoteDescription.sdp, new RegExp(`m=audio ${port} UDP 111\r\na=mid:1\r`));
      assert.ok(it.first.own.every(({ sdp }) => !/m=audio 0/.test(sdp)));
      assert.deepEqual([how, taken, hasEnded(it), !!it.first.lines[1].sender.track, it.first.lines[1].direction, Array.from(it.web.leaked), it.last('failed')], ['done ', 0, false, true, 'sendrecv', [], undefined]);
      assert.equal(await it.does('setLocal(null)'), 'done ');
      assert.equal(await it.does(remote('answer', withCandidate(3, port))), 'done ');
    }));
  }
  // whoever gets it wrong all the same doesn't end a line that sends, but the connection, once nothing is on its way
  const [it, how] = await gives(1, 0, byPort);
  await until(it, () => isClosed(it), 'closed');
  assert.match(how, /^undone /);
  assert.match(it.last('failed'), /It would end a line that didn't stop sending/);
  assert.deepEqual(Array.from(it.web.leaked), []);
  const [without] = await gives(1, 0, (text) => byPort(but('if (it.sdp !== this.offer && this.getTransceivers().some(maySend))', 'if (false)')(text)));
  assert.ok(without.web.leaked.has('sent at its end'));
});

test('a line that waits but did not come to rest is not ended by an offer of this side that turns it down', async () => {
  const ends = async (change = (it) => it) => {
    const it = await sendingCall({ change: (text) => byPort(change(text)) });
    it.web.late = Infinity;
    it.js('at(1).stopLine(2)');
    await it.passes(6000, () => it.first.lines[1].direction === 'inactive');
    it.context.sender = it.first.lines[1].sender;
    assert.deepEqual([hasEnded(it), it.js('atRest.has(sender)')], [false, true]);
    it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
    await it.does('setLocal(null)');
    // the connection fails then, and never closes, as the line never comes to rest
    it.begins(remote('answer', withCandidate(2, 0)));
    await it.passes(3000, () => !!it.last('failed') || hasEnded(it));
    return [/would end a line/.test(it.last('failed')), it.web.leaked.has('sent at its end')];
  };
  assert.deepEqual(await ends(), [true, false]);
  // if each that waited was at rest, or each that something waits for
  for (const change of [but('if (isOver) senders.forEach', 'senders.forEach'), but('!(atRest.get(t.sender) || {}).isStill', '!atRest.has(t.sender)')]) assert.deepEqual(await ends(change), [false, true]);
});

/** A description that turns the second line down and has a candidate with this port in it, or none */
const withoutSecondBut = (version, port) => withoutSecond(version).replace('a=mid:1\r\n', `a=mid:1\r\n${port === null ? '' : `a=candidate:1 1 udp 2122260223 192.0.2.1 ${port} typ host\r\n`}`);

test('a line that an offer turns down is over and not heard again until the answer, also if it has a candidate with the port 0', async () => {
  const ends = async (seed, port, tellsEnd, change) => {
    const it = await sendingCall({ seed: seed * 7919, tellsEnd, change }), line = it.first.lines[1], track = line.receiver.track;
    it.cryptor(8, 2, false);
    assert.equal(await it.does(remote('offer', withoutSecondBut(2, port))), 'done ');
    await it.passes(500);
    // WebRTC has its name until then
    assert.equal(line.mid, '1');
    const then = [hasEnded(it), !!line.sender.track, track.enabled && !track.stopped, it.last('lines').split('\n')[1].split(' ').includes('stopped')];
    assert.equal(await it.does('setLocal(null)'), 'done ');
    return [...then, line.mid, Array.from(it.web.leaked)];
  };
  const all = [null, 5000, 0].flatMap((port) => [false, true].flatMap((tellsEnd) => [1, 2, 3, 4].map((seed) => [seed, port, tellsEnd])));
  for (const [i, how] of (await Promise.all(all.map((one) => ends(...one)))).entries()) assert.deepEqual([all[i], how], [all[i], [true, false, false, true, null, []]]);
  // if what WebRTC writes of it had to say so surely
  const [, , isHeard, , , leaked] = await ends(1, 0, false, but('kept.indexOf(mids[i]) < 0', 'offIn(now.sdp).has(mids[i])'));
  assert.deepEqual([isHeard, leaked], [true, ['heard once it ended']]);
});

test('a line that an answer in steps turns down is offered as such, also if it has a candidate with the port 0, and the call goes on', async () => {
  const gives = async (seed, port, change) => {
    const it = await sendingCall({ seed: seed * 7919, tellsEnd: seed % 2 > 0, change });
    it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
    await it.does('setLocal(null)');
    const how = await it.does(remote('answer', withoutSecondBut(2, port) + theirs(2, ['2', 'sendonly', 9]).slice(theirs(2).length)));
    await it.passes(300);
    return [how, hasEnded(it), !!it.first.lines[0].sender.track, it.first.signalingState, it.last('failed'), Array.from(it.web.leaked)];
  };
  for (const port of [null, 5000, 0]) for (let seed = 1; seed < 5; seed++) assert.deepEqual([port, seed, await gives(seed, port)], [port, seed, ['done ', true, true, 'stable', undefined, []]]);
  // but an answer that turns a line down and that WebKit itself refused halfway ends the connection: the turned-down line may have lost its channel, and the server could put it back without what encrypts in its next answer, as the state stays have-local-offer
  const it = await sendingCall();
  it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
  await it.does('setLocal(null)');
  assert.match(await it.does(remote('answer', `${withoutSecond(2)}${theirs(2, ['2', 'sendonly', 9]).slice(theirs(2).length)}a=halfway\r\n`)), /^undone /);
  assert.match(await it.does(remote('answer', withoutSecondBut(3, 0) + theirs(3, ['2', 'sendonly', 9]).slice(theirs(3).length))), /^undone .*The connection failed/);
  assert.deepEqual([it.first.signalingState, /turned a line down/.test(it.last('failed'))], ['closed', true]);
  // if only what WebRTC writes of it counted
  const [how, , , , why, leaked] = await gives(1, 0, but('if (names.indexOf(one.mid) < 0) off.add(one.mid);', ''));
  assert.match(how, /^undone /);
  assert.match(why, /Transceiver not found/);
  assert.deepEqual(leaked, []);
});

test('a line that only looks as if it ended stops for a moment and then goes on, in this description and in later ones', async () => {
  // with a space after it, which WebRTC and the rest of the script read as the word
  const odd = (version) => `${withoutSecond(version).replace('a=inactive', 'a=sendrecv')}a=bundle-only \r\n`;
  for (const way of ['answer', 'offer']) {
    const it = await sendingCall(), line = it.first.lines[1], taken = [], real = line.sender.replaceTrack;
    line.sender.replaceTrack = function (track) { if (!track) taken.push(way); return real.call(this, track); };
    for (let version = 2; version < 4; version++) {
      if (way === 'answer') await it.does('setLocal(null)');
      assert.equal(await it.does(remote(way, odd(version))), 'done ');
      if (way === 'offer') await it.does('setLocal(null)');
      await it.passes(300);
      assert.ok(taken.length > 0);
      assert.deepEqual([way, version, hasEnded(it), line.direction, !!line.sender.track, line.sender.encodings[0].active, line.receiver.track.enabled, Array.from(it.web.leaked)], [way, version, false, 'sendrecv', true, true, true, []]);
    }
  }
});

test('a line that the app stopped after it made its offer receives nothing with that offer', async () => {
  const it = await sendingCall(), offer = (await it.first.createOffer({})).sdp, line = it.first.lines[1];
  // at rest, but past what waits for that
  line.sender.encodings[0].active = false;
  await line.sender.replaceTrack(null);
  await it.passes(500);
  Object.getPrototypeOf(line).stop.call(line);
  await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: offer })})`);
  assert.deepEqual([directionsOf(it.first.own.at(-1).sdp)[1], line.hears], ['a=sendonly', false]);
});

test('a line that an answer turned down before WebKit refused the rest keeps its direction but loses its channel, and the connection ends before the next description could play it unencrypted', async () => {
  const it = await sendingCall(), line = it.first.lines[1];
  await it.does('setLocal(null)');
  assert.match(await it.does(remote('answer', `${withoutSecond(2)}a=halfway\r\n`)), /^undone /);
  await it.flow();
  // WebKit keeps the line's name and direction and takes only its channel; nothing plays until a later description puts the line on, and covers.js ends the connection first, before the other side can. rule.js has taken the line's track; line 0's track goes with the connection.
  assert.deepEqual([line.direction, line.sender.track, !!it.first.lines[0].sender.track, it.first.signalingState, Array.from(it.web.leaked)], ['sendrecv', null, false, 'closed', []]);
});

test('a remote offer that WebKit refused halfway, which turns down a line in use, ends the connection', async () => {
  // the turned-down line keeps its direction and loses only its channel; nothing plays in the meantime, but without the giveUp the connection would stay at have-local-offer and the other side's next offer could put the line back without what encrypts, playing and sending in the clear. covers.js ends it first.
  const it = await sendingCall();
  assert.match(await it.does(remote('offer', `${withoutSecond(2)}a=halfway\r\n`)), /^undone /);
  await it.flow();
  assert.deepEqual([it.first.signalingState, /turned a line down/.test(it.last('failed')), Array.from(it.web.leaked)], ['closed', true, []]);
});

test('after a remote offer WebKit refused halfway, rule.js leaves the turned-down line at rest, not woken', async () => {
  // ALONE over rule.js: covers.js is loaded but this connection extends the class below it, so nothing gives up and the connection stays, and rule.js's own rest is all that holds the line. WebKit took the line's channel, so with always-goOn the encoder would come back on and the track be handed back, and what the app sends would go down it unencrypted.
  const alone = (text) => `${text}\nwindow.RTCPeerConnection = class extends PlainConnection { guardAs() {} end() {} };`;
  const it = webkit({ change: alone });
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', [])");
  it.cryptor(5, 1, true); it.cryptor(6, 2, true);
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])));
  await it.flow();
  const line2 = it.first.lines[1];
  assert.match(await it.does(remote('offer', `${withoutSecond(2)}a=halfway\r\n`)), /^undone /);
  await it.flow(); await it.passes(300);
  // its encoder is still off and rule.js has not given its track back
  assert.deepEqual([line2.sender.getParameters().encodings.some((e) => e.active), !!line2.sender.track], [false, false]);
});

test('the channel a halfway refusal took is read only when a later description turns the line on, which then gives it one without the transform', async () => {
  // rule.js alone can't give the call up, so the connection lives on. The model marks the line's channel lost at the refusal and reads that only on the next description with the line on, which then plays and sends as it is. This is the leak covers.js gives the call up to spare.
  const alone = (text) => `${text}\nwindow.RTCPeerConnection = class extends PlainConnection { guardAs() {} end() {} };`;
  const it = webkit({ change: alone });
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', [])");
  it.cryptor(5, 1, true); it.cryptor(6, 2, true);
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])));
  await it.flow();
  const line2 = it.first.lines[1];
  assert.match(await it.does(remote('offer', `${withoutSecond(2)}a=halfway\r\n`)), /^undone /);
  // the channel is gone, but nothing reads it yet: the script still has it
  assert.deepEqual([line2.lostChannel, line2.receiver.isScripted], [true, true]);
  await it.does(remote('offer', theirs(3, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])));
  // the line is on again with a channel that has no transform
  assert.deepEqual([line2.lostChannel ?? false, line2.receiver.isScripted], [false, false]);
});

test('a halfway refusal takes the channel only of the lines before a=halfway, not of one turned down after it', async () => {
  // WebKit stops at the line it refuses and does nothing for those after it, so a line turned down past a=halfway keeps its channel and its script, where one before it loses the channel.
  const it = await sendingCall(), [line0, line1] = it.first.lines;
  const sdp = theirs(3, ['0', 'inactive', 5], ['1', 'inactive', 6]).replace(/m=audio 9(?=[^]*?a=inactive)/g, 'm=audio 0');
  const split = sdp.split(/(?=\r\nm=)/);
  const halved = split[0] + split[1] + '\r\na=halfway' + split.slice(2).join('');
  assert.match(await it.does(remote('offer', halved)), /^undone /);
  assert.deepEqual([line0.lostChannel ?? false, line1.lostChannel ?? false], [true, false]);
});

test('a refusal WebKit makes before it touches any line takes nothing, so every line keeps its channel and rule.js wakes those in use', async () => {
  // the other kind of refusal: WebKit rejects the whole description at once rather than part way through it, so it takes nothing from it, no line loses its channel, nothing is played or sent, and rule.js wakes each line in use rather than leave it silent, since covers.js gives a call up only where a line would be lost, which this is not.
  const it = await sendingCall(), line1 = it.first.lines[1];
  assert.match(await it.does(remote('offer', `${theirs(3, ['0', 'sendrecv', 5])}a=refused\r\n`)), /^undone /);
  await it.flow(); await it.passes(300);
  assert.deepEqual([it.first.signalingState, line1.lostChannel ?? false, line1.receiver.isScripted, line1.sender.getParameters().encodings.some((e) => e.active), !!line1.sender.track, Array.from(it.web.leaked)], ['stable', false, true, true, true, []]);
});

test('after a refused offer that leaves a line in use unnamed, rule.js wakes it, as covers.js turns no named line down and keeps the call', async () => {
  // fewer lines than before: the offer names only line 0, so covers.js sees no named line it would turn down (mayLose is false) and doesn't give up. rule.js once read every line in use as one to leave shaded, so line 1 stayed silent for good in a call that went on; it now asks the same as covers.js and wakes it, with nothing played or sent unencrypted.
  const it = await sendingCall(), line1 = it.first.lines[1];
  assert.match(await it.does(remote('offer', theirs(3, ['0', 'sendrecv', 5]) + 'a=halfway\r\n')), /^undone /);
  await it.flow(); await it.passes(300);
  assert.deepEqual([it.first.signalingState, line1.hasEnded ?? false, line1.sender.getParameters().encodings.some((e) => e.active), !!line1.sender.track, Array.from(it.web.leaked)], ['stable', false, true, true, []]);
});

test('after an answer it is not waiting for is refused, rule.js wakes the line it would have turned down, as WebKit checks the state before any line', async () => {
  // a late or repeated answer, in stable, that turns line 1 down: WebKit checks the state first, so it loses nothing and line 1 keeps its channel. covers.js gives up only where a line is lost (mayLose, false outside have-local-offer), so the call goes on and the line must wake, with nothing played or sent.
  const it = await sendingCall(), line1 = it.first.lines[1];
  assert.match(await it.does(remote('answer', withoutSecond(3))), /^undone /);
  await it.flow(); await it.passes(300);
  assert.deepEqual([it.first.signalingState, line1.hasEnded ?? false, line1.sender.getParameters().encodings.some((e) => e.active), !!line1.sender.track, Array.from(it.web.leaked)], ['stable', false, true, true, []]);
});

test('after any description WebKit refuses, either the call ended or every line that is not ended is awake with its track, and nothing leaked', async () => {
  // rule.js leaves a line shaded, for covers.js to give up on, only where covers.js would: a refusal that names a line in use it would turn down. Every other refusal wakes each line, so a call that goes on keeps none silent and leaks nothing. Over offers, answers this side waits for, and late or repeated answers in stable, refused at once or halfway, each naming, turning down or leaving out lines in use at random.
  await Promise.all(Array.from({ length: 48 }, async (_, i) => {
    const rnd = chance((i + 1) * 131), it = await sendingCall({ seed: (i + 1) * 101 }), kind = rnd();
    const isOffer = kind < 0.4, waited = !isOffer && kind < 0.7;
    if (waited) await it.does('setLocal(null)');
    const parts = [0, 1].map((m) => { const r = rnd(); return r < 0.34 ? null : [String(m), r < 0.67 ? 'inactive' : 'sendrecv', 5 + m]; }).filter(Boolean);
    if (!parts.length) parts.push(['0', 'sendrecv', 5]);
    let sdp = theirs(10 + i, ...parts) + (rnd() < 0.5 ? 'a=halfway\r\n' : 'a=refused\r\n');
    if (parts.some((p) => p[1] === 'inactive')) sdp = sdp.replace(/m=audio 9(?=[^]*?a=inactive)/, 'm=audio 0');
    await it.does(remote(isOffer ? 'offer' : 'answer', sdp));
    await it.flow(); await it.passes(300);
    const closed = it.first.signalingState === 'closed', awake = (l) => !!l.hasEnded || (l.sender.getParameters().encodings.some((e) => e.active) && !!l.sender.track);
    assert.ok(closed || it.first.lines.every(awake), `a line stays shaded in a call that goes on, ${i}: ${JSON.stringify(it.first.lines.map((l) => [l.mid, !!l.hasEnded]))}`);
    assert.ok(closed || it.web.leaked.size === 0, `something leaked in a call that goes on, ${i}: ${Array.from(it.web.leaked)}`);
  }));
});

test('a description of this side\'s own that WebKit refuses wakes its lines, since it ends none of the other side', async () => {
  // a refused setLocalDescription is this side's own and turns no line of the other side down, so mayLose is false and rule.js wakes every line it shaded while it waited for them to come to rest. It's the same rule as for any refusal that loses no line; rule.js has no branch of its own for own descriptions (one that could lose a line is refused before WebRTC, by covers.js).
  const it = await sendingCall(), line1 = it.first.lines[1];
  it.web.refusesOwn = () => true;
  assert.match(await it.does('setLocal(null)'), /^undone /);
  it.web.refusesOwn = null;
  await it.flow(); await it.passes(300);
  assert.deepEqual([it.first.signalingState, line1.sender.getParameters().encodings.some((e) => e.active), !!line1.sender.track, Array.from(it.web.leaked)], ['stable', true, true, []]);
});

test('this side\'s own answer that turns a line down while its own offer is open wakes the line when WebKit refuses it', async () => {
  // an answer is taken only while the other side's offer is open, so WebKit refuses this side's own answer given while its own offer is still open, for the wrong state. covers.js doesn't give up on an own refusal, and mayLose holds because the offer is open, so without isOwn the line it turned down would stay shaded for good: nothing sent or played in it, and no failure. isOwn wakes it.
  const it = await sendingCall(), line1 = it.first.lines[1];
  await it.does('setLocal(null)');
  await it.does(`setLocal(${JSON.stringify({ type: 'answer', sdp: withoutSecond(5) })})`);
  await it.passes(6000);
  assert.deepEqual([line1.sender.getParameters().encodings.some((e) => e.active), !!line1.sender.track, Array.from(it.web.leaked)], [true, true, []]);
});

test('rule.js by itself refuses a rollback and the other side\'s crossing offer', async () => {
  // without covers.js over it (ALONE drops covers.js's class), rule.js still refuses what would take a line's name back and leave its encoder off with no script for the new one: a rollback, either side's, and an offer of the other side while this side's own is open.
  const alone = (text) => `${text}\nwindow.RTCPeerConnection = class extends PlainConnection { guardAs() {} end() {} };`;
  const it = webkit({ change: alone });
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', [])");
  it.cryptor(5, 1, true); it.cryptor(6, 2, true);
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])));
  await it.flow();
  assert.match(await it.does('setLocal({ type: "rollback", sdp: "" })'), /takes no/);
  assert.match(await it.does('setRemote({ type: "rollback", sdp: "" })'), /takes no/);
  await it.does('setLocal(null)');
  assert.match(await it.does(remote('offer', theirs(3, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]))), /can't take back its offer/);
});

test('a server that gives its lines no names has none of them stop for a moment with each description', async () => {
  const it = await sendingCall(), senders = it.first.lines.map((line) => line.sender), taken = [];
  senders.forEach((sender, i) => { const real = sender.replaceTrack; sender.replaceTrack = function (track) { if (!track) taken.push(i); return real.call(this, track); }; });
  const bare = (sdp) => sdp.replace(/^a=(mid:|group:BUNDLE).*\r\n/gm, '');
  await it.does('setLocal(null)');
  assert.match(await it.does(remote('answer', bare(theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])))), /^done /);
  assert.match(await it.does(remote('offer', bare(theirs(3, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6])))), /^done /);
  assert.deepEqual([taken, it.first.lines.some((line) => line.hasEnded), Array.from(it.web.leaked)], [[], false, []]);
});

test('nobody takes a description back, also if both sides offer at once: nothing of that gets to WebRTC, no line stops for it, and the call goes on', async () => {
  const it = await sendingCall(), lines = it.first.lines, taken = [], crossing = theirs(2, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]);
  lines.forEach(({ sender }, i) => { const real = sender.replaceTrack; sender.replaceTrack = function (track) { if (!track) taken.push(i); return real.call(this, track); }; });
  const back = '{ type: "rollback", sdp: "" }', given = () => [it.first.own.length, it.first.set.length];
  const refuses = async (what, why) => {
    const before = given();
    assert.match(await it.does(what), /^undone /, what);
    assert.match(it.posts.filter((one) => one.startsWith('1 undone ')).at(-1), why, what);
    assert.deepEqual(given(), before, what);
  };
  // with no offer there is, with one of the other side's, and with one of this side's, which the other side's crosses or turns a line down in
  for (const way of ['setLocal', 'setRemote']) await refuses(`${way}(${back})`, /takes no rollback/);
  assert.equal(await it.does(remote('offer', crossing)), 'done ');
  for (const way of ['setLocal', 'setRemote']) await refuses(`${way}(${back})`, /takes no rollback/);
  assert.equal(await it.does('setLocal(null)'), 'done ');
  assert.equal(await it.does('setLocal(null)'), 'done ');
  for (const way of ['setLocal', 'setRemote']) await refuses(`${way}(${back})`, /takes no rollback/);
  for (const offer of [crossing, withoutSecond(3)]) await refuses(remote('offer', offer), /can't take back its offer/);
  assert.equal(it.first.signalingState, 'have-local-offer');
  assert.equal(await it.does(remote('answer', theirs(4, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]))), 'done ');
  // the other side's offer is taken once this one's has its answer
  assert.equal(await it.does(remote('offer', theirs(5, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]))), 'done ');
  assert.equal(await it.does('setLocal(null)'), 'done ');
  assert.deepEqual([taken, lines.map((one) => [!!one.sender.track, !!one.hasEnded]), it.last('failed'), it.first.signalingState, Array.from(it.web.leaked)], [[], [[true, false], [true, false]], undefined, 'stable', []]);
});

test('an offer that WebRTC refuses changes nothing in the one that waits for its answer', async () => {
  const it = webkit();
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.does('setLocal(null)');
  it.web.refusesOwn = ({ sdp }) => sdp.includes('a=broken');
  const offer = `${(await it.first.createOffer({})).sdp}a=broken\r\n`;
  it.js("at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', [])");
  assert.match(await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: offer.replace('a=broken', () => 'm=audio 9 UDP 111\r\na=mid:1\r\na=recvonly\r\na=broken') })})`), /^undone /);
  assert.deepEqual(Array.from(it.first.deaf), []);
  assert.equal(await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5]))), 'done ');
  assert.equal(it.first.signalingState, 'stable');
});

test('the app sees its offer as it made it also after an answer in steps that turns a line down', async () => {
  const it = webkit();
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', [])");
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendonly', 6])));
  it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
  await it.does('setLocal(null)');
  const made = it.last('local'), count = it.posts.filter((one) => one.startsWith('1 local ')).length, states = [];
  it.web.after = () => states.push(it.first.signalingState);
  assert.equal(await it.does(remote('answer', withoutSecond(2) + theirs(2, ['2', 'sendonly', 9]).slice(theirs(2).length))), 'done ');
  // WebKit got another one
  assert.match(it.first.own.at(-1).sdp, /m=audio 0 /);
  assert.match(it.first.own.at(-1).sdp, /a=group:BUNDLE 0 2\r/);
  // nobody is told that the call is settled between the steps
  assert.deepEqual([states.length > 2, states.slice(0, -1).filter((state) => state === 'stable'), states.at(-1)], [true, [], 'stable']);
  it.web.after = null;
  assert.deepEqual([it.last('local'), it.posts.filter((one) => one.startsWith('1 local ')).length], [made, count]);
  // the next one is its own again, also as soon as WebRTC has it, when the page hasn't heard of that yet
  const seen = [];
  it.web.after = () => seen.push(it.first.localDescription.sdp);
  it.js("at(1).addTransceiver(4, 'audio', 0, '', [], 'recvonly', [])");
  await it.does('setLocal(null)');
  assert.ok(seen.length > 1 && seen.every((sdp) => /m=audio 0 UDP 111\r\na=mid:1\r/.test(sdp) && !/a=group:BUNDLE.* 1( |\r)/.test(sdp)), seen[0]);
  assert.deepEqual(Array.from(it.first.lost), []);
  assert.notEqual(it.last('local'), made);
  assert.doesNotMatch(it.last('local'), /a=group:BUNDLE.* 1( |\r)/);
});

test('nothing copies the pictures of a line any more once it ends, and they are there again if it does not', async () => {
  const MIDS = ['0', '1'], starts = async () => {
    const it = webkit();
    it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 8, 'more', [], 'sendrecv', []); window.copies = { check: (name) => asked.push(name) }; var asked = []");
    it.first.lines[1].receiver.track.kind = 'video';
    it.cryptor(6, 2, true);
    await it.does('setLocal(null)');
    await it.does(remote('answer', theirs(1, ...MIDS.map((mid) => [mid, 'sendrecv', 5 + Number(mid)]))));
    assert.ok(it.js("feeds.get('1/2')"));
    return it;
  };
  const isFed = (it) => !!it.js("feeds.get('1/2')");
  for (const way of ['the app stops a line', 'an answer turns a line down', 'an offer turns a line down']) {
    const it = await starts(), line = it.first.lines[1], ends = it.first.endsLine;
    let wasFed = null;
    // a line the app stops drops its feed at once, before any description ends it in WebKit; the others drop it as the line ends
    const over = () => (wasFed = [isFed(it), it.js('asked.length > 0')]);
    if (held(way)) { ENDS[way][0](it); await until(it, () => endedForApp(it) && !isFed(it), way); over(); } else {
      it.first.endsLine = function (one) { if (one === line && wasFed === null) over(); return ends.call(this, one); };
      ENDS[way][0](it);
      await until(it, () => line.hasEnded, way);
    }
    assert.deepEqual([way, wasFed, isFed(it)], [way, [false, true], false]);
  }
  const it = await starts();
  it.web.late = Infinity;
  ENDS['an answer turns a line down'][0](it);
  await it.passes(6000, () => it.posts.some((one) => /didn't stop sending/.test(one)));
  await it.passes(300);
  assert.deepEqual([isFed(it), it.first.lines[1].receiver.track.enabled], [true, true]);
});

test('a line that WebKit calls inactive once it ended does not receive again', async () => {
  const leaks = async (change) => {
    const it = webkit({ change });
    it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', []); at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
    const offer = (await it.first.createOffer({})).sdp;
    it.first.lines[1].stop();
    await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: offer })})`);
    await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6], ['2', 'sendonly', 7])));
    return Array.from(it.web.leaked);
  };
  assert.deepEqual(await leaks((text) => text), []);
  assert.deepEqual(await leaks((text) => { assert.ok(text.includes('endedLines.add(this);')); return text.replace('endedLines.add(this);', ''); }), ['played beside it']);
});

test('a line that the worker never takes ends the connection, and so does one that can not be handed over', async () => {
  const it = webkit();
  it.web.isAlive = false;
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  const step = it.begins('setLocal(null)');
  await it.flow();
  assert.ok(!it.posts.some((one) => one.startsWith(`1 done ${step}`)) && it.first.localDescription === null);
  await it.due();
  assert.match(it.last('failed'), /its worker didn't take a line/);
  const other = webkit();
  other.web.refuses = true;
  other.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await other.flow();
  assert.match(other.last('failed'), /InvalidStateError/);
  assert.equal(other.first.signalingState, 'closed');
});

test('a sender has no track before its line goes through the worker for sure, whatever its cryptor says', async () => {
  const it = webkit();
  it.web.isAlive = false;
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.flow();
  // all but the line itself
  it.js("addCryptor(5, 1, 1, true, { salt: [], window: 0, tolerance: -1, trailer: [], drops: false }); turnCryptor(5, false); seal.onmessage({ data: ['turned', 5, false] })");
  await it.flow();
  assert.equal(it.first.lines[0].sender.track, null);
  it.web.isAlive = true;
  await it.flow();
  assert.ok(it.first.lines[0].sender.track);
  // another cryptor goes on in the same place
  it.js('dropCryptor(5)');
  await it.flow();
  assert.equal(it.first.lines[0].sender.track, null);
  it.js('at(1).setTrack(1, 8)');
  it.cryptor(6, 1, true);
  await it.flow();
  assert.deepEqual([it.web.transforms, it.web.told.filter((one) => one.startsWith('bind')), !!it.first.lines[0].sender.track], [1, ['bind 1 5', 'bind 1 6'], true]);
});

test('a receiver has its place in the worker at once, but goes through it only when WebRTC has its line, also if there is a cryptor before that', async () => {
  const it = webkit();
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  it.cryptor(5, 1, false);
  await it.flow();
  const { receiver } = it.first.lines[0];
  assert.equal(receiver.transform, null);
  await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5])));
  const taken = receiver.transform;
  await it.does('setLocal(null)');
  // what's bound to the cryptor is what it goes through, and nothing took its place
  assert.deepEqual([receiver.isScripted, receiver.transform === taken, it.web.transforms, it.web.told.filter((one) => one.startsWith('bind'))], [true, true, 2, [`bind ${taken.options[0]} 5`]]);
  assert.deepEqual(Array.from(it.web.leaked), []);
});

test('it neither offers nor gets to see a codec that can not be encrypted, and refuses a line that has nothing else', async () => {
  const it = webkit(), line = (...codecs) => `v=0\r\no=- 1 ${codecs.length} IN IP4 127.0.0.1\r\nm=audio 9 UDP ${codecs.map(([number]) => number).join(' ')}\r\na=mid:a\r\na=sendrecv\r\n`
    + codecs.filter(([, name]) => name).map(([number, name]) => `a=rtpmap:${number} ${name}\r\na=rtcp-fb:${number} nack\r\n`).join('');
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.flow();
  assert.deepEqual(it.first.lines[0].limits, [['audio/opus', 'audio/red']]);
  // 0 and 8 needn't be described
  const all = line([9, 'G722/8000'], [0], [111, 'opus/48000/2'], [63, 'red/48000/2'], [8]);
  assert.equal(await it.does(remote('offer', all)), 'done ');
  assert.equal(it.first.remoteDescription.sdp, line([111, 'opus/48000/2'], [63, 'red/48000/2']).replace('1 2 IN', '1 5 IN'));
  assert.equal(it.last('remote').replace(/\r\na=(rtpmap|rtcp-fb).*/g, ''), `offer\n${all}`.replace(/\r\na=(rtpmap|rtcp-fb).*/g, ''));
  for (const none of [line([9, 'G722/8000'], [0]), line([0], [63, 'red/48000/2'])]) assert.match(await it.does(remote('offer', none)), /^undone .*no codec that can be encrypted/);
  // the one that doesn't encrypt has them all
  await it.does(remote('offer', all), 2);
  assert.equal(it.other.remoteDescription.sdp, all);
  // nor does the app get it to offer one
  it.js("at(1).preferCodecs(1, [['audio/G722', '']])");
  await it.flow();
  assert.match(it.last('preferences'), /can be encrypted/);
});

test('before iOS 17.2 only the largest of several sizes is sent, and the app is told', async () => {
  for (const old of [true, false]) {
    const it = webkit({ old }), asked = [];
    it.web.adds = (init) => asked.push(init.sendEncodings.map((one) => one.rid).join());
    it.js("at(1).addTransceiver(1, 'audio', 7, 'mic', [], 'sendonly', [{ rid: 'q', scaleResolutionDownBy: 4 }, { rid: 'f' }, { rid: 'h', scaleResolutionDownBy: 2 }])");
    await it.flow();
    assert.deepEqual(asked, [old ? 'f' : 'q,f,h']);
    assert.equal(it.posts.some((one) => /^1 gaveUp\niOS before 17.2/.test(one)), old);
  }
});

test('the worker says that a line starts once it has it, and answers', () => {
  const it = webkit(), said = [], worker = vm.createContext({ postMessage: (message) => said.push(Array.from(message)), crypto: { subtle: {} }, TransformStream: class {}, TextEncoder });
  vm.runInContext(it.web.text, worker);
  const taken = [], streams = { options: [3, true], readable: { pipeThrough: () => { taken.push(said.length); return { pipeThrough: () => ({ pipeTo: async () => {} }), pipeTo: async () => {} }; } }, writable: {} };
  worker.onrtctransform({ transformer: streams });
  worker.onmessage({ data: ['echo', 3, 1] });
  assert.deepEqual([taken, said], [[0], [['running', 3], ['echo', 3, 1]]]);
  // and how many frames came in it
  worker.onmessage({ data: ['count', 3] });
  assert.deepEqual(said.pop(), ['came', 3, 0]);
  // where there's no rule, as on Android, it doesn't
  const plain = webkit({ change: (text) => text.replace(own('pulse'), '') });
  vm.runInContext(`{ ${plain.web.text} }`, worker);
  worker.onrtctransform({ transformer: streams });
  assert.deepEqual([taken, said.length], [[0, 2], 2]);
});
