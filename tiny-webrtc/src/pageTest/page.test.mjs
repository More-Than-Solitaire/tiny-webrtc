// Tests of the page's script (page/channels.js and page/peer.js) for what a real web view does too rarely or too fast to test: a slow network under an old web
// view, packets that overtake each other, and an app without memory. The connection and the clock are fake. Run with
// `node --test tiny-webrtc/src/pageTest/page.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { names, script } from './script.mjs';

/** The page's script, as it ships, for an app that uses data channels only */
const DATA = ['channels', 'peer'].map((it) => script(it, 'PeerPage')).join('\n');

/** The same with that for audio */
const SCRIPT = [DATA, ...['media', 'senders', 'limits', 'playing', 'audio'].map((it) => script(it, 'PeerPage'))].join('\n');

/** The same for a page that can also send the app's own sound */
const WITH_SOUND = [SCRIPT, ...['outputs', 'sound'].map((it) => script(it, 'PeerPage'))].join('\n');

/** What an old web view takes from a channel without counting it in `bufferedAmount`, up to a message more */
const HIDDEN = 2_000_000;

/** An SDP as far as the script reads it; `restarts` says how often ICE did, and `media` has the kind of each line but the channels',
 * after it what the other side does with it if that's not both, and then the id of its stream if it has one; `data` is the port of the line for channels, or null for none */
function description({ id = 'them', version = 2, restarts = 0, print = id, setup = 'actpass', media = [], data = 9 } = {}) {
  return ['v=0', `o=- ${id} ${version} IN IP4 127.0.0.1`, `a=ice-ufrag:${id}${restarts}`, `a=fingerprint:sha-256 ${print}`, `a=setup:${setup}`,
    ...(data === null ? [] : [`m=application ${data} X webrtc-datachannel`, 'a=mid:data']),
    ...media.flatMap((line, mid) => {
      const [kind, direction = 'sendrecv', stream = '-'] = line.split(' ');
      return [`m=${kind} 9 X 0`, `a=mid:${mid}`, `a=${direction}`, `a=msid:${stream} track${mid}`];
    }), ''].join('\r\n');
}

/** What WebRTC does with offers and answers, all found at once. It takes none of its own offers back, as web views from before 2020 can't, and in
 * Chrome 159 the other side's video stands still after that. */
class Signaling {
  localDescription = null;
  remoteDescription = null;
  signalingState = 'stable';
  connectionState = 'new';
  iceConnectionState = 'new';
  version = 1;
  restarts = 0;
  /** Whether it can take back an offer of this side, which there should be no need for */
  takesBack = false;
  /** What there was before the offer under way */
  stable = {};
  /** Whether this side starts the encryption, 'active', or the other one, 'passive', once that's agreed on; it stays that way */
  role = null;
  /** Why it refuses every description from now on, or null: WebRTC does once one turned out bad after it began to use it */
  broken = null;
  lines = [];

  getTransceivers() { return this.lines; }

  /** One that a test adds to a connection that is there already is as if both sides had agreed on it */
  addTransceiver(kind, { direction }, mid = this.remoteDescription ? String(this.lines.length) : null) {
    const line = {
      mid, direction, stopped: false,
      receiver: { track: { kind }, getStats: () => this.getStats() },
      sender: { track: null, replaceTrack: async (track) => { line.sender.track = track; }, setStreams(...streams) { this.streams = streams; },
        rate: null, getParameters: () => ({ encodings: [{ ...(line.sender.rate && { maxBitrate: line.sender.rate }) }] }),
        setParameters: async ({ encodings }) => { line.sender.rate = encodings[0].maxBitrate ?? line.sender.rate; } },
    };
    this.lines.push(line);
    return line;
  }

  async createOffer({ iceRestart = false } = {}) {
    const media = this.lines.map((it) => `${it.receiver.track.kind} ${it.direction}`);
    return { type: 'offer', sdp: description({ id: 'us', version: ++this.version, restarts: this.restarts + (iceRestart ? 1 : 0), media }) };
  }

  async createAnswer() {
    const restarts = this.restarts + (this.stable.remote && ufrag(this.stable.remote.sdp) !== ufrag(this.remoteDescription.sdp) ? 1 : 0);
    return { type: 'answer', sdp: description({ id: 'us', version: ++this.version, restarts, setup: this.role ?? 'active' }) };
  }

  async setLocalDescription(it) { this.set('local', it); }

  async setRemoteDescription(it) {
    if (/^a=ice-ufrag:.*!/m.test(it.sdp)) this.broken = 'Invalid ICE parameters';
    if (this.broken) throw new Error(this.broken);
    this.set('remote', it);
    for (const text of it.sdp?.split(/^m=(?=audio|video)/m).slice(1 + this.lines.length) ?? []) {
      this.addTransceiver(/^\w+/.exec(text)[0], { direction: 'recvonly' }, /^a=mid:(.*)$/m.exec(text)[1].trim());
    }
  }

  set(side, { type, sdp }) {
    const offered = this.signalingState === `have-${side}-offer`;
    if (type === 'rollback') {
      if (!offered || (side === 'local' && !this.takesBack)) throw new Error('No rollback');
      Object.assign(this, { signalingState: 'stable', localDescription: this.stable.local, remoteDescription: this.stable.remote });
    } else {
      if (!sdp.startsWith('v=0')) throw new Error('Not an SDP');
      // the other side's next offer may take the place of one that has no answer yet
      const another = type === 'offer' && side === 'remote' && offered;
      if (!another && this.signalingState !== (type === 'offer' ? 'stable' : `have-${side === 'local' ? 'remote' : 'local'}-offer`)) throw new Error('Wrong state');
      if (type === 'answer' && side === 'remote') fits(this.localDescription.sdp, sdp);
      const [, says] = /^a=setup:(active|passive)/m.exec(sdp) ?? [];
      if (type === 'answer' && says) this.role ??= side === 'local' ? says : { active: 'passive', passive: 'active' }[says];
      if (type === 'offer' && !another) this.stable = { local: this.localDescription, remote: this.remoteDescription };
      this[`${side}Description`] = { type, sdp };
      this.signalingState = type === 'offer' ? `have-${side}-offer` : 'stable';
      this.lines.forEach((line, i) => { line.mid ??= String(i); });
    }
    if (this.localDescription) this.restarts = Number(/\d+$/.exec(ufrag(this.localDescription.sdp))[0]);
  }
}

/** Refuses an [answer] that sends what the [offer] doesn't take, or takes what it doesn't send, as Chrome does */
function fits(offer, answer) {
  const ways = (sdp) => sdp.split(/^m=(?=audio|video)/m).slice(1).map((it) => /^a=(sendrecv|sendonly|recvonly|inactive)$/m.exec(it.replaceAll('\r', ''))?.[1] ?? 'sendrecv');
  const offered = ways(offer);
  ways(answer).forEach((it, i) => {
    if (!offered[i]) return;
    if ((it.startsWith('send') && !/recv/.test(offered[i])) || (/recv/.test(it) && !offered[i].startsWith('send'))) throw new Error('Incompatible send direction');
  });
}

const ufrag = (sdp) => /^a=ice-ufrag:(.*)$/m.exec(sdp)?.[1] ?? '';

/** A page with the script in it, whose clock only moves in `run` */
class Page {
  posts = [];
  /** When it asked for an offer, in ms */
  asks = [];
  /** When it said that something still goes out, in ms, which gives a closing page another 30 s */
  signs = [];
  memory = true;
  /** How many connections it made, and how many it can: some 500 in Chrome, those of other pages of the app and closed ones that aren't freed yet included */
  made = 0;
  most = 500;
  now = 0;
  timers = [];
  /** What `getStats` counts */
  sent = 0;
  /** What `getStats` says came back, which is a little for each message that gets through */
  received = 0;
  channels = [];
  /** How often it called `getStats` */
  looks = 0;
  asked = [];
  /** What the app's own sound was played in, whose clock starts after 50 ms: the blocks, and the tracks of a microphone that go into it now */
  players = [];
  /** Which part of the audio gets lost, as the other side tells, or null if it doesn't */
  reported = null;
  /** How many bits a second the network can take, as WebRTC guesses, if it does */
  room = undefined;
  /** What `getStats` has besides, by id */
  more = {};

  /** `rate` is in bytes a second, `overhead` what the network adds to each byte; one from before 2019 only knows the state of ICE; `chrome` is
   * the version, and before 125 the buffered amount leaves out what `HIDDEN` says; a timer takes
   * `late` times as long as it should, and runs only every `tick` ms, as in an app in the background */
  constructor({ rate = Infinity, overhead = 0.03, onlyIce = false, code = SCRIPT, chrome = 124, late = 1, tick = 1 } = {}) {
    this.onlyIce = onlyIce;
    this.rate = rate;
    this.overhead = overhead;
    const page = this;
    const context = {
      TinyWebRtcBridge: {
        post(text) {
          if (!page.memory) throw new Error('Java exception was raised during method invocation');
          const [head] = text.split('\n', 1);
          const [type, key] = head.split(' ');
          page.posts.push({ type, key: Number(key), value: text.slice(head.length + 1) });
          if (type === 'needed') page.asks.push(page.now);
          if (type === 'sending' || type === 'sent') page.signs.push(page.now);
        },
      },
      setTimeout: (block, ms) => page.timers.push({ at: Math.ceil((page.now + ms * late) / tick) * tick, block }),
      performance: { now: () => page.now },
      RTCPeerConnection: class extends Signaling {
        constructor() {
          if (++page.made > page.most) throw new Error('Cannot create so many PeerConnections');
          super();
          if (page.onlyIce) delete this.connectionState;
        }

        createDataChannel = (label, { negotiated = false, id = null } = {}) => page.channel(label, negotiated ? { negotiated, id } : {});
        getStats = async () => {
          page.looks++;
          return new Map([
            ['pair', { type: 'candidate-pair', bytesSent: page.sent, bytesReceived: page.received, availableOutgoingBitrate: page.room }],
            ...(page.reported === null ? [] : [['report', { type: 'remote-inbound-rtp', kind: 'audio', fractionLost: page.reported }], ['other', { type: 'remote-inbound-rtp', kind: 'video', fractionLost: 1 }]]),
            ...Object.entries(page.more),
            ...page.channels.map((it) => [it.label, { type: 'data-channel', dataChannelIdentifier: it.id, state: it.really ?? it.readyState }]),
          ]);
        };
        close() {}
      },
      /** `asked` has a function for each time the page wanted the microphone, which gives it or, with a reason, refuses it */
      navigator: {
        userAgent: `Mozilla/5.0 AppleWebKit/537.36 Version/4.0 Chrome/${chrome}.0.0.0 Mobile Safari/537.36`,
        mediaDevices: {
          getUserMedia: ({ audio, video }) => new Promise((done, refuse) => {
            page.asked.push((reason) => {
              const track = { ...audio, ...video, muted: false, live: true, stop() { this.live = false; } };
              if (reason) refuse(reason); else done({ getAudioTracks: () => [track], getVideoTracks: () => [track] });
              return track;
            });
          }),
        },
      },
      document: { addEventListener: (type, block) => { if (type === 'visibilitychange') page.shown = block; } },
      Audio: class {
        paused = true;
        async play() { this.paused = false; page.plays = this; }
        pause() { this.paused = true; }
      },
      AudioContext: class {
        blocks = [];
        voices = [];
        closed = false;
        stopped = 0;
        track = {};
        constructor() { this.from = page.now + 50; page.players.push(this); }
        get currentTime() { return Math.max(0, page.now - this.from - this.stopped) / 1000; }
        async resume() {}
        async close() { this.closed = true; }
        createMediaStreamDestination() { return { stream: { getAudioTracks: () => [this.track] } }; }
        createMediaStreamSource({ tracks: [track] }) {
          return { connect: () => this.voices.push(track), disconnect: () => this.voices.splice(this.voices.indexOf(track), 1) };
        }
        createOscillator() { return { connect() {}, start() {} }; }
        createGain() { return { gain: {}, connect() {} }; }
        createBuffer(channels, length, rate) { const data = new Float32Array(length); return { rate, data, getChannelData: () => data }; }
        createBufferSource() {
          const player = this;
          return { connect() {}, start(at) { player.blocks.push({ at, now: player.currentTime, length: this.buffer.data.length / this.buffer.rate, first: this.buffer.data[0] }); } };
        }
      },
      MediaStream: class { constructor(tracks) { this.tracks = tracks; } },
      Uint8Array,
      atob,
      btoa,
      EventTarget,
      Event,
    };
    context.window = context;
    this.context = vm.createContext(context);
    this.js(code);
  }

  js(script) {
    return vm.runInContext(script, this.context);
  }

  /** A channel as WebRTC makes it: `inside` are the messages an old web view hides, and `outside` the ones it counts */
  channel(label, { id = null, readyState = 'connecting', negotiated = false } = {}) {
    const page = this;
    const channel = {
      label, id, readyState, negotiated, protocol: '', ordered: true, maxPacketLifeTime: null, maxRetransmits: null,
      inside: [], outside: [], lost: null, taken: [], onclosing: null,
      /** WebRTC's own state, if it isn't what it tells the page */
      really: null,
      get bufferedAmount() { return total(this.outside); },
      send(data) {
        if (this.really === 'connecting') return;
        this.taken.push(data);
        this.outside.push(data.length ?? data.byteLength); page.fill(this);
      },
      close() {
        if (this.lost !== null) return;
        this.lost = total(this.inside) + total(this.outside);
        this.closedAt = page.now;
        this.readyState = 'closed';
        page.timers.push({ at: page.now, block: () => this.onclose?.() });
      },
      open() { this.readyState = 'open'; this.onopen(); },
    };
    this.channels.push(channel);
    return channel;
  }

  fill(channel) {
    while (channel.outside.length > 0 && total(channel.inside) < HIDDEN) channel.inside.push(channel.outside.shift());
  }

  /** Sends what fits in `ms`, a message of each channel in turn, as Chrome does without message interleaving */
  transmit(ms) {
    let room = (this.rate * ms) / 1000 + (this.credit ?? 0);
    for (;;) {
      const busy = this.channels.filter((it) => it.inside.length > 0);
      if (busy.length === 0) { this.credit = 0; return; }
      this.turn = (this.turn ?? 0) + 1;
      const channel = busy.find((it) => (it.turn ?? 0) === Math.min(...busy.map((other) => other.turn ?? 0)));
      const size = channel.inside[0] * (1 + this.overhead);
      if (size > room) { this.credit = room; return; }
      room -= size;
      this.sent += size;
      this.received += 60;
      channel.turn = this.turn;
      channel.inside.shift();
      this.fill(channel);
    }
  }

  /** Moves the clock until `done`, or for `ms` at most; `every` runs each 10 ms */
  async run(ms, { done = () => false, every = () => {} } = {}) {
    for (const end = this.now + ms; this.now < end && !done(); this.now += 10) {
      every();
      this.transmit(10);
      const due = this.timers.filter((it) => it.at <= this.now);
      this.timers = this.timers.filter((it) => it.at > this.now);
      due.forEach((it) => it.block());
      await new Promise((resolve) => setImmediate(resolve));
    }
  }

  /** The types posted about a channel, in order */
  types(key) {
    return this.posts.filter((it) => it.key === key).map((it) => it.type);
  }

  /** Opens a channel as the app does, and gives WebRTC's side of it */
  open(key, label) {
    this.js(`openChannel(${key}, '${label}', {})`);
    const channel = this.channels.find((it) => it.label === label);
    channel.open();
    return channel;
  }

  send(key, size) {
    this.js(`send(${key}, 'x'.repeat(${size}), ${size})`);
  }
}

const total = (sizes) => sizes.reduce((sum, size) => sum + size, 0);

/** A page that made an offer */
async function offering(options) {
  const page = new Page(options);
  page.js("offer({}, 'main', {})");
  await page.run(20);
  return page;
}

/** A page that made an offer, and whose main channel is open */
async function connected(options) {
  const page = await offering(options);
  page.channels[0].open();
  return page;
}

for (const rate of [500_000, 1_000_000, 1_100_000, 4_000_000]) {
  test(`a large send is out before the only channel closes, at ${rate} bytes a second`, async () => {
    const page = await connected({ rate });
    for (let i = 0; i < 70; i++) page.send(0, 65_536);
    page.js('shut()');
    await page.run(60_000, { done: () => page.types(0).includes('shut') });
    assert.equal(page.channels[0].lost, 0);
  });
}

/** Has the network lose a packet, and what's sent again too, so that nothing goes out but a packet after each of `waits`, in ms */
async function stall(page, waits) {
  const { rate } = page;
  page.rate = 0;
  for (const wait of waits) {
    await page.run(wait);
    page.sent += 1_200;
  }
  page.rate = rate;
}

for (const waits of [[400], [1_500], [400, 800, 1_600, 3_000, 3_000]]) {
  test(`a channel that closes waits for what WebRTC sends again after ${waits.join(', ')} ms`, async () => {
    const page = await connected({ rate: 1_000_000 });
    for (let i = 0; i < 30; i++) page.send(0, 50_000);
    await page.run(200);
    page.js('shut()');
    await stall(page, waits);
    await page.run(20_000, { done: () => page.types(0).includes('shut') });
    assert.ok(page.types(0).includes('shut'));
    assert.equal(page.channels[0].lost, 0);
  });
}

test('a page whose other side hangs soon asks for no more time, though it sends the same packet again and again', async () => {
  const page = await connected({ rate: 1_000_000 });
  for (let i = 0; i < 30; i++) page.send(0, 50_000);
  await page.run(200);
  page.js('shut()');
  await stall(page, [400]);
  page.rate = 0;
  for (let i = 0; i < 20 && !page.types(0).includes('shut'); i++) { await page.run(3_000); page.sent += 1_200; }
  assert.deepEqual(page.types(0).filter((it) => it === 'gaveUp' || it === 'shut'), ['gaveUp', 'shut']);
  assert.ok(page.now < 50_000, `It took ${page.now} ms`);
});

for (const [chrome, least, most] of [[74, 0, 1_000], [124, 3_000, 4_500], [125, 0, 1_000], [145, 0, 1_000], [146, 3_000, 4_500], [159, 3_000, 4_500]]) {
  test(`a channel closes ${least} to ${most} ms after its last message in Chrome ${chrome}`, async () => {
    const page = await connected({ chrome });
    await page.run(5_000);
    page.send(0, 10);
    const start = page.now;
    page.js('closeChannel(0)');
    await page.run(10_000, { done: () => page.channels[0].closedAt });
    const took = page.channels[0].closedAt - start;
    assert.ok(took >= least && took <= most, `It took ${took} ms`);
  });
}

for (const [every, most] of [[Infinity, 2], [900, 2], [1_100, 13], [3_000, 13], [10_000, 14]]) {
  test(`a page asks for stats ${most} times a minute at most when the app sends every ${every} ms`, async () => {
    const page = await connected();
    page.send(0, 10);
    await page.run(60_000, { every: () => { if (page.now % every === 0) page.send(0, 10); } });
    assert.ok(page.looks <= most, `It asked ${page.looks} times`);
    const before = page.looks;
    // the last send may just have been
    await page.run(10_000);
    assert.ok(page.looks - before <= 2);
    const after = page.looks;
    await page.run(600_000);
    assert.equal(page.looks, after);
  });
}

test('a channel that has been idle closes at once in Chrome 124 too', async () => {
  const page = await connected();
  page.send(0, 10);
  await page.run(6_000);
  const start = page.now;
  page.js('closeChannel(0)');
  await page.run(10_000, { done: () => page.channels[0].closedAt });
  assert.ok(page.channels[0].closedAt - start < 500, `It took ${page.channels[0].closedAt - start} ms`);
});

test('a channel is not taken for idle while what it sent waits for a packet that keeps getting lost', async () => {
  const page = await connected({ rate: 1_000_000 });
  for (let i = 0; i < 30; i++) page.send(0, 50_000);
  await page.run(200);
  await stall(page, [400, 800, 1_600, 3_000, 3_000]);
  page.rate = 0;
  page.js('closeChannel(0)');
  await page.run(1_000);
  page.rate = 1_000_000;
  await page.run(20_000, { done: () => page.channels[0].closedAt });
  assert.equal(page.channels[0].lost, 0);
});

for (const closes of ['before', 'after']) {
  test(`a channel that's closed ${closes} an outage started waits for the link, as its messages do`, async () => {
    const page = await connected({ rate: 1_000_000 });
    link(page, 'connected');
    for (let i = 0; i < 30; i++) page.send(0, 50_000);
    await page.run(200);
    page.rate = 0;
    if (closes === 'before') page.js('closeChannel(0)');
    link(page, 'disconnected');
    await page.run(10_000);
    if (closes === 'after') page.js('closeChannel(0)');
    await page.run(5_000);
    assert.equal(page.channels[0].readyState, 'open');
    link(page, 'connected');
    // WebRTC took the outage for the time an answer takes, and waits as long until it tries again
    await page.run(12_000);
    page.rate = 1_000_000;
    await page.run(80_000, { done: () => page.channels[0].closedAt });
    assert.equal(page.channels[0].lost, 0);
  });
}

for (const [down, least, most] of [[1, 18, 27], [8, 38, 48], [60, 68, 76]]) {
  test(`a channel closes ${least} to ${most} s after an outage of ${down} s that the web view told`, async () => {
    const page = await connected();
    link(page, 'connected');
    page.send(0, 10);
    link(page, 'disconnected');
    await page.run(down * 1_000);
    link(page, 'connected');
    const start = page.now;
    page.js('closeChannel(0)');
    await page.run(100_000, { done: () => page.channels[0].closedAt });
    const took = (page.channels[0].closedAt - start) / 1_000;
    assert.ok(took >= least && took <= most, `It took ${took} s`);
  });
}

test('a channel closes though another sends a little all the time', async () => {
  const page = await connected();
  const other = page.open(1, 'other');
  page.send(1, 10);
  page.js('closeChannel(1)');
  await page.run(10_000, { done: () => other.lost !== null, every: () => { if (page.now % 100 === 0) page.send(0, 200); } });
  assert.equal(other.lost, 0);
});

test('small messages are out before their channel closes, next to one that sends large ones without end', async () => {
  const page = await connected({ rate: 20_000_000 });
  const small = page.open(1, 'small');
  const busy = () => { while (page.channels[0].bufferedAmount < 500_000) page.send(0, 262_144); };
  busy();
  for (let i = 0; i < 300; i++) page.send(1, 1_000);
  page.js('closeChannel(1)');
  await page.run(60_000, { done: () => small.lost !== null, every: busy });
  assert.equal(small.lost, 0);
});

for (const every of [250, 700, 1_000, 2_000, 5_000]) {
  test(`a connection closes in time though the other side sends something every ${every} ms, which this one only confirms a little later`, async () => {
    const page = await connected({ rate: 1_000_000 });
    page.send(0, 10);
    let next = 0, answers = Infinity;
    const talk = () => {
      if (page.now >= next) { page.received += 70; answers = page.now + 200; next = page.now + every; }
      if (page.now >= answers) { page.sent += 60; answers = Infinity; }
    };
    await page.run(300, { every: talk });
    const start = page.now;
    page.js('shut()');
    await page.run(60_000, { done: () => page.types(0).includes('shut'), every: talk });
    assert.ok(page.now - start < 4_200, `It took ${page.now - start} ms`);
    assert.ok(!page.types(0).includes('gaveUp'));
  });
}

test('a channel closes though another is never quiet', async () => {
  const page = await connected({ rate: 4_000_000 });
  const other = page.open(1, 'other');
  const busy = () => { while (page.channels[0].bufferedAmount < 500_000) page.send(0, 50_000); };
  busy();
  for (let i = 0; i < 10; i++) page.send(1, 50_000);
  const start = page.now;
  page.js('closeChannel(1)');
  await page.run(60_000, { done: () => other.lost !== null, every: busy });
  assert.equal(other.lost, 0);
  assert.ok(other.closedAt - start < 5_000, `It took ${other.closedAt - start} ms`);
});

