// Tests of page/playing.js, which finds out that a page has no sound output, with made-up stats and time. Real ones are tried in ReceiveAudioTests.kt. Run with
// `node --test tiny-webrtc/src/pageTest/playing.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { script } from './script.mjs';

/** A page that plays the `voices`, each with how many packets came and what was played of them, and as an old web view has it if it's so */
class Page {
  waits = [];
  silent = 0;
  asked = 0;
  voices = [];

  constructor({ browser = 'Chrome/124.0' } = {}) {
    this.context = vm.createContext({ navigator: { userAgent: browser }, setTimeout: (what, ms) => this.waits.push([what, ms]), heard: () => this.voices, silent: () => { this.silent++; } });
    vm.runInContext(`${script('playing', 'PeerPage')}\nconst it = watchOutput(heard, silent); it.begin();`, this.context);
  }

  voice({ isOld = false } = {}) {
    const page = this, it = { packets: 0, played: 0 };
    it.getStats = async () => {
      page.asked++;
      const came = { type: 'inbound-rtp', packetsReceived: it.packets };
      return new Map(isOld ? [['in', came], ['track', { type: 'track', totalSamplesReceived: it.played }]] : [['in', { ...came, totalSamplesReceived: it.played }]]);
    };
    this.voices.push(it);
    return it;
  }

  /** How many looks wait for their time */
  get looking() { return this.waits.filter(([, ms]) => ms === 2000).length; }

  js(code) { return vm.runInContext(code, this.context); }

  get isSilent() { return vm.runInContext('it.isSilent', this.context); }

  /** Lets the page look, before which `packets` come of each voice and `played` samples are played, one time after the other */
  async looks(...all) {
    for (const [packets, played] of all) {
      this.voices.forEach((it) => { it.packets += packets; it.played += played; });
      const [next, ...more] = this.waits.splice(0).filter(([, ms]) => ms === 2000);
      assert.equal(more.length, 0);
      next[0]();
      await new Promise((done) => setTimeout(done, 1));
    }
    return this.silent;
  }
}

test('a call whose packets come and are not played is silent, until it is heard', async () => {
  for (const isOld of [false, true]) {
    const page = new Page();
    page.voice({ isOld });
    // the first look only knows what there was
    assert.equal(await page.looks([100, 0]), 0);
    assert.equal(await page.looks([100, 0]), 1);
    assert.equal(page.isSilent, true);
    // each time, so that it's tried again
    assert.equal(await page.looks([100, 0], [100, 0]), 3);
    assert.equal(await page.looks([100, 96000]), 3);
    assert.equal(page.isSilent, false);
    // and once more, as when its output goes
    assert.equal(await page.looks([100, 0]), 4);
  }
});

test('nothing is wrong while it is played, while nothing comes, or just after it began', async () => {
  const page = new Page();
  page.voice();
  // also of one who says nothing or is muted, samples are played
  assert.equal(await page.looks([0, 0], [100, 90000], [5, 96000], [100, 96000]), 0);
  // the other side turned its track off, the connection is interrupted, or it hasn't begun
  assert.equal(await page.looks([0, 0], [0, 0], [0, 96000], [0, 0]), 0);
  assert.equal(page.isSilent, false);
});

test('a web view that does not say what it played is left alone', async () => {
  const page = new Page(), it = page.voice();
  it.getStats = async () => new Map([['in', { type: 'inbound-rtp', packetsReceived: it.packets }]]);
  assert.equal(await page.looks([100, 0], [100, 0], [100, 0]), 0);
  assert.equal(page.isSilent, false);
});

test('one look asks for one voice, and for another one if nothing comes of it', async () => {
  const page = new Page(), [quiet, loud] = [page.voice(), page.voice()];
  await page.looks([0, 0], [0, 0]);
  assert.equal(page.asked, 2);
  for (let i = 0; i < 3; i++) { loud.packets += 100; await page.looks([0, 0]); }
  assert.equal(page.asked, 5);
  assert.equal(page.isSilent, true);
  quiet.packets = 0;
});

test('it stops with the last voice, and begins again once with the next', async () => {
  const page = new Page();
  page.voice();
  await page.looks([100, 0], [100, 0]);
  const [gone] = page.voices.splice(0);
  await page.looks([0, 0]);
  assert.deepEqual([page.looking, page.isSilent], [0, false]);
  page.voices.push(gone);
  page.js('it.begin(); it.begin()');
  assert.equal(page.looking, 1);
  // what was before doesn't count
  assert.equal(await page.looks([100, 0]), 1);
});

test('iOS has no such limit, so nothing looks there', () => {
  const page = new Page({ browser: 'AppleWebKit/605.1.15' });
  page.voice();
  assert.deepEqual([page.looking, page.isSilent, page.js('it.mayStart()')], [0, false, false]);
});

test('from Chrome 92 on, a page only starts again once for each look, as it may be heard by then, and before that with all others', async () => {
  for (const [chrome, again] of [[91, true], [92, false]]) {
    const page = new Page({ browser: `Chrome/${chrome}.0` });
    page.voice();
    await page.looks([100, 0]);
    assert.equal(page.js('it.mayStart()'), false);
    await page.looks([100, 0]);
    assert.deepEqual([page.js('it.mayStart()'), page.js('it.mayStart()')], [true, again]);
    await page.looks([100, 0]);
    assert.equal(page.js('it.mayStart()'), true);
  }
});

test('stats that never come do not end it', async () => {
  const page = new Page(), it = page.voice(), { getStats } = it;
  it.getStats = () => new Promise(() => {});
  await page.looks([100, 0]);
  assert.equal(page.looking, 0);
  page.waits.splice(0).find(([, ms]) => ms === 5000)[0]();
  await new Promise((done) => setTimeout(done, 1));
  it.getStats = getStats;
  assert.equal(await page.looks([100, 0], [100, 0]), 1);
});

test('once nothing comes of anybody, nothing is missed', async () => {
  const page = new Page();
  page.voice();
  page.voice();
  await page.looks([100, 0], [100, 0]);
  assert.equal(page.isSilent, true);
  await page.looks([0, 0]);
  assert.equal(page.isSilent, true);
  await page.looks([0, 0], [0, 0], [0, 0]);
  assert.equal(page.isSilent, false);
});
