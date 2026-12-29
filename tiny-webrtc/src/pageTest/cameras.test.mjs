// Tests of page/cameras.js, for the engine: which camera is open and when, what's told of it, and what the app's views and sinks have. Cameras, elements and WebRTC are fake. Run with
// `node --test tiny-webrtc/src/pageTest/cameras.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { FakeElement, FakeImage, FakeStream, FakeTrack, fakeDocument, own, page } from './engine.mjs';

/** A page with a source, 1, that has a track, 2, on a phone with these cameras. The page only knows their names once it used one, unless it `isKnown`. */
function filming(names = ['camera2 0, facing back', 'camera2 1, facing front'], isKnown = true) {
  const asked = [], opened = [];
  let isOpen = isKnown;
  const devices = {
    enumerateDevices: async () => names.map((it) => ({ kind: 'videoinput', label: isOpen ? it : '', deviceId: isOpen ? `the ${it}` : '' })),
    getUserMedia: (asks) => new Promise((give, refuse) => asked.push({ asks, refuse, give: () => {
      isOpen = true;
      const label = asks.video.deviceId ? asks.video.deviceId.exact.slice(4) : names[0], it = Object.assign(new FakeTrack('camera'), { label });
      opened.push(it);
      give(new FakeStream([it]));
    } })),
  };
  const it = page({ mediaDevices: devices });
  it.context.devices = devices;
  it.js('newSource(1); newVideo(2, 1, true)');
  return Object.assign(it, { asked, opened, live: () => opened.filter((one) => !one.stopped), told: () => it.posts.filter((post) => post.startsWith('0 camera')).map((post) => post.split(' ')[1]) });
}
const START = "startCamera(1, { start: 4, id: '1', facing: 'user', width: 640, height: 480, frameRate: 30 })";

test('limits count for the tracks that a camera has already, as each is a clone, and for those that come', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.asked[0].give();
  await it.settled();
  const limits = () => it.js("[sources.get(1).live].concat(Array.from(tracks.values()).map((one) => one.live)).map((one) => JSON.stringify(one.limits)).join(' ')");
  it.js('limitSource(1, 320, 240, 0); newVideo(3, 1, true)');
  const half = '{"width":{"max":320},"height":{"max":240}}';
  assert.equal(limits(), [half, half, half].join(' '));
  it.js('limitSource(1, 0, 0, 0)');
  assert.equal(limits(), '{} {} {}');
});

test('WebKit is asked for the size and the rate that the camera was opened with when a limit ends, but never for one side alone', async () => {
  const it = await sending();
  const limits = () => it.js('JSON.stringify([sources.get(1).live.limits, tracks.get(2).live.limits])');
  const all = (one) => JSON.stringify([one, one]);
  it.js('window.webkit = {}');
  it.js('limitSource(1, 320, 240, 15)');
  assert.equal(limits(), all({ width: { max: 320 }, height: { max: 240 }, frameRate: { max: 15 } }));
  it.js('limitSource(1, 320, 0, 0)');
  assert.equal(limits(), all({ width: { max: 320 }, frameRate: { ideal: 30 } }));
  it.js('limitSource(1, 0, 0, 0)');
  assert.equal(limits(), all({ width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 30 } }));
});

/** The same page as it is on iOS, or on Android if it isn't `onIos`, with the camera open; `sent` is what a sender of its track has */
async function sending(onIos = true) {
  const it = filming();
  if (onIos) it.js(own('shades'));
  it.js('var sent; tracks.get(2).users.add((track) => { sent = track; })');
  it.js(START);
  await it.settled();
  it.asked[0].give();
  await it.settled();
  it.opened[0].constructor.prototype.getSettings = () => ({ width: 480, height: 640 });
  return Object.assign(it, { sent: () => it.js('sent'), live: () => it.js('tracks.get(2).live'), canvas: () => FakeElement.all.filter((one) => one.kind === 'canvas').at(-1) });
}