for (const [name, first, second] of [['before', 'closeChannel(0)', "openChannel(1, 'files', {})"], ['after', "openChannel(1, 'files', {})", 'closeChannel(0)']]) {
  test(`a main channel closed ${name} another is opened still opens first, and then closes`, async () => {
    const page = await offering();
    page.js(first);
    page.js(second);
    await page.run(1_000);
    // the app needn't wait for that
    assert.ok(page.types(0).includes('closed'));
    const [main, ...others] = page.channels;
    assert.equal(main.readyState, 'connecting');
    assert.equal(others.length, 0);
    main.open();
    assert.deepEqual(page.channels.map((it) => it.label), ['main', 'files']);
    page.channels[1].open();
    await page.run(2_000);
    assert.equal(main.readyState, 'closed');
    assert.equal(page.channels[1].readyState, 'open');
  });
}

test('closing an only channel, or the connection, before it opens is quick', async () => {
  const page = await offering();
  page.js('closeChannel(0)');
  await page.run(50);
  assert.ok(page.types(0).includes('closed'));
  // which ends the connection
  page.js('shut()');
  await page.run(450);
  assert.ok(page.types(0).includes('shut'));
  assert.equal(page.channels[0].readyState, 'closed');
});

test("the main channel of this library's offer is known though another overtakes it", () => {
  const page = new Page();
  page.js("theirs = 'v=0\\r\\na=tiny-webrtc-main-is-first\\r\\n'; pc = new RTCPeerConnection()");
  const arrive = (id, label) => { page.context.arriving = page.channel(label, { id, readyState: 'open' }); page.js('arrive(arriving)'); };
  arrive(3, 'files');
  arrive(1, 'main');
  assert.deepEqual(page.posts.map((it) => [it.key, it.value.split('\n').at(-1)]), [[-1, 'files'], [0, 'main']]);
});

test("the main channel of another page's offer is the first to come", () => {
  const page = new Page();
  page.js("theirs = 'v=0\\r\\n'; pc = new RTCPeerConnection()");
  const arrive = (id, label) => { page.context.arriving = page.channel(label, { id, readyState: 'open' }); page.js('arrive(arriving)'); };
  arrive(11, 'main');
  arrive(1, 'files');
  assert.deepEqual(page.posts.map((it) => [it.key, it.value.split('\n').at(-1)]), [[0, 'main'], [-1, 'files']]);
});

/** Has the other side open a channel */
function arrive(page, id, label) {
  page.context.arriving = page.channel(label, { id, readyState: 'open' });
  page.js('arrive(arriving)');
}

/** What the app was told about the channels that arrived: what the page calls each, and its label */
const arrivals = (page) => page.posts.filter((it) => it.type === 'channel').map((it) => [it.key, it.value.split('\n').at(-1)]);

/** The first offer of this library's other side */
const OFFER = JSON.stringify(description() + 'a=tiny-webrtc-main-is-first\r\n');

for (const [agreed, first, second] of [[[0, 1], 2, 4], [[0, 1, 2, 3], 5, 7], [[1], 3, 5], [[1], 0, 2], [[2, 5], 1, 3]]) {
  test(`the main channel is known by its id ${first} next to ${agreed}, though another overtakes it`, async () => {
    const page = new Page();
    page.js(`answer({}, ${OFFER}, [${agreed.map((id, i) => `[${i + 1}, 'agreed', { negotiated: true, id: ${id} }]`)}])`);
    await page.run(20);
    arrive(page, second, 'files');
    arrive(page, first, 'main');
    assert.deepEqual(arrivals(page), [[-1, 'files'], [0, 'main']]);
  });
}

test('no channel that arrives is the main one if that has an id', async () => {
  const page = new Page();
  page.js(`answer({}, ${OFFER}, [[0, 'main', { negotiated: true, id: 0 }]])`);
  await page.run(20);
  arrive(page, 2, 'files');
  assert.deepEqual(arrivals(page), [[-1, 'files']]);
});

test('channels with an id are there before there is a description, and an offer tells their ids', async () => {
  const page = new Page();
  page.js("offer({}, 'main', {}, 'a=tiny-webrtc-ids:- 5\\r\\n', [[1, 'agreed', { negotiated: true, id: 5 }]])");
  assert.deepEqual(page.channels.map((it) => [it.label, it.id]), [['agreed', 5], ['main', null]]);
  assert.equal(page.js('pc.localDescription'), null);
  await page.run(20);
  assert.ok(page.posts.find((it) => it.type === 'sdp').value.endsWith('\r\na=tiny-webrtc-main-is-first\r\na=tiny-webrtc-ids:- 5\r\n'));
});

test('a connection fails if the web view refuses an id', async () => {
  const page = new Page();
  page.js("RTCPeerConnection.prototype.setLocalDescription = () => { throw new Error('it went on'); }");
  page.js("offer({}, 'main', {}, '', [[1, 'agreed', { get negotiated() { throw new Error('No such id'); } }]])");
  await page.run(20);
  assert.deepEqual(page.posts.map((it) => [it.type, it.value]), [['failed', 'Error: No such id']]);
});

for (const [side, start] of [['offering', "offer({}, 'main', {}, '', AGREED)"], ['answering', `answer({}, ${OFFER}, AGREED)`]]) {
  test(`a channel with an id that the ${side} side closes before it opens still opens, and then closes`, async () => {
    const page = new Page();
    page.js(start.replace('AGREED', "[[1, 'agreed', { negotiated: true, id: 5 }]]"));
    page.js('closeChannel(1)');
    await page.run(100);
    // the app needn't wait for that
    assert.deepEqual(page.types(1), ['closed']);
    const [agreed] = page.channels;
    assert.equal(agreed.readyState, 'connecting');
    agreed.open();
    await page.run(2_000);
    assert.equal(agreed.readyState, 'closed');
  });
}

test('closing the connection does not wait for a channel with an id that never opens', async () => {
  const page = new Page();
  page.js("offer({}, 'main', {}, '', [[1, 'agreed', { negotiated: true, id: 5 }]])");
  await page.run(20);
  page.js('closeChannel(1)');
  page.js('shut()');
  await page.run(500);
  assert.ok(page.types(0).includes('shut'));
});

test('a channel with an id closes though the other side never opened it', async () => {
  const page = await connected();
  page.js("use(pc.createDataChannel('agreed', { negotiated: true, id: 5 }), 1)");
  const agreed = page.channels[1];
  agreed.open();
  // WebRTC waits for the other side to close it too
  agreed.close = () => { agreed.readyState = 'closing'; };
  page.js('closeChannel(1)');
  // what was sent last may be on its way: old web views try again after 15 s
  await page.run(20_000);
  assert.ok(!page.types(1).includes('closed'));
  await page.run(7_000);
  assert.ok(page.types(1).includes('closed'));
});

for (const used of [true, false]) {
  test(`a connection ends ${used ? 'without' : 'with'} a goodbye if a channel ${used ? 'that was used' : 'nothing was sent in'} never closes`, async () => {
    const page = await connected();
    page.js("use(pc.createDataChannel('agreed', { negotiated: true, id: 5 }), 1)");
    const agreed = page.channels[1];
    agreed.open();
    agreed.close = () => { agreed.readyState = 'closing'; };
    let closed = 0;
    page.context.goodbye = () => { closed++; };
    page.js('pc.close = goodbye');
    if (used) page.send(1, 10);
    page.js('shut()');
    await page.run(30_000, { done: () => page.types(0).includes('shut') });
    assert.ok(page.types(0).includes('shut'));
    assert.equal(closed, used ? 0 : 1);
  });
}

for (const [late, used] of [[1.05, true], [1.05, false], [2, true], [2, false]]) {
  const name = `a page whose timers take ${late} times as long closes before the app ends it, though a channel${used ? ' that was used' : ''} never does`;
  test(name, async () => {
    const page = await connected({ late });
    page.js("use(pc.createDataChannel('agreed', { negotiated: true, id: 5 }), 1)");
    const agreed = page.channels[1];
    agreed.open();
    agreed.close = () => { agreed.readyState = 'closing'; };
    if (used) page.send(1, 10);
    await page.run(100);
    page.signs.push(page.now);
    page.js('shut()');
    await page.run(100_000, { done: () => page.types(0).includes('shut') || page.now - page.signs.at(-1) > 28_000 });
    assert.ok(page.types(0).includes('shut'));
  });
}

test('a channel with an id that closes while the link is down waits for it, as its last messages may still get there', async () => {
  const page = await connected();
  page.js("use(pc.createDataChannel('agreed', { negotiated: true, id: 5 }), 1)");
  const agreed = page.channels[1];
  agreed.open();
  agreed.close = () => { agreed.readyState = 'closing'; };
  page.js('closeChannel(1)');
  // a web view notices only after some seconds
  await page.run(6_000);
  page.js("pc.connectionState = 'disconnected'");
  await page.run(60_000);
  page.js("pc.connectionState = 'connected'");
  // WebRTC can wait 60 s before it tries again
  await page.run(62_000);
  assert.ok(!page.types(1).includes('closed'));
  // the other side closes it too
  agreed.onclose();
  await page.run(1_000);
  assert.deepEqual(page.types(1).filter((it) => it === 'closed'), ['closed']);
});

/** A page that answered, with a channel of the other side that's open; `sctp` is the state of this side's SCTP, or null in an old web view */
async function arrived(sctp, options) {
  const page = new Page(options);
  page.js(`answer({}, ${OFFER})`);
  await page.run(20);
  if (sctp) page.js(`pc.sctp = Object.assign(new EventTarget(), { state: '${sctp}' })`);
  arrive(page, 0, 'main');
  const [channel] = page.channels;
  channel.open();
  return { page, channel, connects: () => page.js("pc.sctp.state = 'connected'; pc.sctp.dispatchEvent(new Event('statechange'))") };
}

/** How the page said that its first channel closed, after `rest` more ms */
async function ending(page, rest = 0) {
  await page.run(rest + 20);
  return page.posts.filter((it) => it.key === 0 && ['closed', 'refused'].includes(it.type)).map((it) => it.type);
}

test('a channel that closes before this side is ready says that something may be lost', async () => {
  const { page, channel } = await arrived('connecting');
  channel.onclose();
  assert.deepEqual(await ending(page, 300), ['refused']);
  assert.match(page.posts.find((it) => it.type === 'refused').value, /may be lost/);
});

for (const says of [true, false]) {
  test(`it says so too if this side only gets ready while the channel closes${says ? '' : ', though the web view never says so'}`, async () => {
    const { page, channel, connects } = await arrived('connecting');
    await page.run(1_000);
    channel.readyState = 'closing';
    if (says) connects(); else page.js("pc.sctp.state = 'connected'");
    await page.run(1_000);
    channel.onclose();
    assert.deepEqual(await ending(page, 300), ['refused']);
  });
}

for (const says of [true, false]) {
  test(`it says so too if the connection for channels ends before this side is ready${says ? '' : ', though the web view never says so'}`, async () => {
    const { page, channel } = await arrived('connecting');
    page.js("pc.sctp.state = 'closed'");
    if (says) page.js("pc.sctp.dispatchEvent(new Event('statechange'))");
    await page.run(1_000);
    channel.onclose();
    assert.deepEqual(await ending(page, 300), ['refused']);
  });
}

for (const [what, sctp, happen] of [
  ['once this side is ready', 'connecting', ({ connects }) => connects()],
  // from OnStartCompleted() in Chromium's rtc_sctp_transport.cc
  ['once this side is ready, though the web view never says so', 'connecting', async ({ page }) => { page.js("pc.sctp.state = 'connected'"); await page.run(1_000); }],
  ['once a message came', 'connecting', ({ channel }) => channel.onmessage({ data: 'hi' })],
  ['if this side was ready before it', 'connected', () => {}],
  ['if the web view does not tell', null, () => {}],
  ['if this side closes it', 'connecting', ({ page }) => { page.js('closeChannel(0)'); }],
]) {
  test(`a channel closes without a failure ${what}`, async () => {
    const it = await arrived(sctp);
    await happen(it);
    if (what !== 'if this side closes it') it.channel.onclose();
    assert.deepEqual(await ending(it.page, 1_000), ['closed']);
  });
}

/** What the app is told of the first channel but for the opening, one after another */
const course0 = (page) => page.posts.filter((it) => it.key === 0 && ['text', 'closing', 'closed', 'refused'].includes(it.type)).map((it) => `${it.type} ${it.value}`.trim());

for (const chrome of [80, 124, 143, NaN]) {
  test(`messages that come after the end of a channel still arrive, in Chrome ${chrome}`, async () => {
    const { page, channel } = await arrived('connected', { chrome });
    channel.onmessage({ data: 'in time' });
    channel.readyState = 'closed';
    channel.onclose();
    assert.deepEqual(course0(page), ['text in time', 'closing']);
    // each has the same time again
    for (const data of ['late', 'later']) {
      await page.run(290);
      channel.onmessage({ data });
    }
    await page.run(290);
    assert.deepEqual(course0(page), ['text in time', 'closing', 'text late', 'text later']);
    await page.run(330);
    assert.deepEqual(course0(page), ['text in time', 'closing', 'text late', 'text later', 'closed']);
  });
}

for (const chrome of [74, 124]) {
  test(`messages that come before the channel says it is open wait for that, in Chrome ${chrome}`, async () => {
    const page = new Page({ chrome });
    page.js(`answer({}, ${OFFER})`);
    await page.run(20);
    arrive(page, 0, 'main');
    const [channel] = page.channels;
    const told = () => page.posts.filter((it) => it.key === 0 && ['open', 'text', 'bytes', 'closed'].includes(it.type)).map((it) => (it.type === 'open' ? 'open' : `${it.type} ${it.value}`.trim()));
    channel.onmessage({ data: 'first' });
    channel.onmessage({ data: new Uint8Array([1, 2]).buffer });
    assert.deepEqual(told(), []);
    channel.open();
    channel.onmessage({ data: 'then' });
    assert.deepEqual(told(), ['open', 'text first', 'bytes AQI=', 'text then']);
  });

  test(`they arrive too if it closes without ever saying so, in Chrome ${chrome}`, async () => {
    const page = new Page({ chrome });
    page.js(`answer({}, ${OFFER})`);
    await page.run(20);
    arrive(page, 0, 'main');
    const [channel] = page.channels;
    channel.onmessage({ data: 'only' });
    channel.onclose();
    await page.run(1_000);
    assert.deepEqual(page.posts.filter((it) => it.key === 0 && ['text', 'closed', 'refused'].includes(it.type)).map((it) => it.type), ['text', 'closed']);
  });
}

test('a channel ends at once in Chrome 69 and 74, as before, and in those that hand over the messages first', async () => {
  for (const chrome of [69, 74, 144, 159]) {
    const { page, channel } = await arrived('connected', { chrome });
    channel.onclose();
    assert.deepEqual(course0(page), ['closed']);
  }
});

test('a message that comes after the end tells that this side was ready', async () => {
  const { page, channel } = await arrived('connecting');
  channel.onclose();
  // the app isn't told yet, as this may still be a failure
  assert.deepEqual(course0(page), []);
  channel.onmessage({ data: 'late' });
  assert.deepEqual(await ending(page, 700), ['closed']);
  assert.deepEqual(course0(page), ['text late', 'closed']);
});

/** Ends the first channel as WebRTC does when the other side ends the connection: both events come at once, and Chrome 91 and later say why */
function abort(page, channel, says = true) {
  channel.readyState = 'closing';
  channel.onclosing();
  if (says) channel.onerror({});
  page.js("pc.sctp.state = 'closed'");
  channel.readyState = 'closed';
  channel.onclose();
}

/** The `failure` that the first channel got, or null if it closed without one */
const failureOf = (page) => page.posts.find((it) => it.key === 0 && it.type === 'refused')?.value ?? null;

for (const chrome of [91, 124, 159, NaN]) {
  for (const says of [true, false]) {
    test(`a connection that ends before its channel is closed says that something may be lost, in Chrome ${chrome}${says ? '' : ' without an error'}`, async () => {
      const { page, channel } = await arrived('connected', { chrome });
      channel.onmessage({ data: 'first' });
      abort(page, channel, says);
      // old ones can hand it over after the end
      if (chrome < 144) channel.onmessage({ data: 'late' });
      await page.run(1_000);
      assert.match(failureOf(page), /ended before it closed this channel; .* may be lost/);
      assert.deepEqual(course0(page).map((it) => it.split(' ')[0]), ['text', ...(chrome < 144 ? ['text'] : []), 'refused']);
    });
  }
}

test("a channel that was closing for a while closes without a failure, though the connection ends before the other side's last answer", async () => {
  const { page, channel } = await arrived('connected');
  channel.readyState = 'closing';
  channel.onclosing();
  await page.run(300);
  channel.onerror({});
  page.js("pc.sctp.state = 'closed'");
  channel.readyState = 'closed';
  channel.onclose();
  assert.deepEqual(await ending(page, 1_000), ['closed']);
});

test('a page that was busy while the other side closed a channel says nothing of a loss', async () => {
  const { page, channel } = await arrived('connected');
  channel.readyState = 'closed';
  channel.onclosing();
  channel.onclose();
  await page.run(100);
  page.js("pc.sctp.state = 'closed'");
  assert.deepEqual(await ending(page, 1_000), ['closed']);
});

test("a channel that closed properly has no failure in an app in the background either, though the connection ends before the other side's last answer", async () => {
  const { page, channel } = await arrived('connected', { tick: 1_000 });
  await page.run(1_000);
  channel.readyState = 'closing';
  channel.onclosing();
  await page.run(300);
  channel.onerror({});
  page.js("pc.sctp.state = 'closed'");
  channel.readyState = 'closed';
  channel.onclose();
  assert.deepEqual(await ending(page, 4_000), ['closed']);
});

for (const tick of [1, 1_000]) {
  test(`a channel says that something may be lost before the app hears that the connection is over, with a timer every ${tick} ms`, async () => {
    const { page, channel } = await arrived('connected', { tick });
    // so that the timers of the two are due in different seconds
    await page.run(1_570 - page.now % 1_000);
    link(page, 'closed');
    await page.run(150);
    abort(page, channel);
    await page.run(5_000);
    const said = page.posts.filter((it) => it.type === 'refused' || (it.type === 'link' && it.value === 'closed')).map((it) => it.type);
    assert.deepEqual(said, ['refused', 'link']);
  });
}

test('a channel closes in time in an app in the background, whose timers run once a second', async () => {
  const page = await connected({ rate: 1_000_000, tick: 1_000 });
  page.send(0, 10);
  const start = page.now;
  page.js('closeChannel(0)');
  await page.run(60_000, { done: () => page.channels[0].closedAt });
  assert.ok(page.channels[0].closedAt - start < 7_000, `It took ${page.channels[0].closedAt - start} ms`);
});

test('a channel that closes does not take the time that the system stopped the app for silence', async () => {
  const page = await connected({ rate: 1_000_000 });
  for (let i = 0; i < 30; i++) page.send(0, 50_000);
  page.js('closeChannel(0)');
  page.rate = 0;
  await page.run(1_000);
  // nothing runs meanwhile, and nothing goes out
  page.now += 60_000;
  await page.run(1_000);
  page.rate = 1_000_000;
  await page.run(60_000, { done: () => page.channels[0].closedAt });
  assert.equal(page.channels[0].lost, 0);
});

for (const [who, sdp] of [['a browser', "theirs.replace(/a=tiny-webrtc.*\\r\\n/g, '')"], ['nobody known', "''"]]) {
  test(`a connection that ${who} ends without closing its channels has no failure, as they may do that`, async () => {
    const { page, channel } = await arrived('connected');
    page.js(`theirs = ${sdp}`);
    abort(page, channel);
    assert.deepEqual(await ending(page, 1_000), ['closed']);
  });
}

test('a web view that does not say when a channel is closing has no failure either', async () => {
  const page = new Page({ chrome: 74 });
  page.js(`answer({}, ${OFFER})`);
  await page.run(20);
  page.js("pc.sctp = Object.assign(new EventTarget(), { state: 'connected' })");
  const channel = page.channel('main', { id: 0, readyState: 'connecting' });
  delete channel.onclosing;
  page.context.arrives = channel;
  page.js('pc.ondatachannel({ channel: arrives })');
  channel.open();
  page.js("pc.sctp.state = 'closed'");
  channel.readyState = 'closed';
  channel.onclose();
  assert.deepEqual(await ending(page, 1_000), ['closed']);
});

for (const [chrome, bytes] of [[74, 6_000], [109, 6_000], [109, 1_200], [133, 6_000], [133, 1_200], [159, 1_200]]) {
  test(`a closed connection goes on for as long as something gets through, at ${bytes} bytes a second in Chrome ${chrome}`, async () => {
    const page = await connected({ rate: bytes, chrome });
    const count = Math.ceil(bytes * 75 / 1_200);
    // web views that send the rest by themselves close the channel at once, and say so once all of it is out
    if (chrome < 80 || chrome >= 125) {
      const [main] = page.channels;
      main.close = () => {
        main.lost = 0;
        main.readyState = 'closing';
        const check = () => { if (total(main.inside) + total(main.outside) > 0) return page.timers.push({ at: page.now + 50, block: check }); main.closedAt = page.now; main.readyState = 'closed'; main.onclose(); };
        check();
      };
    }
    for (let i = 0; i < count; i++) page.send(0, 1_200);
    const start = page.now;
    page.js('shut()');
    await page.run(300_000, { done: () => page.types(0).includes('shut') });
    assert.ok(page.types(0).includes('shut') && !page.types(0).includes('gaveUp'));
    assert.equal(total(page.channels[0].inside) + total(page.channels[0].outside) + page.channels[0].lost, 0);
    assert.ok(page.now - start > 60_000, `It only took ${page.now - start} ms`);
    // the app would end the page after 30 s without a sign
    const signs = [start, ...page.signs.filter((it) => it > start), page.now];
    assert.ok(signs.every((it, i) => i === 0 || it - signs[i - 1] < 26_000), signs.join());
  });
}

for (const [what, waits] of [['ever more seldom', [1_000, 2_000, 4_000, 8_000, 16_000, 32_000]], ['every 3 s', [1_000, 2_000, 3_000]]]) {
  test(`a closed connection is given up in time if only the small packets of WebRTC get through, next to one that's sent again ${what}`, async () => {
    const page = await connected({ rate: 1_000_000, chrome: 74 });
    for (let i = 0; i < 30; i++) page.send(0, 50_000);
    await page.run(200);
    page.rate = 0;
    const [main] = page.channels;
    main.close = () => { main.readyState = 'closing'; };
    page.js('shut()');
    const start = page.now;
    for (let i = 0; i < 100 && !page.types(0).includes('shut'); i++) {
      await page.run(waits[Math.min(i, waits.length - 1)], { done: () => page.types(0).includes('shut') });
      page.sent += 1_200 + 93;
      page.received += 93;
    }
    assert.deepEqual(page.types(0).filter((it) => it === 'gaveUp' || it === 'shut'), ['gaveUp', 'shut']);
    assert.ok(page.now - start < 110_000, `It took ${page.now - start} ms`);
  });
}

for (const chrome of [74, 109, 124, 133, 159]) {
  for (const [longest, count] of [[3_000, 120], [8_000, 120], [16_000, 90]]) {
    test(`a closed connection isn't given up for the gaps after lost packets, up to ${longest} ms in Chrome ${chrome}`, async () => {
      const page = await connected({ rate: 3_000, chrome });
      for (let i = 0; i < count; i++) page.send(0, 1_200);
      const [main] = page.channels;
      if (chrome < 80 || chrome >= 125) {
        main.close = () => {
          main.lost = 0;
          main.readyState = 'closing';
          const check = () => { if (total(main.inside) + total(main.outside) > 0) return page.timers.push({ at: page.now + 50, block: check }); main.closedAt = page.now; main.readyState = 'closed'; main.onclose(); };
          check();
        };
      }
      const start = page.now, done = () => page.types(0).includes('shut');
      page.js('shut()');
      // Some seconds of sending, and then a packet that gets lost again and again, each time for twice as long. After a minute of that, it counts as a line that
      // lets nothing through.
      const left = () => total(main.inside) + total(main.outside);
      let gaps = 0;
      while (left() > 0 && !done()) {
        await page.run(4_000, { done });
        if (left() === 0) break;
        gaps++;
        page.rate = 0;
        for (let wait = 1_000; wait <= longest && !done(); wait = wait === longest ? Infinity : Math.min(2 * wait, longest)) { await page.run(wait, { done }); page.sent += 1_200; }
        page.rate = 3_000;
      }
      await page.run(100_000, { done });
      assert.ok(!page.types(0).includes('gaveUp'), `Given up after ${page.now - start} ms, last sign after ${page.signs[page.signs.length - 1] - start}, left ${total(main.inside)} and ${total(main.outside)}, closed ${main.closedAt}`);
      assert.ok(done() && gaps > 1, `${gaps} gaps`);
      assert.equal(left() + main.lost, 0);
      const signs = [start, ...page.signs.filter((it) => it > start), page.now];
      assert.ok(signs.every((it, i) => i === 0 || it - signs[i - 1] < 29_000), signs.map((it, i) => it - (signs[i - 1] || it)).filter((it) => it >= 29_000).join());
    });
  }
}

