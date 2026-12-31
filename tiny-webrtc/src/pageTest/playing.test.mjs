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
    vm.runInContext(`${script('playing', 'PeerPage')}\nconst it = watchOutput(heard, silent, (receiver) => receiver.getStats()); it.begin();`, this.context);
  }

  voice({ isOld = false } = {}) {
    const page = this, it = { packets: 0, played: 0, during: 0 };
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

  /** Lets what was asked for come, and the half second go by in which a page finds out whether anything plays, with what each voice plays `during` that */
  async settle() {
    await new Promise((done) => setTimeout(done, 1));
    const half = this.waits.find(([, ms]) => ms === 500);
    if (!half) return;
    this.waits.splice(this.waits.indexOf(half), 1);
    this.voices.forEach((it) => { it.played += it.during; });
    half[0]();
    await new Promise((done) => setTimeout(done, 1));
  }

  /** Lets the page look, before which `packets` come of each voice and `played` samples are played, one time after the other */
  async looks(...all) {
    for (const [packets, played] of all) {
      this.voices.forEach((it) => { it.packets += packets; it.played += played; });
      const [next, ...more] = this.waits.splice(0).filter(([, ms]) => ms === 2000);
      assert.equal(more.length, 0);
      next[0]();
      await this.settle();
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
  const page = new Page(), loud = (page.voice(), page.voice());
  await page.looks([0, 0], [0, 0]);
  assert.equal(page.asked, 2);
  for (let i = 0; i < 3; i++) { loud.packets += 100; loud.played += 96000; await page.looks([0, 0]); }
  assert.equal(page.asked, 5);
  // only what would be silent takes more, twice of everybody
  loud.packets += 100;
  await page.looks([0, 0]);
  assert.deepEqual([page.asked, page.isSilent], [10, true]);
});

test('a voice that is not heard is no lack of an output while another one is played, whoever that is', async () => {
  // such as one that this side can't decrypt or decode, beside others
  for (const which of [0, 1, 2]) {
    const page = new Page(), all = [page.voice(), page.voice(), page.voice()];
    for (let i = 0; i < 12; i++) {
      all.forEach((it, n) => {
        it.packets += 100;
        it.during = n === which ? 0 : 24000;
        it.played += n === which ? 0 : 96000;
      });
      assert.equal(await page.looks([0, 0]), 0);
      assert.deepEqual([page.isSilent, page.js('it.mayStart()')], [false, false]);
    }
    // everybody is only asked once, as from then on it looks at one that's heard
    assert.equal(page.asked, which === 0 ? 12 + 2 * 3 : 12);
  }
});

test('the output of voices that were heard before can go all the same, also beside one that never was', async () => {
  for (const broken of [false, true]) {
    const page = new Page(), one = page.voice(), two = page.voice();
    const comes = (played) => { [one, two].forEach((it) => { it.packets += 100; it.during = it === one && broken ? 0 : played / 4; it.played += it === one && broken ? 0 : played; }); return page.looks([0, 0]); };
    for (let i = 0; i < 5; i++) assert.equal(await comes(96000), 0);
    // what they played until then says nothing about now; the look after may be the first at the other one
    await comes(0);
    assert.ok(await comes(0) > 0);
    assert.equal(page.isSilent, true);
    // and there's one again
    await comes(96000);
    await comes(96000);
    assert.equal(page.isSilent, false);
  }
});

test('one that never says how it is, or is gone while the others are asked, does not end it', async () => {
  const page = new Page(), one = page.voice(), two = page.voice();
  await page.looks([100, 0]);
  two.getStats = () => new Promise(() => {});
  one.packets += 100;
  await page.looks([0, 0]);
  // each of both readings waits its 5 seconds for it
  for (let i = 0; i < 2; i++) {
    page.waits.splice(0).filter(([, ms]) => ms !== 2000).forEach(([what, ms]) => { if (ms === 5000) what(); else page.waits.push([what, ms]); });
    await page.settle();
  }
  assert.deepEqual([page.silent, page.looking], [1, 1]);
  two.getStats = async () => { throw new Error('InvalidStateError'); };
  assert.equal(await page.looks([100, 0]), 2);
  assert.equal(page.looking, 1);
});

test('one whose stats always fail does not keep it from looking at the others', async () => {
  const page = new Page(), broken = page.voice();
  page.voice();
  broken.getStats = async () => { throw new Error('InvalidStateError'); };
  // it finds the other one, which isn't played
  assert.ok(await page.looks([100, 0], [100, 0], [100, 0], [100, 0]) > 0);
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

test('what has to be silent is, also if its track is off just then, which a web view of Chrome does not pass on', () => {
  for (const browser of ['Chrome/159.0', 'iPhone']) {
    const page = new Page({ browser });
    for (const isOn of [true, false]) {
      // covers.js hides from the page that it turned the track off
      const track = Object.defineProperty(Object.create({ get enabled() { return isOn; } }), 'enabled', { value: true }), audio = { volume: 1, muted: false };
      const plays = (volume, isSilent) => { Object.assign(page.context, { audio, track, volume, isSilent }); vm.runInContext('playAt(audio, track, volume, isSilent)', page.context); return [audio.volume, audio.muted]; };
      assert.deepEqual(plays(0.5, false), [0.5, false]);
      assert.deepEqual(plays(0.5, true), browser === 'iPhone' || isOn ? [0.5, true] : [1e-6, false]);
      assert.deepEqual(plays(1, false), [1, false]);
    }
  }
});
