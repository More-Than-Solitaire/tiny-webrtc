// Tests of the script for video (page/video.js) for what takes long or is hard to time in a real web view: pictures that stop and come
// back, and a camera that's stopped or taken while it opens. The clock and the camera are fake. Run with `node --test tiny-webrtc/src/pageTest/video.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { functionOf, names, script } from './script.mjs';

/** The functions of the script for media that send a track, and say whether the other side takes it, which the camera uses too */
const SENDING = functionOf('media', 'isReceived') + functionOf('media', 'transmit');

/** The script, as it ships */
const SCRIPT = script('video', 'VideoScript');

/** A page with video, whose other side sent so many `pictures` so far */
class Page {
  posts = [];
  pictures = 0;
  size = [0, 0];
  timers = [];
  now = 0;
  removed = 0;
  made = 0;

  /** A function for each camera the page wants, which gives it or, with a reason, refuses it */
  asked = [];
  /** The track that's sent, or null */
  sent = null;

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
      extras: { answered: [], closing: [] },
      ending: false,
      sent: {},
      media: { video: { sender: { replaceTrack: async (track) => { page.sent = track; } } } },
      navigator: {
        mediaDevices: {
          getUserMedia: ({ video }) => new Promise((done, refuse) => {
            page.asked.push((reason) => {
              if (reason) return refuse(reason);
              const track = { facing: video.facingMode, muted: false, stopped: false, stop() { this.stopped = true; } };
              done({ getVideoTracks: () => [track] });
              return track;
            });
          }),
        },
      },
      post: (type, value, number) => page.posts.push([type, value.replace('\n', ' ').trim(), number].filter((it) => it !== undefined && it !== '').join(' ')),
      later: (ms) => new Promise((done) => page.timers.push({ at: page.now + ms, done })),
      document: { createElement: () => { page.made++; return element; }, body: { appendChild() {} } },
      MediaStream: class {},
      /** A line the other side sends in */
      line: { receiver: { track: {}, getStats: async () => new Map([['video', { type: 'inbound-rtp', framesDecoded: page.pictures }], ['more', { type: 'codec' }]]) } },
    });
    vm.runInContext(SENDING + SCRIPT, this.context);
  }

  js(script) {
    return vm.runInContext(script, this.context);
  }

  /** What the page posted about the camera, and the steps that ended */
  get told() { return this.posts.filter((it) => !it.startsWith('video')); }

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

/** A page that gets a video of the other side */
function receiving() {
  const page = new Page();
  page.js('players.video.start({ key: 1, line }, false)');
  return page;
}

test('a video is told at once, and its size once there are pictures', async () => {
  const page = receiving();
  await page.run(2000, 0);
  assert.deepEqual(page.posts, ['video 1']);
  page.size = [640, 480];
  await page.run(2000, 30);
  assert.deepEqual(page.posts, ['video 1', 'video 1 640 480']);
});

test('one that is turned says its new size', async () => {
  const page = receiving();
  page.size = [640, 480];
  await page.run(1000, 30);
  page.size = [480, 640];
  await page.run(1000, 30);
  assert.deepEqual(page.posts.slice(-2), ['video 1 640 480', 'video 1 480 640']);
});

test('pictures that stop for 3 seconds are told, and that they come back', async () => {
  const page = receiving();
  page.size = [640, 480];
  await page.run(2000, 30);
  await page.run(2000, 0);
  assert.equal(page.posts.at(-1), 'video 1 640 480');
  await page.run(2000, 0);
  assert.equal(page.posts.at(-1), 'video 1');
  await page.run(1000, 30);
  assert.equal(page.posts.at(-1), 'video 1 640 480');
});

test('one picture a second, as of a screen where nothing moves, is not a stop', async () => {
  const page = receiving();
  page.size = [1280, 720];
  await page.run(500, 10);
  const before = page.posts.length;
  for (let i = 0; i < 10; i++) { await page.run(100, 10); await page.run(900, 0); }
  assert.deepEqual(page.posts.slice(before), ['video 1 1280 720'].slice(before > 1 ? 1 : 0));
});

test('a video whose line somebody else had is only shown, and has a size, once there are pictures of its own', async () => {
  const page = receiving();
  page.size = [640, 480];
  page.js("var element = { play: async () => {} }; shown.push({ name: '1', element, view: { closed: false } }, { name: '2', element: { play: async () => {} }, view: { closed: false } })");
  await page.run(1000, 30);
  const shows = () => page.js('shown[1].element.srcObject || null');
  const made = page.made;
  page.js("players.video.end({ key: 1 }); players.video.start({ key: 2, line }, true)");
  // the old view goes empty
  assert.equal(page.js('element.srcObject'), null);
  await page.run(3000, 0);
  assert.equal(shows(), null);
  assert.equal(page.posts.at(-1), 'video 2');
  // one that waited would keep Chrome on Android from decoding
  assert.equal(page.made, made);
  await page.run(1000, 30);
  assert.equal(page.made, made + 1);
  assert.equal(shows(), page.js("videos.get('2').stream"));
  assert.equal(page.posts.at(-1), 'video 2 640 480');
});