test('a closed connection has more than 10 minutes if much gets through', async () => {
  const page = await connected({ rate: 12_000 });
  for (let i = 0; i < 160; i++) page.send(0, 50_000);
  const start = page.now;
  page.js('shut()');
  await page.run(900_000, { done: () => page.types(0).includes('shut') });
  assert.ok(page.now - start > 650_000 && page.types(0).includes('shut'), `It took ${page.now - start} ms`);
  assert.ok(!page.types(0).includes('gaveUp'));
  assert.equal(page.channels[0].lost, 0);
});

test('a closed connection is given up after 10 minutes if little gets through', async () => {
  const page = await connected({ rate: 2_000 });
  for (let i = 0; i < 4_000; i++) page.send(0, 1_200);
  const start = page.now;
  page.js('shut()');
  await page.run(900_000, { done: () => page.types(0).includes('shut') });
  const took = page.now - start;
  assert.ok(took > 600_000 && took < 640_000, `It took ${took} ms`);
  assert.equal(page.types(0).filter((it) => it === 'gaveUp').length, 1);
});

for (const waits of [[1_000, 2_000, 4_000, 8_000], [1_000, 2_000, 4_000, 8_000, 16_000, 32_000]]) {
  for (const size of [1_200, 100]) {
    test(`a channel waits longer after each packet of ${size} bytes that gets lost, up to ${waits.at(-1)} ms`, async () => {
      const page = await connected({ rate: 1_000_000 });
      for (let i = 0; i < 30; i++) page.send(0, 50_000);
      await page.run(200);
      page.js('shut()');
      page.rate = 0;
      for (const wait of waits) { await page.run(wait); page.sent += size; }
      page.rate = 1_000_000;
      await page.run(100_000, { done: () => page.types(0).includes('shut') });
      assert.equal(page.channels[0].lost, 0);
      assert.ok(!page.types(0).includes('gaveUp'));
    });
  }
}

test('once much goes out again, a channel that closes waits no longer than ever', async () => {
  const page = await connected({ rate: 1_000_000 });
  for (let i = 0; i < 30; i++) page.send(0, 50_000);
  await stall(page, [400, 1_000, 2_000, 4_000]);
  await page.run(20_000);
  page.send(0, 10);
  const start = page.now;
  page.js('closeChannel(0)');
  await page.run(60_000, { done: () => page.channels[0].closedAt });
  assert.ok(page.channels[0].closedAt - start < 4_500, `It took ${page.channels[0].closedAt - start} ms`);
});

test('closing the connection while the last messages may still come waits no longer than for them', async () => {
  const { page, channel } = await arrived('connected');
  channel.onclose();
  await page.run(100);
  page.js('shut()');
  await page.run(150);
  assert.ok(!page.posts.some((it) => it.type === 'shut'));
  await page.run(100);
  assert.deepEqual(page.posts.slice(-2).map((it) => it.type), ['closed', 'shut']);
});

test('nothing follows a message the app has no memory for but the failure', async () => {
  const page = await connected();
  const other = page.open(1, 'other');
  const [main] = page.channels;
  main.onmessage({ data: 'one' });
  page.memory = false;
  main.onmessage({ data: 'two' });
  page.memory = true;
  main.onmessage({ data: 'three' });
  other.onmessage({ data: 'three' });
  main.close();
  await page.run(500);
  const posts = page.posts.map((it) => it.type);
  assert.deepEqual(posts.slice(posts.indexOf('text'), posts.indexOf('failed') + 1), ['text', 'failed']);
});

test('an empty message is waited for', async () => {
  const page = await connected({ chrome: 125 });
  page.open(1, 'other');
  await page.run(2_000);
  page.send(1, 0);
  page.js('closeChannel(1)');
  await page.run(200);
  assert.equal(page.channels[1].readyState, 'open');
  await page.run(500);
  assert.equal(page.channels[1].readyState, 'closed');
});

test('a channel with a message closes only once the other side is most likely ready for it', async () => {
  const page = await connected({ chrome: 125 });
  // however long the connection has been there
  await page.run(5_000);
  page.open(1, 'used');
  page.open(2, 'unused');
  await page.run(500);
  page.send(1, 3);
  page.js('closeChannel(1); closeChannel(2)');
  await page.run(900);
  assert.deepEqual(page.channels.map((it) => it.readyState), ['open', 'open', 'closed']);
  await page.run(200);
  assert.equal(page.channels[1].readyState, 'closed');
});

/** Has the page keep what it adds in `given`, and refuse candidates that are `bad` or empty */
function takeCandidates(page) {
  page.context.given = [];
  page.js("pc.addIceCandidate = (it) => { given.push(it.candidate); return it.candidate === 'bad' || !it.candidate ? Promise.reject('no') : Promise.resolve(); }");
  return page;
}

/** What became of each candidate, by its number */
const added = (page) => page.posts.filter((it) => it.type === 'added').map((it) => it.value).sort();

/** Runs a step in the page, and returns its posts */
async function step(page, name, number, sdp) {
  page.js(`${name}(${number}${sdp === undefined ? '' : `, ${JSON.stringify(sdp)}`})`);
  await page.run(50);
  return page.posts.filter((it) => it.key === number && ['sdp', 'described', 'undone', 'accepted', 'rejected'].includes(it.type));
}

/** The SDP a step made */
const sdpOf = (posts) => posts.filter((it) => it.type === 'sdp').at(-1).value;

test('offers and answers of a web view that tears large messages ask for none', async () => {
  const size = (posts) => /^a=max-message-size:(.*)\r$/m.exec(sdpOf(posts))[1];
  for (const [chrome, wants] of [[69, '65536'], [91, '65536'], [99, '65536'], [100, '262144'], [124, '262144']]) {
    for (const start of ["offer({}, 'main', {})", `answer({}, ${JSON.stringify(description())})`]) {
      const page = new Page({ chrome });
      for (const name of ['createOffer', 'createAnswer']) {
        const make = page.context.RTCPeerConnection.prototype[name];
        page.context.RTCPeerConnection.prototype[name] = async function (options) { const it = await make.call(this, options); return { ...it, sdp: `${it.sdp}a=max-message-size:262144\r\n` }; };
      }
      page.js(start);
      await page.run(50);
      assert.equal(size(page.posts), wants, `${start.slice(0, 6)} in Chrome ${chrome}`);
      // it's the other side's size that limits what this one sends
      assert.ok(page.js('pc.localDescription.sdp').includes('a=max-message-size:262144'));
    }
  }
});

/** What a step came to, or why it was refused */
const outcome = (posts) => (posts.at(-1).type === 'rejected' ? posts.at(-1).value : posts.at(-1).type);

/** A page with a link, that made the first offer or answered it; `patience` is in s */
async function linked({ offers, patience = 0, onlyIce = false }) {
  const page = new Page({ onlyIce });
  page.js(`patience = ${patience}`);
  if (offers) {
    page.js("offer({}, 'main', {})");
    await page.run(20);
    assert.equal(outcome(await step(page, 'accept', 1, description({ setup: 'active' }))), 'accepted');
  } else {
    page.js(`answer({}, ${JSON.stringify(description())})`);
    await page.run(20);
  }
  link(page, 'connected');
  return page;
}

/** Has WebRTC say that the link is in this state */
const link = (page, state) => {
  const ice = { connecting: 'checking', connected: 'completed' }[state] ?? state;
  page.js(`pc.iceConnectionState = '${ice}'; if (pc.oniceconnectionstatechange) pc.oniceconnectionstatechange()`);
  if (!page.onlyIce) page.js(`pc.connectionState = '${state}'; pc.onconnectionstatechange()`);
};

/** When the page asked for an offer, in s after `start` */
const asked = (page, start = 0) => page.asks.filter((at) => at >= start).map((at) => Math.round((at - start) / 1000));

test("candidates wait for the other side's description, whatever comes before it", async () => {
  const page = takeCandidates(await offering());
  page.js("addCandidate(1, { candidate: 'a', sdpMid: '0' })");
  assert.equal(outcome(await step(page, 'accept', 1, 'bad')), 'Error: Not an SDP');
  page.js("addCandidate(2, { candidate: 'bad', sdpMid: '0' })");
  page.js(`accept(2, ${JSON.stringify(description())})`);
  // while the description is on its way in
  page.js("addCandidate(3, { candidate: 'b', sdpMid: '0' })");
  assert.equal(page.context.given.length, 0);
  await page.run(50);
  page.js("addCandidate(4, { candidate: 'c', sdpMid: '0', usernameFragment: 'them0' })");
  await page.run(50);
  assert.deepEqual([...page.context.given], ['a', 'bad', 'b', 'c']);
  assert.deepEqual(added(page), ['1\n', '2\nno', '3\n', '4\n']);
});

test('a candidate waits for the description it belongs to, and one of an earlier description is refused', async () => {
  const page = takeCandidates(await linked({ offers: false }));
  page.js("addCandidate(1, { candidate: 'new', usernameFragment: 'them1' })");
  page.js("addCandidate(2, { candidate: 'old', usernameFragment: 'them0' })");
  // web pages may leave it out, but Chrome has it in the text too
  page.js("addCandidate(3, { candidate: 'new typ host ufrag them1 network-id 1' })");
  page.js("addCandidate(4, { candidate: '', usernameFragment: 'them1' })");
  await page.run(50);
  assert.deepEqual([...page.context.given], ['old']);
  assert.equal(outcome(await step(page, 'answerAgain', 1, description({ version: 3, restarts: 1 }))), 'described');
  page.js("addCandidate(5, { candidate: 'late', usernameFragment: 'them0' })");
  page.js("addCandidate(6, { candidate: '', usernameFragment: 'them0' })");
  page.js("addCandidate(7, { candidate: 'any' })");
  await page.run(50);
  assert.deepEqual([...page.context.given], ['old', 'new', 'new typ host ufrag them1 network-id 1', '', 'any']);
  const late = '5\nIt belongs to an earlier description, or to one that was refused';
  assert.deepEqual(added(page), ['1\n', '2\n', '3\n', '4\n', late, '6\n', '7\n']);
});

test('candidates of an offer that is refused are too, before and after it', async () => {
  const page = takeCandidates(await linked({ offers: true }));
  await step(page, 'offerAgain', 2);
  page.js("addCandidate(1, { candidate: 'before', usernameFragment: 'them1' })");
  assert.match(outcome(await step(page, 'answerAgain', 3, description({ version: 3, restarts: 1 }))), /that one counts/);
  page.js("addCandidate(2, { candidate: 'after', usernameFragment: 'them1' })");
  page.js("addCandidate(3, { candidate: 'current', usernameFragment: 'them0' })");
  await page.run(50);
  assert.deepEqual([...page.context.given], ['current']);
  // the answer could still have them
  assert.deepEqual(added(page), ['3\n']);
  assert.equal(outcome(await step(page, 'accept', 4, description({ version: 4 }))), 'accepted');
  await page.run(50);
  assert.deepEqual([...page.context.given], ['current']);
  assert.deepEqual(added(page).map((it) => it.slice(0, 4)), ['1\nIt', '2\nIt', '3\n']);
});

test('candidates that overtake the answer count, though they belong to an offer that was refused', async () => {
  const page = takeCandidates(await linked({ offers: true }));
  await step(page, 'offerAgain', 2);
  assert.match(outcome(await step(page, 'answerAgain', 3, description({ version: 3, restarts: 1 }))), /that one counts/);
  // the other side answered its own offer with this side's last description, so that offer's fragment is the one it has now
  page.js("addCandidate(1, { candidate: 'first', usernameFragment: 'them1' })");
  await page.run(50);
  assert.equal(outcome(await step(page, 'accept', 4, description({ version: 4, restarts: 1 }))), 'accepted');
  await page.run(50);
  assert.deepEqual([...page.context.given], ['first']);
  assert.deepEqual(added(page), ['1\n']);
});

test('an offer goes out again as it is until it is answered, and the next is a new one', async () => {
  const page = await linked({ offers: true });
  const first = sdpOf(await step(page, 'offerAgain', 2));
  assert.equal(sdpOf(await step(page, 'offerAgain', 3)), first);
  const answers = `a=tiny-webrtc-answers:${/^o=- (\S+ \S+)/m.exec(first)[1]}\r\n`;
  assert.equal(outcome(await step(page, 'accept', 4, description({ version: 3 }) + answers)), 'accepted');
  assert.notEqual(sdpOf(await step(page, 'offerAgain', 5)), first);
  // an answer that came twice
  assert.equal(outcome(await step(page, 'accept', 6, description({ version: 3 }) + answers)), 'It answers another offer');
  assert.equal(outcome(await step(page, 'accept', 7, description({ version: 4 }))), 'accepted');
  assert.equal(outcome(await step(page, 'accept', 8, description({ version: 5 }))), 'There is no offer it could answer');
});

test('a step that still looks for candidates is told when there is another description', async () => {
  const page = await linked({ offers: true });
  await step(page, 'offerAgain', 2);
  await step(page, 'offerAgain', 3);
  await step(page, 'accept', 4, description({ version: 3 }));
  await step(page, 'offerAgain', 5);
  const undone = page.posts.filter((it) => it.type === 'undone').map((it) => it.key);
  assert.deepEqual(undone.filter((it) => it > 0), [2, 3]);
});

test('an answer says which offer it is for', async () => {
  const page = await linked({ offers: false });
  const answer = sdpOf(await step(page, 'answerAgain', 1, description({ version: 7 })));
  assert.match(answer, /^a=tiny-webrtc-answers:them 7\r$/m);
});

test('an offer that comes while the first one is still being answered waits for that, as the app may have given up on it', async () => {
  const page = new Page();
  // what encryption does until its worker has the lines
  page.js('var go; extras.answering.push(() => (go ? null : new Promise((done) => { go = done; })))');
  page.js(`answer({}, ${JSON.stringify(description({ version: 2 }))})`);
  await page.run(20);
  const seen = page.js('pc.remoteDescription.sdp');
  assert.deepEqual(await step(page, 'answerAgain', 1, description({ version: 3 })), []);
  assert.equal(page.js('pc.remoteDescription.sdp'), seen);
  assert.equal(page.js('theirs'), seen);
  page.js('go()');
  await page.run(50);
  const answers = page.posts.filter((it) => it.type === 'sdp').map((it) => /^a=tiny-webrtc-answers:them (\d)/m.exec(it.value)[1]);
  assert.deepEqual([...new Set(answers)], ['2', '3']);
  assert.equal(page.js('pc.signalingState'), 'stable');
  assert.deepEqual(page.posts.filter((it) => ['failed', 'rejected'].includes(it.type)), []);
});

test('what is out of date or of another connection is refused, and changes nothing', async () => {
  const page = await linked({ offers: false });
  assert.equal(outcome(await step(page, 'answerAgain', 1, description({ version: 5 }))), 'described');
  assert.equal(outcome(await step(page, 'answerAgain', 2, description({ version: 4, restarts: 1 }))), 'It was made before the last one');
  assert.equal(outcome(await step(page, 'answerAgain', 3, description({ id: 'other', version: 9 }))), 'It belongs to another connection');
  assert.equal(outcome(await step(page, 'answerAgain', 4, 'bad')), 'Error: Not an SDP');
  // some start a session with each description, or never count
  assert.equal(outcome(await step(page, 'answerAgain', 5, description({ id: 'other', version: 0, print: 'them' }))), 'described');
  assert.equal(outcome(await step(page, 'answerAgain', 6, description({ id: 'other', version: 0, print: 'them' }))), 'described');
  assert.equal(page.js('pc.signalingState'), 'stable');
});

// from WebRTC's "ReOfferWithStoppedBundleTaggedTransceiver" (pc/peer_connection_integrationtest.cc), whose license is in loopback/licenses/
test('an answer waits for new candidates when the line that all share their way with has ended', async () => {
  const candidate = 'a=candidate:1 1 udp 1 192.0.2.1 9 typ host';
  const sdp = (group, first, second) => ['v=0', 'o=- us 2 IN IP4 127.0.0.1', `a=group:BUNDLE ${group}`, `m=audio ${group === '1' ? 0 : 9} X 0`, 'a=ice-ufrag:us0', 'a=mid:0', ...first,
    'm=video 9 X 0', 'a=ice-ufrag:us0', 'a=mid:1', ...second, ''].join('\r\n');
  const page = await linked({ offers: false });
  const say = (text) => { page.context.next = text; page.js('pc.localDescription = { type: "answer", sdp: next }; pc.iceGatheringState = "complete"; describe()'); };
  const gathered = (key) => page.types(key).includes('gathered');
  page.js('current = [7]');
  // the usual case, with all of them in the first line
  say(sdp('0 1', [candidate], []));
  page.js('pc.onicegatheringstatechange()');
  assert.equal(gathered(7), true);
  page.js('current = [8]');
  say(sdp('1', [candidate], []));
  assert.equal(gathered(8), false);
  say(sdp('1', [candidate], [candidate]));
  assert.equal(gathered(8), true);
});

test('an answer that keeps its candidates is not one to an offer for new ones', async () => {
  const page = await linked({ offers: true });
  page.js('restartIce()');
  await step(page, 'offerAgain', 2);
  assert.equal(outcome(await step(page, 'accept', 3, description({ version: 3 }))), 'It answers an earlier offer');
  assert.equal(outcome(await step(page, 'accept', 4, description({ version: 4, restarts: 1 }))), 'accepted');
});

test('an offer that WebRTC finds bad halfway leaves the connection as it was, and the next good one is answered', async () => {
  const bad = (options) => description(options).replace(/^(a=ice-ufrag:.*?)(\r?)$/m, '$1!$2');
  for (const own of [false, true]) {
    const page = takeCandidates(await linked({ offers: false }));
    if (own) await step(page, 'offerAgain', 1);
    const before = page.js('[pc.signalingState, theirs, restart].join()');
    page.js("addCandidate(1, { candidate: 'early', usernameFragment: 'them1!' })");
    assert.equal(outcome(await step(page, 'answerAgain', 2, bad({ version: 3, restarts: 1 }))), 'Error: Invalid ICE parameters');
    assert.equal(page.js('[pc.signalingState, theirs, restart].join()'), before);
    // while this side's own offer waits, its answer could still have them
    const refused = '1\nIt belongs to an earlier description, or to one that was refused';
    assert.deepEqual(added(page), own ? [] : [refused]);
    assert.equal(outcome(await step(page, 'answerAgain', 3, description({ version: 4, restarts: 1 }))), 'described');
    page.js("addCandidate(2, { candidate: 'good', usernameFragment: 'them1' })");
    await page.run(50);
    assert.deepEqual([...page.context.given], ['good']);
    assert.deepEqual(added(page), [refused, '2\n']);
  }
});

test('an answer that WebRTC finds bad halfway leaves the offer as it was, and the next good one is taken', async () => {
  const bad = (options) => description(options).replace(/^(a=ice-ufrag:.*?)(\r?)$/m, '$1!$2');
  for (const first of [true, false]) {
    const page = takeCandidates(first ? await offering() : await linked({ offers: true }));
    page.js('restartIce()');
    if (!first) await step(page, 'offerAgain', 1);
    const before = page.js('[pc.signalingState, theirs, JSON.stringify(asked)].join()');
    page.js("addCandidate(1, { candidate: 'early', usernameFragment: 'them1!' })");
    assert.equal(outcome(await step(page, 'accept', 2, bad({ version: 3, restarts: 1, setup: 'active' }))), 'Error: Invalid ICE parameters');
    assert.equal(page.js('[pc.signalingState, theirs, JSON.stringify(asked)].join()'), before);
    assert.equal(outcome(await step(page, 'accept', 3, description({ version: 3, restarts: 1, setup: 'active' }))), 'accepted');
    page.js("addCandidate(2, { candidate: 'good', usernameFragment: 'them1' })");
    await page.run(50);
    assert.deepEqual([...page.context.given], ['good']);
    assert.deepEqual(added(page), ['1\nIt belongs to an earlier description, or to one that was refused', '2\n']);
  }
});

test('a later description that changes who starts the encryption is refused before WebRTC sees it, and the next good one is taken', async () => {
  const wrong = 'It changes which side starts the encryption';
  for (const offers of [true, false]) {
    // the other side answered that it starts, or left it to this side, which does
    const page = await linked({ offers });
    const [its, other] = offers ? ['active', 'passive'] : ['passive', 'active'];
    page.js('var gotten = 0, set = RTCPeerConnection.prototype.set; RTCPeerConnection.prototype.set = function (...all) { gotten++; return set.apply(this, all); }');
    assert.equal(outcome(await step(page, 'answerAgain', 2, description({ version: 3, setup: other }))), wrong);
    assert.equal(page.context.gotten, 0);
    assert.equal(outcome(await step(page, 'answerAgain', 3, description({ version: 4, setup: its }))), 'described');
    await step(page, 'offerAgain', 4);
    assert.equal(outcome(await step(page, 'accept', 5, description({ version: 5, setup: other }))), wrong);
    assert.equal(outcome(await step(page, 'accept', 6, description({ version: 6, setup: its }))), 'accepted');
    // most leave it open in an offer, and a line that ended says nothing
    assert.equal(outcome(await step(page, 'answerAgain', 7, description({ version: 7 }))), 'described');
    await step(page, 'offerAgain', 8);
    assert.equal(outcome(await step(page, 'accept', 9, description({ version: 8, setup: other }))), wrong);
    const ended = description({ version: 9 }).replace('a=setup:actpass', '') + `m=audio 0 X 0\r\na=mid:9\r\na=setup:${other}\r\n`;
    assert.equal(outcome(await step(page, 'accept', 10, ended)), 'accepted');
  }
});

test('a page makes few connections, however often there is a new offer, and needs none for a good one', async () => {
  const page = await linked({ offers: true });
  for (let i = 0; i < 300; i++) {
    await step(page, 'offerAgain', 3 * i + 2);
    assert.equal(outcome(await step(page, 'accept', 3 * i + 3, description({ version: 2 * i + 3, setup: 'active' }))), 'accepted');
    assert.equal(outcome(await step(page, 'answerAgain', 3 * i + 4, description({ version: 2 * i + 4 }))), 'described');
  }
  assert.equal(page.made, 2);
  // a bad one takes the place of that for trying, and so does what comes after it
  page.most = page.made + 1;
  const bad = description({ version: 700, restarts: 1 }).replace(/^(a=ice-ufrag:.*?)(\r?)$/m, '$1!$2');
  assert.equal(outcome(await step(page, 'answerAgain', 1_000, bad)), 'Error: Invalid ICE parameters');
  assert.equal(outcome(await step(page, 'answerAgain', 1_001, description({ version: 701 }))), 'described');
  assert.equal(page.made, page.most + 1);
});