test('a track that is turned off sends a black canvas on iOS, as large as its pictures, until it is on again', async () => {
  const it = await sending();
  assert.equal(it.sent(), it.live());
  it.js('turnTrack(2, false)');
  const black = it.sent();
  assert.equal(black.name, 'black');
  assert.deepEqual([it.canvas().width, it.canvas().height], [480, 640]);
  // for the app's own preview
  assert.equal(it.live().enabled, false);
  // again changes nothing
  it.js('turnTrack(2, false)');
  assert.equal(it.sent(), black);
  it.js('turnTrack(2, true)');
  assert.deepEqual([it.sent(), it.live().enabled, black.stopped], [it.live(), true, true]);
});

test('Chrome sends black by itself for a track that is turned off', async () => {
  const it = await sending(false);
  it.js('turnTrack(2, false)');
  assert.deepEqual([it.sent(), it.live().enabled], [it.live(), false]);
});

test('one that is off stays black with another camera, and sends nothing once there is none', async () => {
  const it = await sending();
  it.js('turnTrack(2, false)');
  const black = it.sent();
  it.js(START.replace("'1'", "'0'"));
  await it.settled();
  // the first one closes before the next one opens
  assert.deepEqual([it.sent(), black.stopped], [null, true]);
  it.asked[1].give();
  await it.settled();
  const next = it.sent();
  assert.equal(next.name, 'black');
  it.js('stopCamera(1, 4)');
  assert.deepEqual([it.sent(), next.stopped], [null, true]);
});

test('a track that is off from the start, or over, films for nobody', async () => {
  const it = await sending();
  it.js('newVideo(3, 1, false); var other; tracks.get(3).users.add((track) => { other = track; }); tracks.get(3).users.forEach((give) => give(given(tracks.get(3))))');
  const black = it.js('other');
  assert.equal(black.name, 'black');
  it.js('endTrack(3)');
  assert.deepEqual([it.js('other'), black.stopped], [null, true]);
  assert.equal(it.sent(), it.live());
});

test('the camera with the id that the app has is opened, also if the page learns the names only then', async () => {
  const known = filming();
  known.js(START);
  await known.settled();
  known.asked[0].give();
  await known.settled();
  assert.equal(known.live()[0].label, 'camera2 1, facing front');
  const unknown = filming(undefined, false);
  unknown.js(START);
  await unknown.settled();
  assert.equal(unknown.asked[0].asks.video.facingMode, 'user');
  // it gave another one
  unknown.asked[0].give();
  await unknown.settled();
  unknown.asked[1].give();
  await unknown.settled();
  assert.deepEqual(unknown.live().map((it) => it.label), ['camera2 1, facing front']);
  assert.deepEqual(unknown.told(), ['cameraOpen']);
  // the app knows by this number which of its starts it was
  assert.equal(unknown.last('cameraOpen'), '4');
});

test('a camera that opens after the app turned it off is closed at once, and nobody hears of it', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.js('stopCamera(1, 4)');
  it.asked[0].give();
  await it.settled();
  assert.equal(it.live().length, 0);
  assert.deepEqual(it.told(), ['cameraClosed']);
});

test("on iOS, the id is the system's name of a camera, and without one it goes by the side", async () => {
  const names = ['Front Camera', 'Back Camera', 'Back Camera (2'];
  for (const [id, asks] of [['Back Camera (2', { deviceId: { exact: 'the Back Camera (2' } }], ['Back', { facingMode: 'user' }], ['', { facingMode: 'user' }]]) {
    const it = filming(names);
    it.js(START.replace("'1'", `'${id}'`));
    await it.settled();
    const { width, height, frameRate, ...which } = it.asked[0].asks.video;
    assert.deepEqual(JSON.parse(JSON.stringify(which)), asks);
    it.asked[0].give();
    await it.settled();
    assert.equal(it.live().length, 1);
  }
  // before the page may use one, all of them have no name
  const unknown = filming(names, false);
  unknown.js(START.replace("'1'", "''"));
  await unknown.settled();
  assert.equal(unknown.asked[0].asks.video.facingMode, 'user');
});