const settle = () => new Promise(setImmediate);

/** A page that sends its camera, and the camera's track */
async function filming() {
  const page = new Page();
  page.size = [1280, 720];
  page.js("startCamera(1, { facingMode: 'user' })");
  await settle();
  const track = page.asked.shift()();
  await settle();
  return { page, track };
}

test('the camera is sent from when the app starts it until it stops it', async () => {
  const { page, track } = await filming();
  assert.deepEqual(page.told, ['camera ON', 'accepted 1']);
  assert.equal(page.sent, track);
  await page.run(1000, 0);
  assert.ok(page.posts.includes('video local 1280 720'));
  page.js('stopCamera()');
  await settle();
  assert.equal(page.sent, null);
  assert.ok(track.stopped);
  assert.equal(page.told.at(-1), 'camera OFF');
  const before = page.posts.length;
  await page.run(5000, 0);
  assert.equal(page.posts.length, before);
});

test('another camera closes the one before first, as a phone may only open one', async () => {
  const { page, track } = await filming();
  page.js("startCamera(2, { facingMode: 'environment' })");
  await settle();
  assert.ok(track.stopped);
  const back = page.asked.shift()();
  await settle();
  assert.equal(page.sent, back);
  assert.deepEqual(page.told.slice(2), ['camera ON', 'accepted 2']);
});

test('a camera that is stopped or started again while the user is asked never goes on', async () => {
  const page = new Page();
  page.js("startCamera(1, {}); startCamera(2, {})");
  await settle();
  const [first, second] = page.asked.map((give) => give());
  await settle();
  assert.ok(first.stopped);
  assert.equal(page.sent, second);
  assert.ok(page.told.some((it) => it.startsWith('rejected') && it.endsWith(' 1')) && page.told.includes('accepted 2'));
  page.js('startCamera(3, {}); stopCamera()');
  await settle();
  const third = page.asked.at(-1)();
  await settle();
  assert.ok(third.stopped);
  assert.equal(page.sent, null);
  assert.equal(page.told.filter((it) => it.startsWith('camera')).at(-1), 'camera OFF');
});

test('a camera that is refused, or that nobody could see, is off', async () => {
  const page = new Page();
  page.js('startCamera(1, {})');
  await settle();
  page.asked.shift()('NotAllowedError');
  await settle();
  assert.deepEqual(page.told, ['camera OFF', 'rejected NotAllowedError 1']);
  page.js('delete media.video; startCamera(2, {})');
  await settle();
  assert.equal(page.told.at(-1), 'rejected The other side takes no video 2');
  assert.equal(page.asked.length, 0);
});

test('the camera closes while the app is not on screen, and opens again as it was', async () => {
  const { page, track } = await filming();
  page.js('pauseCamera()');
  assert.ok(track.stopped);
  assert.deepEqual(page.posts.slice(-2), ['video local', 'camera PAUSED']);
  page.js('resumeCamera()');
  await settle();
  const again = page.asked.shift()();
  await settle();
  assert.equal(again.facing, 'user');
  assert.equal(page.sent, again);
  assert.equal(page.told.at(-1), 'camera ON');
  // another screen of the app that starts asks for nothing
  page.js('resumeCamera()');
  await settle();
  assert.equal(page.asked.length, 0);
});

test('one that is stopped meanwhile stays closed, and one that cannot open again is off', async () => {
  const { page } = await filming();
  page.js('pauseCamera(); stopCamera(); resumeCamera()');
  await settle();
  assert.equal(page.asked.length, 0);
  const other = (await filming()).page;
  other.js('pauseCamera(); resumeCamera()');
  await settle();
  other.asked.shift()('NotReadableError');
  await settle();
  assert.equal(other.told.at(-1), 'camera OFF');
});

test('one that opens after the app left closes at once, and opens when it is back', async () => {
  const page = new Page();
  page.js('startCamera(1, {}); pauseCamera()');
  await settle();
  const track = page.asked.shift()();
  await settle();
  assert.ok(track.stopped);
  assert.equal(page.told.filter((it) => it.startsWith('camera')).at(-1), 'camera PAUSED');
  page.js('resumeCamera()');
  await settle();
  assert.equal(page.asked.length, 1);
});

test('the app hears when the system mutes the camera or takes it', async () => {
  const { page, track } = await filming();
  track.muted = true;
  track.onmute();
  assert.equal(page.told.at(-1), 'camera PAUSED');
  track.muted = false;
  track.onunmute();
  assert.equal(page.told.at(-1), 'camera ON');
  track.onended();
  assert.equal(page.told.at(-1), 'camera OFF');
});