test('when both sides offer, the one that offered first goes on, and the other takes its own back', async () => {
  const first = await linked({ offers: true });
  const page = await linked({ offers: false });
  await step(first, 'offerAgain', 2);
  const answer = first.js('pc.localDescription.sdp');
  assert.equal(outcome(await step(first, 'answerAgain', 3, description({ version: 3 }))), 'This side made an offer too, and that one counts');
  assert.equal(first.js('pc.localDescription.sdp'), answer);

  page.js('restartIce()');
  const own = await step(page, 'offerAgain', 1);
  assert.equal(ufrag(sdpOf(own)), 'us1');
  // a bad one leaves this side's as it was
  assert.equal(outcome(await step(page, 'answerAgain', 2, 'bad')), 'Error: Not an SDP');
  assert.equal(page.js('pc.signalingState'), 'have-local-offer');
  const start = page.now;
  assert.equal(outcome(await step(page, 'answerAgain', 3, description({ version: 3 }))), 'described');
  assert.equal(page.posts.filter((it) => it.key === 1).at(-1).type, 'undone');
  assert.equal(page.js('pc.signalingState'), 'stable');
  // it still needs what its own was for
  assert.deepEqual(asked(page, start), [0]);
  assert.notEqual(ufrag(sdpOf(await step(page, 'offerAgain', 4))), ufrag(sdpOf(await step(page, 'answerAgain', 3))));
});

test("a line that web views before Chrome 71 can't read is left out for them, wherever the other side's descriptions go", async () => {
  for (const [chrome, isLeftOut] of [[69, true], [70, true], [71, false], [159, false]]) {
    const page = new Page({ chrome });
    page.js(`var gotten = [], set = RTCPeerConnection.prototype.set;
      RTCPeerConnection.prototype.set = function (side, it) { if (side === 'remote') gotten.push(it.type + ' ' + it.sdp); return set.call(this, side, it); }`);
    const newer = (options) => description(options).replace('a=ice-ufrag', 'a=extmap-allow-mixed\r\na=ice-ufrag');
    page.js(`answer({}, ${JSON.stringify(newer())})`);
    await page.run(20);
    await step(page, 'offerAgain', 1);
    assert.equal(outcome(await step(page, 'answerAgain', 2, newer({ version: 3 }))), 'described');
    await step(page, 'offerAgain', 3);
    assert.equal(outcome(await step(page, 'accept', 4, newer({ version: 4 }))), 'accepted');
    // the first, the one that's tried and used at the same moment as this side's, whose answer is in between, and an answer, which is tried as an offer
    assert.deepEqual([...page.context.gotten].map((it) => it.split(' ')[0]), ['offer', 'offer', 'answer', 'offer', 'offer', 'answer']);
    for (const it of page.context.gotten) assert.equal(!it.includes('a=extmap-allow-mixed'), isLeftOut, `Chrome ${chrome}: ${it}`);
  }
});

test("an offer is answered with what fits it, though the other side's last description says more", async () => {
  // the other side has two lines, of which this one uses what it needs
  for (const [wants, theirs, ...expected] of [[RECEIVES, 'audio sendrecv', 'sendonly', 'inactive'], [SENDS, 'audio sendrecv', 'sendrecv', 'inactive'],
    [SENDS, 'audio recvonly', 'recvonly', 'sendonly'], [SENDS, 'audio inactive', 'inactive', 'sendrecv'], [RECEIVES, 'audio recvonly', 'inactive', 'sendonly']]) {
    const page = await answers({ audio: wants }, theirs, 'audio sendrecv');
    await step(page, 'offerAgain', 1);
    page.js('var answered = [], set = pc.set; pc.set = function (side, it) { if (side === "remote" && it.type === "answer") answered.push(it.sdp); return set.call(this, side, it); }');
    await offers(page, 2, theirs, 'audio sendrecv');
    assert.ok(page.types(2).includes('described'), `${theirs}: ${page.types(2)}`);
    const [sdp] = page.context.answered;
    assert.deepEqual(sdp.match(/^a=(send|recv|inactive).*(?=\r)/gm), expected.map((it) => `a=${it}`), theirs);
  }
});

test("an offer that the other side's last description can't answer is taken back, if the web view can", async () => {
  for (const takesBack of [true, false]) {
    const page = await linked({ offers: false });
    await step(page, 'offerAgain', 1);
    page.js(`pc.takesBack = ${takesBack}; pc.set = function (side, it) {
      if (side === 'remote' && it.type === 'answer') throw new Error('No such lines');
      return Object.getPrototypeOf(this).set.call(this, side, it);
    }`);
    assert.equal(outcome(await step(page, 'answerAgain', 2, description({ version: 3 }))), takesBack ? 'described' : 'Error: No such lines');
    assert.equal(page.js('pc.signalingState'), takesBack ? 'stable' : 'have-local-offer');
  }
});

test("the other side's ICE restart is as good as this side's", async () => {
  const page = await linked({ offers: false });
  page.js('restartIce()');
  await step(page, 'offerAgain', 1);
  const start = page.now;
  assert.equal(outcome(await step(page, 'answerAgain', 2, description({ version: 3, restarts: 1 }))), 'described');
  await page.run(20_000);
  assert.deepEqual(asked(page, start), []);
});

test('an ICE restart waits until the offer under way is answered', async () => {
  const page = await linked({ offers: true });
  const start = page.now;
  await step(page, 'offerAgain', 2);
  page.js('restartIce()');
  assert.deepEqual(asked(page, start), []);
  await step(page, 'accept', 3, description({ version: 3 }));
  assert.deepEqual(asked(page, start), [0]);
  assert.equal(ufrag(sdpOf(await step(page, 'offerAgain', 4))), 'us1');
});

/** What tests of a web view that only knows the state of ICE are called */
const views = [[false, ''], [true, ', in an old web view']];

for (const [offers, seconds, [onlyIce, where]] of views.flatMap((view) => [[true, 2, view], [false, 6, view]])) {
  test(`the side that ${offers ? 'offered' : 'answered'} first is asked for an ICE restart after ${seconds} s without a link${where}`, async () => {
    const page = await linked({ offers, onlyIce });
    let start = page.now;
    link(page, 'disconnected');
    await page.run(1_500);
    link(page, 'connected');
    await page.run(20_000);
    assert.deepEqual(asked(page, start), []);

    start = page.now;
    link(page, 'disconnected');
    await page.run(40_000);
    assert.deepEqual(asked(page, start), [seconds, seconds + 15, seconds + 30]);
    assert.equal(ufrag(sdpOf(await step(page, 'offerAgain', 9))), 'us1');
    // it goes out again if it isn't answered, though the link may be up again
    link(page, 'connected');
    start = page.now;
    await page.run(31_000);
    assert.deepEqual(asked(page, start), [15, 30]);
    await step(page, 'accept', 10, description({ version: 4, restarts: 1 }));
    start = page.now;
    await page.run(31_000);
    assert.deepEqual(asked(page, start), []);
  });
}

for (const [onlyIce, where] of views) {
  test(`a link that failed has the time the app gives an ICE restart${where}`, async () => {
    const states = (page) => page.posts.filter((it) => it.type === 'link').map((it) => it.value);
    const impatient = await linked({ offers: true, onlyIce });
    link(impatient, 'failed');
    assert.deepEqual(states(impatient), ['connected', 'failed']);

    const page = await linked({ offers: true, patience: 20, onlyIce });
    link(page, 'disconnected');
    link(page, 'failed');
    await page.run(15_000);
    // trying again doesn't start it anew, but getting there does
    link(page, 'connecting');
    link(page, 'failed');
    await page.run(3_000);
    link(page, 'connected');
    await page.run(30_000);
    assert.deepEqual(states(page), ['connected', 'disconnected', 'disconnected', 'connecting', 'disconnected', 'connected']);
    link(page, 'failed');
    await page.run(18_000);
    assert.equal(states(page).at(-1), 'disconnected');
    await page.run(3_000);
    assert.equal(states(page).at(-1), 'failed');
  });

  test(`closing does not wait for a link that failed${where}`, async () => {
    const page = await linked({ offers: true, onlyIce });
    page.channels[0].open();
    // the other side never closes it
    page.channels[0].close = () => {};
    page.js('shut()');
    link(page, 'disconnected');
    await page.run(1_000);
    assert.ok(!page.types(0).includes('shut'));
    link(page, 'failed');
    assert.ok(page.types(0).includes('shut'));
  });

  test(`closing after an outage waits for WebRTC to send again, but only with a link${where}`, async () => {
    const page = await linked({ offers: true, patience: 200, onlyIce });
    page.channels[0].open();
    // it closes once what was sent is out
    page.channels[0].close = () => { page.channels[0].readyState = 'closing'; };
    link(page, 'disconnected');
    await page.run(60_000);
    link(page, 'connected');
    await page.run(500);
    page.js('shut()');
    // whether the app was told to wait in that time, which it does for 30 s
    const waits = async (ms) => {
      const before = page.posts.length;
      await page.run(ms);
      return page.posts.slice(before).some((it) => it.type === 'sending');
    };
    // WebRTC can wait 60 s before it tries again
    assert.ok(await waits(20_000) && await waits(20_000) && await waits(20_000));
    link(page, 'disconnected');
    await page.run(1_000);
    assert.ok(!await waits(40_000));
    link(page, 'connected');
    assert.ok(await waits(20_000));
    // and it ends
    await page.run(55_000);
    assert.ok(!await waits(40_000));
  });

  test(`closing waits after an outage that starts later too${where}`, async () => {
    const page = await linked({ offers: true, onlyIce });
    page.channels[0].open();
    page.channels[0].close = () => { page.channels[0].readyState = 'closing'; };
    page.js('shut()');
    await page.run(1_000);
    link(page, 'disconnected');
    await page.run(10_000);
    const before = page.posts.length;
    link(page, 'connected');
    await page.run(20_000);
    // WebRTC tries again after 15 and 31 s, and the app only waits 30
    assert.ok(page.posts.slice(before).some((it) => it.type === 'sending'));
  });
}

test('the app gets each candidate, and once that there are no more', async () => {
  const page = await offering();
  page.js(`
    pc.localDescription = { sdp: 'v=0\\r\\na=ice-ufrag:abcd\\r\\na=mid:data\\r\\n' };
    pc.onicecandidate({ candidate: { candidate: 'candidate:1', sdpMid: 'data', sdpMLineIndex: 0, usernameFragment: 'abcd' } });
    pc.onicecandidate({ candidate: { candidate: 'candidate:2', sdpMid: null, sdpMLineIndex: 0 } });
    pc.onicecandidate({ candidate: { candidate: '', sdpMid: 'data', sdpMLineIndex: 0 } });
    pc.onicecandidate({ candidate: null });
  `);
  const candidates = page.posts.filter((it) => it.type === 'candidate').map((it) => it.value);
  assert.deepEqual(candidates, ['0\nabcd\ndata\ncandidate:1', '0\n\n\ncandidate:2', '0\nabcd\ndata\n']);
});

test("a candidate's mid decides where it belongs, whatever its index", async () => {
  const page = takeCandidates(await offering());
  page.js("pc.addIceCandidate = (it) => { given[given.length] = it.sdpMLineIndex; return Promise.resolve(); }");
  page.js("accept(1, 'v=0\\r\\nm=audio\\r\\na=mid:0\\r\\nm=application\\r\\na=mid:data\\r\\n')");
  await page.run(50);
  page.js("addCandidate(1, { candidate: 'a', sdpMid: 'data' })");
  page.js("addCandidate(2, { candidate: 'a', sdpMid: 'data', sdpMLineIndex: 7 })");
  page.js("addCandidate(3, { candidate: 'a', sdpMid: 'none', sdpMLineIndex: 7 })");
  page.js("addCandidate(4, { candidate: 'a', sdpMLineIndex: 1 })");
  await page.run(50);
  assert.deepEqual([...page.context.given], [1, 1, 7, 1]);
});

test("what's sent in the other side's channel before WebRTC has really opened it isn't lost, even when closing at once", async () => {
  const page = new Page();
  page.js('pc = new RTCPeerConnection()');
  const channel = page.channel('fire-me!', { id: 1, readyState: 'open' });
  channel.really = 'connecting';
  page.context.arriving = channel;
  page.js('arrive(arriving)');
  channel.onopen();
  page.js("send(0, 'first', 5)");
  // a busy connection can take long
  await page.run(5_000);
  page.js("send(0, 'second', 6)");
  page.js('closeChannel(0)');
  await page.run(30);
  channel.really = 'open';
  await page.run(4_000);
  assert.deepEqual(channel.taken, ['first', 'second']);
  assert.equal(channel.readyState, 'closed');
  assert.equal(channel.lost, 0);
});

for (const chrome of [69, 74, 124]) {
  test(`Chrome ${chrome} ${chrome < 80 ? 'sends at once in a channel that arrives, without asking' : 'asks for stats until a channel that arrives is open'}`, async () => {
    const page = new Page({ chrome });
    page.js('pc = new RTCPeerConnection()');
    const channel = page.channel('main', { id: 1, readyState: 'open' });
    page.context.arriving = channel;
    page.js('arrive(arriving)');
    channel.onopen();
    page.js("send(0, 'first', 5)");
    assert.deepEqual(channel.taken, chrome < 80 ? ['first'] : []);
    await page.run(100);
    assert.deepEqual(channel.taken, ['first']);
    assert.equal(page.looks > 0, chrome >= 80);
  });
}

// how long the answer takes, and when the connection closes then, both in ms; Chrome 69 locks up if that's any sooner, and takes seconds while it plays much
for (const [chrome, answers, closes] of [[69, 200, 200], [74, 200, 200], [69, 10_000, 10_000], [124, 200, 0]]) {
  test(`Chrome ${chrome} closes a connection after ${closes} ms if it answers a question for stats after ${answers}`, async () => {
    const page = new Page({ chrome });
    page.js("offer({}, 'main', {})");
    await page.run(1_000);
    let closed = null;
    page.context.goodbye = () => { closed = page.now; };
    page.context.slowly = () => new Promise((done) => page.timers.push({ at: page.now + answers, block: () => done(new Map()) }));
    // without a channel, there's nothing else to wait for
    page.js('channels.clear(); pc.close = goodbye; pc.getStats = slowly; stats(7)');
    const start = page.now;
    page.js('shut()');
    assert.equal(page.types(0).includes('asking'), closes > 0);
    await page.run(closes + 1_000);
    assert.ok(Math.abs(closed - start - closes) <= 20, `It took ${closed - start} ms`);
    assert.ok(page.types(0).includes('shut'));
  });
}

test('Chrome 69 has the app keep the page for as long as the answer takes, which is more than the app gives it at once', async () => {
  const page = new Page({ chrome: 69 });
  page.js("offer({}, 'main', {})");
  await page.run(1_000);
  page.context.slowly = () => new Promise((done) => page.timers.push({ at: page.now + 65_000, block: () => done(new Map()) }));
  page.js('channels.clear(); pc.getStats = slowly; stats(7)');
  const asked = () => page.types(0).filter((it) => it === 'asking').length;
  page.js('shut()');
  for (let i = 1; i <= 6; i++) {
    await page.run(10_000);
    assert.ok(asked() >= i && !page.types(0).includes('shut'), `after ${i * 10} s: ${asked()}`);
  }
  await page.run(10_000);
  assert.ok(page.types(0).includes('shut'));
  const all = asked();
  await page.run(60_000);
  assert.equal(asked(), all);
});

test('a page that has only a moment ends itself, but Chrome 69 not before it was answered', async () => {
  for (const [chrome, answers] of [[69, 100], [69, 15_000], [124, 100], [124, 15_000]]) {
    const page = new Page({ chrome });
    page.js("offer({}, 'main', {})");
    await page.run(1_000);
    page.context.slowly = () => new Promise((done) => page.timers.push({ at: page.now + answers, block: () => done(new Map()) }));
    // closing one that was used asks too, and without a link it never ends
    page.js('pc.getStats = slowly; channels.clear(); channels.set(9, { c: { readyState: "open", bufferedAmount: 0, close() {} }, used: true, early: [], gone: new Promise(() => {}), settled: Promise.resolve() }); shut(500)');
    await page.run(490);
    assert.ok(!page.types(0).includes('shut'));
    await page.run(20);
    const waits = chrome === 69 && answers > 500;
    assert.deepEqual([page.types(0).includes('asking'), page.types(0).includes('shut')], [waits, !waits]);
    await page.run(answers);
    assert.ok(page.types(0).includes('shut'));
  }
});

test('Chrome 69 is asked nothing more once its connection waits to close', async () => {
  const page = new Page({ chrome: 69 });
  page.js("offer({}, 'main', {})");
  await page.run(1_000);
  page.context.slowly = () => { page.looks++; return new Promise((done) => page.timers.push({ at: page.now + 5_000, block: () => done(new Map()) })); };
  page.js('channels.clear(); pc.getStats = slowly; stats(7)');
  const before = page.looks;
  page.js('shut()');
  page.context.refused = 0;
  page.js('ask(pc).catch(() => { refused++; })');
  await page.run(6_000);
  assert.equal(page.context.refused, 1);
  assert.equal(page.looks, before);
  assert.ok(page.types(0).includes('shut'));
});

/** Has the page's `getStats` give `stats`, by their ids, and returns the lines it posts as the answer to question 7 */
async function answered(page, stats) {
  page.context.report = async () => new Map(Object.entries(stats));
  page.js('pc.getStats = report; stats(7)');
  await page.run(20);
  const answers = page.posts.filter((it) => it.type === 'stats');
  assert.deepEqual(answers.map((it) => it.key), [7]);
  return answers[0].value.split('\n');
}

for (const [name, id] of [['an old', 'datachannelid'], ['a new', 'dataChannelIdentifier']]) {
  test(`stats are about the route in use and the open channels, in ${name} web view`, async () => {
    const page = await connected();
    page.channels[0].id = 1;
    page.open(1, 'other').id = 3;
    assert.deepEqual(await answered(page, {
      unused: { type: 'candidate-pair', localCandidateId: 'relay', remoteCandidateId: 'relay', currentRoundTripTime: 9, bytesSent: 9 },
      pair: { type: 'candidate-pair', localCandidateId: 'local', remoteCandidateId: 'remote', currentRoundTripTime: 0.025 },
      transport: { type: 'transport', selectedCandidatePairId: 'pair', bytesSent: 500, bytesReceived: 0 },
      relay: { type: 'local-candidate', candidateType: 'relay' },
      local: { type: 'local-candidate', candidateType: 'host' },
      remote: { type: 'remote-candidate', candidateType: 'srflx' },
      // its id is the main channel's now
      closed: { type: 'data-channel', state: 'closed', [id]: 1, bytesSent: 9, bytesReceived: 9 },
      main: { type: 'data-channel', state: 'open', [id]: 1, bytesSent: 10, bytesReceived: 20 },
      // the web view says it's open before WebRTC does
      other: { type: 'data-channel', state: 'connecting', [id]: 3, bytesSent: 30, bytesReceived: 40 },
    }), ['host', 'srflx', '0.025', '500', '0', '0 10 20', '1 30 40']);
  });
}

test("stats have the other side's audio, in old web views too", async () => {
  for (const old of [false, true]) {
    const page = await answers({ audio: RECEIVES }, 'audio');
    const lines = await answered(page, {
      in: old ? { type: 'inbound-rtp', mediaType: 'audio' } : { type: 'inbound-rtp', kind: 'audio', audioLevel: 0.5 },
      mine: { type: 'track', kind: 'audio', remoteSource: false, audioLevel: 0.9 },
      theirs: old ? { type: 'track', kind: 'audio', remoteSource: true, audioLevel: 0.5 } : { type: 'media-source', kind: 'audio', audioLevel: 0.9 },
    });
    assert.equal(lines.at(-1), 'audio 1 0.5 true');
  }
});

/** What the lines of the page's connection are, as kind and direction */
const lines = (page) => page.js("pc.getTransceivers().map((it) => it.receiver.track.kind + ' ' + it.direction).join(', ')");

/** What a page does with a kind of media it receives a line of, and with one it can send too */
const RECEIVES = { most: 1, sends: false };
const SENDS = { most: 1, sends: true };

/** A page that wants `wants` and has answered an offer with a line for each of `media` */
async function answers(wants, ...media) {
  const page = new Page();
  page.js(`wants = ${JSON.stringify(wants)}; answer({}, ${JSON.stringify(description({ media }))})`);
  await page.run(20);
  assert.ok(page.types(0).includes('described'), JSON.stringify(page.posts));
  return page;
}

test('an offer has a line for each kind of media that is wanted, and none otherwise', async () => {
  for (const [wants, expected] of [[{}, ''], [{ video: SENDS, audio: RECEIVES }, 'audio recvonly, video sendrecv']]) {
    const page = new Page();
    page.js(`wants = ${JSON.stringify(wants)}; offer({}, 'main', {})`);
    await page.run(20);
    assert.equal(lines(page), expected);
  }
});

test("media that isn't wanted is turned down, and doesn't play", async () => {
  const page = await answers({}, 'audio', 'video');
  assert.equal(lines(page), 'audio inactive, video inactive');
  assert.equal(page.plays, undefined);
});

test('a line that the other side turned down gives the app no track, also where the web view only takes its mid away', async () => {
  const page = await answers({ audio: SENDS }, 'audio');
  assert.equal(page.js("readLines()(pc.lines[0]).does"), 'sendrecv');
  // Chrome 86 to 94 have it like this after an answer with port 0
  page.js("pc.lines[0].mid = null; pc.lines[0].currentDirection = null");
  assert.equal(page.js("readLines()(pc.lines[0]).does"), 'inactive');
  page.js('startMicrophone(5, true)');
  await page.run(20);
  assert.deepEqual([page.asked.length, page.types(5)], [0, ['rejected']]);
  // one of descriptions that name no lines goes on
  assert.equal(page.js("readLines()({ mid: '7' }).does"), 'sendrecv');
});

test('up to Chrome 93, all lines have one way from the start if the offer has it so and its first line is taken for sure', async () => {
  const bundled = (group, sdp) => sdp.replace('a=setup', `a=group:BUNDLE ${group}\r\na=setup`);
  const both = description({ media: ['audio'] });
  for (const [chrome, offer, expected] of [
    [93, bundled('data 0', both), 'max-bundle'], [94, bundled('data 0', both), undefined], [NaN, bundled('data 0', both), undefined],
    [91, both, undefined], [91, description({}), undefined], [91, bundled('data', description({})), 'max-bundle'], [91, bundled('data', both), undefined], [91, bundled('0', both), undefined],
    [91, bundled('0', description({ media: ['audio'], data: null })), undefined],
    [91, bundled('0', description({ media: ['audio'], data: null })) + 'a=rtpmap:111 opus/48000/2\r\n', 'max-bundle'],
  ]) {
    const page = new Page({ chrome });
    page.js(`wants = ${JSON.stringify({ audio: RECEIVES })}; answer({}, ${JSON.stringify(offer)})`);
    await page.run(20);
    assert.equal(page.js('settings.bundlePolicy'), expected, `${chrome} ${offer}`);
  }
});

test('the first line of a kind that is wanted is taken, and it plays', async () => {
  const page = await answers({ audio: RECEIVES }, 'video', 'audio', 'audio');
  assert.equal(lines(page), 'video inactive, audio recvonly, audio inactive');
  assert.equal(page.plays.srcObject.tracks.length, 1);
  assert.equal(page.plays.srcObject.tracks[0], page.js('pc.lines[1].receiver.track'));
});

test('a side with a line for each direction is heard in one and hears the other, in any order', async () => {
  for (const [first, second, expected] of [
    ['sendonly', 'recvonly', 'audio recvonly, audio sendonly'], ['recvonly', 'sendonly', 'audio sendonly, audio recvonly'],
    ['sendonly', 'sendrecv', 'audio recvonly, audio sendonly'], ['sendonly', 'sendonly', 'audio sendrecv, audio inactive'],
  ]) {
    const page = await answers({ audio: SENDS }, `audio ${first}`, `audio ${second}`);
    assert.equal(lines(page), expected);
    assert.equal(page.plays.srcObject.tracks[0], page.js(`pc.lines[${first === 'recvonly' ? 1 : 0}].receiver.track`));
  }
  assert.equal(lines(await answers({ audio: RECEIVES }, 'audio sendonly', 'audio recvonly')), 'audio recvonly, audio inactive');
});

/** Has the page answer a new offer with these lines for media, as step `number` */
function offers(page, number, ...media) {
  page.js(`answerAgain(${number}, ${JSON.stringify(description({ version: number + 2, media }))})`);
  return page.run(20);
}

/** The lists of tracks the page told the app about, each with the number, mid and stream of its tracks */
const told = (page) => page.posts.filter((it) => it.type === 'tracks').map((it) => it.value.replaceAll('\n', ' '));