test('the app hears that the system pauses a camera and goes on, each once, and only of the one that is on', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.asked[0].give();
  await it.settled();
  const paused = () => it.posts.filter((post) => post.startsWith('0 cameraPaused')).map((post) => post.split('\n')[1]);
  const first = it.live()[0];
  const mute = (one, muted) => { one.muted = muted; (muted ? one.onmute : one.onunmute)(); };
  assert.deepEqual(paused(), []);
  mute(first, true);
  mute(first, true);
  mute(first, false);
  assert.deepEqual(paused(), ['4 true', '4 false']);
  mute(first, true);
  // another start begins anew
  it.js(START.replace('start: 4', 'start: 5'));
  mute(first, false);
  await it.settled();
  it.asked[1].give();
  await it.settled();
  assert.deepEqual(paused().slice(2), ['4 true']);
  mute(it.live()[0], true);
  it.js('stopCamera(1, 5)');
  mute(it.opened[1], false);
  assert.deepEqual(paused().slice(3), ['5 true']);
});

test('a camera that ended for another one before the page followed it is told as lost', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.asked[0].give();
  it.opened[0].readyState = 'ended';
  await it.settled();
  assert.deepEqual(it.told(), ['cameraOpen', 'cameraLost']);
  assert.equal(it.js('tracks.get(2).live'), null);
});

test('of two that are asked for, only the last one stays open', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.js(START.replace("'1'", "'0'"));
  await it.settled();
  it.asked[1].give();
  await it.settled();
  it.asked[0].give();
  await it.settled();
  assert.deepEqual(it.live().map((one) => one.label), ['camera2 0, facing back']);
  assert.deepEqual(it.told(), ['cameraOpen']);
});

test('one that could not be opened is told, and one that the system takes, but not one that the app closes', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.asked[0].refuse(new Error('NotReadableError'));
  await it.settled();
  assert.match(it.last('cameraRefused'), /^4 .*NotReadableError/);
  it.js(START);
  await it.settled();
  it.asked[1].give();
  await it.settled();
  it.live()[0].onended();
  assert.deepEqual(it.told(), ['cameraRefused', 'cameraOpen', 'cameraLost']);
  assert.equal(it.js('tracks.get(2).live'), null);
  it.js(START);
  await it.settled();
  it.asked[2].give();
  await it.settled();
  it.js('stopCamera(1, 4)');
  assert.equal(it.opened[1].onended, null);
  assert.deepEqual(it.told().slice(3), ['cameraOpen', 'cameraClosed']);
});

test('no camera stays on that the app was told is off, wherever it fails', async () => {
  // the names can't be asked for any more, once one is open
  const nameless = filming(undefined, false);
  nameless.js(START);
  await nameless.settled();
  nameless.js("devices.enumerateDevices = async () => { throw new Error('gone'); }");
  nameless.asked[0].give();
  await nameless.settled();
  assert.deepEqual([nameless.live().length, nameless.told()], [0, ['cameraRefused']]);
  // the right one doesn't open after another one did
  const refused = filming(undefined, false);
  refused.js(START);
  await refused.settled();
  refused.asked[0].give();
  await refused.settled();
  refused.asked[1].refuse(new Error('NotReadableError'));
  await refused.settled();
  assert.deepEqual([refused.live().length, refused.told()], [0, ['cameraRefused']]);
  // it's open, and whoever gets it fails
  const failing = filming();
  failing.js("tracks.get(2).users.add((live) => { if (live) throw new Error('no'); })");
  failing.js(START);
  await failing.settled();
  failing.asked[0].give();
  await failing.settled();
  assert.deepEqual([failing.live().length, failing.told()], [0, ['cameraRefused']]);
  assert.equal(failing.js('tracks.get(2).live'), null);
});

test('nothing is left of a source once it is given up, its camera is off and its tracks are over, in any order', async () => {
  const size = (it) => it.js('[sources, tracks, feeds, counters].map((all) => all.size).join()');
  const steps = ['dropSource(1)', 'stopCamera(1, 4)', 'endTrack(2)'];
  for (const order of [[0, 1, 2], [0, 2, 1], [1, 0, 2], [1, 2, 0], [2, 0, 1], [2, 1, 0]]) {
    const it = filming();
    it.js(`${START}; countFrames('0/2')`);
    await it.settled();
    it.asked[0].give();
    await it.settled();
    const look = FakeElement.all.filter((one) => one.isThere && one.srcObject?.tracks[0] === it.live()[0]);
    assert.equal(look.length, 1);
    order.forEach((i) => { assert.notEqual(size(it), '0,0,0,0'); it.js(steps[i]); });
    assert.equal(size(it), '0,0,0,0', order.join());
    // nor what waited for its first picture
    assert.deepEqual([look[0].isThere, look[0].srcObject, it.live().length], [false, null, 0]);
  }
});

