// Tests of the script for video (VideoScript.kt) for what takes long in a real web view: pictures that stop and come back. The clock is
// fake. Run with `node --test tiny-webrtc/src/pageTest/video.test.mjs`.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const KOTLIN = readFileSync(new URL('../commonMain/kotlin/org/morethansolitaire/tinywebrtc/VideoScript.kt', import.meta.url), 'utf8');

/** The script, with Kotlin's constants filled in */
const SCRIPT = (() => {
  const start = KOTLIN.indexOf('"""', KOTLIN.indexOf('val SCRIPT')) + 3;
  return KOTLIN.slice(start, KOTLIN.indexOf('""".trimIndent()', start)).replace(/\$([A-Z_]+)/g, (_, name) => {
    const value = new RegExp(`const val ${name} = (?:"(.*)"|(\\d+))`).exec(KOTLIN);
    return value[1] ?? value[2];
  });
})();

/** A page that gets a video of the other side, `pictures` of which arrived so far */
class Page {
  posts = [];
  pictures = 0;
  size = [0, 0];
  timers = [];
  now = 0;
  removed = 0;

  constructor() {
    const page = this;
    const element = {
      style: {},
      setAttribute() {},
      play: async () => {},
      remove() { page.removed++; },
      get videoWidth() { return page.size[0]; },
      get videoHeight() { return page.size[1]; },
    };
    this.context = vm.createContext({
      players: {},
      setups: {},
      ending: false,
      post: (type, value) => page.posts.push(`${type} ${value.replace('\n', ' ')}`.trim()),
      later: (ms) => new Promise((done) => page.timers.push({ at: page.now + ms, done })),
      document: { createElement: () => element, body: { appendChild() {} } },
      MediaStream: class {},
      pc: { getStats: async () => new Map([['video', { type: 'inbound-rtp', kind: 'video', framesDecoded: page.pictures }], ['audio', { type: 'inbound-rtp', kind: 'audio' }]]) },
    });
    vm.runInContext(SCRIPT, this.context);
    vm.runInContext('players.video({})', this.context);
  }

  js(script) {
    return vm.runInContext(script, this.context);
  }

  /** Moves the clock by `ms`, with `rate` pictures a second */
  async run(ms, rate) {
    for (const end = this.now + ms; this.now < end; this.now += 100) {
      this.pictures += rate / 10;
      const due = this.timers.filter((it) => it.at <= this.now);
      this.timers = this.timers.filter((it) => it.at > this.now);
      due.forEach((it) => it.done());
      await new Promise(setImmediate);
    }
  }
}

test('H.265 is left out, where a web view has it and lets a page choose', () => {
  const page = new Page();
  const codecs = ['H264', 'rtx', 'H265', 'VP8'].map((name) => ({ mimeType: 'video/' + name }));
  page.context.window = { RTCRtpReceiver: { getCapabilities: () => ({ codecs }) } };
  page.context.RTCRtpReceiver = page.context.window.RTCRtpReceiver;
  let chosen;
  page.context.line = { setCodecPreferences: (it) => { chosen = it.map((codec) => codec.mimeType); } };
  page.js('setups.video(line)');
  assert.deepEqual([...chosen], ['video/H264', 'video/rtx', 'video/VP8']);
  // Chrome 74 can't choose
  page.context.line = {};
  page.js('setups.video(line)');
  page.context.window = {};
  page.js('setups.video(line)');
});

test('a video is told at once, and its size once there are pictures', async () => {
  const page = new Page();
  await page.run(2000, 0);
  assert.deepEqual(page.posts, ['video remote']);
  page.size = [640, 480];
  await page.run(2000, 30);
  assert.deepEqual(page.posts, ['video remote', 'video remote 640 480']);
});

test('one that is turned says its new size', async () => {
  const page = new Page();
  page.size = [640, 480];
  await page.run(1000, 30);
  page.size = [480, 640];
  await page.run(1000, 30);
  assert.deepEqual(page.posts.slice(-2), ['video remote 640 480', 'video remote 480 640']);
});

test('pictures that stop for 3 seconds are told, and that they come back', async () => {
  const page = new Page();
  page.size = [640, 480];
  await page.run(2000, 30);
  await page.run(2000, 0);
  assert.equal(page.posts.at(-1), 'video remote 640 480');
  await page.run(2000, 0);
  assert.equal(page.posts.at(-1), 'video remote');
  await page.run(1000, 30);
  assert.equal(page.posts.at(-1), 'video remote 640 480');
});

test('one picture a second, as of a screen where nothing moves, is not a stop', async () => {
  const page = new Page();
  page.size = [1280, 720];
  await page.run(500, 10);
  const before = page.posts.length;
  for (let i = 0; i < 10; i++) { await page.run(100, 10); await page.run(900, 0); }
  assert.deepEqual(page.posts.slice(before), ['video remote 1280 720'].slice(before > 1 ? 1 : 0));
});
