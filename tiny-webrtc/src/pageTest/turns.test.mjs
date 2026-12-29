// Tests of how channels take turns (page/channels.js) in web views whose SCTP stops for good if several are busy. The SCTP is a model of the one Chrome had before
// 100, as far as that goes: all channels share 256 KB, a message of which only a part fits is taken in part, nothing of another channel goes out until the rest
// is there, and that's handed over once a quarter of the room is free. Run with `node --test tiny-webrtc/src/pageTest/turns.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { script } from './script.mjs';

const SCRIPT = ['channels', 'peer'].map((it) => script(it, 'PeerPage')).join('\n');
const ROOM = 262_144;
const total = (sizes) => sizes.reduce((sum, size) => sum + size, 0);

/** A connected page whose clock only moves in `run`; `rate` is in bytes a second, `again` the part of them that's lost and sent again, `rtt` the time in ms until a byte is confirmed, which makes room for another, and `chrome` the version. It sends as ever if it's `asBefore`. */
class Page {
  now = 0;
  timers = [];
  posts = [];
  channels = [];
  /** What the SCTP has: a message each, with its channel, how much of it is there, and whether that's all */
  inside = [];
  /** The message of which WebRTC has the rest */
  partial = null;
  /** The channel whose message is begun on the wire */
  begun = null;
  /** What's on the way, unconfirmed: how many bytes, and until when */
  flying = [];
  /** How many bytes may be on the way at once. It's as few as this after a silence. */
  window = 4_600;
  sent = 0;
  received = 0;
  credit = 0;
  looks = 0;

  constructor({ rate = 1_000_000, again = 0, rtt = 0, chrome = 91, asBefore = false, window = {} } = {}) {
    this.rate = rate;
    this.again = again;
    this.rtt = rtt;
    this.least = chrome >= 86 ? ROOM / 4 : ROOM / 2;
    const page = this;
    const context = {
      ...window,
      TinyWebRtcBridge: {
        post(text) {
          const [head] = text.split('\n', 1), [type, key] = head.split(' ');
          page.posts.push({ type, key: Number(key), value: text.slice(head.length + 1), at: page.now });
        },
      },
      setTimeout: (block, ms) => page.timers.push({ at: page.now + ms, block }),
      performance: { now: () => page.now },
      Date: { now: () => page.now },
      RTCPeerConnection: class {
        connectionState = 'connected';
        createDataChannel = (label, options) => page.channel(label, options);
        getStats = async () => {
          page.looks++;
          return new Map([['pair', { type: 'candidate-pair', bytesSent: page.sent, bytesReceived: page.received, currentRoundTripTime: page.rtt / 1000, timestamp: Math.floor(page.now / 50) * 50 }]]);
        };
        close() {}
      },
      navigator: { userAgent: `Chrome/${chrome}.0.0.0 Mobile` },
      Uint8Array, atob, btoa,
    };
    context.window = context;
    this.context = vm.createContext(context);
    this.js(asBefore ? SCRIPT.replace(/const takesTurns = .*/, 'const takesTurns = false;') : SCRIPT);
    this.js('pc = new RTCPeerConnection()');
  }

  js(text) { return vm.runInContext(text, this.context); }

  channel(label, { maxPacketLifeTime = null, maxRetransmits = null } = {}) {
    const page = this;
    const it = {
      label, id: this.channels.length, readyState: 'open', negotiated: false, maxPacketLifeTime, maxRetransmits, onclosing: null, bufferedAmountLowThreshold: 0,
      outside: [], got: [], lost: 0,
      get bufferedAmount() { return total(this.outside.map((one) => one.length)); },
      send(data) { this.outside.push(data); page.fill(); },
      close() {
        this.lost = this.outside.length + page.inside.filter((one) => one.channel === this).length;
        this.closedAt = page.now;
        this.readyState = 'closed';
        page.timers.push({ at: page.now, block: () => this.onclose() });
      },
    };
    this.channels.push(it);
    return it;
  }

  /** Opens the channel `key`, whose messages are given up if it has such `options`, and gives WebRTC's side of it */
  open(key, options = {}) {
    this.js(`use(pc.createDataChannel('c${key}', ${JSON.stringify(options)}), ${key})`);
    this.channels.at(-1).onopen();
    return this.channels.at(-1);
  }

