// Tests of page/voice.js, with which the app changes the microphone's sound: above all, that nothing goes out that the app didn't give back. Its worklet runs here as it is, with sound
// that the test gives it. A real one is tried in EngineTests.kt. Run with `node --test tiny-webrtc/src/pageTest/voice.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { FakeMedia, FakeTrack, page, theirs } from './engine.mjs';
import { functionOf, script } from './script.mjs';

/** The worklet, at 48,000 samples a second, so 960 in a block. `run` lets so many ms pass with the microphone at 0.5, and returns what went out, `asked` has what the app still has to answer, and `slow` how often it was told that it's too slow. */
function worklet() {
  let Type = null;
  const asked = [], slow = [];
  class AudioWorkletProcessor { port = { postMessage: (it) => (it ? asked : slow).push(it) }; }
  vm.runInNewContext(`${functionOf('voice', 'changer')} changer()`, { AudioWorkletProcessor, sampleRate: 48000, registerProcessor: (name, type) => { Type = type; }, Int16Array, Float32Array, Map, Math });
  const it = new Type();
  const answer = (number, value) => it.port.onmessage({ data: { number, sound: new Int16Array(value === undefined ? 0 : 960).fill(value) } });
  const run = (ms) => {
    const all = [];
    for (let i = 0; i < ms * 48; i += 128) {
      const out = new Float32Array(128).fill(9);
      it.process([[new Float32Array(128).fill(0.5)]], [[out]]);
      all.push(...out);
    }
    return all;
  };
  return { it, asked, slow, answer, run };
}
/** How much goes out in the last 20 of 40 seconds, from 0 to 1, if the app needs `each` ms for a block, a multiple of 8, one after the other, and stops for `pause` ms every 2.4 seconds */
function share({ each, pause = 0 }) {
  const { asked, slow, answer, run } = worklet(), all = [];
  let free = 0, next = 2400, busy = null;
  for (let now = 0; now < 40000; now += 8) {
    const out = run(8);
    assert.ok(!out.includes(0.5));
    if (now >= 20000) all.push(...out);
    while (busy || asked.length) {
      if (!busy) {
        if (now > next) { free = Math.max(free, now) + pause; next = now + 2400; }
        busy = { number: asked.shift().number, done: free = Math.max(free, now) + each };
      }
      if (busy.done > now) break;
      // loud enough not to be left out
      answer(busy.number, 1000);
      busy = null;
    }
  }
  return { share: all.filter((it) => it).length / all.length, told: slow.length };
}
/** The runs of equal samples in `all`, as value times ms */
const runs = (all) => {
  const found = [];
  all.forEach((one) => { if (found.length && found.at(-1)[0] === one) found.at(-1)[1]++; else found.push([one, 1]); });
  return found.map(([value, count]) => [value * 32768, Math.round(count / 48)]);
};

test('what goes out is only what came back, 60 ms later, and silence before', () => {
  const { asked, answer, run } = worklet();
  const all = [];
  for (let i = 0; i < 20; i++) {
    all.push(...run(20));
    asked.splice(0).forEach((it) => {
      assert.deepEqual([it.sound.byteLength, new Int16Array(it.sound)[0]], [1920, 16384]);
      answer(it.number, 100 + it.number);
    });
  }
  const found = runs(all);
  assert.deepEqual(found[0], [0, 60]);
  found.slice(1, -1).forEach((one, i) => assert.deepEqual(one, [100 + i, 20]));
  assert.ok(found.length > 15);
});

test('an app that never answers, or with nothing, sends silence, and gets no more than it could give back', () => {
  const never = worklet();
  assert.deepEqual(runs(never.run(3000)), [[0, 3000]]);
  assert.equal(never.asked.length, 25);
  const nothing = worklet();
  for (let i = 0; i < 50; i++) {
    assert.ok(nothing.run(20).every((it) => it === 0));
    nothing.asked.splice(0).forEach((it) => nothing.answer(it.number));
  }
  // of another length than it was
  nothing.it.port.onmessage({ data: { number: 50, sound: new Int16Array(100).fill(7) } });
  assert.ok(nothing.run(300).every((it) => it === 0));
});

test('a block that comes late has the next ones wait longer, in order, none twice, and never the sound as it was', () => {
  const { asked, answer, run } = worklet();
  const all = [];
  // each answer takes 100 ms, for which 60 isn't enough
  for (let i = 0; i < 100; i++) {
    all.push(...run(20));
    while (asked.length > 5) {
      const { number } = asked.shift();
      answer(number, 100 + number);
    }
  }
  const values = runs(all).map(([value]) => value);
  assert.ok(!values.includes(16384));
  const heard = values.filter((it) => it);
  assert.deepEqual(heard, Array.from(new Set(heard)).sort((a, b) => a - b));
  // once it waits long enough, there are no gaps any more
  assert.ok(runs(all).slice(-40).every(([value]) => value), JSON.stringify(runs(all)));
});

