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
  localDescription = null;
  /** What `remoteDescription` is, which is the class's own as in a web view */
  remote = null;
  signalingState = 'stable';
  connectionState = 'new';
  iceConnectionState = 'new';
  iceGatheringState = 'new';
  sctp = null;
  asked = [];

  get remoteDescription() { return this.remote; }
  set remoteDescription(it) { this.remote = it; }
  addEventListener() {}
  getTransceivers() { return []; }
  createDataChannel(label) { return { label, id: null, readyState: 'connecting', bufferedAmount: 0, addEventListener() {}, close() { this.readyState = 'closed'; } }; }
  async createOffer(options) { this.asked.push(options); return { type: 'offer', sdp: sdp('us') }; }
  async createAnswer() { return { type: 'answer', sdp: sdp('us') }; }
  change(state) { this.signalingState = state; this.onsignalingstatechange?.(); }
  async setLocalDescription(it) {
    if (!it) throw new Error('Old web views want one');
    this.localDescription = it;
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
  constructor() { FakeAudio.all.push(this); }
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
      stop() { this.direction = 'stopped'; },
    };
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
  describe() {
    this.lines.forEach((it, i) => { it.next = it.mid ?? String(i); });
    return ['v=0', `a=group:BUNDLE ${this.lines.filter((it) => it.direction !== 'stopped').map((it) => it.next).join(' ')}`, 'a=msid-semantic: WMS', ''].join('\r\n') + this.lines.map((it) => [`m=audio ${it.direction === 'stopped' ? 0 : 9} UDP 111`, `a=mid:${it.next}`,
      `a=${it.direction === 'stopped' ? 'inactive' : it.direction}`, ...(it.stream ? [`a=msid:${it.stream.id} ${it.first}`, `a=ssrc:7 msid:${it.stream.id} ${it.first}`] : []), ''].join('\r\n')).join('');
  }
  async createOffer(options) { this.asked.push(options); return { type: 'offer', sdp: this.describe() }; }
  async createAnswer() { return { type: 'answer', sdp: this.describe() }; }
  agree() {
    const about = (it) => new RegExp(`a=mid:${it.mid}\\r\\n[^]*?a=(sendrecv|sendonly|recvonly|inactive)`).exec(this.remote.sdp)?.[1] ?? 'inactive';
    this.lines.forEach((it) => {
      const sends = /send/.test(it.direction) && /recv/.test(about(it)), receives = /recv/.test(it.direction) && /send/.test(about(it));
      it.currentDirection = sends && receives ? 'sendrecv' : sends ? 'sendonly' : receives ? 'recvonly' : 'inactive';
      it.hasSent = it.hasSent || sends;
      if (it.direction === 'stopped') Object.assign(it, { stopped: true, currentDirection: 'stopped' });
    });
    if (this.keepsEnded) this.lines.forEach((it) => { if (it.stopped) it.mid = null; });
    else this.lines = this.lines.filter((it) => !it.stopped);
  }
  async setLocalDescription(it) {
    this.lines.forEach((line) => { line.mid = line.mid ?? line.next; });
    if (it.type === 'answer') this.agree();
    return super.setLocalDescription(it);
  }
  async setRemoteDescription(it) {
    this.remote = it;
    for (const [, mid] of it.sdp.matchAll(/a=mid:(\S+)/g)) if (!this.lines.some((line) => line.mid === mid)) this.line(null, 'recvonly', null, mid);
    if (it.type === 'answer') this.agree();
    return super.setRemoteDescription(it);
  }
}

/**
 * One that knows which sources go through what decrypts, as Chrome with `encodedInsertableStreams` was seen to: all of a line, once it started to receive without any that's named, which this side's
 * own offer does as well, and only those that are named otherwise. What was made for a description that's taken back is forgotten.
 */