  /** Sends a message of `size` bytes that says when, and in which channel */
  send(key, size) { this.js(`send(${key}, '${`${key} ${this.now} `.padEnd(size, 'x')}', ${size})`); }

  /** Hands over to the SCTP what fits, as WebRTC does: the rest of a message first, and then channel by channel */
  fill() {
    const free = () => ROOM - total(this.inside.map((it) => it.size)) - total(this.flying.map((it) => it.size));
    if (this.partial) {
      if (free() < this.least) return;
      const { message, rest } = this.partial, more = Math.min(rest, free());
      message.size += more;
      this.partial = more < rest ? { message, rest: rest - more } : null;
      message.whole = !this.partial;
      if (this.partial) return;
    } else if (this.full && free() < this.least) return;
    this.full = false;
    for (const channel of this.channels) {
      const before = channel.bufferedAmount;
      while (channel.outside.length > 0 && !this.full) {
        if (free() === 0) { this.full = true; break; }
        const data = channel.outside.shift(), size = Math.min(data.length, free());
        const message = { channel, data, size, whole: size === data.length };
        this.inside.push(message);
        if (!message.whole) { this.partial = { message, rest: data.length - size }; this.full = true; }
      }
      const { bufferedAmountLowThreshold: low } = channel;
      if (before > low && channel.bufferedAmount <= low) this.timers.push({ at: this.now, block: () => channel.onbufferedamountlow() });
    }
  }

