// Tests of page/samples.js and page/taps.js, which give the app the sound as samples, with a fake Web Audio. A real one is tried in SamplesTests.kt. Run with
// `node --test tiny-webrtc/src/pageTest/samples.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { FakeOutput } from './outputs.mjs';
import { functionOf, script } from './script.mjs';

const soon = async () => { for (let i = 0; i < 10; i++) await new Promise(setImmediate); };

/** The script in a page whose voices are 1 and 2 */
class Page {
  posts = [];
  /** Whether there's a sound output left */
  runs = true;
  /** What goes on after a while */
  waits = [];
  contexts = [];
  /** The nodes that take sound, with their tracks */
  taps = [];

  constructor({ hasWorklet = true } = {}) {
    const page = this;
    class AudioContext extends FakeOutput {
      sampleRate = 48000; resumed = 0; left = page.runs ? Infinity : 0;
      constructor() {
        super();
        const { addModule } = this.audioWorklet;
        this.audioWorklet = hasWorklet ? { addModule: (url) => addModule(url).then(() => page.hold) } : undefined;
        page.contexts.push(this);
      }
      resume() { this.resumed++; return super.resume(); }
      createMediaStreamDestination() { return 'nowhere'; }
      createMediaStreamSource(stream) { return { track: stream.tracks[0], connect(tap) { tap.track = this.track; page.taps.push(tap); return tap; }, disconnect() { this.gone = true; } }; }
    }
    class AudioWorkletNode {
      port = { onmessage: null, told: [], postMessage(it) { this.told.push(it); } };
      connect(to) { this.to = to; }
      disconnect() { this.to = null; }
    }
    this.listeners = [];
    this.context = {
      AudioContext, AudioWorkletNode: hasWorklet ? AudioWorkletNode : undefined, Blob: class { constructor(parts) { this.text = parts.join(''); } }, URL: { createObjectURL: (blob) => blob.text }, MediaStream: class { constructor(tracks) { this.tracks = tracks; } },
      document: { hidden: false, addEventListener: (name, it) => this.listeners.push(it) },
      later: () => new Promise((done) => this.waits.push(done)),
      post: (type, value, key) => this.posts.push(`${type} ${key} ${value}`), encode: (it) => `<${it}>`, extras: { closing: [] }, ended: [],
    };
    this.context.window = this.context;
    vm.createContext(this.context);
    vm.runInContext(`let microphone = null, onMicrophone = () => {}; const voices = new Map([[1, { line: { receiver: { track: 'one' } } }], [2, { line: { receiver: { track: 'two' } } }]]);
      const players = { audio: { end: (track) => { voices.delete(track.key); ended.push(track.key); } } };\n${script('outputs', 'PeerPage')}\n${script('taps', 'PeerPage')}\n${script('samples', 'PeerPage')}`, this.context);
  }

  js(code) { return vm.runInContext(code, this.context); }
  /** Lets the time pass that the script waits */
  pass() { this.waits.splice(0).forEach((it) => it()); return soon(); }
  /** The nodes that still take sound */
  get open() { return this.taps.filter((it) => it.to); }
}

test('each listener gets the blocks of its track, counted from 0, and nothing is there before the first and after the last', async () => {
  const page = new Page();
  assert.equal(page.contexts.length, 0);
  page.js('listen(7, 1); listen(8, 2); listen(9, 1)');
  await soon();
  assert.equal(page.contexts.length, 1);
  assert.ok(page.contexts[0].isRunning);
  assert.deepEqual(page.taps.map((it) => it.track), ['one', 'two', 'one']);
  // what isn't heard aloud, or iOS would have another page stop
  assert.deepEqual(page.taps.map((it) => it.to), ['nowhere', 'nowhere', 'nowhere']);
  page.taps[0].port.onmessage({ data: 'a' });
  page.taps[1].port.onmessage({ data: 'b' });
  page.taps[0].port.onmessage({ data: 'c' });
  assert.deepEqual(page.posts, ['heard 7 0 48000 <a>', 'heard 8 0 48000 <b>', 'heard 7 1 48000 <c>']);

  page.js('stopListening(7); stopListening(7); stopListening(8)');
  assert.deepEqual(page.taps.map((it) => it.port.told.length), [1, 1, 0]);
  assert.equal(page.contexts[0].state, 'running');
  page.js('stopListening(9)');
  assert.equal(page.contexts[0].state, 'closed');
  page.js('listen(10, 1)');
  await soon();
  assert.equal(page.contexts.length, 2);
  assert.equal(page.open.length, 1);
});

test('a listener hears that its track ended, or that there is none, and the others go on', async () => {
  const page = new Page();
  page.js('listen(1, 1); listen(2, 2); listen(3, 5)');
  await soon();
  assert.deepEqual(page.posts, ['unheard 3 ']);
  page.js('players.audio.end({ key: 1 })');
  assert.deepEqual(page.posts, ['unheard 3 ', 'unheard 1 ']);
  assert.deepEqual([...page.context.ended], [1]);
  assert.deepEqual(page.open.map((it) => it.track), ['two']);
});