test('a camera that is used after its source was given up works, and is gone again after that', async () => {
  const it = filming();
  it.js('endTrack(2); dropSource(1)');
  assert.equal(it.js('sources.size'), 0);
  it.js(`${START}; newVideo(3, 1, true)`);
  await it.settled();
  it.asked[0].give();
  await it.settled();
  assert.equal(it.js('!!tracks.get(3).live'), true);
  it.js('stopCamera(1, 4); endTrack(3)');
  assert.equal(it.js('sources.size'), 0);
  assert.equal(it.last('cameraClosed'), '4');
});

test('while the app is away the camera is closed, and it opens again only if the app still wants it', async () => {
  const it = filming();
  it.js(START);
  await it.settled();
  it.asked[0].give();
  await it.settled();
  it.js('pauseCamera()');
  assert.equal(it.live().length, 0);
  it.js('resumeCamera()');
  await it.settled();
  it.asked[1].give();
  await it.settled();
  assert.equal(it.live().length, 1);
  it.js('pauseCamera(); stopCamera(1); resumeCamera()');
  await it.settled();
  assert.equal(it.asked.length, 2);
  // one that's turned on meanwhile waits
  it.js(`pauseCamera(); ${START}`);
  await it.settled();
  assert.equal(it.asked.length, 2);
  it.js('resumeCamera()');
  await it.settled();
  assert.equal(it.asked.length, 3);
  it.asked[2].give();
  await it.settled();
  // the app hears of all of that
  assert.deepEqual(it.told().map((one) => one.slice(6)), ['Open', 'Paused', 'Open', 'Paused', 'Paused', 'Closed', 'Paused', 'Open', 'Paused']);
  assert.equal(it.last('cameraPaused'), '4 false');
});

test('each track of a camera is a copy of its own, and goes with the camera or by itself', async () => {
  const it = filming();
  it.js('newVideo(3, 1, false)');
  it.js(START);
  await it.settled();
  it.asked[0].give();
  await it.settled();
  const first = it.js('tracks.get(2).live'), second = it.js('tracks.get(3).live');
  assert.deepEqual([first.enabled, second.enabled], [true, false]);
  it.js('endTrack(2)');
  assert.deepEqual([first.stopped, second.stopped, it.live().length], [true, false, 1]);
  it.js('stopCamera(1, 4)');
  assert.equal(second.stopped, true);
});

/** A page whose source 1 with track 2 gets the app's own frames: `draw` gives it one and returns its picture */
function drawing() {
  const it = page();
  it.js('newSource(1); newVideo(2, 1, true)');
  const draw = (name, rotation = 0) => { it.js(`drawFrame(1, ${rotation}, '${name}')`); return FakeImage.all.at(-1); };
  return Object.assign(it, { draw, drawn: () => it.posts.filter((post) => post.startsWith('0 drawn')).length, waited: () => new Promise((done) => setTimeout(done, 50)) });
}

test('a frame that stands still is drawn again at once, and quickly for a while, when a track of it is turned on or off', async () => {
  const it = drawing();
  it.draw('a').ready();
  await it.settled();
  const canvas = it.js('sources.get(1).pen.canvas');
  // as if it stood there for long
  it.js('sources.get(1).picture = Object.assign({}, sources.get(1).picture)');
  await new Promise((done) => setTimeout(done, 150));
  const before = canvas.drawn.length;
  for (const isOn of [false, true]) {
    const then = canvas.drawn.length;
    it.js(`turnTrack(2, ${isOn})`);
    assert.equal(canvas.drawn.length, then + 1);
  }
  await new Promise((done) => setTimeout(done, 350));
  const more = canvas.drawn.length - before - 2;
  // one after the other, and not twice as many
  assert.ok(more >= 1 && more <= 4, String(more));
  it.js('stopDrawing(1)');
  it.js('turnTrack(2, false)');
  assert.equal(it.js('sources.get(1).picture'), null);
});