  /** Sends for `ms`, a message of each channel in turn, but no other one until the rest of one that's begun is there */
  transmit(ms) {
    this.credit += (this.rate * ms) / 1000;
    const flying = () => total(this.flying.map((it) => it.size)), before = flying();
    this.flying = this.flying.filter((it) => it.until > this.now);
    if (before >= this.window) this.window = Math.min(ROOM, this.window + before - flying());
    if (before > flying()) this.fill();
    if (before === 0) this.window = 4_600;
    while (this.credit > 0) {
      if (this.rtt > 0 && flying() >= this.window) { this.credit = 0; break; }
      const next = this.begun ?? this.inside.find((it) => it.channel !== this.previous) ?? this.inside[0];
      const packet = next ? Math.min(next.size, 1_150) : 0;
      if (packet === 0) { this.credit = 0; break; }
      this.credit -= packet;
      this.sent += packet * 1.05 * (1 + this.again);
      this.received += 45;
      next.size -= packet;
      if (this.rtt > 0) this.flying.push({ size: packet, until: this.now + this.rtt });
      this.begun = next.whole && next.size === 0 ? null : next;
      if (!this.begun) {
        this.previous = next.channel;
        this.inside.splice(this.inside.indexOf(next), 1);
        const [key, at] = next.data.split(' ', 2).map(Number);
        next.channel.got.push({ key, at, took: this.now - at, size: next.data.length });
      }
      this.fill();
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

  /** How many bytes the app has sent in `key` that the page hasn't told it to be on their way */
  told(key) { return Number(this.posts.filter((it) => it.type === 'sent' && it.key === key).at(-1)?.value ?? 0); }
}

/** A page with a channel for each of `sizes`, in which `count` messages of that size are sent at once, a message of each in turn */
function busy(options, sizes, count = 60) {
  const page = new Page(options);
  sizes.forEach((_, i) => page.open(i + 1));
  for (let k = 0; k < count; k++) sizes.forEach((size, i) => page.send(i + 1, size));
  return page;
}

const all = (page, count) => page.channels.every((it) => it.got.length === count);

for (const sizes of [[20_000, 20_000], [16_384, 65_536, 1_100], [5_000, 60_000, 5_000, 60_000], [50_000, 50_000, 50_000]]) {
  test(`channels with messages of ${sizes.join(', ')} bytes stall in the model of an old web view, but not if they take turns`, async () => {
    const before = busy({ asBefore: true }, sizes, 75);
    await before.run(60_000, { done: () => all(before, 75) });
    assert.ok(!all(before, 75), 'The model does not stall');
    for (const chrome of [78, 85, 91, 99]) {
      const page = busy({ chrome }, sizes, 75);
      await page.run(60_000, { done: () => all(page, 75) });
      assert.ok(all(page, 75), `Chrome ${chrome}: only ${page.channels.map((it) => it.got.length)} came`);
      page.channels.forEach((it, i) => {
        assert.deepEqual(it.got.map((one) => one.size), Array(75).fill(sizes[i]));
        assert.equal(page.told(i + 1), 75 * sizes[i]);
      });
    }
  });
}

test('channels take turns only where the SCTP can stall', () => {
  for (const [web, takes] of [[{ chrome: 69 }, false], [{ chrome: 74 }, false], [{ chrome: 78 }, true], [{ chrome: 99 }, true], [{ chrome: 100 }, false], [{ chrome: 159 }, false],
    [{ chrome: 'none', window: { getsWhole: false } }, true], [{ chrome: 'none', window: { getsWhole: true } }, false]]) {
    const page = busy(web, [20_000, 20_000], 30);
    assert.equal(page.js('takesTurns'), takes);
    assert.equal(page.js('Array.from(channels.values()).some((it) => it.early.length > 0)'), takes, JSON.stringify(web));
  }
});

test('no mix of channels, sizes and rates stalls once they take turns, nor waits long without need', async () => {
  // the same numbers each time
  let seed = 1;
  const random = (n) => { seed = (seed * 48_271) % 2_147_483_647; return seed % n; };
  let stalls = 0;
  for (let i = 0; i < 40; i++) {
    const sizes = Array.from({ length: 2 + random(5) }, () => [200, 1_100, 5_000, 16_384, 40_000, 65_536, 262_144][random(7)]);
    const count = 20 + random(40), rate = [300_000, 1_000_000, 8_000_000][random(3)], chrome = [80, 91][random(2)];
    const least = (total(sizes) * count) / rate;
    const before = busy({ rate, chrome, asBefore: true }, sizes, count);
    await before.run(least * 2_000 + 5_000, { done: () => all(before, count) });
    if (!all(before, count)) stalls++;
    const page = busy({ rate, chrome }, sizes, count);
    await page.run(least * 1_600 + 5_000, { done: () => all(page, count) });
    assert.ok(all(page, count), `${sizes} at ${rate} in Chrome ${chrome}: only ${page.channels.map((it) => it.got.length)} of ${count} came in ${page.now} ms, ${page.js('[inside, slack, looking, isDue]')}`);
  }
  assert.ok(stalls > 10, `Only ${stalls} stall as before`);
});

for (const again of [0.02, 0.05, 0.2]) {
  test(`channels take turns for long on a line that loses ${again * 100}%`, async () => {
    for (const rate of [50_000, 1_000_000, 8_000_000]) {
      const page = busy({ rate, again }, [16_384, 40_000, 200, 40_000], 400);
      await page.run(39_000_000 / rate * 2_500, { done: () => all(page, 400) });
      assert.ok(all(page, 400), `At ${rate} bytes a second, only ${page.channels.map((it) => it.got.length)} of 400 came`);
    }
  });
}

for (const [rtt, rate] of [[30, 5_000_000], [100, 2_000_000], [300, 800_000]]) {
  test(`turns take little of the speed of a line with a round trip of ${rtt} ms, as it doesn't fall silent between them`, async () => {
    const alone = busy({ rtt, rate }, [16_384], 800), both = busy({ rtt, rate }, [16_384, 16_384], 400);
    await alone.run(300_000, { done: () => all(alone, 800) });
    await both.run(300_000, { done: () => all(both, 400) });
    assert.ok(all(both, 400), `Only ${both.channels.map((it) => it.got.length)} came`);
    assert.ok(both.now < alone.now * 1.8, `${both.now} ms instead of ${alone.now}`);
  });
}

test('a turn ends in some seconds though something else always goes out, as with a call or answers to much that the other side sends', async () => {
  const page = busy({}, [16_384, 16_384], 300);
  await page.run(120_000, { every: () => { page.sent += 700; }, done: () => all(page, 300) });
  assert.ok(all(page, 300), `Only ${page.channels.map((it) => it.got.length)} came`);
});

test('the app hears that a message is on its way once the web view has it, not while the page keeps it', async () => {
  const page = busy({ rate: 100_000 }, [20_000, 20_000], 75);
  await page.run(500);
  const kept = page.js('Array.from(channels.values()).map((it) => it.early.reduce((sum, one) => sum + one.size, 0))');
  assert.ok(kept.every((it) => it > 0));
  page.channels.forEach((it, i) => assert.equal(page.told(i + 1), 75 * 20_000 - kept[i] - it.bufferedAmount));
});

test('small messages wait for less than a second behind large ones at 1 MB a second, however many channels are busy', async () => {
  for (const busyOnes of [1, 3]) {
    const page = busy({}, Array(busyOnes).fill(16_384), 700);
    const small = page.open(9);
    let count = 0;
    await page.run(9_000, { every: () => { if (page.now % 100 === 0) { page.send(9, 200); count++; } } });
    const longest = Math.max(...small.got.map((it) => it.took));
    assert.ok(small.got.length > count - 12, `Only ${small.got.length} of ${count} came`);
    assert.ok(longest < 1_000, `One took ${longest} ms`);
  }
});

test('a channel that opens while another has its turn, sends, and closes is heard whole', async () => {
  const page = busy({}, [50_000], 200);
  await page.run(1_000);
  for (let i = 0; i < 3; i++) {
    const channel = page.open(5 + i);
    for (let k = 0; k < 20; k++) page.send(5 + i, 50_000);
    page.js(`closeChannel(${5 + i})`);
    await page.run(20_000, { done: () => channel.closedAt });
    assert.equal(channel.lost, 0);
    assert.equal(channel.got.length, 20);
  }
  assert.ok(page.channels[0].got.length > 60, 'The other one waited for all of them');
});

test('closing the connection delivers what waits in the page, and a line that ends meanwhile is told', async () => {
  const page = busy({}, [20_000, 20_000, 60_000], 75);
  page.js('shut()');
  await page.run(60_000, { done: () => page.posts.some((it) => it.type === 'shut') });
  assert.ok(all(page, 75));
  assert.deepEqual(page.posts.filter((it) => it.type === 'gaveUp' || it.type === 'shut').map((it) => it.type), ['shut']);

  const ends = busy({}, [20_000, 20_000, 60_000], 75);
  ends.js('shut()');
  await ends.run(1_000);
  ends.rate = 0;
  await ends.run(120_000, { done: () => ends.posts.some((it) => it.type === 'shut') });
  assert.deepEqual(ends.posts.filter((it) => it.type === 'gaveUp' || it.type === 'shut').map((it) => it.type), ['gaveUp', 'shut']);
});

test('what waits in a channel that the other side closes holds up nobody', async () => {
  const page = busy({}, [20_000, 20_000], 75);
  await page.run(300);
  page.channels[0].close();
  await page.run(20_000, { done: () => page.channels[1].got.length === 75 });
  assert.equal(page.channels[1].got.length, 75);
});

test('messages that are given up after a while end the turn soon, and no other channel loses any', async () => {
  const page = new Page({ rate: 200_000 });
  page.open(1, { maxPacketLifeTime: 100 });
  page.open(2);
  const old = page.channels[0];
  const every = () => {
    if (page.now < 5_000 && page.now % 20 === 0) { page.send(1, 16_384); page.send(2, 1_000); }
    // the SCTP throws away what's too old, but for a message that's begun
    page.inside = page.inside.filter((it) => it.channel !== old || it === page.begun || it === page.partial?.message || page.now - (it.since ??= page.now) < 100);
    page.fill();
  };
  await page.run(60_000, { every, done: () => page.channels[1].got.length === 250 });
  assert.equal(page.channels[1].got.length, 250);
  const longest = Math.max(...page.channels[1].got.map((it) => it.took));
  assert.ok(old.got.length > 20 && longest < 20_000, `${old.got.length} came, and a message in the other channel took ${longest} ms`);
});

test('a page that has been idle for long, or whose app sends little, waits for nothing', async () => {
  const page = busy({}, [16_384, 200], 10);
  await page.run(3_600_000 / 100);
  // what keeps the link alive goes on
  let last = 0;
  await page.run(600_000, { every: () => { if (page.now - last >= 2_500) { last = page.now; page.sent += 120; page.received += 120; page.send(1, 4_000); page.send(2, 200); } } });
  const longest = Math.max(...page.channels.flatMap((it) => it.got.map((one) => one.took)));
  assert.ok(longest < 300, `One took ${longest} ms`);
});