test('the microphone is heard once it is on, counted on when it starts again, and a mute changes nothing', async () => {
  const page = new Page();
  page.js('listen(1, null)');
  await soon();
  assert.equal(page.open.length, 0);
  page.js("microphone = 'mic'; onMicrophone()");
  await soon();
  page.open[0].port.onmessage({ data: 'a' });
  page.js('onMicrophone()');
  await soon();
  assert.equal(page.taps.length, 1);
  page.js('microphone = null; onMicrophone()');
  await soon();
  assert.equal(page.open.length, 0);
  page.js("microphone = 'another'; onMicrophone()");
  await soon();
  page.open[0].port.onmessage({ data: 'b' });
  assert.equal(page.open[0].track, 'another');
  assert.deepEqual(page.posts, ['heard 1 0 48000 <a>', 'heard 1 1 48000 <b>']);
});

test('one who leaves before the web view is ready hears nothing, and neither does anybody of an audio context that is over', async () => {
  const page = new Page();
  let ready;
  page.hold = new Promise((done) => { ready = done; });
  // one who leaves at once opens nothing, and one who leaves later ends what was opened
  page.js('listen(1, 1); stopListening(1); listen(1, 1)');
  await soon();
  assert.equal(page.contexts.length, 1);
  page.js('stopListening(1); listen(2, 2)');
  ready();
  await soon();
  assert.deepEqual(page.contexts.map((it) => it.state), ['closed', 'running']);
  assert.deepEqual(page.open.map((it) => it.track), ['two']);
});

test('a web view that is too old says so, and closing ends it all', async () => {
  const old = new Page({ hasWorklet: false });
  old.js('listen(1, 1)');
  await soon();
  assert.deepEqual(old.posts, ['unheard 1 The web view gives no samples: that takes Chrome 66 or iOS 14.5']);
  assert.equal(old.contexts.length, 0);

  const page = new Page();
  page.js('listen(1, 1)');
  await soon();
  page.js('extras.closing.forEach((it) => it())');
  assert.equal(page.contexts[0].state, 'closed');
});

test('without a sound output, the samples wait for one and the log says so once, unless nobody listens any more', async () => {
  const page = new Page();
  page.runs = false;
  page.js('listen(1, 1)');
  await soon();
  for (let i = 0; i < 800 && page.posts.length === 0; i++) await page.pass();
  assert.equal(page.posts.length, 1);
  assert.match(page.posts[0], /^warn undefined samples\n.*no sound output/);
  // one after the other, never two at once
  assert.ok(page.contexts.length >= 3 && page.contexts.slice(0, -1).every((it) => it.state === 'closed'));
  // somebody who comes and goes meanwhile changes nothing
  page.js('listen(2, 1); stopListening(2)');
  page.runs = true;
  for (let i = 0; i < 800 && page.open.length === 0; i++) await page.pass();
  page.open[0].port.onmessage({ data: 'a' });
  assert.deepEqual(page.posts.slice(1), ['heard 1 0 48000 <a>']);
  page.js('stopListening(1)');
  assert.equal(page.contexts.at(-1).state, 'closed');
  // and one who leaves while they wait leaves nothing behind
  page.runs = false;
  page.js('listen(3, 1)');
  await soon();
  page.js('stopListening(3)');
  for (let i = 0; i < 5; i++) await page.pass();
  const made = page.contexts.length;
  for (let i = 0; i < 300; i++) await page.pass();
  assert.deepEqual([page.contexts.length, page.contexts.every((it) => it.state === 'closed'), page.posts.length], [made, true, 2]);
});

test('the audio context goes on when the app is back on screen', async () => {
  const page = new Page();
  page.js('listen(1, 1)');
  await soon();
  page.context.document.hidden = true;
  page.listeners.forEach((it) => it());
  assert.equal(page.contexts[0].resumed, 1);
  page.context.document.hidden = false;
  page.listeners.forEach((it) => it());
  assert.equal(page.contexts[0].resumed, 2);
});

test('the worklet makes blocks of 20 ms of whatever comes, silence too, until it is told to stop', () => {
  for (const [rate, size] of [[48000, 960], [44100, 882]]) {
    let Tap;
    class AudioWorkletProcessor { port = { sent: [], postMessage(it) { this.sent.push(new Int16Array(it)); }, onmessage: null }; }
    vm.runInNewContext(`(${functionOf('taps', 'tapper')})()`, { sampleRate: rate, AudioWorkletProcessor, Math, Int16Array, Float32Array, registerProcessor: (name, it) => { Tap = it; } });
    const tap = new Tap();
    const given = [];
    for (let i = 0; i < 40; i++) {
      // every fourth has no sound at all, as when nothing arrives
      const sound = new Float32Array(128).map((_, j) => Math.sin(i * 128 + j) * 1.2);
      given.push(...(i % 4 === 3 ? new Array(128).fill(0) : sound));
      assert.equal(tap.process(i % 4 === 3 ? [[]] : [[sound]]), true);
    }
    assert.equal(tap.port.sent.length, Math.floor(40 * 128 / size));
    const got = tap.port.sent.flatMap((it) => Array.from(it));
    assert.ok(tap.port.sent.every((it) => it.length === size));
    // too loud is as loud as it gets, and doesn't turn over
    got.forEach((it, i) => assert.ok(Math.abs(it - Math.max(-32768, Math.min(32767, Math.fround(given[i]) * 32768))) <= 1, `${it} at ${i}`));
    tap.port.onmessage();
    assert.equal(tap.process([[]]), false);
  }
});