test("the app's own frames are drawn, turned, and the app hears when there is room for the next", async () => {
  const it = drawing(), from = performance.now();
  it.draw('a').ready();
  // the first at once, and the next not before 33 ms after it
  await it.settled();
  assert.ok(it.drawn() >= 1);
  const canvas = it.js('sources.get(1).pen.canvas');
  assert.deepEqual([canvas.width, canvas.height, it.js('!!tracks.get(2).live')], [64, 36, true]);
  it.draw('b', 90).ready();
  await it.settled();
  assert.deepEqual([canvas.width, canvas.height], [36, 64]);
  // a busy computer can take longer than that for each line here
  assert.ok(it.drawn() < 2 || performance.now() - from >= 33);
  await it.waited();
  assert.equal(it.drawn(), 2);
  // it goes on being sent while there's no other
  const before = canvas.drawn.length;
  await new Promise((done) => setTimeout(done, 250));
  assert.ok(canvas.drawn.length > before && canvas.drawn.at(-1) === 'b');
  it.js('stopDrawing(1)');
});

test('nothing is seen of a frame that is only ready once the app stopped, and the app can go on after it', async () => {
  const it = drawing();
  it.draw('a').ready();
  await it.settled();
  const late = it.draw('b'), live = it.js('sources.get(1).live');
  it.js('stopDrawing(1)');
  assert.deepEqual([live.stopped, it.js('sources.get(1).pen'), it.js('tracks.get(2).live')], [true, null, null]);
  late.ready();
  await it.waited();
  assert.equal(it.js('sources.get(1).pen'), null);
  // both are told, or the app would wait for good
  assert.equal(it.drawn(), 2);
});

test('a frame that cannot be read is told, and the next one is drawn', async () => {
  const it = drawing();
  it.draw('bad').broken(new Error('EncodingError'));
  await it.waited();
  assert.match(it.last('drawn'), /EncodingError/);
  it.draw('good').ready();
  await it.settled();
  assert.equal(it.js('!!sources.get(1).live'), true);
  it.js('stopDrawing(1)');
});

test('on iOS, a frame of more than 16 megapixels is refused, as nothing would be drawn there, and the one before stays', async () => {
  for (const isIos of [true, false]) {
    const it = drawing();
    if (isIos) it.js('window.webkit = {}');
    // refused as the first one, and later
    for (const name of ['first', 'second']) {
      Object.assign(it.draw(name), { naturalWidth: 4097, naturalHeight: 4096 }).ready();
      await it.waited();
      assert.equal(/16 megapixels at most, and it has 4097 by 4096/.test(it.last('drawn')), isIos);
      if (isIos && name === 'second') {
        // the one before is still sent, again and again, as large as it was
        const canvas = it.js('sources.get(1).pen.canvas'), before = canvas.drawn.length;
        await new Promise((done) => setTimeout(done, 150));
        assert.deepEqual([canvas.width, canvas.height, canvas.drawn.at(-1), canvas.drawn.length > before], [64, 36, 'small', true]);
      }
      it.draw('small').ready();
      await it.waited();
      assert.equal(it.js('sources.get(1).picture.image.name'), 'small');
      assert.equal(it.js('!!tracks.get(2).live'), true);
    }
    it.js('stopDrawing(1)');
  }
});

/** iOS's page with a frame of the app's own, and a sender of its track that has these parameters */
async function sharpening(parameters = {}) {
  const it = drawing();
  it.js(own('shades'));
  it.js(own('sharp'));
  const sender = { parameters, set: 0, refusals: 0, async replaceTrack(track) { this.track = track; }, getParameters() { return { ...this.parameters }; }, async setParameters(to) {
    this.set++;
    if (this.refusals-- > 0) throw new Error('InvalidStateError');
    this.parameters = to;
  } };
  it.context.sender = sender;
  it.js('tracks.get(2).users.add((track) => gives(sender, track, 0))');
  it.draw('a').ready();
  await it.settled();
  return Object.assign(it, { sender, prefers: () => sender.parameters.degradationPreference });
}

