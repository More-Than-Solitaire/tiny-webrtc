// The engine's page with a fake WebRTC, for the tests of its scripts
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import { script } from './script.mjs';

/** The script `page/${name}.js` as it is, with its comments */
export const own = (name) => readFileSync(new URL(`../commonMain/page/${name}.js`, import.meta.url), 'utf8');

/** The page's script, as FactoryPage puts it together */
export const SCRIPT = `${own('factory')}\n${own('playing')}\n${own('tracks')}\n${own('cameras')}\nfunction make(number) {\n${script('channels', 'PeerPage')}\n${own('clocks')}\n${own('senders')}\n${own('lines')}\n${own('connection')}\n}`;

/** An SDP as far as the script reads it */
export const sdp = (id, data = 9) => ['v=0', `o=- ${id} 2 IN IP4 127.0.0.1`, `m=application ${data} X webrtc-datachannel`, 'a=mid:data', ''].join('\r\n');

/** What WebRTC does with offers and answers */
export class FakeConnection {
  /** What `localDescription` is, which is the class's own as in a web view */
  local = null;
  /** What `remoteDescription` is, which is the class's own as in a web view */
  remote = null;
  /** The same of `signalingState` */
  state = 'stable';
  connectionState = 'new';
  iceConnectionState = 'new';
  iceGatheringState = 'new';
  sctp = null;
  asked = [];

  get localDescription() { return this.local; }
  set localDescription(it) { this.local = it; }
  get remoteDescription() { return this.remote; }
  set remoteDescription(it) { this.remote = it; }
  get signalingState() { return this.state; }
  set signalingState(it) { this.state = it; }
  addEventListener() {}
  getTransceivers() { return []; }
  createDataChannel(label) { return { label, id: null, readyState: 'connecting', bufferedAmount: 0, addEventListener() {}, close() { this.readyState = 'closed'; } }; }
  async createOffer(options) { this.asked.push(options); return { type: 'offer', sdp: sdp('us') }; }
  async createAnswer() { return { type: 'answer', sdp: sdp('us') }; }
  get localDescription() { return this.local; }
  change(state) { this.state = state; this.onsignalingstatechange?.(); }
  async setLocalDescription(it) {
    if (!it) throw new Error('Old web views want one');
    this.local = it;
    this.change(it.type === 'offer' ? 'have-local-offer' : 'stable');
  }
  async setRemoteDescription(it) {
    if (it.sdp === 'bad') throw new Error('Not an SDP');
    this.remote = it;
    this.change(it.type === 'offer' ? 'have-remote-offer' : 'stable');
  }
  async addIceCandidate(it) { this.candidate = it; if (!it.candidate) throw new Error('Chrome 74 wants one'); }
  async getStats() { return new Map(); }
  setConfiguration() {}
  close() { this.connectionState = 'closed'; }
}

/**
 * Such a text as WebRTC reads it, from its source in 104 to 140 and measured in 159. An attribute ends with its line, a colon or a space. Its value comes after the first colon and all that follow right after, and what's before that colon
 * only has to end with the name. The last name and the last direction of a line count, and only lines with exactly the port 0 are turned down.
 */