test('several voices play, up to as many as the app wants, and a place that gets free goes to the next', async () => {
  const page = await answers({ audio: { most: 2, sends: true } }, 'audio sendonly anna', 'audio recvonly', 'audio sendonly ben', 'audio sendonly cleo');
  assert.equal(lines(page), 'audio recvonly, audio sendonly, audio recvonly, audio inactive');
  assert.deepEqual(told(page), ['audio 1 0 anna 2 2 ben']);
  assert.ok(page.js('Array.from(voices.values()).every((it) => !it.audio.paused)'));
  const anna = page.js('voices.get(1).audio');
  // the list is right by the time the answer is
  assert.ok(page.posts.findIndex((it) => it.type === 'tracks') < page.posts.findIndex((it) => it.type === 'described'));
  await offers(page, 1, 'audio inactive anna', 'audio recvonly', 'audio sendonly ben', 'audio sendonly cleo');
  assert.equal(lines(page), 'audio inactive, audio sendonly, audio recvonly, audio recvonly');
  assert.deepEqual(told(page).slice(1), ['audio 2 2 ben 3 3 cleo']);
  assert.deepEqual([anna.paused, anna.srcObject], [true, null]);
  // nothing changes for the app
  await offers(page, 2, 'audio inactive anna', 'audio recvonly', 'audio sendonly ben', 'audio sendonly cleo');
  assert.equal(told(page).length, 2);
});

test('a line that goes to somebody else is a new track, which takes the place of the one before', async () => {
  const page = await answers({ audio: { most: 2, sends: false } }, 'audio sendonly anna', 'audio sendonly ben');
  await offers(page, 1, 'audio sendonly cleo', 'audio sendonly ben');
  assert.deepEqual(told(page), ['audio 1 0 anna 2 1 ben', 'audio 3 0 cleo 2 1 ben']);
  assert.deepEqual([...page.js('Array.from(voices.keys())')], [2, 3]);
  // the same one again after a break, and one whose offer is refused
  await offers(page, 2, 'audio inactive cleo', 'audio sendonly ben');
  await offers(page, 3, 'audio sendonly cleo', 'audio sendonly ben');
  assert.deepEqual(told(page).slice(2), ['audio 2 1 ben', 'audio 2 1 ben 4 0 cleo']);
  page.js("pc.createAnswer = () => Promise.reject('No')");
  await offers(page, 4, 'audio sendonly dora', 'audio inactive');
  assert.ok(page.types(4).includes('rejected'));
  assert.equal(told(page).length, 4);
  assert.equal(page.js('incoming.audio.length'), 2);
});

test('each voice has a volume of its own, on top of that of all, and its own stats', async () => {
  const page = await answers({ audio: { most: 2, sends: false } }, 'audio sendonly anna', 'audio sendonly ben');
  page.js('setVoice(1, 0.5); setVolume(0.5); setVoice(9, 1)');
  const state = () => page.js("Array.from(voices.values(), (it) => it.audio.volume + ' ' + it.audio.muted).join()");
  assert.equal(state(), '0.25 false,0.5 false');
  page.js('setVoice(2, 0)');
  assert.equal(state(), '0.25 false,0 true');
  const answer = await answered(page, { in: { type: 'inbound-rtp', kind: 'audio', audioLevel: 0.5 } });
  assert.deepEqual(answer.slice(-2), ['audio 1 0.5 true', 'audio 2 0.5 true']);
});

test('ids of any other text arrive as they are, unless they are far too long', async () => {
  const page = await answers({ audio: RECEIVES }, 'audio sendonly {<\\"\u2028\'}');
  assert.deepEqual(told(page), ['audio 1 0 {<\\"\u2028\'}']);
  await offers(page, 1, `audio sendonly ${'x'.repeat(240)}`);
  assert.equal(told(page).length, 2);
  await offers(page, 2, `audio sendonly ${'x'.repeat(300)}`);
  assert.ok(page.types(2).includes('rejected'));
  assert.equal(told(page).length, 2);
  const first = new Page();
  first.js(`wants = {}; answer({}, ${JSON.stringify(description({ media: [`audio sendonly ${'x'.repeat(300)}`] }))})`);
  assert.ok(first.types(0).includes('failed'));
});

test('a line that ended is not in use, whatever else the offer says about it', async () => {
  const page = await answers({ audio: { most: 2, sends: false } }, 'audio sendonly anna', 'audio sendonly ben');
  const offer = description({ version: 3, media: ['audio sendonly anna', 'audio sendonly ben'] });
  page.js(`answerAgain(1, ${JSON.stringify(offer.replace('m=audio 9', 'm=audio 0'))})`);
  await page.run(20);
  assert.deepEqual(told(page).slice(1), ['audio 2 1 ben']);
  // but a line that only shares the way of the others has no port either
  page.js(`answerAgain(2, ${JSON.stringify(offer.replace('t 3 ', 't 4 ').replace('m=audio 9 X 0', 'm=audio 0 X 0\r\na=bundle-only').replace(' 3 IN', ' 4 IN'))})`);
  await page.run(20);
  assert.deepEqual(told(page).slice(2), ['audio 2 1 ben 3 0 anna']);
});

/** A page that wants `wants` and got an answer to its offer, with a line for each of `media`; `change` is what the network does to the answer */
async function offered(wants, media, change = (it) => it) {
  const page = new Page();
  page.js(`wants = ${JSON.stringify(wants)}; offer({}, 'main', {})`);
  await page.run(20);
  page.js('pc.lines.forEach((it, i) => { it.mid = String(i); })');
  page.js(`accept(1, ${JSON.stringify(change(description({ media })))})`);
  await page.run(20);
  assert.ok(page.types(1).includes('accepted'), JSON.stringify(page.posts));
  return page;
}

// The next three are from WebRTC's pc/peer_connection_rtp_unittest.cc at a99b1de360ea, and the one after them from WPT's
// RTCPeerConnection-setRemoteDescription-tracks.https.html at 970f4ae8f727; their licenses are in loopback/licenses/

test('a track comes once its line sends, and stays the same while that goes on (SetDirectionCallsOnTrack)', async () => {
  const page = await answers({ audio: SENDS }, 'audio inactive anna');
  assert.deepEqual(told(page), []);
  await offers(page, 1, 'audio sendonly anna');
  await offers(page, 2, 'audio sendrecv anna');
  assert.deepEqual(told(page), ['audio 1 0 anna']);
});

test('an answer that turns a line down brings no track, whatever else it says about it (RejectedSectionInRemoteAnswerDoesNotFireOnTrack)', async () => {
  const page = await offered({ audio: SENDS, video: SENDS }, ['audio sendrecv anna', 'video sendrecv anna'], (it) => it.replace('m=video 9', 'm=video 0'));
  assert.deepEqual(told(page), ['audio 1 0 anna']);
  assert.equal(page.js('incoming.video.length'), 1);
});

test('a track whose stream only gets a name later is a new one, and plays (ReceiverGainingStreamInAnswerCallsOnTrackAgain)', async () => {
  const page = await offered({ audio: RECEIVES }, ['audio sendonly']);
  await offers(page, 2, 'audio sendonly anna');
  await offers(page, 3, 'audio sendonly anna');
  assert.deepEqual(told(page), ['audio 1 0 ', 'audio 2 0 anna']);
  assert.deepEqual([...page.js("Array.from(voices.values(), (it) => it.audio.paused)")], [false]);
});

test('a track of two streams has the id of the first (addTrack() with a track and two streams)', async () => {
  const page = new Page();
  const offer = description({ media: ['audio sendonly anna'] }).replace(/(a=msid:)anna (.*)/, '$1anna $2\r\n$1ben $2');
  page.js(`wants = ${JSON.stringify({ audio: RECEIVES })}; answer({}, ${JSON.stringify(offer)})`);
  await page.run(20);
  assert.deepEqual(told(page), ['audio 1 0 anna']);
});

test('the microphone moves to the line the other side listens in now, and back if that offer is refused', async () => {
  const page = await answers({ audio: SENDS }, 'audio sendonly', 'audio recvonly');
  page.js('startMicrophone(1, true)');
  const track = page.asked[0]();
  await page.run(20);
  const sent = () => [...page.js('pc.lines.map((it) => it.sender.track)')];
  assert.deepEqual(sent(), [null, track]);
  // more people come, and it stays where it is
  await offers(page, 1, 'audio sendonly', 'audio recvonly', 'audio recvonly');
  assert.deepEqual(sent(), [null, track, null]);
  page.js("var works = pc.createAnswer; pc.createAnswer = () => Promise.reject('No')");
  await offers(page, 2, 'audio sendonly', 'audio inactive', 'audio recvonly');
  assert.ok(page.types(2).includes('rejected'));
  assert.deepEqual(sent(), [null, track, null]);
  page.js('pc.createAnswer = works');
  await offers(page, 3, 'audio sendonly', 'audio inactive', 'audio recvonly');
  assert.deepEqual(sent(), [null, null, track]);
  page.js('stopMicrophone()');
  await page.run(20);
  assert.deepEqual(sent(), [null, null, null]);
});

test('the microphone starts at any time of an offer, and so may the camera, as only the first offer makes lines, before the other side said anything', async () => {
  const page = new Page();
  // the camera starts if this says so
  const maySend = () => page.js("isReceived('audio') && isReceived('video')");
  page.js(`wants = ${JSON.stringify({ audio: SENDS, video: SENDS })}; offer({}, 'main', {}); startMicrophone(2, true)`);
  assert.deepEqual([...page.js('pc.lines.map((it) => it.mid)')], [null, null]);
  assert.equal(maySend(), true);
  page.asked[0]();
  await page.run(20);
  assert.deepEqual(page.types(2), ['accepted']);
  page.js('pc.lines.forEach((it, i) => { it.mid = String(i); })');
  page.js(`accept(1, ${JSON.stringify(description({ media: ['audio', 'video'] }))}); stopMicrophone()`);
  await page.run(20);
  // the web view takes its time with a later offer
  page.js('pc.setLocalDescription = () => new Promise(() => {}); offerAgain(4)');
  await page.run(20);
  assert.equal(page.js('pc.lines.length'), 2);
  assert.equal(maySend(), true);
  page.js('startMicrophone(5, true)');
  page.asked[1]();
  await page.run(20);
  assert.deepEqual(page.types(5), ['accepted']);
});

test('the level on iOS is what arrives, and 0 while nothing plays', async () => {
  for (const [volume, paused, level] of [[1, false, 0.5], [0.5, false, 0.5], [0, false, 0], [1, true, 0]]) {
    const page = await answers({ audio: RECEIVES }, 'audio');
    page.context.webkit = { messageHandlers: { TinyWebRtcBridge: { postMessage: page.context.TinyWebRtcBridge.post } } };
    page.js(`TinyWebRtcBridge = undefined; setVolume(${volume}); voices.get(1).audio.paused = ${paused}`);
    const answer = await answered(page, { in: { type: 'inbound-rtp', kind: 'audio', audioLevel: 0.5 } });
    assert.equal(answer.at(-1), `audio 1 ${level} ${!paused}`);
  }
});

test('without a sound output, the app hears once why nobody is heard, the stats say so, and only then the voices start again', async () => {
  const page = await answers({ audio: RECEIVES }, 'audio');
  const about = { in: { type: 'inbound-rtp', kind: 'audio', audioLevel: 0.5, packetsReceived: 0, totalSamplesReceived: 0 } };
  page.js('var it = voices.get(1).audio, before = it.srcObject; setVolume(0.25); playSilent()');
  assert.equal(page.js('it.srcObject === before'), true);
  page.context.about = about;
  page.js("voices.get(1).line.receiver.getStats = () => { about.in.packetsReceived += 50; return Promise.resolve(new Map(Object.entries(about))); }");
  await page.run(8000);
  const told = page.posts.filter((it) => it.type === 'warn' || it.type === 'silent');
  assert.deepEqual(told.map((it) => it.type).slice(0, 3), ['warn', 'silent', 'silent']);
  assert.match(told[0].value, /^playing\nThe web view has no sound output left/);
  assert.equal(told.filter((it) => it.type === 'warn').length, 1);
  assert.equal((await answered(page, about)).at(-1), 'audio 1 0 false');
  page.js('playSilent()');
  assert.equal(page.js('it.srcObject'), null);
  await page.run(300);
  assert.equal(page.js('it.srcObject !== null && it.srcObject !== before && it.volume === 0.25 && !it.paused'), true);
  // a look that finds it without a stream, or paused by the system, is not the last one
  const silent = () => page.posts.filter((it) => it.type === 'silent').length;
  page.js('it.paused = true');
  await page.run(5000);
  const before = silent();
  page.js('resume()');
  await page.run(5000);
  assert.ok(silent() > before);
  page.js('sounding.mayStart = () => true; shut(); playSilent()');
  await page.run(300);
  assert.equal(page.js('it.srcObject'), null);
});

test('a web view that knows no lines still answers', async () => {
  const page = new Page();
  page.js('RTCPeerConnection.prototype.getTransceivers = undefined');
  page.js(`answer({}, ${JSON.stringify(description())})`);
  await page.run(20);
  assert.ok(page.types(0).includes('described'));
});

test('old web views are asked for lines only if there is media', async () => {
  for (const [code, semantics] of [[DATA, undefined], [SCRIPT, 'unified-plan']]) {
    const page = new Page({ code });
    page.js("var made = { iceServers: [] }; offer(made, 'main', {})");
    assert.equal(page.js('made.sdpSemantics'), semantics);
  }
});

test("the volume set before there's any audio counts, and what the system paused plays again when the app is back", async () => {
  const page = new Page();
  page.shown();
  page.js(`setVolume(0.25); wants = ${JSON.stringify({ audio: RECEIVES })}; answer({}, ${JSON.stringify(description({ media: ['audio'] }))})`);
  await page.run(20);
  assert.equal(page.plays.volume, 0.25);
  page.plays.paused = true;
  page.shown();
  assert.equal(page.plays.paused, false);
});

/** A connected page that may send the microphone, what it posted about that, and what it sends */
async function talking(options) {
  const page = await connected(options);
  page.js(`wants = ${JSON.stringify({ audio: SENDS })}; addMedia()`);
  const states = () => page.posts.filter((it) => it.type === 'microphone').map((it) => it.value);
  return { page, states, sent: () => page.js('media.audio.sender.track') };
}

test('the microphone is sent from when the app starts it until it stops it', async () => {
  const { page, states, sent } = await talking();
  page.js('startMicrophone(5, true)');
  await page.run(20);
  assert.deepEqual([page.types(5), states()], [[], []]);
  const track = page.asked[0]();
  await page.run(20);
  assert.equal(track.echoCancellation, true);
  assert.equal(sent(), track);
  assert.deepEqual([page.types(5), states()], [['accepted'], ['ON']]);

  page.js('startMicrophone(6, false)');
  const other = page.asked[1]();
  await page.run(20);
  assert.equal(other.echoCancellation, false);
  assert.deepEqual([sent(), track.live, other.live], [other, false, true]);

  page.js('stopMicrophone(); stopMicrophone()');
  await page.run(20);
  assert.deepEqual([sent(), other.live, states()], [null, false, ['ON', 'ON', 'OFF']]);
});

test('a microphone that is stopped, or started again, while the user is asked never goes on', async () => {
  for (const [again, expected] of [['stopMicrophone()', []], ['startMicrophone(6, true)', ['accepted']], ['shut()', []]]) {
    const { page, sent } = await talking();
    page.js(`startMicrophone(5, true); ${again}`);
    const track = page.asked[0]();
    const next = page.asked[1]?.();
    await page.run(20);
    assert.deepEqual([page.types(5), page.types(6), track.live, sent()], [['rejected'], expected, false, next ?? null], again);
  }
});

test('a microphone that is refused, or that nobody could hear, leaves what there is', async () => {
  const { page, states, sent } = await talking();
  page.js('startMicrophone(5, true)');
  const track = page.asked[0]();
  await page.run(20);
  page.js('startMicrophone(6, true)');
  page.asked[1]('NotAllowedError');
  await page.run(20);
  assert.deepEqual([page.types(6), sent(), track.live, states()], [['rejected'], track, true, ['ON']]);

  const without = await connected();
  without.js('startMicrophone(5, true)');
  await without.run(20);
  assert.deepEqual([without.types(5), without.asked.length], [['rejected'], 0]);
});

test('a microphone that the web view refuses to send is neither recorded nor sent later, and the one before goes on', async () => {
  for (const withSound of [false, true]) {
    for (const wasOn of [false, true]) {
      const { page, states, sent } = await (withSound ? sounding : talking)();
      if (withSound) page.js(sound(5, 5, 100));
      await page.run(100);
      let first = null;
      if (wasOn) {
        page.js('startMicrophone(1, true)');
        first = page.asked[0]();
        await page.run(20);
      }
      const own = sent(), before = states();
      // as when the other side's offer ends the line just then
      page.js("var { sender } = media.audio, works = sender.replaceTrack; sender.replaceTrack = () => Promise.reject('Its line ended')");
      page.js('startMicrophone(2, true)');
      const track = page.asked.at(-1)();
      await page.run(20);
      page.js('sender.replaceTrack = works; moveTracks()');
      await page.run(20);
      assert.deepEqual([page.types(2), track.live, states()], [['rejected'], false, before]);
      assert.equal(sent(), own);
      if (withSound) assert.deepEqual(page.players[0].voices, wasOn ? [first] : []);
      if (wasOn) assert.equal(first.live, true);
    }
  }
});

test("the microphone isn't opened for a side that takes no audio", async () => {
  for (const [agreed, isHeard] of [[null, true], ['sendrecv', true], ['sendonly', true], ['recvonly', false], ['inactive', false], ['stopped', false]]) {
    const { page, states } = await talking();
    page.js(`media.audio.currentDirection = ${JSON.stringify(agreed)}; startMicrophone(5, true)`);
    page.asked[0]?.();
    await page.run(20);
    assert.deepEqual([page.asked.length, page.types(5), states()], isHeard ? [1, ['accepted'], ['ON']] : [0, ['rejected'], []], agreed);
  }
});

test("the microphone isn't opened for a side that ended its line, which has no direction then in web views from 2019", async () => {
  const { page } = await talking();
  page.js('media.audio.stopped = true; media.audio.currentDirection = null; startMicrophone(5, true)');
  await page.run(20);
  assert.deepEqual([page.asked.length, page.types(5)], [0, ['rejected']]);
});

test('an answer that turns the audio down stops the microphone, also one that is just being opened', async () => {
  for (const isOpen of [true, false]) {
    for (const [agreed, isHeard] of [['inactive', false], ['sendonly', true]]) {
      const { page, states, sent } = await talking();
      page.js('offerAgain(1)');
      await page.run(20);
      page.js('startMicrophone(5, true)');
      let track = isOpen && page.asked[0]();
      await page.run(20);
      page.js(`media.audio.currentDirection = '${agreed}'; accept(2, ${JSON.stringify(description())})`);
      await page.run(20);
      assert.ok(page.types(2).includes('accepted'));
      track = track || page.asked[0]();
      await page.run(20);
      assert.deepEqual([track.live, sent()], isHeard ? [true, track] : [false, null], `${agreed} ${isOpen}`);
      assert.deepEqual(states(), isHeard ? ['ON'] : isOpen ? ['ON', 'OFF'] : []);
    }
  }
});

test('an answer, and the answer this side gives, has the camera look whether anyone still sees it', async () => {
  const { page } = await talking();
  page.js("var looks = 0; extras.answered.push(() => { looks++; }); offerAgain(1)");
  await page.run(20);
  page.js(`accept(2, ${JSON.stringify(description())})`);
  await page.run(20);
  assert.equal(page.js('looks'), 1);
  page.js(`answerAgain(3, ${JSON.stringify(description({ version: 3 }))})`);
  await page.run(20);
  assert.equal(page.js('looks'), 2);
});

test('the app hears when the system silences the microphone or takes it', async () => {
  const { page, states, sent } = await talking();
  page.js('silence(true); silence(false); startMicrophone(5, true)');
  const track = page.asked[0]();
  await page.run(20);
  page.js('silence(true); silence(false)');
  track.muted = true;
  track.onmute();
  track.muted = false;
  track.onunmute();
  track.onended();
  await page.run(20);
  assert.deepEqual([states(), sent()], [['ON', 'SILENCED', 'ON', 'SILENCED', 'ON', 'OFF'], null]);
});

test('closing turns the microphone off at once, though messages still go out', async () => {
  const { page, states } = await talking();
  page.js('startMicrophone(5, true)');
  const track = page.asked[0]();
  await page.run(20);
  page.send(0, 10);
  page.js('shut()');
  assert.deepEqual([track.live, states().at(-1), page.types(0).includes('shut')], [false, 'OFF', false]);
});

/** The script that plays `ms` of sound with samples of this `value` as a step of a series */
const sound = (step, series, ms, value = 16384, rate = 48000) =>
  `playSound(${step}, ${series}, ${rate}, '${Buffer.from(new Int16Array(ms * rate / 1000).fill(value).buffer).toString('base64')}')`;

/** `talking` for a page that can send the app's own sound too */
const sounding = () => talking({ code: WITH_SOUND });

test("the app's sound is sent block after block without a gap, and asked for a little ahead", async () => {
  const { page, sent } = await sounding();
  for (let step = 5; step < 9; step++) page.js(sound(step, 5, 100, step * 1000));
  // nothing plays before the clock runs
  await page.run(40);
  assert.deepEqual(page.players[0].blocks, []);
  await page.run(60);
  const { blocks, track } = page.players[0];
  assert.equal(sent(), track);
  assert.deepEqual(blocks.map((it) => Math.round(it.first * 32768)), [5000, 6000, 7000, 8000]);
  blocks.slice(1).forEach((it, i) => assert.ok(Math.abs(it.at - blocks[i].at - 0.1) < 1e-9));
  assert.ok(blocks[0].at - blocks[0].now >= 0.1 && blocks[0].at - blocks[0].now < 0.11);
  // the first of them ends 200 ms from the start, and 100 of those are to spare
  assert.deepEqual([5, 6, 8].map((step) => page.types(step)), [[], [], []]);
  await page.run(100);
  assert.deepEqual([5, 6, 8].map((step) => page.types(step)), [['accepted'], [], []]);
  await page.run(300);
  assert.deepEqual([5, 6, 8].map((step) => page.types(step)), [['accepted'], ['accepted'], ['accepted']]);
});

test('a block that comes too late is played whole, and those after it are in time again', async () => {
  const { page } = await sounding();
  page.js(sound(5, 5, 20, 1, 16000));
  await page.run(1000);
  page.js(sound(6, 5, 20, 1, 16000));
  await page.run(20);
  page.js(sound(7, 5, 20, 1, 16000));
  await page.run(20);
  const [, late, next] = page.players[0].blocks;
  assert.ok(late.at >= late.now + 0.1 && Math.abs(next.at - late.at - 0.02) < 1e-9);
});

test('an empty block is only waited for', async () => {
  const { page } = await sounding();
  page.js(sound(5, 5, 20));
  page.js(sound(6, 5, 0));
  await page.run(100);
  assert.deepEqual([page.types(6), page.players[0].blocks.length], [['accepted'], 1]);
});

test('a player the system interrupts takes no more than it had', async () => {
  const { page } = await sounding();
  page.js(sound(5, 5, 100));
  await page.run(100);
  Object.defineProperty(page.players[0], 'currentTime', { value: 0.05 });
  await page.run(5000);
  assert.deepEqual(page.types(5), []);
  page.js('stopSound(5)');
  await page.run(500);
  assert.deepEqual(page.types(5), ['undone']);
});