test("a source's pictures that should stay sharp keep their size on iOS, for as long as the hint says so", async () => {
  const it = await sharpening();
  assert.deepEqual([it.sender.track, it.prefers()], [it.js('tracks.get(2).live'), undefined]);
  it.js('hintSource(1, true)');
  await it.settled();
  assert.equal(it.prefers(), 'maintain-resolution');
  // once is enough
  const set = it.sender.set;
  it.js('hintSource(1, true)');
  await it.settled();
  assert.equal(it.sender.set, set);
  it.js('hintSource(1, false)');
  await it.settled();
  assert.equal(it.prefers(), 'balanced');
  it.js('stopDrawing(1)');
});

test('what the app itself chose for a slow network counts more than the hint', async () => {
  const it = await sharpening({ degradationPreference: 'maintain-framerate' });
  it.js('hintSource(1, true)');
  await it.settled();
  assert.equal(it.prefers(), 'maintain-framerate');
  it.js('hintSource(1, false)');
  await it.settled();
  assert.deepEqual([it.prefers(), it.sender.set], ['maintain-framerate', 0]);
  it.js('stopDrawing(1)');
});

test('a sender that refuses it while a description changes is asked again, for what the hint says by then', async () => {
  const it = await sharpening();
  it.sender.refusals = 1;
  it.js('hintSource(1, true)');
  await it.settled();
  assert.equal(it.prefers(), undefined);
  await new Promise((done) => setTimeout(done, 260));
  assert.equal(it.prefers(), 'maintain-resolution');
  it.sender.refusals = 1;
  it.js('hintSource(1, false)');
  await it.settled();
  it.js('hintSource(1, true)');
  await new Promise((done) => setTimeout(done, 260));
  assert.equal(it.prefers(), 'maintain-resolution');
  it.js('stopDrawing(1)');
});

test("leaving the app closes cameras, but the app's own frames go on", async () => {
  const it = drawing();
  it.draw('a').ready();
  await it.settled();
  it.js('pauseCamera()');
  assert.equal(it.js('!!sources.get(1).live'), true);
  it.js('resumeCamera(); endTrack(2); dropSource(1)');
  // the app stops them itself before it gives the source up
  assert.equal(it.js('sources.size'), 1);
  it.js('stopDrawing(1)');
  assert.equal(it.js('sources.size'), 0);
});

test('each frame is told of once, until nobody wants to know any more', async () => {
  const it = page(), told = () => it.posts.filter((post) => post.startsWith('0 frames')).map((post) => post.split('\n')[1]);
  it.context.stream = new FakeTrack('theirs');
  it.js("setFeed('1/1', stream); countFrames('1/1')");
  const element = FakeElement.all.at(-1);
  Object.assign(element, { videoWidth: 640, videoHeight: 480, webkitDecodedFrameCount: 3 });
  await new Promise((done) => setTimeout(done, 250));
  element.webkitDecodedFrameCount = 5;
  await new Promise((done) => setTimeout(done, 150));
  assert.deepEqual(told(), ['1/1 3 640 480', '1/1 2 640 480']);
  it.js("stopCounting('1/1')");
  assert.deepEqual([element.srcObject, element.isThere], [null, false]);
  element.webkitDecodedFrameCount = 9;
  await new Promise((done) => setTimeout(done, 150));
  assert.equal(told().length, 2);
});

test("where elements do not count the frames, as in Safari, the page does, and it never tells of anything but a number", async () => {
  const it = page(), told = () => it.posts.filter((post) => post.startsWith('0 frames')).map((post) => post.split('\n')[1]);
  it.context.stream = new FakeTrack('theirs');
  FakeElement.counts = false;
  try { it.js("setFeed('1/1', stream); countFrames('1/1')"); } finally { FakeElement.counts = true; }
  const element = Object.assign(FakeElement.all.at(-1), { videoWidth: 640, videoHeight: 480 });
  await new Promise((done) => setTimeout(done, 150));
  assert.deepEqual(told(), []);
  for (let i = 0; i < 3; i++) element.waits();
  await new Promise((done) => setTimeout(done, 150));
  element.waits();
  await new Promise((done) => setTimeout(done, 150));
  assert.deepEqual(told(), ['1/1 3 640 480', '1/1 1 640 480']);
  // the next stream begins anew, and the element of the one before asks for nothing more
  it.js("setFeed('1/1', stream)");
  const { waits } = element;
  waits();
  assert.equal(element.waits, waits);
  it.js("stopCounting('1/1')");
});