test('after a slow start, it leaves out quiet blocks until it waits no longer than it has to, and no loud one', () => {
  const { it, asked, answer, run } = worklet();
  // the first ones take 200 ms, and then each comes back at once
  run(200);
  // a pause of 400 ms in each second
  const value = (number) => (number % 50 < 20 ? 10 : 1000 + number);
  const all = [], given = [];
  const go = (ms, loudOnly) => {
    for (let i = 0; i < ms / 20; i++) {
      asked.splice(0).forEach(({ number }) => {
        given.push(loudOnly ? 1000 + number : value(number));
        answer(number, given.at(-1));
      });
      all.push(...run(20));
    }
  };
  go(5000, true);
  const slow = it.behind;
  assert.ok(slow >= 180 * 48, `${slow / 48} ms`);
  go(10000, false);
  assert.ok(it.behind >= 20 * 48 && it.behind <= 60 * 48, `${it.behind / 48} ms`);
  const loud = runs(all).map(([one]) => one).filter((one) => one > 999);
  assert.deepEqual(loud, given.filter((one) => one >= loud[0] && one <= loud.at(-1)));
});

test('an app that is a little too slow has what it can do sent, and hears of it once, instead of silence for good', () => {
  for (const [each, least] of [[24, 0.6], [40, 0.4], [96, 0.1]]) {
    const found = share({ each });
    assert.ok(found.share > least, `${each} ms: ${found.share}`);
    assert.equal(found.told, 1);
  }
  assert.deepEqual(share({ each: 16 }), { share: 1, told: 0 });
});

test('an app that only pauses now and then has most of it sent', () => {
  assert.ok(share({ each: 8, pause: 700 }).share > 0.6, 'silent');
  assert.equal(share({ each: 8, pause: 100 }).share, 1);
});

test('one that comes when its time is long over is left out', () => {
  const { it, asked, answer, run } = worklet();
  run(400);
  answer(asked.shift().number, 100);
  assert.ok(run(400).every((one) => one === 0));
  assert.equal(it.back.size, 0);
});

/** A page with tracks 7 and 8 of the microphone and the script; `microphones` are those that were opened, and `nodes` what the last one goes through */
function changing({ hasWorklet = true, hasScript = true, hasOutput = true } = {}) {
  const microphones = [], nodes = [], contexts = [];
  const it = page({ connection: FakeMedia, mediaDevices: { async getUserMedia() { const one = new FakeTrack('microphone'); microphones.push(one); return { getAudioTracks: () => [one] }; } } });
  class Context {
    sampleRate = 48000; currentTime = hasOutput ? 1 : 0; state = 'running';
    audioWorklet = hasWorklet ? { async addModule() {} } : undefined;
    constructor() { contexts.push(this); }
    async resume() {}
    async suspend() {}
    async close() { this.state = 'closed'; }
    createMediaStreamDestination() { const track = new FakeTrack('changed'); return { track, stream: { getAudioTracks: () => [track] } }; }
    createMediaStreamSource(stream) { return { connect(to) { to.from = stream.tracks[0]; return to; }, disconnect() {} }; }
  }
  class Node {
    port = { sent: [], postMessage(one) { this.sent.push(one); } };
    to = new Set();
    constructor() { nodes.push(this); }
    connect(to) { this.to.add(to.track); }
    disconnect(to) { this.to.delete(to.track); }
  }
  Object.assign(it.context, { AudioContext: Context, AudioWorkletNode: Node, Blob: class {}, URL: { createObjectURL: () => 'blob:' } });
  it.js("window.AudioContext = AudioContext; newTrack(7, {}, true); newTrack(8, {}, true); beforeMicrophone = sentOf = null");
  if (!hasWorklet) it.js('window.AudioWorkletNode = undefined'); else it.js('window.AudioWorkletNode = AudioWorkletNode');
  if (hasScript) it.js(`${script('outputs', 'PeerPage')}\n${script('voice', 'PeerPage')}`);
  return Object.assign(it, { microphones, nodes, contexts, told: (type) => it.posts.filter((one) => one.startsWith(`0 ${type} `)).map((one) => one.split('\n')[1]) });
}
const set = (type, sdp) => `setRemote(${JSON.stringify({ type, sdp })})`;