test('the microphone goes on while the sound comes and goes, and the sound while the microphone does', async () => {
  const { page, states, sent } = await sounding();
  const on = async (step) => { page.js(`startMicrophone(${step}, true)`); const track = page.asked.at(-1)(); await page.run(20); return track; };
  const first = await on(1);
  page.js(sound(5, 5, 100));
  await page.run(100);
  const [player] = page.players;
  assert.deepEqual([sent() === player.track, player.voices], [true, [first]]);
  // another one takes its place, and then there's none
  const second = await on(2);
  assert.deepEqual([sent() === player.track, player.voices, first.live], [true, [second], false]);
  // one the web view refuses changes nothing
  player.createMediaStreamSource = () => { throw new Error('No'); };
  await on(4);
  delete player.createMediaStreamSource;
  assert.deepEqual([page.types(4), player.voices, second.live], [['rejected'], [second], true]);
  page.js('stopMicrophone()');
  await page.run(20);
  assert.deepEqual([sent() === player.track, player.voices, second.live], [true, [], false]);
  const third = await on(3);
  assert.deepEqual([sent() === player.track, player.voices], [true, [third]]);
  const before = states();
  page.js('stopSound(5)');
  await page.run(20);
  assert.deepEqual([sent(), third.live, player.closed, states()], [third, true, true, before]);
  page.js('stopMicrophone()');
  await page.run(20);
  assert.equal(sent(), null);
});

test('a microphone that is just being taken when the sound ends is sent', async () => {
  const { page, states, sent } = await sounding();
  page.js(sound(5, 5, 100));
  await page.run(100);
  // WebRTC takes a moment, and the page only says that it's on after that
  page.js("const { sender } = media.audio, replace = sender.replaceTrack; sender.replaceTrack = (track) => replace(track).then(() => later(50))");
  page.js('startMicrophone(1, true)');
  const track = page.asked[0]();
  await page.run(20);
  assert.deepEqual([page.players[0].voices, states()], [[track], []]);
  page.js('stopSound(5)');
  await page.run(200);
  assert.deepEqual([sent(), track.live, states()], [track, true, ['ON']]);
});

test('other sound takes the place of the one before, whatever its rate, and that one is told', async () => {
  const { page, sent } = await sounding();
  page.js(sound(5, 5, 100));
  await page.run(80);
  page.js(sound(6, 6, 100, 1, 8000));
  page.js(sound(7, 5, 100));
  page.js('stopSound(5)');
  await page.run(400);
  assert.deepEqual([5, 6, 7].map((step) => page.types(step)), [['undone'], ['accepted'], ['undone']]);
  const [old, now] = page.players;
  assert.deepEqual([old.closed, now.closed, sent() === now.track, now.blocks.length], [true, false, true, 1]);
});

test('sound that nobody could hear, or that the web view refuses, leaves the microphone', async () => {
  for (const [prepare, reason] of [["media.audio.currentDirection = 'recvonly'", 'The other side takes no audio'], ["AudioContext = class { constructor() { throw 'No player'; } }", 'No player']]) {
    const { page, sent } = await sounding();
    page.js('startMicrophone(1, true)');
    const track = page.asked[0]();
    await page.run(20);
    page.js(prepare);
    page.js(sound(5, 5, 100));
    page.js('stopSound(5)');
    await page.run(20);
    assert.deepEqual(page.posts.filter((it) => it.key === 5).map((it) => [it.type, it.value]), [['rejected', reason]]);
    assert.deepEqual([sent(), track.live], [track, true]);
  }
});

test('an answer that turns the audio down ends the sound', async () => {
  const { page, sent } = await sounding();
  page.js(sound(5, 5, 100));
  await page.run(20);
  page.js("media.audio.currentDirection = 'recvonly'; each('answered')");
  await page.run(200);
  assert.deepEqual([page.types(5), sent(), page.players[0].closed], [['undone'], null, true]);
});

test('the sound gets more bits once nothing gets lost, and fewer when much does, for longer each time', async () => {
  const { page } = await sounding();
  const rate = () => page.js('media.audio.sender.rate');
  const after = async (ms, reported) => { page.reported = reported; await page.run(ms); return rate(); };
  page.js(sound(5, 5, 100));
  // an old web view that never says
  assert.equal(await after(10_000, null), null);
  // some loss, a clean line, some again, and too much
  assert.deepEqual([await after(4_000, 0.03), await after(2_500, 0), await after(10_000, 0.05), await after(2_500, 0.3)], [null, 128_000, 128_000, 32_000]);
  assert.deepEqual([await after(28_000, 0), await after(5_000, 0), await after(2_500, 0.3)], [32_000, 128_000, 32_000]);
  assert.deepEqual([await after(58_000, 0), await after(5_000, 0)], [32_000, 128_000]);
  // the microphone by itself is as it was; iOS takes no notice of a rate that's only left out
  page.js('stopSound(5)');
  await page.run(20);
  assert.equal(rate(), 32_000);
  assert.equal(await after(10_000, 0), 32_000);
});

test("the sound's rate isn't set while a description is on its way, as that can end the line", async () => {
  const { page } = await sounding();
  page.js(sound(5, 5, 100));
  page.reported = 0;
  await page.run(25_000);
  assert.equal(page.js('media.audio.sender.rate'), 128_000);
  page.js(`const real = pc.setRemoteDescription.bind(pc); let goOn; pc.setRemoteDescription = (it) => new Promise((done) => { goOn = () => done(real(it)); });
    offerAgain(8)`);
  await page.run(20);
  page.js(`accept(9, ${JSON.stringify(description({ version: 3, setup: 'passive', media: ['audio'] }))})`);
  await page.run(20);
  assert.equal(page.js('typeof goOn'), 'function');
  page.js('stopSound(5)');
  await page.run(20);
  assert.equal(page.js('media.audio.sender.rate'), 128_000);
  page.js('goOn()');
  await page.run(20);
  assert.equal(page.js('media.audio.sender.rate'), 32_000);
});

test('beside video, the sound only gets more bits if the network can take both', async () => {
  for (const [video, room, expected] of [['{}', 300_000, null], ['{}', 500_000, 128_000], ['null', 300_000, 128_000], ['{}', undefined, 128_000]]) {
    const { page } = await sounding();
    Object.assign(page, { reported: 0, room });
    page.js(`sent.video = ${video}`);
    page.js(sound(5, 5, 100));
    await page.run(15_000);
    assert.equal(page.js('media.audio.sender.rate'), expected);
  }
});

test('sound waits for an output, says so once, and goes on by itself when there is one, while the microphone is heard', async () => {
  const { page } = await sounding();
  // as in Chrome: one that gets no output stands still for good, and may even say that it runs
  let isFree = false, open = 0, most = 0;
  page.context.AudioContext = class extends page.context.AudioContext {
    runs = isFree;
    constructor() { super(); most = Math.max(most, ++open); }
    get currentTime() { return this.runs ? super.currentTime : 0; }
    async close() { open--; return super.close(); }
  };
  const warnings = () => page.posts.filter((it) => it.type === 'warn');
  page.js('startMicrophone(4, true)');
  const track = page.asked.at(-1)();
  await page.run(50);
  page.js(sound(5, 5, 100));
  await page.run(5500);
  assert.deepEqual([warnings(), page.types(5), page.js('sent.audio')], [[], [], track]);
  await page.run(60_000);
  assert.deepEqual([warnings().length, page.types(5), page.js('sent.audio'), most], [1, [], track, 1]);
  assert.match(warnings()[0].value, /^sound\n.*no sound output/);
  isFree = true;
  await page.run(5500);
  const player = page.players.at(-1);
  assert.deepEqual([page.types(5), player.blocks.length, page.js('sent.audio'), player.voices], [['accepted'], 1, player.track, [track]]);
  // one that ends meanwhile opens no more
  isFree = false;
  page.js(sound(6, 6, 100));
  await page.run(8000);
  page.js('stopSound(6)');
  await page.run(100);
  const before = page.players.length;
  await page.run(20_000);
  assert.deepEqual([page.players.length, page.types(6), open, page.js('sent.audio')], [before, ['undone'], 0, track]);
});

test('a web view that takes no bitrate plays the sound all the same', async () => {
  for (const refusal of ['() => { throw 1; }', "() => Promise.reject('No')"]) {
    const { page } = await sounding();
    page.js(`media.audio.sender.setParameters = ${refusal}`);
    page.reported = 0;
    page.js(sound(5, 5, 100));
    await page.run(5000);
    page.js(sound(6, 5, 100));
    await page.run(500);
    page.js('stopSound(5)');
    await page.run(500);
    assert.deepEqual([page.types(5), page.types(6), page.players[0].closed], [['accepted'], ['accepted'], true]);
  }
});

test('closing ends the sound at once, though messages still go out, and none starts after that', async () => {
  const { page, sent } = await sounding();
  page.js('startMicrophone(1, true)');
  page.asked[0]();
  page.js(sound(5, 5, 100));
  await page.run(80);
  page.send(0, 10);
  page.js('shut()');
  assert.deepEqual([sent(), page.types(0).includes('shut')], [null, false]);
  page.js(sound(6, 6, 100));
  await page.run(200);
  assert.deepEqual([page.types(5), page.types(6), page.players.length, page.players[0].closed], [['undone'], ['undone'], 1, true]);
});

test('sound and video are one stream where that keeps them together', async () => {
  const streams = (wants, before = '') => {
    const page = new Page({ code: WITH_SOUND });
    page.js(`${before}; wants = ${JSON.stringify(wants)}; answer({}, ${JSON.stringify(description({ media: ['audio', 'video'] }))})`);
    return page.run(20).then(() => page.js("['audio', 'video'].map((kind) => (media[kind] ? media[kind].sender.streams || [] : []))"));
  };
  const [[audio], [video]] = await streams({ audio: SENDS, video: SENDS });
  assert.ok(audio && audio === video);
  for (const [wants, before] of [[{ audio: SENDS, video: RECEIVES }], [{ audio: SENDS }], [{ audio: SENDS, video: SENDS }, 'window.webkit = {}']]) {
    assert.deepEqual(Array.from(await streams(wants, before), (it) => it.length), [0, 0]);
  }
  // a web view that can't say it still answers
  const cannot = 'const make = RTCPeerConnection.prototype.addTransceiver; RTCPeerConnection.prototype.addTransceiver = function (...all) { const line = make.apply(this, all); delete line.sender.setStreams; return line; }';
  assert.deepEqual(Array.from(await streams({ audio: SENDS, video: SENDS }, cannot), (it) => it.length), [0, 0]);
});

test("closing stops the other side's audio at once, though messages still go out, and it doesn't start again", async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ audio: RECEIVES })}; answer({}, ${JSON.stringify(description({ media: ['audio'] }))})`);
  await page.run(20);
  page.context.arriving = page.channel('main', { id: 0, readyState: 'open' });
  page.js('arrive(arriving)');
  page.context.arriving.open();
  await page.run(100);
  assert.equal(page.plays.paused, false);
  page.send(0, 10);
  page.js('shut()');
  assert.deepEqual([page.plays.paused, page.types(0).includes('shut')], [true, false]);
  // the app comes back on screen meanwhile
  page.shown();
  assert.equal(page.plays.paused, true);
});

test('a channel is drained though media goes on', async () => {
  const page = await connected();
  const channel = page.open(1, 'other');
  let media = 0;
  page.context.report = async () => new Map(Object.entries({
    pair: { type: 'candidate-pair', bytesSent: media * 1.1, bytesReceived: 0 },
    out: { type: 'outbound-rtp', bytesSent: media, headerBytesSent: media / 10 },
  }));
  page.js('pc.getStats = report');
  page.send(1, 10);
  page.js('closeChannel(1)');
  await page.run(5_000, { every: () => { media += 5_000; } });
  assert.equal(channel.readyState, 'closed');
});

test('stats a web view leaves out are empty', async () => {
  assert.deepEqual(await answered(await connected(), {}), ['', '', '', '', '']);
});

test('stats that fail are answered too', async () => {
  const page = await connected();
  page.context.report = () => Promise.reject(new Error('no stats'));
  page.js('pc.getStats = report; stats(7)');
  await page.run(20);
  assert.deepEqual(page.posts.at(-1), { type: 'stats', key: 7, value: '' });
});

test("no function of the page takes the name of another, or of one of the browser's that it uses", () => {
  const all = ['channels', 'peer', 'media', 'senders', 'limits', 'playing', 'audio', 'outputs', 'sound', 'tones', 'video', 'pictures', 'cryptor', 'encryption', 'codecs'].flatMap(names);
  assert.ok(all.length > 80);
  // two of the same would keep the page from starting
  assert.deepEqual(all.filter((name, i) => all.indexOf(name) !== i), []);
  assert.deepEqual(all.filter((name) => ['open', 'close', 'stop', 'focus', 'print', 'fetch', 'atob', 'btoa'].includes(name)), []);
});

/** What the page told about channels and the link, in order */
const course = (page) => page.posts.filter((it) => ['data', 'link', 'closed', 'refused', 'described', 'accepted', 'failed'].includes(it.type))
  .map((it) => `${it.type} ${it.key} ${it.value}`.trim());
const NONE = 'One of the sides takes no data channels';
test('an offer without a line for channels, or with one that is off, is told before anything else, and no channel waits', async () => {
  for (const [data, takes] of [[null, false], [0, false], [9, true], ['0 X webrtc-datachannel\r\na=bundle-only\r\na=x', true]]) {
    const page = new Page();
    page.js(`wants = ${JSON.stringify({ audio: RECEIVES })}; answer({}, ${JSON.stringify(description({ data, media: ['audio'] }))}, [[1, 'agreed', { negotiated: true, id: 5 }]])`);
    await page.run(20);
    page.js("openChannel(2, 'other', {})");
    assert.deepEqual(course(page), takes ? ['data 0 true', 'described 0'] : ['data 0 false', 'closed 1', 'described 0', `refused 2 ${NONE}`], `${data}`);
    // the first one decides
    const before = page.posts.length;
    await offers(page, 3, 'audio');
    assert.ok(!page.posts.slice(before).some((it) => it.type === 'data'));
    page.js('shut()');
    await page.run(20);
    if (!takes) assert.ok(page.types(0).includes('shut'));
  }
});

test('a channel opened before the answer waits for the main one, also where there is an empty description by then', async () => {
  for (const none of ['null', "{ type: '', sdp: '' }"]) {
    const page = await offering();
    page.js(`pc.remoteDescription = ${none}; openChannel(1, 'files', {})`);
    assert.deepEqual(page.types(1), []);
    page.channels[0].open();
    assert.deepEqual(page.channels.map((it) => it.label), ['main', 'files']);
  }
});

test('an answer that turns channels down is told before they close, and ends those that wait', async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ audio: SENDS })}; offer({}, 'main', {}, '', [])`);
  await page.run(20);
  page.js("openChannel(1, 'held', {})");
  page.js(`accept(1, ${JSON.stringify(description({ data: 0, media: ['audio recvonly'] }))})`);
  await page.run(20);
  assert.deepEqual(course(page), ['described 0', 'data 0 false', `refused 1 ${NONE}`, 'closed 0', 'accepted 1']);
  // one that is refused decides nothing
  const other = await offering();
  other.js("accept(1, 'No SDP')");
  other.js(`accept(2, ${JSON.stringify(description())})`);
  await other.run(20);
  assert.deepEqual(course(other).slice(-2), ['data 0 true', 'accepted 2']);
});

test('a first description with nothing for this side ends the connection, and says why', async () => {
  const none = 'The other side takes no data channels';
  for (const [code, wants, media, reason] of [
    // an app with channels only has nothing of audio, though a link would come up
    [DATA, null, ['audio'], none], [DATA, null, [], none],
    [SCRIPT, { audio: SENDS }, ['audio off'], none + ', audio or video'],
    // somebody may start to send later
    [SCRIPT, { audio: SENDS }, ['audio inactive'], null],
  ]) {
    const sdp = JSON.stringify(description({ data: 0, media }).replace('m=audio 9 X 0\r\na=mid:0\r\na=off', 'm=audio 0 X 0\r\na=mid:0\r\na=inactive'));
    const start = `${wants ? `wants = ${JSON.stringify(wants)}; ` : ''}`;
    const answering = new Page({ code });
    answering.js(`${start}answer({}, ${sdp}, [])`);
    await answering.run(20);
    const offering = new Page({ code });
    offering.js(`${start}offer({}, 'main', {}, '', [])`);
    await offering.run(20);
    offering.js(`accept(1, ${sdp})`);
    await offering.run(20);
    for (const [page, end] of [[answering, 'described'], [offering, 'accepted']]) {
      assert.deepEqual(page.posts.filter((it) => it.type === 'failed').map((it) => it.value), reason ? [reason] : [], `${media} ${end}`);
      if (page === answering) assert.equal(page.types(0).includes(end), !reason); else assert.equal(page.types(1).includes(end), !reason);
    }
  }
  // text that isn't a description leaves the offer as it is
  const page = await offering({ code: DATA });
  page.js("accept(1, 'No SDP')");
  await page.run(20);
  assert.ok(page.types(1).includes('rejected') && !page.types(0).includes('failed'));
});

