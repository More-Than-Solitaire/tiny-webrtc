// Tests of page/copies.js, which copies the pictures of videos for apps on iOS, with a fake worker. A real one is tried in VideoPicturesTests.swift. Run with
// `node --test tiny-webrtc/src/pageTest/copies.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { functionOf, script } from './script.mjs';

const soon = async () => { for (let i = 0; i < 20; i++) await new Promise(setImmediate); };

/** A picture of a video as the web view has it */
class Picture {
  constructor(number, rest = {}) { Object.assign(this, { number, format: 'NV12', visibleRect: { width: 4, height: 2 }, colorSpace: { matrix: 'bt709', fullRange: false }, isClosed: false }, rest); }
  allocationSize() { return 12; }
  async copyTo(bytes) { bytes.fill(this.number); return [{ offset: 0, stride: 4 }, { offset: 8, stride: 4 }]; }
  close() { this.isClosed = true; }
}

/** A track, whose pictures a reader gets; it keeps the newest only, as a real one does */
class Track {
  newest = null; waits = null; isStopped = false;
  clone() { const it = new Track(); this.clones = (this.clones || []).concat(it); return it; }
  stop() { this.isStopped = true; }
  show(picture) { if (this.waits) { this.waits({ value: picture }); this.waits = null; } else this.newest = picture; }
  read() { if (this.newest) { const value = this.newest; this.newest = null; return Promise.resolve({ value }); } return new Promise((done) => { this.waits = done; }); }
}

/** Bytes in a text, so that a test can read them */
const named = (text) => `<${Array.from(text, (it) => it.charCodeAt(0)).join('')}>`;

/** The script in a page with the video 1 */
class Page {
  posts = []; workers = []; timers = []; elements = [];

  constructor({ hasProcessor = true, takesTracks = true } = {}) {
    const page = this;
    class Worker {
      constructor(code) {
        page.workers.push(this);
        const post = (data) => { if (!this.isOver) this.onmessage({ data }); };
        this.scope = { postMessage: post, Uint8Array, Promise, btoa: named };
        if (hasProcessor) this.scope.MediaStreamTrackProcessor = class { constructor({ track }) { this.readable = { getReader: () => track }; } };
        vm.runInNewContext(code, this.scope);
      }
      postMessage(data, moved) {
        if (moved && !takesTracks) throw new Error('DataCloneError');
        try { this.scope.onmessage({ data }); } catch (e) { this.onerror(e); }
      }
      terminate() { this.isOver = true; }
    }
    this.track = new Track();
    this.stream = { getVideoTracks: () => [this.track] };
    this.context = {
      Worker, Blob: class { constructor(parts) { this.text = parts.join(''); } }, URL: { createObjectURL: (blob) => blob.text }, videos: new Map(),
      webkit: { messageHandlers: { copies: { postMessage: (it) => this.posts.push(it) } } }, btoa: named,
      setTimeout: (done) => this.timers.push(done),
      play: (_, stream) => { const it = { stream, videoWidth: 8, videoHeight: 6, currentTime: 0, remove() { this.isGone = true; } }; this.elements.push(it); return it; },
      document: { createElement: () => {
        const canvas = { getContext: () => ({ drawImage: (it) => { this.drawn = it; }, fillRect() { canvas.isBlack = true; } }) };
        canvas.toDataURL = (type) => `data:${type};base64,${canvas.isBlack ? `black${canvas.width}x${canvas.height}` : `jpeg${this.drawn.currentTime}`}`;
        return canvas;
      } },
    };
    this.context.window = this.context;
    vm.createContext(this.context);
    this.js(script('copies', 'PeerPage'));
    this.context.videos.set('1', { stream: this.stream, isReady: true });
  }

  js(code) { return vm.runInContext(code, this.context); }
  /** Lets the time pass that the script waits */
  async tick() { const all = this.timers; this.timers = []; all.forEach((it) => it()); await soon(); }
}

test('a picture goes to the app only when it asks, then the newest, and each is freed', async () => {
  const page = new Page();
  page.js("copies.start(7, '1')");
  const [mine] = page.track.clones, all = [1, 2, 3, 4].map((it) => new Picture(it));
  mine.show(all[0]);
  await soon();
  assert.deepEqual(page.posts, ['7 4 2 0 0 1 0 4 8 4\n<111111111111>']);
  mine.show(all[1]);
  mine.show(all[2]);
  await soon();
  assert.equal(page.posts.length, 1);
  page.js('copies.next(7)');
  await soon();
  assert.equal(page.posts[1], '7 4 2 0 0 1 0 4 8 4\n<333333333333>');
  assert.ok(all[0].isClosed && all[2].isClosed);
  page.js('copies.stop(7); copies.next(7)');
  assert.ok(page.workers[0].isOver && mine.isStopped && !page.track.isStopped);
});