test('a page that shows the camera goes on with it after a pause', async () => {
  const { page } = await filming();
  page.js("shown.push({ name: 'local', element: { play: async () => {} }, view: { closed: false } }, { name: 'local', element: {}, view: { closed: true } })");
  page.js('pauseCamera(); resumeCamera()');
  await settle();
  page.asked.shift()();
  await settle();
  assert.ok(page.js("shown.length === 1 && shown[0].element.srcObject === videos.get('local').stream"));
});

test('a page for a video is filled however long it takes to come, unless its view is gone', async () => {
  const page = new Page();
  const body = [];
  page.context.window = { open: () => page.context.view };
  page.context.view = { closed: false };
  assert.equal(page.js("show('local', 'cover')"), true);
  page.js('fill()');
  await page.run(5000, 0);
  const element = page.context.document.createElement();
  page.context.view.document = { createElement: () => element, head: { appendChild() {} }, body: { appendChild: (it) => body.push(it) } };
  await page.run(200, 0);
  assert.equal(body.length, 1);
  page.context.view = { closed: true };
  page.js("show('local', 'cover'); fill()");
  page.context.view = null;
  assert.equal(page.js("show('local', 'cover')"), false);
  page.js('fill()');
  await page.run(200, 0);
  assert.equal(page.timers.length, 0);
});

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

test('the camera only opens if the other side takes it, or may still', async () => {
  for (const [agreed, isSeen] of [[null, true], ['sendrecv', true], ['sendonly', true], ['recvonly', false], ['inactive', false], ['stopped', false]]) {
    const page = new Page();
    page.js(`media.video.currentDirection = ${JSON.stringify(agreed)}; startCamera(1, {})`);
    await settle();
    assert.equal(page.asked.length, isSeen ? 1 : 0, `${agreed}`);
    if (!isSeen) assert.deepEqual(page.told, ['camera OFF', 'rejected The other side takes no video 1']);
  }
});

test('an answer without video stops a camera that opens, is on or waits for the app', async () => {
  const opening = new Page();
  opening.js('startCamera(1, {})');
  await settle();
  opening.js("media.video.currentDirection = 'inactive'; checkCamera()");
  const late = opening.asked.shift()();
  await settle();
  assert.ok(late.stopped);
  assert.deepEqual(opening.told, ['camera OFF', 'rejected The other side takes no video 1']);

  const sending = new Page();
  sending.js('startCamera(1, {})');
  await settle();
  sending.js("media.video.sender.replaceTrack = (track) => { media.video.currentDirection = 'inactive'; return Promise.resolve(); }");
  const sent = sending.asked.shift()();
  await settle();
  assert.ok(sent.stopped);
  assert.equal(sending.told.at(-1), 'rejected The other side takes no video 1');

  for (const before of ['', 'pauseCamera();']) {
    const { page, track } = await filming();
    page.js(`${before} media.video.currentDirection = 'sendonly'; checkCamera()`);
    assert.notEqual(page.told.at(-1), 'camera OFF');
    page.js("media.video.currentDirection = 'inactive'; checkCamera(); resumeCamera()");
    await settle();
    assert.ok(track.stopped);
    assert.equal(page.told.at(-1), 'camera OFF');
    assert.equal(page.asked.length, 0);
  }
});

test('the news that the app is back opens the camera once, however often it comes', async () => {
  const { page } = await filming();
  page.js('pauseCamera(); resumeCamera(); resumeCamera()');
  await settle();
  assert.equal(page.asked.length, 1);
  page.js('resumeCamera()');
  const track = page.asked.shift()();
  await settle();
  assert.equal(page.sent, track);
  assert.equal(page.asked.length, 0);
  assert.equal(page.told.at(-1), 'camera ON');
});

test('coming back never takes over a camera the app is changing to', async () => {
  for (const news of ['resumeCamera()', 'pauseCamera(); resumeCamera()', 'pauseCamera(); resumeCamera(); resumeCamera()']) {
    const { page } = await filming();
    page.js("startCamera(2, { facingMode: 'environment' })");
    await settle();
    page.js(news);
    await settle();
    assert.equal(page.asked.length, 1, news);
    const back = page.asked.shift()();
    await settle();
    assert.equal(page.sent, back);
    assert.deepEqual(page.told.slice(2), ['camera ON', 'accepted 2']);
  }
});

test('a camera the app is changing to when it leaves is the one that opens when it is back', async () => {
  const { page } = await filming();
  page.js("startCamera(2, { facingMode: 'environment' }); pauseCamera()");
  await settle();
  const back = page.asked.shift()();
  await settle();
  assert.ok(back.stopped);
  assert.deepEqual(page.told.slice(2), ['camera ON', 'camera PAUSED', 'accepted 2']);
  page.js('resumeCamera()');
  await settle();
  const again = page.asked.shift()();
  await settle();
  assert.equal(again.facing, 'environment');
  assert.equal(page.sent, again);
});

test('no two scripts, which can be in one page, have a function or variable of the same name', () => {
  const all = ['peer', 'media', 'audio', 'video'].flatMap(names);
  assert.ok(all.length > 80);
  assert.deepEqual(all.filter((name, i) => all.indexOf(name) !== i), []);
});