export function asRead(sdp) {
  const ways = ['sendrecv', 'sendonly', 'recvonly', 'inactive'];
  return sdp.split(/^(?=m=)/m).map((part, i) => {
    if (!i) return part;
    const has = (line, name) => line.startsWith(`a=${name}`) && ['', ':', ' '].includes(line.charAt(2 + name.length));
    const valueOf = (line, name) => {
      const [before] = line.split(':', 1);
      if (!before.endsWith(name) || before === line) throw new Error(`Failed to get the value of attribute: ${name}`);
      return line.slice(before.length).replace(/^:+/, '');
    };
    let mid = null, way = null, isOdd = false;
    const lines = part.split('\r\n').flatMap((line) => {
      let now = line;
      if (has(line, 'mid')) {
        mid = valueOf(line, 'mid');
        if (!/^[!#-'*+\-.0-9A-Z^-~]*$/.test(mid)) throw new Error('Illegal character found in the value of mid');
        now = [];
      } else if (ways.some((it) => has(line, it))) {
        way = ways.find((it) => has(line, it));
        now = [];
      } else if (has(line, 'bundle-only')) now = 'a=bundle-only';
      else if (has(line, 'ssrc')) {
        const [first] = line.split(' ', 1), source = valueOf(first, 'ssrc');
        if (!/^(-?0+|\d+)$/.test(source) || !line.slice(first.length).includes(':')) throw new Error('Failed to get the ssrc attribute value');
        now = `a=ssrc:${Math.abs(Number(source))} ${line.slice(first.length).trimStart()}`;
      } else if (has(line, 'msid')) {
        const [first, ...others] = line.split(' ').filter((it) => it);
        now = ['a=msid:' + valueOf(first, 'msid'), ...others].join(' ');
      // it doesn't know these, so they aren't in what it writes
      } else if (/^a=(mid|ssrc(?!-group)|msid|bundle-only|sendrecv|sendonly|recvonly|inactive)/.test(line)) now = [];
      else now = line.replace(/^(m=\S+) (-0|00+) /, '$1 9 ');
      isOdd = isOdd || (now !== line && !/^a=mid:[^:\s]+$/.test(line) && !ways.includes(line.slice(2)));
      return now;
    });
    const isTwice = (part.match(/^a=mid/gm) ?? []).length > 1 || new Set(part.match(/^a=(sendrecv|sendonly|recvonly|inactive)/gm)).size > 1;
    return isOdd || isTwice ? [lines[0], ...(mid ? [`a=mid:${mid}`] : []), `a=${way ?? 'sendrecv'}`, ...lines.slice(1)].join('\r\n') : part;
  }).join('');
}

/**
 * Why WebRTC's parser refuses such a text, as its own source has it, or undefined: a line has one track, which can be in several streams, and no two lines have the same track in the same first stream. What names no track gets
 * one that nobody else has.
 */
export function refusalOf(sdp) {
  const seen = new Set();
  for (const part of sdp.split(/^m=/m).slice(1)) {
    const told = Array.from(part.matchAll(/^a=msid:([^\r\n]*)/gm), ([, it]) => it.split(' ')), sources = Array.from(part.matchAll(/^a=ssrc:([^\r\n]*)/gm), ([, it]) => it);
    if (told.some((it) => it.length > 2 || (it.length === 2 && !it[1]))) return 'Expected a stream ID and optionally a track ID';
    if (told.some((it) => !it[0])) return 'Missing stream ID in msid attribute';
    if (new Set(told.map((it) => it[1] ?? told[0][1] ?? '')).size > 1) return 'Two different track IDs in msid attribute in one m= section';
    if (sources.some((it) => !/^\d+ [\w-]+(:|$)/.test(it) || Number(it.split(' ')[0]) > 0xffffffff)) return 'Invalid SSRC';
    for (const [, all] of part.matchAll(/^a=ssrc-group:\S+ ([^\r\n]*)/gm)) if (new Set(all.split(' ')).size < all.split(' ').length) return 'Duplicate SSRC in ssrc-group';
    const old = sources.map((it) => /^\d+ msid:(\S+) (\S+)/.exec(it)).find((it) => it), track = told.length ? told[0][1] : old?.[2];
    if (!track) continue;
    const name = `${told.length ? told.map((it) => it[0]).find((it) => it !== '-') ?? '' : old[1]} ${track}`;
    if (seen.has(name)) return 'Duplicate a=msid lines detected';
    seen.add(name);
  }
}

let made = 0;
/** A track, of the microphone or without a sound */
export class FakeTrack {
  constructor(name) { Object.assign(this, { name, id: `web-track-${++made}`, enabled: true, stopped: false }); }
  stop() { this.stopped = true; }
  clone() { return Object.assign(new FakeTrack(this.name), { limits: this.limits }); }
  async applyConstraints(to) { this.limits = to; }
}
/** An element of a page, all of them in `all`; it's one for videos, or a canvas */
export class FakeElement {
  static all = [];
  /** Whether they count the frames of a stream, which Safari's don't */
  static counts = true;
  style = {};
  paused = true;
  srcObject = null;
  webkitDecodedFrameCount = FakeElement.counts ? 0 : undefined;
  constructor(kind) { Object.assign(this, { kind, isThere: false }); FakeElement.all.push(this); }
  setAttribute() {}
  /** What's called with the next frame, once */
  requestVideoFrameCallback(it) { this.waits = it; }
  remove() { this.isThere = false; }
  async play() { this.paused = false; }
  pause() { this.paused = true; }
  captureStream() { return new FakeStream([new FakeTrack('black')]); }
  getContext() { return { canvas: this, fillRect() {}, setTransform() {}, rotate() {}, drawImage: (it) => { this.drawn = (this.drawn ?? []).concat(it.name); } }; }
}
/** A picture, which is decoded once its test says so; all of them in `all` */
export class FakeImage {
  static all = [];
  naturalWidth = 64;
  naturalHeight = 36;
  constructor() { FakeImage.all.push(this); }
  set src(it) { this.name = it.split(',')[1]; }
  decode() { return new Promise((ready, broken) => Object.assign(this, { ready, broken })); }
}
/** A page's document, with listeners that never hear anything */
export const fakeDocument = () => {
  const put = (it) => { it.isThere = true; };
  return { addEventListener() {}, removeEventListener() {}, createElement: (kind) => new FakeElement(kind), body: { appendChild: put }, head: { appendChild: put } };
};
export class FakeStream {
  constructor(tracks = []) { Object.assign(this, { id: `web-stream-${++made}`, tracks }); }
  getAudioTracks() { return this.tracks; }
  getVideoTracks() { return this.tracks; }
}
class FakeContext {
  async suspend() {}
  createMediaStreamDestination() { return { stream: new FakeStream([new FakeTrack('silence')]) }; }
}
/** What plays, all of them in `all` */
export class FakeAudio {
  static all = [];
  paused = true;
  #is = { volume: 1, muted: false, srcObject: null };
  constructor() { FakeAudio.all.push(this); }
  get volume() { return this.#is.volume; }
  set volume(it) { this.#set({ volume: it }); }
  get muted() { return this.#is.muted; }
  set muted(it) { this.#set({ muted: it }); }
  get srcObject() { return this.#is.srcObject; }
  set srcObject(it) { this.#set({ srcObject: it }); }
  /** Its tracks hear how loud they're played, if they want to know, and whether it takes them or leaves them now */
  #set(it) {
    const before = this.#is.srcObject;
    Object.assign(this.#is, it);
    if ('srcObject' in it) before?.tracks.forEach((one) => one.playedAt?.(0, 'none'));
    this.#is.srcObject?.tracks.forEach((one) => one.playedAt?.(this.#is.muted ? 0 : this.#is.volume, 'srcObject' in it ? 'takes' : 'same'));
  }
  async play() { this.paused = false; }
  pause() { this.paused = true; }
}

/** One with lines for audio, whose descriptions say what they send. The other side's are made with `theirs`. */
export class FakeMedia extends FakeConnection {
  lines = [];
  /** Whether a line that ended stays in the list without its mid, as in WebKit */
  keepsEnded = false;
  line(track, direction, stream, mid = null) {
    const it = {
      mid, direction, currentDirection: null, stopped: false, stream, first: track ? track.id : `web-track-${++made}`,
      sender: { track, async replaceTrack(to) { if (it.stopped) throw new Error('InvalidStateError'); this.track = to; } },
      receiver: { track: Object.assign(new FakeTrack('theirs'), { kind: 'audio' }), async getStats() { return new Map([['in', { type: 'inbound-rtp', packetsReceived: 3 }]]); } },
    };
    // not its own, as in a web view
    Object.setPrototypeOf(it, { stop() { this.direction = 'stopped'; } });
    this.lines.push(it);
    return it;
  }
  getTransceivers() { return this.lines.slice(); }
  addTransceiver(track, { direction = 'sendrecv', streams }) { return this.line(typeof track === 'string' ? null : track, direction, streams[0]); }
  addTrack(track, stream) {
    const free = this.lines.find((it) => !it.sender.track && !it.stopped && !it.hasSent);
    if (!free) return this.line(track, 'sendrecv', stream).sender;
    Object.assign(free, { stream, direction: free.direction === 'recvonly' ? 'sendrecv' : 'sendonly', first: track.id });
    free.sender.track = track;
    return free.sender;
  }
  removeTrack(sender) {
    const it = this.lines.find((one) => one.sender === sender);
    if (!sender.track) return;
    sender.track = null;
    it.direction = it.direction === 'sendrecv' ? 'recvonly' : 'inactive';
  }
  /** The text for these lines. Each new one gets a mid that no other line has. */
  describe(all = this.lines) {
    const taken = new Set(this.lines.map((it) => it.mid));
    this.lines.forEach((it) => { it.next = it.mid; });
    all.forEach((it, i) => {
      if (it.mid !== null) return;
      let next = i;
      while (taken.has(String(next))) next++;
      taken.add(it.next = String(next));
    });
    return ['v=0', `a=group:BUNDLE ${all.filter((it) => it.direction !== 'stopped').map((it) => it.next).join(' ')}`, 'a=msid-semantic: WMS', ''].join('\r\n') + all.map((it) => [`m=audio ${it.direction === 'stopped' ? 0 : 9} UDP 111`, `a=mid:${it.next}`,
      `a=${it.direction === 'stopped' ? 'inactive' : it.direction}`, ...(it.stream ? [`a=msid:${it.stream.id} ${it.first}`, `a=ssrc:7 msid:${it.stream.id} ${it.first}`] : []), ''].join('\r\n')).join('');
  }
  async createOffer(options) { this.asked.push(options); return { type: 'offer', sdp: this.describe() }; }
  /** Only about the lines of the other side's offer, as a new one of this side waits for its own */
  async createAnswer() { return { type: 'answer', sdp: this.describe(this.lines.filter((it) => it.mid !== null)) }; }
  agree() {
    const about = (it) => new RegExp(`a=mid:${it.mid}\\r\\n[^]*?a=(sendrecv|sendonly|recvonly|inactive)`).exec(this.remote.sdp)?.[1] ?? 'inactive';
    this.lines.forEach((it) => {
      const own = this.ownWay(it), sends = /send/.test(own) && /recv/.test(about(it)), receives = /recv/.test(own) && /send/.test(about(it));
      it.currentDirection = sends && receives ? 'sendrecv' : sends ? 'sendonly' : receives ? 'recvonly' : 'inactive';
      it.hasSent = it.hasSent || sends;
      if (it.direction === 'stopped') Object.assign(it, { stopped: true, currentDirection: 'stopped' });
    });
    if (this.keepsEnded) this.lines.forEach((it) => { if (it.stopped) it.mid = null; });
    else this.lines = this.lines.filter((it) => !it.stopped);
  }
  /** Whether the other side's description makes a line with a name that isn't there yet */
  makes() { return true; }
  /** What this side does in a line as far as both agree on */
  ownWay(line) { return line.direction; }
  async setLocalDescription(it) {
    this.lines.forEach((line) => { line.mid = line.mid ?? line.next ?? null; });
    if (it.type === 'answer') this.agree();
    return super.setLocalDescription(it);
  }
  async setRemoteDescription(it) {
    this.remote = it;
    for (const [, mid] of it.sdp.matchAll(/a=mid:(\S+)/g)) if (!this.lines.some((line) => line.mid === mid) && this.makes(mid, it)) this.line(null, 'recvonly', null, mid);
    if (it.type === 'answer') this.agree();
    return super.setRemoteDescription(it);
  }
}

/**
 * One that knows what of its lines would be played as it is, as was measured with `encodedInsertableStreams` in Chrome 109, 124 and 159 and read in WebRTC's own source. Each line has a channel, with what holds back the sources that
 * nobody named: for sound and for pictures, as the two differ; and with what encrypts, which only a line's first one gets up to 146. See `take` for descriptions that are refused halfway. It's new when a line starts, when an offer of this side is taken back, and when a line that was turned down is taken up again. One that the app stops keeps it, and is
 * heard until both sides agreed on that, but nothing changes any more what holds back. All sources of a line for sound share the way back from what decrypts, which the newest has and which ends with any of them.
 */
export class FakeSources extends FakeMedia {
  /** The descriptions of the other side that it was given */
  given = [];
  chrome = 124;
  /** Whether the other side sends in a line before this side knows of it, or keeps on in one that it turned down */
  isEarly = false;
  /** The source that the other side sends sound from in each line, by its mid; and whether its packets say which line they're for: true, false, or 'at first', which is until this side reports that they arrive, as WebRTC does */
  sending = new Map();
  saysLine = true;
  /** The line that WebRTC remembers for each source whose packets said one, as long as the same line carries all; and whether it ever told lines apart by the payload types */
  remembered = new Map();
  carrier = undefined;
  usesTypes = false;
  /** Those that this side reported on */
  reported = new Set();
  /** What happens before and after it takes each of them, as candidates come at any time */
  meanwhile = () => {};
  /** The same for one of this side's own */
  meanwhileOwn = () => {};
  /** Whether it refuses all from now on, as one of this side's failed halfway, or one of the other side's too late */
  isBroken = false;
  /** The number of the last description it made, as each has its own */
  version = 0;
  listeners = [];
  addEventListener(type, it) { if (type === 'signalingstatechange') this.listeners.push(it); }
  /** WebRTC writes the port of the candidate for UDP that it would use first, also if that's 0, as if the line was turned down. Read in the source of 104 to 140, measured in 159 */
  get remoteDescription() {
    const it = this.remote;
    return it && { type: it.type, sdp: it.sdp.split(/^(?=m=)/m).map((part) => (/^a=candidate:\S+ 1 udp \S+ \S+ 0 typ /m.test(part) ? part.replace(/^(m=\S+) \S+/, '$1 0') : part)).join('') };
  }
  set remoteDescription(it) { this.remote = it; }
  change(state) {
    this.state = state;
    let goesOn = true;
    this.listeners.forEach((it) => it({ stopImmediatePropagation() { goesOn = false; } }));
    if (goesOn) this.onsignalingstatechange?.();
  }
  /** A line; the web view gives it what holds back at once if this side made it, and otherwise only a moment after the line is there */
  line(track, direction, stream, mid = null) {
    const adjust = (...all) => this.adjust(...all), it = Object.assign(super.line(track, direction, stream, mid), { channel: null, isHeld: mid === null, hasStarted: false, source: null, isLost: false, volume: 0, cached: 0, isPlayed: false, wants: { isOn: true, volume: 1 }, levels: { named: 0, others: 1 } });
    Object.setPrototypeOf(it, { stop() { if (it.direction === 'stopped') return; it.direction = 'stopped'; it.isLost = !!it.channel; it.receiver.track.readyState = 'ended'; adjust(it, 0); } });
    // turning its track off and on has WebRTC look at what holds back once more
    delete it.receiver.track.enabled;
    it.receiver.track.playedAt = (...how) => this.playedAt(it, ...how);
    const kind = Object.create(Object.getPrototypeOf(it.receiver.track));
    Object.defineProperty(kind, 'enabled', { get: () => it.isOn ?? true, set: (is) => { if (this.tellsSwitch && is !== (it.isOn ?? true) && it.channel && !it.isLost && it.isHeld && it.source === null) it.channel.sound = true; it.isOn = is; this.switched(it); } });
    Object.setPrototypeOf(it.receiver.track, kind);
    return it;
  }
  /** Has the line play as loud as WebRTC was told, or at this `level`. It has one volume for the source that's named and one for all others, and only ever sets the one that counts now. Measured in 159. */
  adjust(line, level = this.tellsSwitch && line.isOn === false ? 0 : line.cached) { line.levels[line.source === null ? 'others' : 'named'] = level; }
  /** The page turned the track of this line off or on. Where WebRTC doesn't hear of it, Chrome has it play with no volume from 138 on, and with the same as before in 133. The first is measured in 159, the second read. */
  switched(line) {
    if (this.chrome >= 138) line.cached = line.isOn ? line.volume : 0;
    if (this.chrome !== 133) this.adjust(line);
  }
  /** What the page's element plays this line with, from 0 to 1; it can be the same element as before, one that takes it now, or none any more. From 138 on, a 0 while the track is off is lost if it's the same. */
  playedAt(line, volume, how = 'same') {
    line.isPlayed = how !== 'none';
    if (this.chrome >= 138 && line.isOn === false && !volume && how === 'same') return;
    Object.assign(line, { volume, cached: volume });
    this.adjust(line);
  }
  /** Has the app turn the sound of this line on or off, or make it as loud as `volume`, if that's what's in `it`; false if the page hasn't told it of the line yet */
  turn(line, it) {
    const key = /^\S+/.exec(this.told()?.split('\n').find((one) => one.split(' ')[2] === line.receiver.track.id) ?? '')?.[0];
    if (!key) return false;
    Object.assign(line.wants, it);
    this.run(`at(1).hear(${key}, ${line.wants.isOn}, ${line.wants.volume})`);
    return true;
  }
  /** The lines that are heard although the app turned them off or stopped them, and those that aren't although an element plays them and they're on, once nothing changes any more. */
  wrong() {
    return this.playing().filter((it) => it.channel.sound && it.isPlayed).flatMap((it) => {
      const wanted = it.direction === 'stopped' || !it.wants.isOn ? 0 : it.wants.volume, [named, others] = [it.levels.named, it.levels.others].map((one) => (one > 1e-6 ? one : 0));
      return wanted ? ((it.source === null ? others : named) === wanted ? [] : [`${it.mid} too quiet`]) : [...(it.source !== null && named ? [`${it.mid} too loud`] : []), ...(others ? [`${it.mid} strays too loud`] : [])];
    });
  }
  /** Whether WebRTC hears of a track that's turned off or on, which it doesn't in Chrome 133 and from 138 on, by their source */
  get tellsSwitch() { return this.chrome < 133 || (this.chrome > 133 && this.chrome < 138); }
  /** A new channel holds back the sound by itself from Chrome 145 on, by its source: a line has it from the start there. Measured in 109, 124, 133 and 159. */
  connect(line) {
    if (line.channel || (line.direction === 'stopped' && !line.isBack && !/recv/.test(line.told ?? ''))) return;
    line.channel = { sound: line.isHeld && !line.hasStarted && this.chrome >= 145, pictures: line.isHeld && line.source === null, isEarly: false };
    line.channel.isEarly = this.isEarly && !line.channel.sound;
    // what it sends with is known by its source, which stays the same
    line.channel.encrypts = !line.hasSource || this.chrome >= 150;
  }
  /** Has a line start with the source that its description names, or null */
  begin(line, source) {
    // sound goes on as it was if none was named before either
    if (source === null && line.isHeld && (line.source !== null || !line.hasStarted)) line.channel.sound = true;
    if (source === null && line.isHeld) line.channel.pictures = true;
    const isSame = line.hasStarted && line.source === source;
    Object.assign(line, { hasStarted: true, source });
    if (!isSame) this.adjust(line);
  }
  describe(...all) { return super.describe(...all).replace('v=0\r\n', `v=0\r\no=- 7 ${++this.version} IN IP4 127.0.0.1\r\n`); }
  async createOffer(options) {
    const it = await super.createOffer(options);
    this.lines.forEach((line) => { line.offered = line.direction; });
    return it;
  }
  /** What this side's description says, which needn't be what the line is set to, as measured in 159 */
  ownWay(line) { return line.told && line.told !== 'stopped' ? line.told : super.ownWay(line); }
  /** A line that the app stopped after its offer stays until the next one */
  agree() {
    const all = this.lines.slice(), open = all.filter((it) => it.direction === 'stopped' && !it.stopped && it.channel && (it.told ?? 'stopped') !== 'stopped');
    super.agree();
    open.forEach((it) => { it.stopped = false; });
    all.forEach((it) => { it.isAgreed = it.isAgreed || this.remote.sdp.split(/^m=/m).some((part) => part.includes(`a=mid:${it.mid}\r\n`) && !/^\S+ 0 /.test(part)); });
    this.lines = all.filter((it) => !it.stopped);
  }
  async setLocalDescription(it) {
    if (it.type === 'rollback') return this.goBack();
    this.meanwhileOwn();
    if (this.isBroken) throw new Error('Session error code: ERROR_CONTENT');
    if (it.sdp.includes('refused')) throw new Error('Not an SDP');
    if (it.sdp.includes('a=halfway')) {
      this.isBroken = true;
      throw new Error('Session error code: ERROR_CONTENT');
    }
    this.start();
    const ways = new Map(it.sdp.split(/^m=/m).slice(1).map((part) => [/^a=mid:(\S+)/m.exec(part)?.[1], /^\S+ 0 /.test(part) ? 'stopped' : /^a=(sendrecv|sendonly|recvonly|inactive)/m.exec(part)?.[1]]));
    this.lines.forEach((line) => { line.told = it.type === 'offer' ? ways.get(line.mid ?? line.next) : line.direction; });
    await super.setLocalDescription(it);
    // A line in use that this side's own offer turns down loses its channel at once, and WebRTC makes it anew without what encrypts once an offer takes it up again. One the app really stopped keeps it until both sides agree, see agree.
    if (it.type === 'offer') this.lines.forEach((one) => { if (one.told === 'stopped' && one.direction !== 'stopped') { if (one.channel) Object.assign(one, { channel: null, isLost: true }); } else this.connect(one); });
    this.lines.forEach((one) => { one.hasSource = one.hasSource || (!!one.channel && /^send/.test(one.told)); });
    this.route(it, true);
    this.meanwhileOwn();
  }
  /** One after another, as WebRTC does with those that it's given at once; the page hears of each before the next one counts for it */
  setRemoteDescription(it) {
    this.given.push(it);
    const mine = this.taking ? this.taking.then(() => new Promise((done) => { setImmediate(done); })).then(() => this.take(it)) : this.take(it), end = mine.catch(() => {});
    this.taking = end;
    end.then(() => { if (this.taking === end) this.taking = null; });
    return mine;
  }
  /**
   * Does what the other side's description says. WebRTC refuses most before it changes anything, here with `refused` somewhere in the text. Up to 146 it takes the lines one by one, and keeps what it did for those before the one that
   * it refuses, which has `a=halfway` here. Later it looks at all of them first. What it refuses after all lines, with `a=too-late`, leaves nothing that could go on. All by its source.
   */
  async take({ type, sdp }) {
    if (type === 'rollback') return this.goBack();
    this.meanwhile();
    if (this.isBroken) throw new Error('Session error code: ERROR_CONTENT');
    if (type !== 'offer' && !/^have-(local-offer|remote-pranswer)$/.test(this.state)) throw new Error(`Called in wrong state: ${this.state}`);
    if (sdp.includes('refused')) throw new Error('Not an SDP');
    // it also takes lines that end like this, and writes its own ones
    const it = { type, sdp: asRead(sdp.replace(/\r?\n/g, '\r\n')) }, refusal = refusalOf(it.sdp) ?? (type === 'offer' ? undefined : this.wrongWay(it.sdp));
    if (refusal) throw new Error(refusal);
    const all = it.sdp.split(/^m=/m).slice(1), fails = all.findIndex((part) => /^a=halfway/m.test(part)), isTooLate = sdp.includes('a=too-late');
    if (fails >= 0 || isTooLate) {
      if (fails < 0 || this.chrome < 150) all.slice(0, fails < 0 ? all.length : fails).forEach((part) => {
        const line = this.lines.find((one) => one.mid === /^a=mid:(\S+)/m.exec(part)?.[1]);
        if (line && /^\S+ 0 /.test(part) && !/^a=bundle-only/m.test(part)) line.channel = null; else if (line) this.connect(line);
      });
      this.isBroken = isTooLate;
      throw new Error(isTooLate ? 'Session error code: ERROR_CONTENT' : 'Transceiver type does not match media description type');
    }
    if (it.type === 'offer' && this.state === 'have-local-offer') this.goBack();
    this.start();
    const had = this.lines.length, change = this.change, before = this.state;
    // the same state again is no event, and what this one says about it isn't true of a provisional answer
    this.change = () => {};
    // lines that this side added take the other side's, but only those in which it also receives
    for (const [, mid] of it.sdp.matchAll(/a=mid:(\S+)/g)) {
      const free = this.lines.find((one) => one.mid === null && !one.stopped && one.isAdded);
      if (free && !this.lines.some((one) => one.mid === mid) && new RegExp(`a=mid:${mid}\\r\\n[^]*?a=(sendrecv|sendonly|recvonly|inactive)`).exec(it.sdp)?.[1].includes('recv')) free.mid = mid;
    }
    const lineOf = (mid) => this.lines.find((one) => one.mid === mid);
    const parts = it.sdp.split(/^m=/m).slice(1).map((part) => [part, /^a=mid:(\S+)/m.exec(part)?.[1]]);
    // One that's turned down is stopped and loses its channel at once. Up to 124 or later, it still gets another one if an offer takes it up again before there's an answer, and WebRTC plays what comes in it.
    parts.forEach(([part, mid]) => {
      const line = lineOf(mid);
      if (!line) return;
      line.isOver = /^audio 0 /.test(part) && !/^a=bundle-only/m.test(part);
      if (line.isOver) Object.assign(line, { channel: null, direction: 'stopped' });
      line.isBack = !line.isOver && line.direction === 'stopped' && !line.channel && this.chrome <= 124 && /^a=send/m.test(part);
    });
    try { await super.setRemoteDescription(it); } finally { delete this.change; if (this.change !== change) this.change = change; }
    if (it.type === 'pranswer') this.lines.forEach((one) => { one.currentDirection = one.direction !== 'stopped' && /recv/.test(one.direction) && new RegExp(`a=mid:${one.mid}\\r\\n[^]*?a=(sendrecv|sendonly)`).test(it.sdp) ? 'recvonly' : 'inactive'; });
    this.lines.slice(had).forEach((one) => { one.isTheirs = true; });
    parts.forEach(([part, mid]) => {
      const line = lineOf(mid), source = /^a=ssrc:(\d+)/m.exec(part)?.[1] ?? null, hasTrack = /^a=msid:/m.test(part);
      if (!line || line.isOver) return;
      this.connect(line);
      // only this has WebRTC let go of what it began to play for a source that nobody named, also in a line that the app stopped
      if ((source !== null || !hasTrack) && line.isBare && line.channel) line.channel.isEarly = false;
      if (line.channel) line.channel.isDeaf = this.isEarly && (line.channel.isDeaf || (!!line.named && line.named !== source));
      line.named = source;
      if (line.direction === 'stopped' && !line.isBack) {
        line.isBare = source === null && /^a=msid:/m.test(part);
        // What nobody names comes with the volume 0 in one that had a channel when it was stopped. In one that got it later, WebRTC only looks if something was named before. Both measured in 133.
        if (source === null && line.channel && (line.isLost ? this.chrome >= 133 : line.source !== null && line.isHeld)) {
          // but with that it's still decoded, unless it was held back before the line was stopped. Measured in 133, 142 and 144.
          line.channel.isSilent = line.channel.isSilent || (line.isLost && !line.channel.sound);
          line.channel.sound = true;
        }
        if (/^a=send/m.test(part) && !line.isLost) line.source = source;
        // nothing keeps back what's named now, unless everything in the channel is
        return;
      }
      if (/^a=send/m.test(part)) this.begin(line, source);
      line.isBare = source === null && /^a=msid:/m.test(part);
      if (!line.isHeld) {
        line.isHeld = true;
        line.channel.isEarly = this.isEarly;
        if (line.source === null) Object.assign(line.channel, { sound: true, pictures: true });
      }
    });
    parts.forEach(([part, mid]) => {
      if (lineOf(mid) && !lineOf(mid).isOver) this.hear(lineOf(mid), Array.from(part.matchAll(/^a=ssrc:(\d+)/gm), ([, one]) => Number(one)), /^a=msid:/m.test(part));
    });
    this.route(it, false);
    this.packets();
    const state = { offer: 'have-remote-offer', pranswer: 'have-remote-pranswer', answer: 'stable' }[it.type];
    this.state = before;
    if (state !== before) this.change(state);
    this.meanwhile();
  }
  /** Why WebRTC refuses such an answer to this side's offer, or undefined: nobody sends in a line in which this side receives nothing, or receives in one in which it sends nothing. Measured in 144 and 159. */
  wrongWay(sdp) {
    const ways = (text) => new Map(text.split(/^m=/m).slice(1).filter((part) => !/^\S+ 0 /.test(part)).map((part) => [/^a=mid:(\S+)/m.exec(part)?.[1], /^a=(sendrecv|sendonly|recvonly|inactive)/m.exec(part)?.[1]]));
    const own = ways(this.local?.sdp ?? '');
    for (const [mid, way] of ways(sdp)) {
      if (/^send/.test(way) && /^(sendonly|inactive)$/.test(own.get(mid) ?? '')) return 'Incompatible receive direction';
      if (/recv/.test(way) && /^(recvonly|inactive)$/.test(own.get(mid) ?? '')) return 'Incompatible send direction';
    }
  }
  /** Has a line for sound have these sources, as its description names them, or none of its own. Once a line had none with a track, WebRTC forgets all that nobody named with the next one that isn't like that. */
  hear(line, named, hasTrack) {
    const had = line.streams ?? [], isUnnamed = !named.length && hasTrack;
    line.streams = had.filter((it) => (it.isNamed ? named.includes(it.source) : !line.wasUnnamed || isUnnamed));
    line.wasUnnamed = isUnnamed;
    line.names = named;
    if (line.streams.length < had.length) line.newest = null;
    for (const source of named) {
      const known = line.streams.find((it) => it.source === source);
      if (known) { known.isNamed = true; continue; }
      line.streams.push({ source, isNamed: true });
      line.newest = source;
    }
  }
  /**
   * What a description changes of how a packet finds its line if neither it nor its source says one, as WebRTC's own source has it: by the payload type. A line only has any from a description of this side in which it receives, until
   * the other side says that it sends nothing. They aren't used while two lines have the same, or if all lines are to have mids, unless they ever were.
   */
  route(it, isOwn) {
    const all = it.sdp.split(/^m=/m).slice(1).filter((part) => /^audio /.test(part) && !/^\S+ 0 /.test(part)).map((part) => {
      const mid = /^a=mid:(\S+)/m.exec(part)?.[1];
      return { line: this.lines.find((one) => one.mid === mid), isUsed: (isOwn ? /^a=(sendrecv|recvonly)/m : /^a=(sendrecv|sendonly)/m).test(part), hasMid: isOwn ? it.type === 'offer' || !this.lacksMid : part.includes('sdes:mid') };
    });
    const used = all.filter((one) => one.isUsed);
    if (!isOwn) this.lacksMid = used.some((one) => !one.hasMid);
    all.filter((one) => one.line).forEach(({ line, isUsed }) => {
      if (isOwn && isUsed) line.hasTypes = true;
      if (!isOwn && !isUsed) line.hasTypes = false;
      line.goesByType = isUsed && used.length < 2 && (this.usesTypes || used.some((one) => !one.hasMid));
      this.usesTypes = this.usesTypes || line.goesByType;
    });
    // both sides have it from the answer on
    const carrier = /^a=group:BUNDLE (\S+)/m.exec(isOwn ? this.remote?.sdp : it.sdp)?.[1];
    if (it.type === 'answer' && carrier !== this.carrier) {
      // nothing came before the first one
      if (this.carrier !== undefined) this.remembered.clear();
      this.carrier = carrier;
    }
  }
  /** The line that a packet from this source gets to, which is meant for the line `mid`, or undefined if it's dropped */
  lineFor(mid, source) {
    if (this.saysLine === true || (this.saysLine && !this.reported.has(source))) this.remembered.set(source, mid);
    const says = this.remembered.get(source);
    if (says !== undefined) return this.lines.find((it) => it.mid === says && it.streams);
    return this.lines.find((it) => it.names?.includes(source)) ?? this.lines.find((it) => it.streams && it.hasTypes && it.goesByType);
  }
  /** What's being sent arrives */
  packets() {
    for (const [mid, source] of this.sending) {
      const line = this.lineFor(mid, source);
      if (!line) continue;
      this.reported.add(source);
      const known = line.streams.find((it) => it.source === source);
      if (known) continue;
      line.streams.push({ source, isNamed: false });
      line.newest = source;
      // the 5th takes the place of the first, as measured
      const others = line.streams.filter((it) => !it.isNamed);
      if (others.length > 4) {
        line.streams = line.streams.filter((it) => it !== others[0]);
        line.newest = null;
      }
    }
  }
  /** Whether what's being sent in this line is heard, once it's decrypted. The newest source gets all of it, and only what a line plays by its description, or the newest if that names none, is heard. */
  isHeard(mid) {
    this.packets();
    const source = this.sending.get(mid), line = this.lineFor(mid, source);
    return line?.mid === mid && line.streams.some((it) => it.source === source) && line.newest !== null && line.newest === (line.names.length ? source : line.streams.at(-1).source);
  }
  /** They say what's there when they're asked for, but come later, as web views get them from other threads */
  async getStats() {
    this.packets();
    const all = new Map(this.lines.flatMap((line) => (line.streams ?? []).map(({ source }) => [`in ${source}`, { type: 'inbound-rtp', kind: 'audio', ssrc: source, mid: line.mid }])));
    for (let i = 0; i < 2; i++) await new Promise(setImmediate);
    return all;
  }
  /** Remembers what a rollback goes back to */
  start() {
    if (this.state !== 'stable') return;
    this.last = { remote: this.remote, local: this.local, lines: this.lines.map((it) => [it, it.mid]) };
  }
  goBack() {
    const { lines, ...both } = this.last, isOwn = this.state === 'have-local-offer';
    lines.forEach(([it, mid]) => { it.mid = mid; });
    this.lines = this.lines.filter((it) => !it.isTheirs || lines.some(([one]) => one === it));
    // what holds back goes with the channel, while the line remembers that it started and with what
    this.lines.forEach((it) => {
      const isNew = !lines.some(([one, mid]) => one === it && mid !== null);
      if (isNew) it.mid = null;
      if (isNew || isOwn) it.channel = null;
    });
    Object.assign(this, both);
    this.change('stable');
  }
  addTrack(...all) { const sender = super.addTrack(...all); this.lines.find((it) => it.sender === sender).isAdded = true; return sender; }
  close() { super.close(); this.state = 'closed'; }
  /** The lines in which nobody hears any more what the other side sent before this side knew of it, also once it's decrypted */
  deaf() { return this.lines.filter((it) => it.channel?.isDeaf).map((it) => it.mid); }
  /** The lines that would be played now if nothing held them back. In a line that was agreed on before, this side's offer to receive is enough, as measured in 133 to 144. */
  playing() {
    if (this.state === 'closed') return [];
    return this.lines.filter((it) => it.channel && (it.isBack || (it.direction === 'stopped' ? this.state === 'stable' && !!this.remote && /recv/.test(it.told ?? '') : /recv/.test((this.state === 'have-local-offer' && it.isAgreed && it.told) || it.currentDirection || ''))));
  }
  /** Those of the lines that the app stopped whose sound would be decoded as it is now, though with the volume 0 */
  silent() { return this.playing().filter((it) => it.direction === 'stopped' && it.channel.isSilent); }
  /** What would be played as it is now: the line, and whether it's sound or pictures; and `<mid> sends` for a line in which this side's would go out as it is */
  plain() {
    const sends = this.state === 'closed' ? [] : this.lines.filter((it) => it.channel && !it.channel.encrypts && it.direction !== 'stopped' && it.sender.track && /^send/.test(it.currentDirection ?? ''));
    return this.playing().flatMap(({ mid, channel }) => ['sound', 'pictures'].filter((kind) => !channel[kind] || channel.isEarly).map((kind) => `${mid} ${kind}`)).concat(sends.map((it) => `${it.mid} sends`));
  }
}

/** The other side's description with these lines, each its mid, its direction and the ids of what it sends */
export const theirs = (...lines) => ['v=0', ''].join('\r\n') + lines.map(([mid, direction, ...ids]) =>
  ['m=audio 9 UDP 111', `a=mid:${mid}`, `a=${direction}`, ...ids.map((it) => `a=msid:${it}`), ''].join('\r\n')).join('');

/** As the page has it, but one that looks every 2 seconds for as long as something plays doesn't keep a test from ending */
const later = (what, ms) => { const timer = setTimeout(what, ms); if (ms >= 2000) timer.unref(); };

/** A page with one connection, which is `pc`; `adds` is what this web view has besides */
export function page({ rollsBack = false, adds = {}, chrome = 124, mediaDevices = {}, connection = FakeConnection, window = {}, soon = Infinity } = {}) {
  const posts = [];
  let pc;
  const context = vm.createContext({
    bridge: { post: (it) => posts.push(it) },
    window, navigator: { userAgent: `Chrome/${chrome}.0`, mediaDevices }, setTimeout: (what, ms) => later(what, Math.min(ms, soon)), atob, btoa, document: fakeDocument(),
    AudioContext: FakeContext, MediaStream: FakeStream, Audio: FakeAudio, Image: FakeImage, performance,
    RTCPeerConnection: function () { pc = Object.assign(new connection(), adds); return pc; },
  });
  vm.runInContext(`${SCRIPT}\nbegin(1, {}, ${rollsBack});`, context);
  return {
    get pc() { return pc; }, posts, context,
    /** The last thing of this kind that was posted, without the first line, or undefined */
    last: (type) => posts.filter((it) => it.split(' ')[1] === type).pop()?.split('\n').slice(1).join('\n'),
    /** Lets everything that waits go on */
    settled: () => new Promise((done) => setTimeout(done, 5)),
    js: (it) => vm.runInContext(it, context),
    /** Runs steps, and returns what the app is told of how they went */
    async steps(...all) {
      all.forEach((it, i) => vm.runInContext(`at(1).step(${i + 1}, () => at(1).${it})`, context));
      await new Promise((done) => setTimeout(done, 20));
      return posts.filter((it) => /^1 (un)?done /.test(it)).map((it) => it.split('\n')[0].slice(2));
    },
  };
}

