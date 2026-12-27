// Tests of page/hearing.js, which gives the sound of the engine's tracks as samples, with a fake Web Audio and the engine's fake WebRTC. A real one is tried in EngineTests.kt. Run with
// `node --test tiny-webrtc/src/pageTest/hearing.test.mjs`.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { FakeMedia, FakeTrack, own, page, theirs } from './engine.mjs';
import { names, script } from './script.mjs';

// what the library loads for it, so that nothing is missing there that's only here
const LOADED = Array.from(readFileSync(new URL('../commonMain/kotlin/org/morethansolitaire/tinywebrtc/engine/Sounds.kt', import.meta.url), 'utf8').matchAll(/\$\{PageScripts\.(\w+)\}/g), (it) => it[1].toLowerCase());
const CODE = LOADED.map((it) => script(it, 'PeerPage')).join('\n');

/** A page with the microphone's track 7, in which somebody can listen; `taps` are the nodes that take sound now, and `say` has the one of a track give a block */
function listening({ hasWorklet = true } = {}) {
  const taps = [], microphones = [];
  const it = page({ connection: FakeMedia, mediaDevices: { async getUserMedia() { const one = new FakeTrack('microphone'); microphones.push(one); return { getAudioTracks: () => [one] }; } } });
  class Context {
    sampleRate = 48000; currentTime = 1; state = 'running';
    audioWorklet = { async addModule() {} };
    async resume() {}
    async close() { this.state = 'closed'; }
    async suspend() {}
    createMediaStreamDestination() { return { stream: { getAudioTracks: () => [new FakeTrack('silence')] } }; }
    createMediaStreamSource(stream) { return { connect(to) { to.track = stream.tracks[0]; taps.push(to); return to; }, disconnect() {} }; }
  }
  class Node {
    port = { postMessage() {} };
    connect() {}
    disconnect() { taps.splice(taps.indexOf(this), 1); }
  }
  Object.assign(it.context, { AudioContext: Context, AudioWorkletNode: Node, Blob: class {}, URL: { createObjectURL: () => 'blob:' } });
  it.js(`window.AudioContext = AudioContext; ${hasWorklet ? 'window.AudioWorkletNode = AudioWorkletNode;' : ''} newTrack(7, {}, true)`);
  it.js(CODE);
  return Object.assign(it, { taps, microphones, say: (track, ...bytes) => taps.filter((one) => one.track === track).forEach((one) => one.port.onmessage({ data: Uint8Array.from(bytes).buffer })) });
}
const set = (type, sdp) => `setRemote(${JSON.stringify({ type, sdp })})`;
const sound = (it) => it.posts.filter((one) => /^0 (samples|unheard)/.test(one)).map((one) => one.slice(2).replace(/ 0\n/, ' '));

test('the microphone is heard whenever it is open, by its track and as whichever is open', async () => {
  const it = listening();
  it.js("listen('0/7'); listen('0/0')");
  assert.equal(it.taps.length, 0);
  it.js("at(1).addTrack(1, 7, 'mic', [])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'recvonly'])));
  await it.settled();
  const [first] = it.microphones;
  assert.deepEqual(it.taps.map((one) => one.track), [first, first]);
  it.say(first, 1, 2);
  it.say(first, 255);
  assert.deepEqual(sound(it), ['samples 0/7 0 48000 AQI=', 'samples 0/0 0 48000 AQI=', 'samples 0/7 1 48000 /w==', 'samples 0/0 1 48000 /w==']);
  // it's closed, and then another one opens
  it.js('at(1).setTrack(1, null)');
  assert.equal(it.taps.length, 0);
  it.js('at(1).setTrack(1, 7)');
  await it.settled();
  assert.deepEqual(it.taps.map((one) => one.track), [it.microphones[1], it.microphones[1]]);
  it.js("unlisten('0/7'); unlisten('0/7')");
  assert.equal(it.taps.length, 1);
  it.say(it.microphones[1], 3);
  assert.equal(sound(it).pop(), 'samples 0/0 2 48000 Aw==');
});

test('what the other side sends is heard until its line or its connection is gone', async () => {
  const it = listening();
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t'])));
  it.js("listen('1/-1'); listen('1/-9'); listen('3/1')");
  await it.settled();
  assert.deepEqual(it.taps.map((one) => one.track), [it.pc.lines[0].receiver.track]);
  it.say(it.pc.lines[0].receiver.track, 1);
  assert.deepEqual(sound(it), ['samples 1/-1 0 48000 AQ==']);
  it.js("unlisten('1/-1')");
  assert.equal(it.taps.length, 0);
});

test('a web view without a worklet says so once', async () => {
  const it = listening({ hasWorklet: false });
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t'])));
  it.js("listen('1/-1')");
  await it.settled();
  assert.deepEqual(sound(it), ['unheard 1/-1 The web view gives no samples: that takes Chrome 66 or iOS 14.5']);
});

test('nothing in these scripts has the name of something in the engine, but for what taps.js finds under the same name everywhere', () => {
  const engine = ['factory', 'playing', 'tracks', 'cameras'].flatMap((name) => [...own(name).matchAll(/^(?:function|const|let) (\w+)/gm)].map(([, one]) => one));
  assert.deepEqual(LOADED.flatMap(names).filter((one) => engine.includes(one)), []);
});