test('a sender gets the changed track, the microphone goes nowhere else, and closing that closes everything', async () => {
  const it = changing();
  it.js("at(1).addTrack(1, 7, 'mic', [])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'recvonly'])));
  await it.settled();
  const [microphone] = it.microphones, [node] = it.nodes;
  assert.equal(it.js('tracks.get(7).live.name'), 'changed');
  assert.equal(node.from, microphone);
  assert.deepEqual([...node.to], [it.js('tracks.get(7).live')]);
  node.port.onmessage({ data: { number: 3, sound: Uint8Array.from([1, 2]).buffer } });
  it.js('turnTrack(7, false)');
  node.port.onmessage({ data: { number: 4, sound: Uint8Array.from([1, 2]).buffer } });
  assert.deepEqual(it.told('voice'), ['1 3 48000 AQI=', '1 4 48000 ']);
  // the worklet says that the app is too slow
  node.port.onmessage({ data: null });
  assert.match(it.told('voiceless')[0], /more than 200 ms/);
  it.js("giveVoice(1, 3, 'AwQ='); giveVoice(2, 3, 'AwQ=')");
  assert.deepEqual(node.port.sent.map((one) => [one.number, Array.from(one.sound)]), [[3, [0x0403]]]);
  it.js('at(1).setTrack(1, null)');
  assert.ok(microphone.stopped);
  assert.equal(it.contexts.at(-1).state, 'closed');
  assert.equal(it.js('voice'), null);
  // what's late for it
  it.js("giveVoice(1, 4, 'AwQ=')");
});

test('without a worklet, no microphone is opened, and the app hears why', async () => {
  const it = changing({ hasWorklet: false });
  it.js("at(1).addTrack(1, 7, 'mic', [])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'recvonly'])));
  await it.settled();
  assert.equal(it.js('tracks.get(7).live'), null);
  assert.equal(it.microphones.length, 0);
  assert.match(it.told('refused')[0], /takes Chrome 66 or iOS 14.5/);
});

test('if the script never came, no microphone is opened', async () => {
  const it = changing({ hasScript: false });
  it.js("at(1).addTrack(1, 7, 'mic', [])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'recvonly'])));
  await it.settled();
  assert.equal(it.js('tracks.get(7).live'), null);
  assert.equal(it.microphones.length, 0);
  assert.equal(it.told('refused').length, 1);
});

test('while there is no sound output, no microphone is opened, also not once the app closed it again', async () => {
  const it = changing({ hasOutput: false });
  it.js("tracks.get(7).users.add(() => {}); settle(tracks.get(7))");
  await it.settled();
  assert.equal(it.microphones.length, 0);
  it.js('tracks.get(7).users.clear(); settle(tracks.get(7))');
  it.contexts.forEach((one) => { one.currentTime = 1; });
  await new Promise((done) => setTimeout(done, 300));
  assert.equal(it.microphones.length, 0);
  assert.ok(it.contexts.every((one) => one.state === 'closed'));
});

test('an output whose microphone is refused is closed, and one that a second track counts on stays until that is open', async () => {
  const it = changing();
  const { getUserMedia } = it.context.navigator.mediaDevices;
  it.context.navigator.mediaDevices.getUserMedia = async () => { throw 'NotAllowedError'; };
  it.js('tracks.get(7).users.add(() => {}); settle(tracks.get(7))');
  await it.settled();
  assert.deepEqual(it.told('refused'), ['NotAllowedError']);
  assert.deepEqual(it.contexts.map((one) => one.state), ['closed']);
  // the second one's takes longer, and the first one ends meanwhile
  let give = null;
  it.context.navigator.mediaDevices.getUserMedia = getUserMedia;
  it.js('settle(tracks.get(7))');
  await it.settled();
  it.context.navigator.mediaDevices.getUserMedia = () => new Promise((done) => { give = async () => done(await getUserMedia()); });
  it.js('tracks.get(8).users.add(() => {}); settle(tracks.get(8))');
  await it.settled();
  it.js('tracks.get(7).users.clear(); settle(tracks.get(7))');
  assert.ok(it.microphones[0].stopped);
  assert.equal(it.js('voice'), null);
  await give();
  await it.settled();
  assert.equal(it.told('refused').length, 1);
  assert.equal(it.js('tracks.get(8).live.name'), 'changed');
  assert.ok(!it.microphones[1].stopped);
  assert.deepEqual(it.contexts.map((one) => one.state), ['closed', 'running']);
  it.js('tracks.get(8).users.clear(); settle(tracks.get(8))');
  assert.deepEqual(it.contexts.map((one) => one.state), ['closed', 'closed']);
});

test('the system taking the microphone ends all tracks of it, and two tracks share one', async () => {
  const it = changing();
  it.js("tracks.get(7).users.add(() => {}); tracks.get(8).users.add(() => {}); settle(tracks.get(7)); settle(tracks.get(8))");
  await it.settled();
  assert.equal(it.nodes.length, 1);
  assert.equal(it.nodes[0].to.size, 2);
  assert.deepEqual(it.microphones.map((one) => one.stopped), [false, true]);
  it.js('closeMicrophone(tracks.get(7))');
  assert.ok(!it.microphones[0].stopped);
  it.microphones[0].onended();
  assert.equal(it.js('tracks.get(8).live'), null);
  assert.equal(it.told('lost').length, 1);
  assert.ok(it.microphones[0].stopped);
});
