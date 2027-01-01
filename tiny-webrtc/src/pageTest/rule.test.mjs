// Tests of what holds the engine's connections back on iOS until all goes through what encrypts (page/rule.js), with a model of WebKit: a line's frames go out and are played as they are until
// its script has them, which takes the page and its worker a few messages, and WebRTC plays the sources that nobody named past the script if others were named first. What the model does was
// measured in iOS 26's simulator. Run with `node --test tiny-webrtc/src/pageTest/rule.test.mjs`.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { test } from 'node:test';
import vm from 'node:vm';
import { FakeMedia, own, page } from './engine.mjs';
import { script } from './script.mjs';

const RULE = `${own('pulse')}\n${script('cryptor', 'PeerPage')}\n${own('cryptors')}\n${script('rule', 'PeerPage')}\n${own('covers')}`;

/** The same numbers for the same seed, from 0 to 1 */
const chance = (seed) => () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };

/** The other side's description, with a line for each of `parts`: its mid, its direction, and the sources it names */
const theirs = (version, ...parts) => `v=0\r\no=- 1 ${version} IN IP4 127.0.0.1\r\n` + parts.map(([mid, direction, ...sources]) => `m=audio 9 UDP 111\r\na=mid:${mid}\r\na=${direction}\r\na=rtpmap:111 opus/48000/2\r\n`
  + (direction.startsWith('send') ? `a=msid:them ${mid}\r\n` : '') + sources.map((it) => `a=ssrc:${it} cname:them\r\n`).join('')).join('');

/** WebRTC as WebKit has it; `web` is the page and the worker around it */
class WebKit extends FakeMedia {
  keepsEnded = true;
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
    Object.assign(it, { all: false, isThere: false, isNamed: false, hears: false, limits, setCodecPreferences: (list) => { limits.push(list.map((one) => one.mimeType)); } });
    for (const end of [it.sender, it.receiver]) {
      let transform = null;
      end.isScripted = false;
      end.getParameters = () => ({ codecs: [] });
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
    end.isScripted = end.transform !== null;
    const it = this.lines.find((one) => one.receiver === end);
    if (it && it.isThere && !it.isNamed) it.all = true;
  }
  /** The other side sends in a line from now on, and names a source for that or not; only the latter has WebRTC hand on again what it goes through */
  opens(it, isNamed) { it.isNamed = isNamed; if (!isNamed && it.receiver.isScripted) it.all = true; }
  async setLocalDescription(it) {
    if (this.web.refusesOwn && this.web.refusesOwn(it)) throw new Error('Not like this');
    (this.own = this.own ?? []).push(it);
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
    for (const part of it.sdp.split(/^m=/m).slice(1)) {
      const line = this.lines.find((one) => one.mid === /^a=mid:(\S+)/m.exec(part)[1]);
      if (line) Object.assign(line, { isThere: true, hears: /^a=(sendrecv|recvonly)/m.test(part) });
    }
    if (it.type === 'answer') this.isConnected = true;
    this.web.after?.('setLocalDescription');
  }
  async setRemoteDescription(it) {
    this.set = (this.set ?? []).concat(it);
    if (this.web.takes && !this.web.takes(it)) throw new Error('Not like this');
    if (it.sdp.includes('refused')) throw new Error('Not an SDP');
    const state = this.state;
    // the same state again is no event
    const change = this.change;
    if (it.type === 'offer' && state === 'have-remote-offer') this.change = () => {};
    // lines that this side added take the other side's
    for (const [, mid] of it.sdp.matchAll(/a=mid:(\S+)/g)) {
      const free = this.lines.find((one) => one.mid === null && !one.stopped && one.sender.track !== undefined && one.isAdded);
      if (free && !this.lines.some((one) => one.mid === mid)) free.mid = mid;
    }
    try { await super.setRemoteDescription(it); } finally { this.change = change; }
    this.lines.forEach((one) => { one.was = one.mid ?? one.was; });
    for (const part of it.sdp.split(/^m=/m).slice(1)) {
      // also one that ended with this
      const line = this.lines.find((one) => one.was === /^a=mid:(\S+)/m.exec(part)[1]);
      if (line) line.isThere = true;
      if (/^a=send/m.test(part)) this.opens(line, /^a=ssrc:/m.test(part));
    }
    if (it.type === 'answer') this.isConnected = true;
    if (this.web.reads) this.remote = { type: it.type, sdp: this.web.reads(it.sdp) };
    this.web.after?.('setRemoteDescription');
  }
  addTransceiver(what, init) { if (this.web.adds) this.web.adds(init); return super.addTransceiver(what, init); }
  addTrack(...all) { const sender = super.addTrack(...all); this.lines.find((it) => it.sender === sender).isAdded = true; return sender; }
  close() { super.close(); this.state = 'closed'; }
  /** What goes out or is played as it is right now */
  leaks() {
    if (this.signalingState === 'closed') return [];
    return this.lines.flatMap((it) => [
      /send/.test(it.currentDirection ?? '') && it.sender.track && !it.sender.isScripted ? 'sent' : null,
      /recv/.test(it.currentDirection ?? '') && !it.receiver.isScripted ? 'played' : null,
      this.isConnected && it.hears && !it.all ? 'played beside it' : null,
    ].filter((what) => what));
  }
}

