// Tests of the page's script (PeerPage.kt) for what a real web view does too rarely or too fast to test: a slow network under an old web
// view, packets that overtake each other, and an app without memory. The connection and the clock are fake. Run with
// `node --test tiny-webrtc/src/pageTest/page.test.mjs`.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const KOTLIN = readFileSync(new URL('../commonMain/kotlin/org/morethansolitaire/tinywebrtc/PeerPage.kt', import.meta.url), 'utf8');

/** The page's script, with Kotlin's constants filled in */
const SCRIPT = (() => {
  const start = KOTLIN.indexOf('"""', KOTLIN.indexOf('private val SCRIPT')) + 3;
  const script = KOTLIN.slice(start, KOTLIN.indexOf('""".trimIndent()', start));
  return script.replace(/\$([A-Z_]+)/g, (_, name) => {
    const value = new RegExp(`const val ${name} = (?:"(.*)"|(\\d+))`).exec(KOTLIN);
    return value[1] ?? value[2];
  });
})();

/** What an old web view takes from a channel without counting it in `bufferedAmount`, up to a message more */
const HIDDEN = 2_000_000;

/** A page with the script in it, whose clock only moves in `run` */
class Page {
  posts = [];
  memory = true;
  now = 0;
  timers = [];
  /** What `getStats` counts */
  sent = 0;
  channels = [];

  /** `rate` is in bytes a second, `overhead` what the network adds to each byte */
  constructor({ rate = Infinity, overhead = 0.03 } = {}) {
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
        },
      },
      setTimeout: (block, ms) => page.timers.push({ at: page.now + ms, block }),
      RTCPeerConnection: class {
        localDescription = null;
        connectionState = 'new';
        createDataChannel = (label) => page.channel(label);
        createOffer = async () => ({ type: 'offer', sdp: 'v=0\r\n' });
        setLocalDescription = async (description) => { this.localDescription = description; };
        getStats = async () => new Map([
          ['pair', { type: 'candidate-pair', bytesSent: page.sent, bytesReceived: 0 }],
          ...page.channels.map((it) => [it.label, { type: 'data-channel', dataChannelIdentifier: it.id, state: it.really ?? it.readyState }]),
        ]);
        close() {}
      },
      Uint8Array,
      atob,
      btoa,
    };
    context.window = context;
    this.context = vm.createContext(context);
    this.js(SCRIPT);
  }

  js(script) {
    return vm.runInContext(script, this.context);
  }

  /** A channel as WebRTC makes it: `inside` are the messages an old web view hides, and `outside` the ones it counts */
  channel(label, { id = null, readyState = 'connecting' } = {}) {
    const page = this;
    const channel = {
      label, id, readyState, protocol: '', ordered: true, maxPacketLifeTime: null, maxRetransmits: null,
      inside: [], outside: [], lost: null, taken: [],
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
    this.js(`open(${key}, '${label}', {})`);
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

for (const [name, first, second] of [['before', 'closeChannel(0)', "open(1, 'files', {})"], ['after', "open(1, 'files', {})", 'closeChannel(0)']]) {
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
  const page = await connected();
  page.open(1, 'other');
  page.send(1, 0);
  page.js('closeChannel(1)');
  await page.run(200);
  assert.equal(page.channels[1].readyState, 'open');
  await page.run(500);
  assert.equal(page.channels[1].readyState, 'closed');
});

/** A page that made an offer, whose WebRTC takes an answer unless it's `bad`, and candidates unless they're `bad` */
async function awaitingCandidates() {
  const page = await offering();
  page.context.given = [];
  page.js(`
    pc.setRemoteDescription = (it) => (it.sdp === 'bad' ? Promise.reject('no answer') : Promise.resolve().then(() => { pc.remoteDescription = it; }));
    pc.addIceCandidate = (it) => { given.push(it.candidate); return it.candidate === 'bad' || !it.candidate ? Promise.reject('no') : Promise.resolve(); };
  `);
  return page;
}

test("candidates wait for the other side's description, whatever comes before it", async () => {
  const page = await awaitingCandidates();
  const added = () => page.posts.filter((it) => it.type === 'added').map((it) => it.value);
  page.js("addCandidate(1, { candidate: 'a', sdpMid: '0' })");
  page.js("accept('bad')");
  await page.run(50);
  assert.ok(page.types(0).includes('rejected'));
  page.js("addCandidate(2, { candidate: 'bad', sdpMid: '0' })");
  page.js("accept('a=ice-ufrag:abcd\\r\\n')");
  // while the description is on its way in
  page.js("addCandidate(3, { candidate: 'b', sdpMid: '0' })");
  assert.equal(page.context.given.length, 0);
  await page.run(50);
  page.js("addCandidate(4, { candidate: 'c', sdpMid: '0', usernameFragment: 'abcd' })");
  await page.run(50);
  assert.deepEqual([...page.context.given], ['a', 'bad', 'b', 'c']);
  assert.deepEqual(added().sort(), ['1\n', '2\nno', '3\n', '4\n']);
});

test('a candidate of another description is refused, and the news that there are no more never is', async () => {
  const page = await awaitingCandidates();
  page.js("accept('a=ice-ufrag:abcdef\\r\\n')");
  await page.run(50);
  page.js("addCandidate(1, { candidate: 'a', sdpMid: '0', usernameFragment: 'abcd' })");
  page.js("addCandidate(2, { candidate: '', usernameFragment: 'abcd' })");
  page.js("addCandidate(3, { candidate: '' })");
  await page.run(50);
  const added = page.posts.filter((it) => it.type === 'added').map((it) => it.value);
  assert.deepEqual(added.sort(), ['1\nIt belongs to another description', '2\n', '3\n']);
});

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
  const page = await awaitingCandidates();
  page.js("pc.addIceCandidate = (it) => { given[given.length] = it.sdpMLineIndex; return Promise.resolve(); }");
  page.js("accept('v=0\\r\\nm=audio\\r\\na=mid:0\\r\\nm=application\\r\\na=mid:data\\r\\n')");
  await page.run(50);
  page.js("addCandidate(1, { candidate: 'a', sdpMid: 'data' })");
  page.js("addCandidate(2, { candidate: 'a', sdpMid: 'data', sdpMLineIndex: 7 })");
  page.js("addCandidate(3, { candidate: 'a', sdpMid: 'none', sdpMLineIndex: 7 })");
  page.js("addCandidate(4, { candidate: 'a', sdpMLineIndex: 1 })");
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
  await page.run(1_000);
  assert.deepEqual(channel.taken, ['first', 'second']);
  assert.equal(channel.readyState, 'closed');
  assert.equal(channel.lost, 0);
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