test('a connection without a main channel offers none, and takes one the other side opens', async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ audio: SENDS })}; offer({}, null, null, 'a=tiny-webrtc-ids:-\\r\\n', [])`);
  await page.run(20);
  assert.equal(page.channels.length, 0);
  assert.ok(!page.posts.find((it) => it.type === 'sdp').value.includes('main-is-first'));
  page.context.arriving = page.channel('theirs', { id: 1, readyState: 'open' });
  page.js('arrive(arriving)');
  assert.deepEqual(page.posts.filter((it) => it.type === 'channel').map((it) => it.key), [0]);
});

test('the other side closing is told without a channel too, but not when this side does, or when other lines go on', async () => {
  // the others are what an offer does that ends the line all others share their way with, or the only one
  const another = 'pc.lines.push({ stopped: false, receiver: { transport: { state: "connected" } } })';
  for (const [change, isTold] of [['', true], ['shut()', false], ['pc.lines[0].receiver.transport = { state: "connected" }', false], [`pc.lines[0].stopped = true; ${another}`, false],
    ['pc.lines[0].stopped = true', true], ['pc.lines[0].stopped = true; pc.sctp = { transport: { state: "connected" } }', false]]) {
    const page = new Page();
    page.js(`wants = ${JSON.stringify({ audio: RECEIVES })}; var transport = { state: 'connected' }; RTCPeerConnection.prototype.make = RTCPeerConnection.prototype.addTransceiver;`);
    page.js('RTCPeerConnection.prototype.addTransceiver = function (...all) { const line = this.make(...all); line.receiver.transport = transport; return line; }');
    page.js(`answer({}, ${JSON.stringify(description({ data: null, media: ['audio'] }))}, [])`);
    await page.run(20);
    // it closes in the middle of a step
    page.js(`steps = steps.then(() => { transport.state = 'closed'; transport.onstatechange(); return later(20); }).then(() => { ${change} })`);
    await page.run(100);
    assert.equal(course(page).includes('link 0 closed'), isTold, change);
  }
});

test('a page without the scripts for audio and video connects, tells its stats and closes', async () => {
  const page = new Page({ code: DATA });
  page.js("offer({}, 'main', {})");
  await page.run(20);
  page.js(`accept(1, ${JSON.stringify(description())})`);
  await page.run(20);
  page.channels[0].open();
  page.js('stats(2)');
  await page.run(20);
  assert.ok(page.types(1).includes('accepted') && page.types(2).includes('stats'));
  page.js('shut()');
  await page.run(1_000);
  assert.ok(page.types(0).includes('shut'));
  assert.ok(!page.types(0).includes('failed'));
});

/**
 * What a page of Chrome `chrome` posts while it closes, and when, in ms: each line has a type, a channel, and the times of posts that follow each other
 * as the first, the last and how many. `closes` is when a channel's `close` was called, and `goodbye` when the connection's was.
 */
async function closing(chrome, scene) {
  const page = await connected({ chrome, onlyIce: chrome < 72, rate: 1_000_000 });
  link(page, 'connected');
  page.js("use(pc.createDataChannel('agreed', { negotiated: true, id: 5 }), 1)");
  const agreed = page.channels[1];
  agreed.open();
  await page.run(2_000);
  const start = page.now;
  const lines = [];
  const add = (type, key) => {
    const [at, last] = [page.now - start, lines.at(-1)];
    if (last && last.type === type && last.key === key) Object.assign(last, { to: at, count: last.count + 1 }); else lines.push({ type, key, from: at, to: at, count: 1 });
  };
  const { post } = page.context.TinyWebRtcBridge;
  page.context.TinyWebRtcBridge.post = (text) => { post(text); const it = page.posts.at(-1); add(it.type, it.key); };
  page.channels.forEach((it, key) => { const close = it.close; it.close = () => { add('closes', key); if (it.never) it.readyState = 'closing'; else close.call(it); }; });
  page.context.goodbye = () => add('goodbye', 0);
  page.js('pc.close = goodbye');
  await SCENES[scene](page, agreed);
  await page.run(150_000, { done: () => page.types(0).includes('shut') });
  return lines.map((it) => `${it.type} ${it.key}: ${it.from}${it.count > 1 ? `-${it.to} (${it.count})` : ''}`);
}

/** What happens while a page closes; a channel that `never` closes is one the other side didn't open, so that WebRTC waits forever */
const SCENES = {
  'at once': async (page) => { page.send(0, 10); page.send(1, 10); page.js('shut()'); },
  'after a while': async (page) => { page.send(0, 10); await page.run(9_000); page.js('shut()'); },
  'after a lot': async (page) => { for (let i = 0; i < 60; i++) page.send(0, 50_000); page.js('shut()'); },
  'after a lot, in a channel': async (page) => { for (let i = 0; i < 60; i++) page.send(0, 50_000); page.js('closeChannel(0)'); await page.run(9_000); page.js('shut()'); },
  'with lost packets': async (page) => { for (let i = 0; i < 30; i++) page.send(0, 50_000); page.js('shut()'); await stall(page, [400, 800, 1_600]); },
  'in an outage': async (page) => {
    for (let i = 0; i < 30; i++) page.send(0, 50_000);
    page.js('shut()');
    page.rate = 0;
    await page.run(5_000);
    link(page, 'disconnected');
    await page.run(5_000);
    link(page, 'connected');
    page.rate = 1_000_000;
  },
  'after an outage': async (page) => { page.send(0, 10); link(page, 'disconnected'); await page.run(5_000); link(page, 'connected'); page.js('shut()'); },
  'with an id nobody opened': async (page, agreed) => { agreed.never = true; page.js('shut()'); },
  'with an id nobody opened, used': async (page, agreed) => { agreed.never = true; page.send(1, 10); page.js('shut()'); },
  'with an id nobody opened, in an outage': async (page, agreed) => {
    agreed.never = true;
    page.send(1, 10);
    page.js('shut()');
    await page.run(6_000);
    link(page, 'disconnected');
    await page.run(5_000);
    link(page, 'connected');
  },
};

/** What 0.4.0's script did in each scene, in Chrome 69 and in Chrome 74 */
const AS_IN_0_4_0 = {
  'at once': ['sent 0: 0', 'sent 1: 0', 'closes 0: 250', 'closes 1: 250', 'closed 0: 560', 'closed 1: 560', 'goodbye 0: 560', 'shut 0: 560'],
  'after a while': ['sent 0: 0', 'closes 1: 9000', 'closes 0: 9250', 'closed 1: 9300', 'closed 0: 9560', 'goodbye 0: 9560', 'shut 0: 9560'],
  'after a lot': [
    'sent 0: 0-0 (60)', 'sending 0: 0', 'closes 1: 0', 'sending 0: 50-250 (5)', 'closed 1: 300', 'sending 0: 300-3300 (23)', 'closes 0: 3550',
    'closed 0: 3860', 'goodbye 0: 3860', 'shut 0: 3860',
  ],
  'after a lot, in a channel': [
    'sent 0: 0-0 (60)', 'sending 0: 0-3300 (29)', 'closes 0: 3550', 'closed 0: 3860', 'closes 1: 9000', 'closed 1: 9300', 'goodbye 0: 9300',
    'shut 0: 9300',
  ],
  'with lost packets': ['sent 0: 0-0 (30)', 'closes 1: 0', 'closes 0: 250', 'closed 1: 300', 'closed 0: 560', 'goodbye 0: 560', 'shut 0: 560'],
  'in an outage': ['sent 0: 0-0 (30)', 'closes 1: 0', 'closes 0: 250', 'closed 1: 300', 'closed 0: 560', 'goodbye 0: 560', 'shut 0: 560'],
  'after an outage': [
    'sent 0: 0', 'link 0: 0', 'needed 0: 2000', 'link 0: 5000', 'closes 1: 5000', 'sending 0: 5000', 'closes 0: 5250', 'closed 1: 5300',
    'closed 0: 5560', 'goodbye 0: 5560', 'shut 0: 5560',
  ],
  'with an id nobody opened': ['closes 0: 0', 'closes 1: 0', 'closed 0: 300', 'closed 1: 10000', 'goodbye 0: 10000', 'shut 0: 10000'],
  'with an id nobody opened, used': [
    'sent 1: 0', 'closes 0: 0', 'closes 1: 250', 'closed 0: 300', 'closed 1: 10250', 'goodbye 0: 10250', 'shut 0: 10250',
  ],
  'with an id nobody opened, in an outage': [
    'sent 1: 0', 'closes 0: 0', 'closes 1: 250', 'closed 0: 300', 'sending 0: 11000-80000 (70)', 'closed 1: 80250', 'goodbye 0: 80250',
    'shut 0: 80250',
  ],
};

for (const chrome of [69, 74]) {
  for (const scene of Object.keys(SCENES)) {
    test(`Chrome ${chrome} closes ${scene} as in 0.4.0`, async () => {
      assert.deepEqual(await closing(chrome, scene), AS_IN_0_4_0[scene]);
    });
  }
}

/** The page's script for connections that like some codecs better */
const WITH_CODECS = [SCRIPT, 'const without = /h265/i;', script('codecs', 'PeerPage')].join('\n');

/** A line of an SDP for video with VP8, VP9 and H.264, each with what repeats it, and the rest that Chrome has */
const VIDEO = ['m=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99 100 101 127 125', 'a=mid:0', 'a=rtpmap:96 VP8/90000', 'a=rtpmap:97 rtx/90000', 'a=fmtp:97 apt=96', 'a=rtpmap:98 VP9/90000',
  'a=fmtp:98 profile-id=0', 'a=rtpmap:99 rtx/90000', 'a=fmtp:99 apt=98', 'a=rtpmap:100 H264/90000', 'a=rtpmap:101 rtx/90000', 'a=fmtp:101 apt=100', 'a=rtpmap:127 red/90000',
  'a=rtpmap:125 H264/90000', ''].join('\r\n');
const AUDIO = ['m=audio 9 UDP/TLS/RTP/SAVPF 111 63 9 0 8', 'a=rtpmap:111 opus/48000/2', 'a=rtpmap:63 red/48000/2', 'a=fmtp:63 111/111', 'a=rtpmap:9 G722/8000', 'a=rtpmap:0 PCMU/8000',
  'a=rtpmap:8 PCMA/8000', ''].join('\r\n');

test('the codecs an app likes come first in a description, with what repeats them, and nothing else changes', () => {
  const page = new Page({ code: WITH_CODECS });
  const inOrder = (sdp, kind, ...names) => page.js(`inOrder(${JSON.stringify(sdp)}, '${kind}', ${JSON.stringify(names)})`);
  const sdp = 'v=0\r\n' + AUDIO + VIDEO;
  const first = (text, kind) => new RegExp(`^m=${kind} \\S+ \\S+ (.*)\\r$`, 'm').exec(text)[1];
  for (const [names, expected] of [
    [['H264', 'VP9'], '100 101 125 98 99 96 97 127'], [['AV1', 'VP9'], '98 99 96 97 100 101 127 125'], [['AV1'], '96 97 98 99 100 101 127 125'], [[], '96 97 98 99 100 101 127 125'],
  ]) {
    const text = inOrder(sdp, 'video', ...names);
    assert.equal(first(text, 'video'), expected);
    assert.equal(text.replace(/^m=video.*$/m, ''), sdp.replace(/^m=video.*$/m, ''));
  }
  assert.equal(first(inOrder(sdp, 'audio', 'PCMA', 'OPUS'), 'audio'), '8 111 63 9 0'.replace('111 63', '111').replace('9 0', '63 9 0'));
  // a line that ended, and one with other line ends
  assert.equal(inOrder('v=0\r\nm=video 0 X 0\r\n', 'video', 'VP9'), 'v=0\r\nm=video 0 X 0\r\n');
  assert.equal(first(inOrder(VIDEO.replaceAll('\r', ''), 'video', 'VP9').replaceAll('\n', '\r\n'), 'video'), '98 99 96 97 100 101 127 125');
});

test('a very long description does not keep a page busy that picks codecs or remembers what belonged to earlier ones', () => {
  const page = new Page({ code: [SCRIPT, script('video', 'VideoScript'), script('codecs', 'PeerPage')].join('\n') });
  const long = (what) => Array.from({ length: 40_000 }, (_, i) => what(i)).join('');
  const types = `m=video 9 X ${long((i) => `${i} `)}\r\na=mid:0\r\n`;
  for (const [what, sdp, run] of [
    ['one codec again and again', types + long((i) => `a=rtpmap:${i} VP8/90000\r\n`), "inOrder(sdp, 'video', ['VP8', 'H264'])"],
    ['what repeats it', types + 'a=rtpmap:0 VP8/90000\r\n' + long((i) => `a=fmtp:${i} apt=0\r\n`), "inOrder(sdp, 'video', ['VP8', 'H264'])"],
    ['a codec that is left out', types + long((i) => `a=rtpmap:${i} ${i ? 'H265' : 'VP8'}/90000\r\n`), 'prepare(sdp)'],
    ['names of ways through the network', long((i) => `a=ice-ufrag:${i}\r\n`), "forget(sdp, sdp + 'a=ice-ufrag:x')"],
  ]) {
    const from = process.cpuUsage();
    page.js(`{ const sdp = ${JSON.stringify('v=0\r\n' + sdp)}; ${run}; }`);
    const { user, system } = process.cpuUsage(from), ms = (user + system) / 1000;
    if (process.env.TIMES) console.log(what, Math.round(ms));
    assert.ok(ms < 1000, `${what}: ${Math.round(ms)} ms`);
  }
});

/** A page, of iOS if it `isIos`, that likes `codecs` for the video it sends if there are any, and is connected with a side that takes all of them, whose encoders are `encodes`: how many pictures come out of 30 */
async function filming(codecs, encodes, { chrome = 124, isIos = false } = {}) {
  const page = new Page({ code: WITH_CODECS, chrome });
  if (isIos) page.js('window.webkit = {}');
  page.js(`players.video = { start() {}, end() {} }; wants = ${JSON.stringify({ video: { ...SENDS, codecs } })}; offer({}, 'main', {})`);
  await page.run(20);
  const theirs = description({ setup: 'passive' }) + VIDEO;
  page.js(`accept(1, ${JSON.stringify(theirs)}); pc.iceGatheringState = 'complete'; pc.connectionState = 'connected'; sent.video = {}`);
  await page.run(20);
  const taken = [];
  const counts = { taken: 0, encoded: 0 };
  /** What WebRTC sends with: the first in the other side's description */
  const used = () => {
    const text = page.js('pc.remoteDescription.sdp'), number = /^m=video \S+ \S+ (\d+)/m.exec(text)[1];
    return new RegExp(`^a=rtpmap:${number} (\\w+)`, 'm').exec(text)[1];
  };
  const run = (ms, limited = 'none', targetBitrate = undefined) => page.run(ms, {
    every: () => {
      const codec = used();
      if (taken.at(-1) !== codec) taken.push(codec);
      if (page.now % 1000 === 0) { counts.taken += 30; counts.encoded += encodes[codec]; }
      page.more = {
        out: { type: 'outbound-rtp', kind: 'video', codecId: 'codec', framesEncoded: counts.encoded, qualityLimitationReason: limited, targetBitrate, bytesSent: counts.encoded },
        source: { type: 'media-source', kind: 'video', frames: counts.taken }, codec: { mimeType: 'video/' + codec },
      };
    },
  });
  await run(50);
  return { page, taken, run, theirs };
}

test('a codec whose encoder gives no picture makes room for the next one, without the other side, and the log says so once', async () => {
  const { page, taken, run } = await filming(['H264', 'VP9'], { H264: 0, VP9: 30, VP8: 30 });
  const before = page.posts.length;
  await run(20_000);
  assert.deepEqual(taken, ['H264', 'VP9']);
  const more = page.posts.slice(before).filter((it) => it.type !== 'link');
  assert.deepEqual(more.map((it) => it.type), ['warn'], JSON.stringify(more));
  assert.match(more[0].value, /^H264\nNo picture comes out of the encoder for H264, so the next codec is used$/);
  assert.equal(page.js('pc.signalingState'), 'stable');
  // the app's next offer and the other side's go on from there, with the same order
  page.js('offerAgain(5)');
  await run(20);
  page.js(`accept(6, ${JSON.stringify(description({ version: 3, setup: 'passive' }) + VIDEO)})`);
  await run(5000);
  assert.ok(page.types(5).includes('described'));
  assert.equal(page.types(6).at(-1), 'accepted');
  assert.deepEqual(taken, ['H264', 'VP9']);
});

test('without another codec in the list, the web view goes on with one of its own, and gives up if none works', async () => {
  const { taken, run, page } = await filming(['H264'], { H264: 0, VP9: 0, VP8: 0 });
  await run(60_000);
  assert.deepEqual(taken, ['H264', 'VP8', 'VP9', 'VP8']);
  assert.deepEqual(page.posts.filter((it) => it.type === 'warn').map((it) => it.value.split('\n')[0]), ['H264', 'VP8', 'VP9', 'pictures']);
  const looks = page.looks;
  await run(10_000);
  assert.equal(page.looks, looks);
  assert.equal(page.js('pc.signalingState'), 'stable');
});

test('a codec stays if its pictures come out, are only few, wait for the network, or nobody can tell', async () => {
  for (const [encodes, limited, change] of [[30, 'none'], [1, 'none']]) {
    const { taken, run } = await filming(['H264'], { H264: encodes, VP8: 30 });
    await run(20_000, limited);
    assert.deepEqual(taken, ['H264']);
  }
  // it worked, and then the network has no room for any
  const encoders = { H264: 30, VP8: 30 };
  const paused = await filming(['H264'], encoders);
  await paused.run(5000);
  encoders.H264 = 0;
  await paused.run(20_000, 'bandwidth');
  assert.deepEqual(paused.taken, ['H264']);
  // and one that breaks later is found out as well
  await paused.run(30_000);
  assert.deepEqual(paused.taken, ['H264', 'VP8']);
});

test('a codec stays while the other side takes no video, whose camera is off then, and is watched again after that', async () => {
  // with the camera's own script, as it's what turns that off
  const page = new Page({ code: [SCRIPT, script('video', 'VideoScript'), script('codecs', 'PeerPage')].join('\n') });
  Object.assign(page.context.document, { createElement: () => ({ style: {}, setAttribute() {}, play: async () => {}, remove() {} }), body: { appendChild() {} } });
  page.js(`wants = ${JSON.stringify({ video: { ...SENDS, codecs: ['H264'] } })}; offer({}, 'main', {})`);
  await page.run(20);
  const theirs = (version, direction) => JSON.stringify(description({ version, setup: version === 2 ? 'passive' : 'actpass' }) + VIDEO + `a=${direction}\r\n`);
  const films = async (step) => {
    page.js(`startCamera(${step}, { facingMode: 'user' })`);
    const camera = page.asked.at(-1)();
    await page.run(50);
    assert.deepEqual([page.types(step).at(-1), page.js('sent.video')], ['accepted', camera]);
    return camera;
  };
  page.js(`accept(1, ${theirs(2, 'recvonly')}); pc.iceGatheringState = 'complete'; pc.connectionState = 'connected'; media.video.currentDirection = 'sendonly'`);
  await page.run(20);
  const camera = await films(2);
  let taken = 0, encoded = 0, works = true;
  const run = (ms) => page.run(ms, {
    every: () => {
      // as WebRTC does: the source goes on as long as there's a track, and nothing is encoded for a side that doesn't take it
      if (page.now % 1000 === 0 && page.js('sent.video')) { taken += 30; if (works && page.js("isReceived('video')")) encoded += 30; }
      page.more = {
        out: { type: 'outbound-rtp', kind: 'video', codecId: 'codec', framesEncoded: encoded, qualityLimitationReason: 'none' },
        source: { type: 'media-source', kind: 'video', frames: taken }, codec: { mimeType: 'video/H264' },
      };
    },
  });
  const warnings = () => page.posts.filter((it) => it.type === 'warn').length;
  await run(6000);
  page.js(`media.video.currentDirection = 'inactive'; answerAgain(3, ${theirs(3, 'inactive')})`);
  await run(100);
  assert.deepEqual([page.types(3).at(-1), camera.live, page.js('sent.video')], ['described', false, null]);
  // also if something were still sent
  page.js('sent.video = {}');
  await run(60_000);
  assert.equal(warnings(), 0);
  page.js(`sent.video = null; media.video.currentDirection = 'sendonly'; answerAgain(4, ${theirs(4, 'recvonly')})`);
  await run(100);
  await films(5);
  await run(10_000);
  assert.equal(warnings(), 0);
  // and one that's stuck is still found out
  works = false;
  await run(40_000);
  assert.deepEqual(page.posts.filter((it) => it.type === 'warn').map((it) => it.value.split('\n')[0]), ['H264', 'pictures']);
});

test('on iOS, a codec whose encoder gives no picture makes room for the next one also if the app likes none better', async () => {
  for (const [isIos, expected] of [[true, ['VP8', 'VP9']], [false, ['VP8']]]) {
    const { page, taken, run } = await filming(undefined, { VP8: 0, VP9: 30 }, { isIos });
    await run(20_000);
    assert.deepEqual(taken, expected);
    assert.equal(page.posts.filter((it) => it.type === 'warn').length, expected.length - 1);
  }
});

test('on iOS, a codec that has room and gives no picture any more makes room for the next one, though WebKit says that there is none', async () => {
  for (const [isIos, target, expected] of [[true, 2_083_333, ['H264', 'VP8']], [true, undefined, ['H264']], [false, 2_083_333, ['H264']]]) {
    const encoders = { H264: 30, VP8: 30 };
    const { taken, run } = await filming(['H264'], encoders, { isIos });
    await run(5000, 'bandwidth', target);
    encoders.H264 = 0;
    await run(40_000, 'bandwidth', target);
    assert.deepEqual(taken, expected);
  }
});

test('on iOS, the web view gets to see a level of H.264 that takes large pictures, and nobody else does', async () => {
  const h264 = (...levels) => VIDEO + levels.map((it, i) => `a=fmtp:${i ? 125 : 100} level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=${it}\r\n`).join('');
  const page = new Page({ code: `${WITH_CODECS}\nconst h264Level = 51;\n${script('levels', 'PeerPage')}` });
  page.js(`players.video = { start() {}, end() {} }; wants = ${JSON.stringify({ video: SENDS })}; offer({}, 'main', {})`);
  await page.run(20);
  const sdp = description({ setup: 'passive' }) + h264('640c1f', '42E01F');
  page.js(`accept(1, ${JSON.stringify(sdp)})`);
  await page.run(20);
  // all of the rest stays, also the profile
  assert.equal(page.js('pc.remoteDescription.sdp'), sdp.replace('640c1f', '640c33').replace('42E01F', '42E033'));
  assert.equal(page.js('theirs'), sdp);
  // and in an offer, in which a higher one stays
  const more = description({ version: 3 }) + h264('640034', '42e033');
  page.js(`answerAgain(2, ${JSON.stringify(more)})`);
  await page.run(20);
  assert.equal(page.types(2).at(-1), 'described');
  assert.equal(page.js('pc.remoteDescription.sdp'), more);
  // one below 3.1 isn't a browser's and may be meant, also the 1b of the last
  const small = description({ version: 4 }) + h264('42e00d', '42e014', '42f00b');
  page.js(`answerAgain(3, ${JSON.stringify(small)})`);
  await page.run(20);
  assert.equal(page.types(3).at(-1), 'described');
  assert.equal(page.js('pc.remoteDescription.sdp'), small);
});

test('while an offer is on its way, the other codec waits for its answer', async () => {
  const { page, taken, run } = await filming(['H264'], { H264: 0, VP8: 30 });
  page.js('offerAgain(5)');
  await run(20_000);
  assert.deepEqual([taken, page.js('pc.signalingState')], [['H264'], 'have-local-offer']);
  page.js(`accept(6, ${JSON.stringify(description({ version: 3, setup: 'passive' }) + VIDEO)})`);
  await run(100);
  assert.deepEqual([taken, page.types(6).at(-1)], [['H264', 'VP8'], 'accepted']);
});

test('the other side is asked for the same codecs, with what the web view has for it', async () => {
  const page = new Page({ code: WITH_CODECS });
  page.js(`wants = { audio: { most: 1, sends: true, codecs: ['PCMU'] }, video: { most: 1, sends: true, codecs: ['AV1', 'H264'] } }`);
  const codecs = (kind, ...names) => JSON.stringify(names.map((it) => ({ mimeType: `${kind}/${it}` })));
  const asks = (kind, all) => page.js(`inFavor('${kind}', ${all}).map((it) => it.mimeType).join(' ')`);
  assert.equal(asks('video', codecs('video', 'VP8', 'rtx', 'VP9', 'H264', 'red', 'H264')), 'video/H264 video/H264 video/VP8 video/rtx video/VP9 video/red');
  assert.equal(asks('audio', codecs('audio', 'opus', 'red', 'PCMU')), 'audio/PCMU audio/opus audio/red');
  // Chrome 74, whose own description says it
  page.js(`connect({}); pc.createOffer = async () => ({ type: 'offer', sdp: ${JSON.stringify('v=0\r\n' + AUDIO + VIDEO)} }); askFor(); askFor()`);
  const sdp = await page.js("pc.createOffer().then((it) => it.sdp)");
  assert.match(sdp, /^m=audio \S+ \S+ 0 111 63 9 8\r$/m);
  assert.match(sdp, /^m=video \S+ \S+ 100 101 125 96 97 98 99 127\r$/m);
});

test('a limit counts at once and after each description, and without one the usual rate does', async () => {
  for (const [isIos, free] of [[false, undefined], [true, 2_500_000]]) {
    const page = new Page();
    if (isIos) page.js('window.webkit = {}');
    page.js(`wants = ${JSON.stringify({ audio: { ...SENDS, limit: 12_000 }, video: { ...SENDS, limit: 300_000 } })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
    await page.run(20);
    page.js(`accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['audio', 'video'] }))})`);
    await page.run(20);
    // as WebRTC keeps them, with nothing left of what was there before
    page.js('pc.lines.forEach(({ sender }) => { sender.setParameters = async ({ encodings }) => { sender.rate = encodings[0].maxBitrate; }; })');
    const rates = () => page.js('[media.audio.sender.rate, media.video.sender.rate].join()');
    assert.equal(rates(), '12000,300000');
    page.js("limit(2, 'video', 150000); limit(3, 'audio', 500000)");
    await page.run(20);
    // no more than WebRTC gives a voice by itself
    assert.equal(rates(), '32000,150000');
    page.js("limit(4, 'video', null); limit(5, 'audio', null)");
    await page.run(20);
    assert.equal(rates(), `32000,${free ?? ''}`);
    assert.deepEqual([2, 3, 4, 5].map((it) => page.types(it).join()), Array(4).fill('accepted'));
  }
});

test('a page that has no limit gets the script for it with the first one, and again with each', async () => {
  const page = new Page({ code: [DATA, script('media', 'PeerPage')].join('\n') });
  page.js(`wants = ${JSON.stringify({ video: SENDS })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
  await page.run(20);
  // as the app sends them, one of them before there's an answer
  const limits = (step, most) => page.js(`${script('senders', 'PeerPage')}\n${script('limits', 'PeerPage')}\nlimit(${step}, 'video', ${most})`);
  limits(2, 300_000);
  limits(3, 200_000);
  page.js('media.video.sender.rate = null');
  page.js(`accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['video'] }))})`);
  await page.run(20);
  // the answer has it done again, once
  assert.deepEqual([page.js('media.video.sender.rate'), page.types(2), page.types(3)], [200_000, ['accepted'], ['accepted']]);
  assert.equal(page.js('extras.answered.length'), new Page({ code: [DATA, script('media', 'PeerPage')].join('\n') }).js('extras.answered.length') + 1);
  limits(4, null);
  await page.run(20);
  assert.deepEqual(page.types(4), ['accepted']);
});

test('a connection only ends, and only takes the next description, once a limit was set, or after a while', async () => {
  for (const [what, does] of [['shut()', 'close'], ['offerAgain(9)', 'createOffer']]) {
    for (const ends of [true, false]) {
      const page = new Page(), said = [];
      page.js(`wants = ${JSON.stringify({ video: SENDS })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
      await page.run(20);
      page.js(`accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['video'] }))})`);
      await page.run(20);
      page.context.said = said;
      page.js(`const real = pc.${does}.bind(pc); pc.${does} = (...all) => { said.push('${does}'); return real(...all); };
        let done; media.video.sender.setParameters = () => { said.push('set'); return new Promise((it) => { done = it; }); }; limit(2, 'video', 300000)`);
      // the app's calls come one by one
      await page.run(1);
      page.js(what);
      // the channel closes first, which takes its time
      if (what === 'shut()') page.js('channels.clear()');
      await page.run(100);
      assert.deepEqual(said, ['set'], what);
      if (ends) page.js('done()');
      await page.run(what === 'shut()' ? 8000 : 400);
      assert.deepEqual(said.slice(0, 2), ['set', does], `${what} ${ends}`);
    }
  }
});