/** The engine's page on iOS with the connection 1, which encrypts, and 2, which doesn't; `change` makes something else of the rule, and `old` is iOS before 17.2 */
function webkit({ change = (it) => it, seed = 1, old = false, codecs = ['opus', 'G722', 'red', 'CN'] } = {}) {
  const web = { connections: [], toWorker: [], toPage: [], transforms: 0, timers: [], leaked: new Set(), isAlive: true, told: [], looks: 0 };
  const random = chance(seed), it = page({ chrome: 'none', connection: class extends FakeMedia { constructor() { super(); return new WebKit(web); } } });
  const { context } = it, later = context.setTimeout;
  let worker;
  Object.assign(context, {
    // it gives a script's class a plain one, which is the worst it could do
    RTCPeerConnection: Object.assign(function () { return new WebKit(web); }, { prototype: WebKit.prototype }), isSecureContext: true, crypto: { subtle: {}, randomUUID, getRandomValues: (all) => all.fill(4_000_000_000) }, Blob: class { constructor([text]) { web.text = text; } }, URL: { createObjectURL: () => 'blob:' }, RTCRtpSender: class {},
    RTCRtpReceiver: { getCapabilities: () => ({ codecs: codecs.map((name) => ({ mimeType: `audio/${name}` })) }) },
    RTCRtpScriptTransform: class { constructor(_, options) { this.options = options; } },
    Worker: class { constructor() { worker = this; } postMessage(message) { web.toWorker.push(message); } },
    setTimeout: (what, ms) => {
      // covers.js looks for sources in between
      if (ms === 50) { web.looks++; return later(() => { web.looks--; what(); }, 0); }
      if (ms < 5000) return later(what, ms);
      web.timers.push({ what, ms });
    },
  });
  it.js('window = globalThis; newTrack(7, {}, true); newTrack(8, {}, true); connections.clear(); sealed.add(1)');
  web.connections.length = 0;
  it.posts.length = 0;
  context.navigator.userAgent = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15';
  it.js(`const mixesSizes = ${old};\n${change(RULE)}`);
  it.js('begin(1, {}, true); begin(2, {}, true)');
  const works = (one) => {
    if (one.start) {
      web.toPage.push(['running', one.options[0]]);
      web.toPage.push({ ready: one.start });
    } else if (one.go) web.connections.forEach((it) => { if (it.lines.some((line) => line.sender === one.go || line.receiver === one.go)) it.has(one.go); });
    else if (one[0] === 'echo') web.toPage.push(one);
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
    web.connections[0].leaks().forEach((what) => web.leaked.add(what));
    return !!all;
  };
  const flow = async () => { for (let quiet = 0; quiet < 6;) { quiet = (await next()) || web.looks ? 0 : quiet + 1; if (quiet) await new Promise(setImmediate); } };
  let steps = 100;
  return Object.assign(it, {
    web, flow, next, random,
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
    assert.deepEqual(it.web.connections.map((one) => one.signalingState), ['closed', 'have-local-offer', 'closed'].map((state, i) => (i === 1 ? 'stable' : state)));
    // and there's no new one that would stay silent
    it.js('sealed.add(4); begin(4, {}, true); begin(5, {}, true)');
    assert.deepEqual([it.posts.some((one) => /^4 failed /.test(one)), it.posts.some((one) => /^5 failed /.test(one))], [true, false]);
  }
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
  const taken = [], streams = { options: [3, true], readable: { pipeThrough: () => { taken.push(said.length); return { pipeTo: async () => {} }; } }, writable: {} };
  worker.onrtctransform({ transformer: streams });
  worker.onmessage({ data: ['echo', 3, 1] });
  assert.deepEqual([taken, said], [[0], [['running', 3], ['echo', 3, 1]]]);
  // where there's no rule, as on Android, it doesn't
  const plain = webkit({ change: (text) => text.replace(own('pulse'), '') });
  vm.runInContext(`{ ${plain.web.text} }`, worker);
  worker.onrtctransform({ transformer: streams });
  assert.deepEqual([taken, said.length], [[0, 2], 2]);
});