test('a picture says how it is turned and which colors it has', async () => {
  const page = new Page();
  page.js("copies.start(1, '1')");
  page.track.clones[0].show(new Picture(5, { rotation: 90, colorSpace: { matrix: 'smpte170m', fullRange: true } }));
  await soon();
  assert.match(page.posts[0], /^1 4 2 90 1 0 0 4 8 4\n/);
});

test('without the means for it, or for another format, the page draws them as JPEGs', async () => {
  for (const page of [new Page({ hasProcessor: false }), new Page({ takesTracks: false }), new Page()]) {
    page.js("copies.start(1, '1')");
    page.track.clones[0].show(new Picture(1, { format: 'I420' }));
    await soon();
    const [element] = page.elements;
    assert.equal(page.elements.length, 1);
    await page.tick();
    // nothing to be seen yet
    assert.deepEqual(page.posts, []);
    element.currentTime = 1;
    await page.tick();
    element.currentTime = 2;
    await page.tick();
    assert.deepEqual(page.posts, ['1 \njpeg1']);
    page.js('copies.next(1)');
    await page.tick();
    assert.deepEqual(page.posts, ['1 \njpeg1', '1 \njpeg2']);
    page.js('copies.stop(1)');
    assert.ok(element.isGone && element.srcObject === null);
    await page.tick();
    await page.tick();
    assert.equal(page.timers.length, 0);
  }
});

test('it follows a video that comes later, gets another stream, or ends', async () => {
  const page = new Page();
  const video = page.context.videos.get('1');
  video.isReady = false;
  page.js("copies.start(1, '1')");
  assert.equal(page.workers.length, 0);
  video.isReady = true;
  await page.tick();
  assert.equal(page.workers.length, 1);
  // as when the camera is opened again
  const other = new Track();
  page.context.videos.set('1', { stream: { getVideoTracks: () => [other] }, isReady: true });
  await page.tick();
  assert.deepEqual(page.workers.map((it) => !!it.isOver), [true, false]);
  other.clones[0].show(new Picture(9));
  await soon();
  assert.equal(page.posts.length, 1);
  page.context.videos.delete('1');
  await page.tick();
  assert.ok(page.workers[1].isOver);
});

test('in the engine\'s page, it copies what a feed has', async () => {
  const page = new Page();
  delete page.context.videos;
  page.context.feeds = new Map([['0/7', null]]);
  page.js("copies.start(1, '0/7')");
  assert.equal(page.workers.length, 0);
  page.context.feeds.set('0/7', page.stream);
  await page.tick();
  page.track.clones[0].show(new Picture(3));
  await soon();
  assert.equal(page.posts.length, 1);
});

test('whoever takes a feed away can have nothing more of it copied from then on', async () => {
  const page = new Page();
  delete page.context.videos;
  page.context.feeds = new Map([['1/2', page.stream], ['1/3', page.stream]]);
  page.js("copies.start(1, '1/2'); copies.start(2, '1/3')");
  page.context.feeds.delete('1/2');
  const timers = page.timers.length;
  page.js("copies.check('1/2')");
  // at once, and the other one goes on, with no second timer for either
  assert.deepEqual([page.workers.map((it) => !!it.isOver), page.timers.length], [[true, false], timers]);
  page.track.clones[0].show(new Picture(3));
  await soon();
  assert.equal(page.posts.length, 0);
  page.context.feeds.set('1/2', page.stream);
  page.js("copies.check('1/2')");
  assert.equal(page.workers.length, 3);
});

test('one that is turned off gives black pictures, as WebKit copies it as if it was on', async () => {
  const page = new Page();
  Object.assign(page.track, { enabled: true, getSettings: () => ({ width: 32, height: 24 }) });
  page.js("copies.start(1, '1')");
  const [mine] = page.track.clones;
  page.track.enabled = false;
  await page.tick();
  assert.ok(mine.isStopped && page.workers[0].isOver);
  assert.deepEqual(page.posts, ['1 \nblack32x24']);
  // one that was on its way
  page.workers[0].onmessage({ data: '4 2 late' });
  await page.tick();
  assert.equal(page.posts.length, 1);
  page.js('copies.next(1)');
  await page.tick();
  assert.deepEqual(page.posts, ['1 \nblack32x24', '1 \nblack32x24']);
  page.track.enabled = true;
  await page.tick();
  assert.deepEqual(page.track.clones.map((it) => it.isStopped), [true, false]);
  page.js('copies.next(1)');
  await page.tick();
  await page.tick();
  assert.equal(page.posts.length, 2);
  page.track.clones[1].show(new Picture(3));
  await soon();
  assert.equal(page.posts.length, 3);
});

test('running the script again changes nothing for those who have pictures', async () => {
  const page = new Page();
  page.js("copies.start(1, '1')");
  page.js(script('copies', 'PeerPage'));
  page.js("copies.start(2, '1')");
  page.track.clones.forEach((it) => it.show(new Picture(1)));
  await soon();
  assert.deepEqual(page.posts.map((it) => it[0]), ['1', '2']);
});

test('what the worker gets of the page stands by itself', () => {
  assert.ok(functionOf('channels', 'encode').startsWith('function encode(buffer)'));
});
