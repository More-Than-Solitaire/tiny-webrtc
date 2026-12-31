// Tests of page/shares.js, which says what a page plays on iOS and has it go on. Real pages are tried in ReceiveAudioTests.kt. Run with
// `node --test tiny-webrtc/src/pageTest/shares.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { script } from './script.mjs';

const soon = async () => { for (let i = 0; i < 10; i++) await new Promise(setImmediate); };

/** Something that tells its listeners */
class Source {
  #all = [];
  addEventListener(type, block) { this.#all.push([type, block]); }
  tell(type) { this.#all.filter(([it]) => it === type).forEach(([, block]) => block()); }
}

class Element extends Source {
  paused = true; ended = false; muted = false; srcObject = {}; refuses = false; plays = 0;
  async play() {
    this.plays++;
    if (this.refuses) throw new Error('NotAllowedError');
    this.paused = false;
    this.later('play');
  }
  /** Pauses it, as the system does and the page */
  pause() { if (!this.paused) { this.paused = true; this.later('pause'); } }
  /** The page has nothing more for it */
  end() { this.pause(); this.srcObject = null; this.later('emptied'); }
  /** Tells it once the script that did it is through, as web views do */
  later(type) { setImmediate(() => this.tell(type)); }
}

class Page {
  said = [];
  constructor() {
    const page = this;
    this.window = {
      webkit: { messageHandlers: { shares: { postMessage: (it) => page.said.push(it) } } },
      AudioContext: class extends Source {
        state = 'running'; resumed = 0;
        async resume() { this.resumed++; this.turn('running'); }
        turn(state) { this.state = state; this.tell('statechange'); }
      },
    };
    vm.runInNewContext(script('shares', 'SoundTurns'), { window: this.window });
  }
  /** Plays [it] as the page does, if it may */
  begin(it) { if (it.paused && this.window.isMyTurn(it)) it.play().catch(() => {}); }
  /** What it told since the last time */
  async told() { await soon(); return this.said.splice(0); }
}

test('it says what it does once', async () => {
  const page = new Page(), one = new Element(), two = new Element();
  page.begin(one);
  page.begin(two);
  assert.deepEqual(await page.told(), ['plays']);
  one.end();
  assert.deepEqual(await page.told(), []);
  two.end();
  assert.deepEqual(await page.told(), ['nothing']);
});

test('a page that the system paused waits, also with what is new, until it goes on', async () => {
  const page = new Page(), one = new Element(), two = new Element();
  page.begin(one);
  await soon();
  one.pause();
  await soon();
  assert.deepEqual(await page.told(), ['plays', 'waits']);
  page.begin(one);
  page.begin(two);
  assert.deepEqual([one.paused, two.paused], [true, true]);
  assert.deepEqual(await page.told(), ['back', 'back']);
  page.window.goOn();
  assert.deepEqual([one.paused, two.paused], [false, false]);
  assert.deepEqual(await page.told(), ['plays']);
});

test('one whose stream is over has nothing to play, and does not wait', async () => {
  const page = new Page(), one = new Element();
  page.begin(one);
  await soon();
  one.ended = true;
  one.pause();
  assert.deepEqual(await page.told(), ['plays', 'nothing']);
});

test('what was stopped while it was paused does not start again', async () => {
  const page = new Page(), one = new Element();
  page.begin(one);
  await soon();
  one.pause();
  await soon();
  one.end();
  assert.deepEqual(await page.told(), ['plays', 'waits', 'nothing']);
  page.window.goOn();
  assert.equal(one.plays, 1);
});

test('it says whether anybody would hear what waits', async () => {
  const page = new Page(), one = new Element();
  page.begin(one);
  await soon();
  one.pause();
  await soon();
  await page.told();
  one.muted = true;
  one.tell('volumechange');
  assert.deepEqual(await page.told(), ['muted']);
});

test('one that may not play in the background tries again', async () => {
  const page = new Page(), one = new Element();
  page.begin(one);
  await soon();
  one.pause();
  await soon();
  one.refuses = true;
  page.window.goOn();
  await soon();
  await page.told();
  one.refuses = false;
  page.begin(one);
  assert.deepEqual(await page.told(), ['back']);
  page.window.goOn();
  assert.equal(one.paused, false);
});

test('the outputs that the system stopped go on after the elements, and no others', async () => {
  const page = new Page(), one = new Element(), [stopped, quiet, closed] = [0, 1, 2].map(() => new page.window.AudioContext());
  quiet.turn('suspended');
  page.begin(one);
  await soon();
  one.pause();
  await soon();
  stopped.turn('interrupted');
  closed.turn('interrupted');
  closed.turn('closed');
  // the system lets go of them as the page plays, but doesn't have them run
  one.play = async () => { one.paused = false; stopped.turn('suspended'); };
  page.window.goOn();
  await soon();
  assert.deepEqual([stopped.resumed, quiet.resumed, closed.resumed], [1, 0, 0]);
});