test('a view that opens while it is paused stands still from the start', async () => {
  const it = page({ window: { open: () => ({ document: fakeDocument() }) } });
  it.context.one = new FakeTrack('one');
  it.js("setFeed('0/2', one); newView(7, '0/2', false, false); openView(7); fill()");
  const element = FakeElement.all.at(-1);
  await it.settled();
  assert.deepEqual([element.paused, element.srcObject.tracks[0].name], [true, 'one']);
});

test("this side's own frames are told before the other side's, in whatever order the app asked for them", async () => {
  const it = page();
  it.context.stream = new FakeTrack('any');
  it.js("setFeed('1/1', stream); countFrames('1/1'); setFeed('0/2', stream); countFrames('0/2')");
  FakeElement.all.slice(-2).forEach((element) => Object.assign(element, { videoWidth: 4, videoHeight: 3, webkitDecodedFrameCount: 1 }));
  await new Promise((done) => setTimeout(done, 250));
  assert.deepEqual(it.posts.filter((post) => post.startsWith('0 frames')).map((post) => post.split('\n')[1]), ['0/2 1 4 3', '1/1 1 4 3']);
  it.js("stopCounting('1/1'); stopCounting('0/2')");
});

test('the size of a feed is told without a view, whichever stream it has, until nobody wants it any more', () => {
  const it = page(), told = () => it.posts.filter((post) => post.startsWith('0 shown')).map((post) => post.slice(8));
  it.context.one = new FakeTrack('one');
  it.context.two = new FakeTrack('two');
  it.js("setFeed('0/2', one); watchSize(-1, '0/2')");
  const element = FakeElement.all.at(-1);
  assert.deepEqual([element.srcObject.tracks[0].name, element.isThere], ['one', true]);
  element.onloadeddata();
  Object.assign(element, { videoWidth: 640, videoHeight: 480 });
  element.onloadeddata();
  it.js("setFeed('0/2', two)");
  assert.equal(element.srcObject.tracks[0].name, 'two');
  Object.assign(element, { videoWidth: 480, videoHeight: 640 });
  element.onresize();
  it.js('closeView(-1); closeView(-1)');
  element.onresize();
  assert.deepEqual(told(), ['-1\n640 480', '-1\n480 640']);
  assert.deepEqual([element.srcObject, element.isThere], [null, false]);
});

test('a view that is not open yet knows what it was told', () => {
  const it = page({ window: { open: () => ({ document: fakeDocument() }) } });
  Object.assign(it.context, { one: new FakeTrack('one'), two: new FakeTrack('two') });
  it.js("setFeed('0/1', one); setFeed('0/2', two); newView(7, '0/1', true, false); newView(8, '0/1', true, false)");
  it.js("playView(7, false); dressView(7, true); turnView(7, '0/2'); closeView(8)");
  // the closed one takes its turn too, as the app may have it in its list
  assert.deepEqual(it.js('[openView(8), openView(7)]').join(), 'true,true');
  const before = FakeElement.all.length;
  it.js('fill()');
  assert.equal(FakeElement.all.length, before);
  it.js('fill()');
  const { style, srcObject, paused } = FakeElement.all.at(-1);
  assert.deepEqual([style.transform, srcObject.tracks[0].name, paused], ['scaleX(-1)', 'two', true]);
});

test('a view cuts off what does not fit, or has the whole picture', () => {
  const it = page({ window: { open: () => ({ document: fakeDocument() }) } });
  const fit = (more) => { it.js(`newView(7, '0/2', true, false${more}); openView(7); fill()`); return FakeElement.all.at(-1).style.objectFit; };
  assert.deepEqual([fit(''), fit(', false'), fit(', true')], ['cover', 'cover', 'contain']);
  // and that can change while it's there
  it.js('fitView(7, false)');
  assert.equal(FakeElement.all.at(-1).style.objectFit, 'cover');
  fit(", true, 'black'");
  assert.equal(FakeElement.all.at(-1).style.background, 'black');
});