export class FakeSources extends FakeMedia {
  /** The descriptions of the other side that it was given */
  given = [];
  /** Whether this side's own offer counts as a start without a named source, as from Chrome 124 on */
  startsWithOffer = true;
  /** What happens before and after it takes each of them, as candidates come at any time */
  meanwhile = () => {};
  line(...all) { return Object.assign(super.line(...all), { all: false }); }
  async setLocalDescription(it) {
    if (it.type === 'rollback') return this.goBack();
    this.start();
    const had = this.signalingState;
    await super.setLocalDescription(it);
    if (this.startsWithOffer && it.type === 'offer' && had === 'stable') this.lines.filter((one) => /recv/.test(one.direction)).forEach((one) => { one.all = true; });
  }
  async setRemoteDescription(it) {
    this.given.push(it);
    if (it.type === 'rollback') return this.goBack();
    this.meanwhile();
    if (it.sdp.includes('refused')) throw new Error('Not an SDP');
    if (it.type === 'offer' && this.signalingState === 'have-local-offer') this.goBack();
    this.start();
    const had = this.lines.length, change = this.change;
    // the same state again is no event
    if (it.type === 'offer' && this.signalingState === 'have-remote-offer') this.change = () => {};
    // lines that this side added take the other side's
    for (const [, mid] of it.sdp.matchAll(/a=mid:(\S+)/g)) {
      const free = this.lines.find((one) => one.mid === null && !one.stopped && one.isAdded);
      if (free && !this.lines.some((one) => one.mid === mid)) free.mid = mid;
    }
    try { await super.setRemoteDescription(it); } finally { this.change = change; }
    this.lines.slice(had).forEach((one) => { one.isTheirs = true; });
    for (const part of it.sdp.split(/^m=/m).slice(1)) if (/^a=send/m.test(part) && !/^a=ssrc:/m.test(part)) this.lines.find((one) => one.mid === /^a=mid:(\S+)/m.exec(part)[1]).all = true;
    this.meanwhile();
  }
  /** Remembers what a rollback goes back to */
  start() {
    if (this.signalingState !== 'stable') return;
    this.last = { remote: this.remote, localDescription: this.localDescription, lines: this.lines.map((it) => [it, it.mid, it.all]) };
  }
  goBack() {
    const { lines, ...both } = this.last;
    lines.forEach(([it, mid, all]) => Object.assign(it, { mid, all }));
    this.lines = this.lines.filter((it) => !it.isTheirs || lines.some(([one]) => one === it));
    this.lines.filter((it) => !lines.some(([one]) => one === it)).forEach((it) => Object.assign(it, { mid: null, all: false }));
    Object.assign(this, both);
    this.change('stable');
  }
  addTrack(...all) { const sender = super.addTrack(...all); this.lines.find((it) => it.sender === sender).isAdded = true; return sender; }
  close() { super.close(); this.signalingState = 'closed'; }
  /** The lines in which something would be played as it is now */
  plain() { return this.signalingState === 'closed' ? [] : this.lines.filter((it) => /recv/.test(it.currentDirection ?? '') && !it.all).map((it) => it.mid); }
}

/** The other side's description with these lines, each its mid, its direction and the ids of what it sends */
export const theirs = (...lines) => ['v=0', ''].join('\r\n') + lines.map(([mid, direction, ...ids]) =>
  ['m=audio 9 UDP 111', `a=mid:${mid}`, `a=${direction}`, ...ids.map((it) => `a=msid:${it}`), ''].join('\r\n')).join('');

/** As the page has it, but one that looks every 2 seconds for as long as something plays doesn't keep a test from ending */
const later = (what, ms) => { const timer = setTimeout(what, ms); if (ms >= 2000) timer.unref(); };

/** A page with one connection, which is `pc`; `adds` is what this web view has besides */
export function page({ rollsBack = false, adds = {}, chrome = 124, mediaDevices = {}, connection = FakeConnection, window = {} } = {}) {
  const posts = [];
  let pc;
  const context = vm.createContext({
    bridge: { post: (it) => posts.push(it) },
    window, navigator: { userAgent: `Chrome/${chrome}.0`, mediaDevices }, setTimeout: later, atob, btoa, document: fakeDocument(),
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