test('a limit is only set once the description on its way is there, as that can end the line', async () => {
  const page = new Page(), said = [];
  page.js(`wants = ${JSON.stringify({ video: SENDS })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
  await page.run(20);
  page.context.said = said;
  page.js(`const real = pc.setRemoteDescription.bind(pc); let goOn;
    pc.setRemoteDescription = (it) => new Promise((done) => { goOn = () => { said.push('described'); done(real(it)); }; });
    media.video.sender.setParameters = async () => { said.push('set'); };
    accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['video'] }))})`);
  await page.run(20);
  page.js("limit(2, 'video', 300000)");
  await page.run(20);
  assert.deepEqual([said, page.types(2)], [[], []]);
  page.js('goOn()');
  await page.run(20);
  assert.deepEqual([said[0], page.types(1), page.types(2)], ['described', ['accepted'], ['accepted']]);
});

test('a limit the web view refuses for good leaves the one before, and one it refuses once counts', async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ video: { ...SENDS, limit: 300_000 } })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
  await page.run(20);
  page.js("let refusals = 1; const real = media.video.sender.setParameters; media.video.sender.setParameters = async (it) => { if (refusals-- > 0) throw 'Not now'; return real(it); }");
  page.js("limit(2, 'video', 150000)");
  await page.run(1000);
  assert.deepEqual([page.types(2), page.js('media.video.sender.rate')], [['accepted'], 150_000]);
  page.js("refusals = Infinity; limit(3, 'video', 100000)");
  await page.run(2000);
  assert.deepEqual([page.types(3), page.js('wants.video.limit')], [['rejected'], 150_000]);
  // before there's a step for it, nothing waits
  page.js("limit(0, 'video', 100000)");
  await page.run(2000);
  assert.ok(!page.posts.some((it) => it.key === 0 && ['accepted', 'rejected'].includes(it.type)));
  assert.equal(page.js('wants.video.limit'), 100_000);
});

test('the last of several quick limits counts, though an older one is set after it', async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ video: { ...SENDS } })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
  await page.run(20);
  page.js("let setTimes = 0; const real = media.video.sender.setParameters; media.video.sender.setParameters = async (it) => { if (++setTimes === 2) throw 'Not now'; return real(it); }");
  for (const [step, most] of [[2, 150_000], [3, 160_000], [4, 170_000]]) {
    page.js(`limit(${step}, 'video', ${most})`);
    await page.run(20);
  }
  await page.run(1000);
  assert.deepEqual([page.types(2), page.types(3), page.types(4), page.js('setTimes')], [['accepted'], ['accepted'], ['accepted'], 4]);
  assert.equal(page.js('media.video.sender.rate'), 170_000);
});

test('a limit that is refused for good is not left there by another one that came meanwhile', async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ video: { ...SENDS, limit: 300_000 } })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
  await page.run(20);
  page.js("let setTimes = 0; const real = media.video.sender.setParameters; media.video.sender.setParameters = async (it) => { if (++setTimes < 5) throw 'Not now'; return real(it); }");
  page.js("limit(3, 'video', 100000)");
  await page.run(500);
  page.js("setTimes = 9; keepLimit('video'); setTimes = 0");
  await page.run(20);
  page.js('setTimes = 3');
  await page.run(1000);
  assert.deepEqual([page.types(3), page.js('wants.video.limit'), page.js('media.video.sender.rate')], [['rejected'], 300_000, 300_000]);
});

/** A page that sends video with this `limit`, once it has its answer; `said` is what the web view was told, and a rate is only set once `done` is called */
async function limited(limit) {
  const page = new Page(), said = page.context.said = [];
  page.js(`wants = ${JSON.stringify({ video: { ...SENDS, limit } })}; players.video = { start() {}, end() {} }; offer({}, 'main', {})`);
  await page.run(20);
  page.js(`accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['video'] }))})`);
  await page.run(20);
  page.js(`let done; media.video.sender.setParameters = ({ encodings: [{ maxBitrate }] }) => { said.push(maxBitrate); return new Promise((it) => { done = () => { said.push('done'); it(); }; }); };
    { const close = pc.close.bind(pc); pc.close = () => { said.push('close'); close(); }; const make = pc.createOffer.bind(pc); pc.createOffer = (...all) => { said.push('createOffer'); return make(...all); }; }`);
  /** As the app sends each limit */
  const again = (then) => page.js(`${script('senders', 'PeerPage')}\n${script('limits', 'PeerPage')}\n${then}`);
  return { page, said, again };
}

test('the script of a second limit knows what the first one is still setting', async () => {
  // a second one waits for the first
  let { page, said, again } = await limited();
  again("limit(2, 'video', 100000)");
  await page.run(20);
  again("limit(3, 'video', 200000)");
  await page.run(20);
  assert.deepEqual(said, [100_000]);
  page.js('done()');
  await page.run(20);
  assert.deepEqual(said, [100_000, 'done', 200_000]);
  // and so do the next description and the end of the connection, which can take a line along
  for (const [what, does, ms] of [['offerAgain(9)', 'createOffer', 0], ['channels.clear(); shut()', 'close', 8000]]) {
    ({ page, said, again } = await limited());
    // how long it takes if nothing is being set
    page.js(what);
    await page.run(ms + 20);
    assert.deepEqual(said, [does]);
    ({ page, said, again } = await limited());
    again("limit(2, 'video', 100000)");
    await page.run(20);
    again('');
    page.js(what);
    await page.run(ms ? 100 : 200);
    assert.deepEqual(said, [100_000], what);
    page.js('done()');
    await page.run(ms + 20);
    assert.deepEqual(said, [100_000, 'done', does], what);
  }
  // whoever waits already goes first
  for (let turns = 0; turns < 20; turns++) {
    ({ page, said, again } = await limited());
    again("limit(2, 'video', 100000)");
    await page.run(20);
    page.js("whenSet(() => said.push('first'))");
    again('done()');
    for (let i = 0; i < turns; i++) await null;
    page.js("whenSet(() => said.push('second'))");
    await page.run(20);
    assert.deepEqual(said, [100_000, 'done', 'first', 'second'], `${turns} turns later`);
  }
});

test('no limit is set any more once the connection ends, and nobody is told that those that wait do not count', async () => {
  const { page, said } = await limited(300_000);
  page.js("limit(2, 'video', 100000); limit(3, 'video', 200000); keepLimits(); keepLimits()");
  await page.run(20);
  assert.deepEqual(said, [200_000]);
  page.js('shut(); channels.clear(); done()');
  await page.run(8000);
  assert.deepEqual(said, [200_000, 'done', 'close']);
  assert.deepEqual(page.posts.filter((it) => it.type === 'warn'), []);
});

test('if several limits are refused, the last one that was not counts again', async () => {
  const { page } = await limited(300_000), limit = () => page.js('wants.video.limit');
  page.js("media.video.sender.setParameters = async () => { throw 'Not now'; }; limit(2, 'video', 100000); limit(3, 'video', 200000)");
  await page.run(5000);
  assert.deepEqual([page.types(2), page.types(3), limit()], [['rejected'], ['rejected'], 300_000]);
  page.js("media.video.sender.setParameters = async () => {}; limit(4, 'video', 150000)");
  await page.run(20);
  page.js("media.video.sender.setParameters = async () => { throw 'Not now'; }; limit(5, 'video', null); limit(6, 'video', 200000)");
  await page.run(5000);
  assert.deepEqual([page.types(4), page.types(5), page.types(6), limit()], [['accepted'], ['rejected'], ['rejected'], 150_000]);
  // the same one again, of which only the first is refused
  page.js("limit(7, 'video', 90000); limit(8, 'video', 90000)");
  for (let i = 0; i < 500 && !page.types(7).length; i++) await page.run(10);
  page.js('media.video.sender.setParameters = async () => {}');
  await page.run(1000);
  assert.deepEqual([page.types(7), page.types(8), limit()], [['rejected'], ['accepted'], 90_000]);
});

test('stats say what this side sends with', async () => {
  const page = await answers({ audio: SENDS }, 'audio');
  page.more = {
    a: { type: 'outbound-rtp', codecId: 'opus', bytesSent: 5 }, b: { type: 'outbound-rtp', codecId: 'vp8', bytesSent: 0 }, c: { type: 'outbound-rtp', codecId: 'vp8', bytesSent: 5, isRemote: true },
    opus: { mimeType: 'audio/opus' }, vp8: { mimeType: 'video/VP8' },
  };
  page.js('stats(7)');
  await page.run(20);
  assert.deepEqual(page.posts.at(-1).value.split('\n').filter((it) => it.startsWith('codec')), ['codec AUDIO OPUS']);
});

test('a page tells which codecs the web view has, also if it does not know the question', () => {
  const page = new Page({ code: script('support', 'PeerPage') });
  page.js('tellSupport()');
  assert.equal(page.posts.at(-1).value, '\n\n\ntrue');
  page.context.RTCRtpSender = { getCapabilities: (kind) => ({ codecs: [{ mimeType: kind === 'video' ? 'video/VP8' : 'audio/opus' }] }) };
  page.context.RTCRtpReceiver = { getCapabilities: () => ({ codecs: [{ mimeType: 'video/VP8' }, { mimeType: 'video/AV1' }] }) };
  page.js('tellSupport()');
  assert.deepEqual(page.posts.at(-1), { type: 'support', key: 0, value: 'VP8\nVP8 AV1\nOPUS\ntrue' });
  const old = new Page({ code: DATA + '\n' + script('support', 'PeerPage'), chrome: 90 });
  old.js('tellSupport()');
  assert.ok(old.posts.at(-1).value.endsWith('\nfalse'));
});

/** A page that can send dial tones, connected with a side that takes them, or not if `takes` says so; `chrome` sends them as WebRTC does. `heard` has what the other side got, and when. Sound
 * only goes out `late` ms after something makes it */
async function dialing({ takes = true, wants = SENDS, late = 0 } = {}) {
  const page = new Page({ code: WITH_SOUND + '\n' + script('clocks', 'PeerPage') + '\n' + script('tones', 'PeerPage') });
  page.js(`wants = ${JSON.stringify({ audio: wants })}; offer({}, 'main', {})`);
  await page.run(20);
  page.js(`accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['audio'] }))})`);
  await page.run(20);
  page.js("pc.connectionState = 'connected'; pc.lines[0].currentDirection = 'sendrecv'");
  const heard = [], beside = [];
  let packets = 0, asked = page.now;
  page.context.sentAudio = async () => {
    const track = page.js('sent.audio'), player = page.players.find((it) => it.track === track);
    const isSounding = track && (!player || player.currentTime > late / 1000);
    if (isSounding) packets += (page.now - asked) / 20;
    asked = page.now;
    return new Map([['out', { type: 'outbound-rtp', kind: 'audio', packetsSent: Math.floor(packets) }], ['picture', { type: 'outbound-rtp', kind: 'video', packetsSent: page.now }]]);
  };
  page.js('pc.getStats = sentAudio');
  page.context.performance = { now: () => page.now };
  let left = '', series = 0;
  page.context.dtmf = {
    canInsertDTMF: takes, ontonechange: null,
    insertDTMF(tones, duration, gap) {
      left = tones;
      const its = ++series;
      const next = () => {
        if (its !== series) return;
        const tone = left[0] ?? '';
        left = left.slice(1);
        if (tone) { heard.push(tone); beside.push(page.js('sent.audio')); }
        this.ontonechange?.({ tone });
        if (tone) page.timers.push({ at: page.now + (tone === ',' ? 2000 : duration + gap), block: next });
      };
      if (tones) page.timers.push({ at: page.now, block: next });
    },
  };
  page.js('media.audio.sender.dtmf = dtmf');
  return { page, heard, beside };
}

test('dial tones are over once the web view says so, with silence beside them if nothing else is sent', async () => {
  const { page, heard, beside } = await dialing();
  page.js("sendTones(5, '12,#', 100, 70)");
  await page.run(300);
  // the silence goes first
  assert.deepEqual(heard, []);
  await page.run(2500);
  assert.deepEqual([heard.join(''), page.types(5)], ['12,#', []]);
  await page.run(300);
  assert.deepEqual(page.types(5), ['accepted']);
  assert.ok(beside.every((it) => it && it === page.players[0].track));
  // which goes on, and is there for the next ones
  await page.run(5000);
  assert.deepEqual([page.js('sent.audio'), page.players.map((it) => it.closed)], [page.players[0].track, [false]]);
  page.js("sendTones(6, '3', 100, 70)");
  await page.run(1000);
  assert.deepEqual([heard.join(''), page.types(6)], ['12,#3', ['accepted']]);
  assert.equal(page.players.length, 1);
  // a web view that plays nothing would say that it sent them
  page.js('endQuiet()');
  page.context.AudioContext = class extends page.context.AudioContext { get currentTime() { return 0; } };
  page.js("sendTones(7, '4', 100, 70)");
  await page.run(12_000);
  assert.deepEqual([heard.join(''), page.types(7), page.posts.at(-1).value], ['12,#3', ['rejected'], 'The web view makes no sound now']);
});

test('dial tones wait until sound really goes out, however late', async () => {
  const { page, heard } = await dialing({ late: 3000 });
  page.js("sendTones(5, '08', 100, 70)");
  await page.run(3100);
  assert.deepEqual(heard, []);
  await page.run(1500);
  assert.deepEqual([heard.join(''), page.types(5)], ['08', ['accepted']]);
});

test('a tone that is cut in the middle goes to its end, and what comes next waits for that, or it would be one more digit', async () => {
  const { page, heard } = await dialing();
  page.js("sendTones(5, '55555', 1000, 70)");
  await page.run(5000, { done: () => heard.length === 1 });
  await page.run(200);
  page.js("endTones(5); sendTones(6, '08', 100, 70)");
  await page.run(700);
  assert.deepEqual([heard.join(''), page.js('sent.audio'), page.players.length], ['5', page.players[0].track, 1]);
  await page.run(2000);
  assert.deepEqual([heard.join(''), page.types(6), page.players.map((it) => it.closed)], ['508', ['accepted'], [false]]);
  // the end of the connection waits for nothing
  page.js("sendTones(7, '55555', 1000, 70)");
  await page.run(5000, { done: () => heard.length === 4 });
  page.js('shut()');
  await page.run(20);
  assert.ok(page.players.every((it) => it.closed));
});

test('sound that has begun goes on as silence where there can be dial tones, as those after a pause would not be heard', async () => {
  const { page } = await dialing();
  page.js('stopMicrophone()');
  await page.run(50);
  // nothing has begun yet
  assert.deepEqual([page.js('sent.audio'), page.players.length], [null, 0]);
  const on = async (number) => { page.js(`startMicrophone(${number}, true)`); const track = page.asked.at(-1)(); await page.run(50); return track; };
  const track = await on(6);
  assert.deepEqual([page.js('sent.audio') === track, page.players.length], [true, 0]);
  page.js('stopMicrophone()');
  await page.run(50);
  const [silence] = page.players;
  assert.deepEqual([page.js('sent.audio') === silence.track, page.js('speaking')], [true, null]);
  const other = await on(7);
  assert.equal(page.js('sent.audio'), other);
  page.js("playSound(8, 8, 8000, '')");
  await page.run(50);
  page.js('stopMicrophone()');
  page.js('stopSound(8)');
  await page.run(50);
  assert.deepEqual([page.js('sent.audio') === silence.track, page.players.map((it) => it.closed)], [true, [false, true]]);
  page.js('shut()');
  await page.run(50);
  assert.deepEqual([page.js('sent.audio'), page.players.map((it) => it.closed)], [null, [true, true]]);
});

test('dial tones go on beside the microphone and the sound, whichever starts or stops meanwhile', async () => {
  const { page, heard } = await dialing();
  page.js("sendTones(5, '1234567890', 100, 70)");
  await page.run(300);
  page.js('startMicrophone(6, true)');
  const track = page.asked.at(-1)();
  await page.run(100);
  assert.equal(page.js('sent.audio'), track);
  page.js('stopMicrophone()');
  await page.run(100);
  assert.equal(page.js('sent.audio'), page.players[0].track);
  page.js("playSound(7, 7, 8000, '')");
  await page.run(200);
  assert.equal(page.js('sent.audio'), page.players[1].track);
  // the silence isn't taken for the microphone
  assert.equal(page.js('spoken'), null);
  page.js('stopSound(7)');
  await page.run(100);
  assert.equal(page.js('sent.audio'), page.players[0].track);
  await page.run(2000);
  assert.deepEqual([heard.join(''), page.types(5), page.js('sent.audio'), page.players.map((it) => it.closed)], ['1234567890', ['accepted'], page.players[0].track, [false, true]]);
  // the microphone stays as it is if it was on before
  page.js('startMicrophone(8, true)');
  const another = page.asked.at(-1)();
  await page.run(50);
  page.js("sendTones(9, '1', 100, 70)");
  await page.run(1000);
  assert.deepEqual([page.types(9), page.js('sent.audio')], [['accepted'], another]);
});

test('dial tones that nobody takes are refused, and those that wait for the connection are not', async () => {
  const refused = await dialing({ takes: false });
  refused.page.js("sendTones(5, '1', 100, 70)");
  await refused.page.run(8000);
  assert.deepEqual([refused.page.posts.at(-1).value, refused.page.types(5)], ['The other side takes no dial tones', ['rejected']]);
  refused.page.js("pc.lines[0].currentDirection = 'inactive'; sendTones(6, '1', 100, 70)");
  await refused.page.run(200);
  assert.equal(refused.page.posts.at(-1).value, 'The other side takes no audio');
  const { page, heard } = await dialing();
  page.js("pc.connectionState = 'connecting'; dtmf.canInsertDTMF = false; sendTones(5, '1', 100, 70)");
  await page.run(20_000);
  assert.deepEqual([heard, page.types(5)], [[], []]);
  page.js("pc.connectionState = 'connected'");
  await page.run(1000);
  page.js('dtmf.canInsertDTMF = true');
  await page.run(1000);
  assert.deepEqual([heard, page.types(5)], [['1'], ['accepted']]);
});

test('dial tones end when the app or the connection does, or if the web view forgets them', async () => {
  const { page, heard } = await dialing();
  page.js("sendTones(5, '1234', 100, 70)");
  await page.run(650);
  page.js('endTones(5)');
  await page.run(2000);
  assert.deepEqual([heard.join(''), page.js('sent.audio'), page.players[0].closed], ['12', page.players[0].track, false]);
  // too late for the next one
  page.js("sendTones(6, '56', 100, 70); endTones(5)");
  await page.run(1000);
  assert.deepEqual([heard.join(''), page.types(6)], ['1256', ['accepted']]);
  page.js("sendTones(7, '78', 100, 70)");
  await page.run(5000, { done: () => heard.at(-1) === '7' });
  page.js('dtmf.ontonechange = null');
  await page.run(12_000);
  assert.deepEqual([page.types(7), page.posts.at(-1).value], [['rejected'], 'The web view stopped in the middle of the tones']);
  page.js("sendTones(8, '90', 100, 70)");
  await page.run(50);
  page.js('shut()');
  await page.run(1000);
  assert.equal(heard.join('').endsWith('0'), false);
  assert.ok(page.players.every((it) => it.closed));
});

test('dial tones only go by the clock of the codec beside them, as Chrome counts their length wrong otherwise', () => {
  const page = new Page({ code: [SCRIPT, 'const without = /h265/i;', script('codecs', 'PeerPage'), script('clocks', 'PeerPage') + '\n' + script('tones', 'PeerPage')].join('\n') });
  const line = (numbers, ...of) => ['v=0', `m=audio 9 X ${numbers}`, ...of, 'a=sendrecv', 'm=video 9 X 126', 'a=rtpmap:126 VP8/90000', ''].join('\r\n');
  const opus = 'a=rtpmap:111 opus/48000/2', red = 'a=rtpmap:63 red/48000/2', pcmu = 'a=rtpmap:0 PCMU/8000', cn = 'a=rtpmap:13 CN/8000';
  const fast = ['a=rtpmap:110 telephone-event/48000', 'a=fmtp:110 0-15'], slow = ['a=rtpmap:126 telephone-event/8000', 'a=fmtp:126 0-15'];
  const seen = (sdp, codecs) => { page.js(`wants = { audio: { codecs: ${JSON.stringify(codecs)} } }`); return page.js(`prepare(${JSON.stringify(sdp)})`); };
  const all = line('63 111 0 13 110 126', red, opus, pcmu, cn, ...fast, ...slow);
  assert.equal(seen(all), line('63 111 0 13 110', red, opus, pcmu, cn, ...fast));
  // whichever comes first in the end, and it may have no line of its own
  assert.equal(seen(all, ['PCMU']), line('0 63 111 13 126', red, opus, pcmu, cn, ...slow));
  assert.equal(seen(line('0 111 110 126', opus, ...fast, ...slow)), line('0 111 126', opus, ...slow));
  // the web view skips one it doesn't know, and so does this
  const amr = 'a=rtpmap:96 AMR-WB/16000';
  assert.equal(seen(line('96 111 110 126', amr, opus, ...fast, ...slow)), line('96 111 110', amr, opus, ...fast));
  // wrong ones are better than none
  for (const it of [line('111 126', opus, ...slow), line('0 110', pcmu, ...fast), line('111 0', opus, pcmu)]) assert.equal(seen(it), it);
});

test('other servers replace the ones before, and what else the connection was made with stays', async () => {
  const page = new Page();
  page.js(`wants = ${JSON.stringify({ audio: SENDS })}; offer({ iceServers: [1], iceTransportPolicy: 'all' }, 'main', {})`);
  await page.run(20);
  page.js("const had = []; pc.setConfiguration = (it) => { if (it.iceServers[0] === 3) throw 'SyntaxError'; had.push(it); }");
  page.js(script('servers', 'PeerPage') + "\nsetServers(1, { iceServers: [2], iceTransportPolicy: 'relay' })");
  page.js(script('servers', 'PeerPage') + "\nsetServers(2, { iceServers: [3], iceTransportPolicy: 'all' })");
  page.js(script('servers', 'PeerPage') + "\nsetServers(3, { iceServers: [4] })");
  assert.equal(page.js('JSON.stringify(had)'), JSON.stringify([
    { iceServers: [2], iceTransportPolicy: 'relay', sdpSemantics: 'unified-plan' }, { iceServers: [4], iceTransportPolicy: 'relay', sdpSemantics: 'unified-plan' },
  ]));
  assert.deepEqual([1, 2, 3].map((it) => page.types(it).join()), ['accepted', 'rejected', 'accepted']);
});

/** A page that sends its video in three sizes, with what else it `wants` of it */
function sized(more = {}, options = {}) {
  const page = new Page({ code: SCRIPT + '\n' + script('layers', 'PeerPage'), ...options });
  const layers = [{ rid: 'f', scale: 1, limit: 1_500_000 }, { rid: 'h', scale: 2 }, { rid: 'q', scale: 4, limit: 100_000 }];
  page.js(`wants = ${JSON.stringify({ video: { ...SENDS, layers, ...more } })}; players.video = { start() {}, end() {} }`);
  return page;
}

test('a video is offered in the sizes the app wants, or in one by a web view that is too old, which the log says', async () => {
  const offered = [];
  for (const options of [{}, { chrome: 90 }]) {
    const page = sized({}, options);
    page.js("const add = RTCPeerConnection.prototype.addTransceiver; RTCPeerConnection.prototype.addTransceiver = function (kind, init) { this.init = init; return add.call(this, kind, init); }; offer({}, 'main', {})");
    await page.run(20);
    offered.push([JSON.parse(page.js('JSON.stringify(pc.init)')), page.posts.filter((it) => it.type === 'warn').map((it) => it.value.split('\n')[0])]);
  }
  assert.deepEqual(offered, [
    [{ direction: 'sendrecv', sendEncodings: [
      { rid: 'f', scaleResolutionDownBy: 1, maxBitrate: 1_500_000 }, { rid: 'h', scaleResolutionDownBy: 2 }, { rid: 'q', scaleResolutionDownBy: 4, maxBitrate: 100_000 },
    ] }, []],
    [{ direction: 'sendrecv' }, ['layers']],
  ]);
});

test('a limit is for all sizes together, and leaves out the large ones first', () => {
  const page = sized();
  const shaped = (encodings, most) => {
    page.js(`all = ${JSON.stringify(encodings)}; shape(all, ${most})`);
    return JSON.parse(page.js('JSON.stringify(all)')).map((it) => `${it.rid ?? '-'} ${it.active ? it.maxBitrate ?? 'free' : 'off'}${it.scaleResolutionDownBy ? ' /' + it.scaleResolutionDownBy : ''}`).join(', ');
  };
  page.js('let all');
  const three = ['f', 'h', 'q'].map((rid) => ({ rid, active: true, maxBitrate: 5 }));
  assert.equal(shaped(three, undefined), 'f 1500000, h free /2, q 100000 /4');
  assert.equal(shaped(three, 3_000_000), 'f 1500000, h 625000 /2, q 100000 /4');
  assert.equal(shaped(three, 1_000_000), 'f 275000, h 625000 /2, q 100000 /4');
  assert.equal(shaped(three, 400_000), 'f off, h 300000 /2, q 100000 /4');
  assert.equal(shaped(three, 110_000), 'f off, h off /2, q 100000 /4');
  assert.equal(shaped(three, 10_000), 'f off, h off /2, q 10000 /4');
  // those of a server's offer in another order, with one that the app doesn't have
  assert.equal(shaped([{ rid: 'q' }, { rid: 'x' }, { rid: 'f' }], undefined), 'q 100000 /4, x off, f 1500000');
  // the other side takes only one, whose size may have been changed before
  assert.equal(shaped([{ active: true }], undefined), '- 1500000');
  assert.equal(shaped([{ active: true, scaleResolutionDownBy: 4 }], 200_000), '- 200000 /1');
  assert.equal(shaped([], undefined), '');
  assert.ok(!page.posts.some((it) => it.type === 'warn'));
  assert.equal(shaped([{ rid: '1' }, { rid: '2' }], undefined), '1 1500000, 2 off');
  assert.equal(page.posts.at(-1).value.split('\n')[0], 'names');
});

test('the sizes count again after each answer, also without a limit', async () => {
  const page = sized();
  page.js("offer({}, 'main', {})");
  await page.run(20);
  page.js(`accept(1, ${JSON.stringify(description({ setup: 'passive', media: ['video'] }))})`);
  await page.run(20);
  // the other side took one
  assert.equal(page.js('media.video.sender.rate'), 1_500_000);
  page.js("limit(2, 'video', 200000)");
  await page.run(20);
  assert.deepEqual([page.js('media.video.sender.rate'), page.types(2)], [200_000, ['accepted']]);
  // the app sends the script for limits with each one, which must not forget the sizes
  page.js(`${script('senders', 'PeerPage')}\n${script('limits', 'PeerPage')}\nlimit(3, 'video', null)`);
  await page.run(20);
  assert.deepEqual([page.js('media.video.sender.rate'), page.types(3)], [1_500_000, ['accepted']]);
});