test('what a picture leaves free is black where the web view would paint it white', () => {
  for (const [chrome, color] of [[89, ''], [90, 'black'], [94, 'black'], [95, ''], [109, ''], [null, '']]) {
    const it = page({ chrome, window: { open: () => ({ document: fakeDocument() }) } });
    it.js("newView(7, '0/2', true, false, true, ''); openView(7); fill()");
    assert.equal(FakeElement.all.at(-1).style.background, color, chrome);
    // what reads the pictures tells by the white that the video isn't there yet
    it.js("newView(8, '0/2', true, false, false, 'transparent'); openView(8); fill()");
    assert.equal(FakeElement.all.at(-1).style.background, 'transparent', chrome);
  }
});

test('a view keeps the last picture when its feed ends, and goes on with the next one of that name', () => {
  const it = page({ window: { open: () => ({ document: fakeDocument() }) } });
  it.context.one = new FakeTrack('one');
  it.js("setFeed('1/1', one); newView(7, '1/1', true, false); openView(7); fill()");
  const element = FakeElement.all.at(-1);
  assert.equal(element.paused, false);
  it.js("dropFeed('1/1')");
  assert.deepEqual([element.paused, element.srcObject.tracks[0].name], [true, 'one']);
  it.js("setFeed('1/1', one)");
  assert.equal(element.paused, false);
});

test('a view shows what its feed has, and keeps the last picture until the app takes it away', async () => {
  const windows = [], it = page({ window: { open: () => { windows.push({ document: fakeDocument() }); return windows.at(-1); } } });
  it.context.one = new FakeTrack('one');
  it.context.two = new FakeTrack('two');
  assert.equal(it.js("newView(7, '0/2', true, true); openView(7)"), true);
  it.js('fill()');
  const element = FakeElement.all.at(-1);
  assert.equal(element.style.transform, 'scaleX(-1)');
  it.js("setFeed('0/2', one)");
  assert.equal(element.srcObject.tracks[0].name, 'one');
  Object.assign(element, { videoWidth: 640, videoHeight: 480 });
  element.onloadeddata();
  assert.equal(it.last('shown'), '640 480');
  it.js("setFeed('0/2', null)");
  assert.equal(element.srcObject.tracks[0].name, 'one');
  // it stands still, also with another feed
  it.js("playView(7, false); setFeed('1/1', two); turnView(7, '1/1')");
  assert.deepEqual([element.paused, element.srcObject.tracks[0].name], [true, 'two']);
  it.js('clearView(7)');
  assert.equal(element.srcObject, null);
  it.js("setFeed('1/1', one)");
  assert.equal(element.srcObject, null);
  it.js('closeView(7)');
  element.onresize();
  assert.equal(it.posts.filter((post) => post.startsWith('0 shown')).length, 1);
});

test('the app hears of each codec and header extension in a line of its own', () => {
  const it = page(), of = (codecs, headerExtensions = []) => ({ codecs, headerExtensions });
  const said = { audio: of([{ mimeType: 'audio/opus', clockRate: 48000, channels: 2, sdpFmtpLine: 'minptime=10;useinbandfec=1' }], [{ uri: 'urn:level' }]), video: of([{ mimeType: 'video/VP8', clockRate: 90000 }]) };
  it.context.RTCRtpSender = { getCapabilities: (kind) => said[kind] };
  // Chrome 69's doesn't know what it can receive of a kind now and then
  it.context.RTCRtpReceiver = { getCapabilities: () => null };
  it.context.RTCRtpTransceiver = class { setCodecPreferences() {} };
  it.js('tellCodecs()');
  assert.equal(it.posts.pop(), '0 codecs 0\ntrue\nsend-audio codec 48000 2 audio/opus minptime=10;useinbandfec=1\nsend-audio extension urn:level\nsend-video codec 90000 0 video/VP8 ');
});
