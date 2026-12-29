// Tests of the script for video (page/video.js) for what takes long or is hard to time in a real web view: pictures that stop and come
// back, and a camera that's stopped or taken while it opens. The clock and the camera are fake. Run with `node --test tiny-webrtc/src/pageTest/video.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { functionOf, names, script } from './script.mjs';

/** The functions of the script for media that send a track, and say whether the other side takes it, which the camera uses too */
const SENDING = "let theirs = '';\n" + functionOf('media', 'isGone') + functionOf('media', 'isReceived') + functionOf('media', 'transmit') + functionOf('media', 'prefer') + 'let inFavor = (kind, codecs) => codecs, prepare = (sdp) => sdp;\n';

/** The script, as it ships */
const SCRIPT = script('video', 'VideoScript') + '\n' + script('pictures', 'VideoScript');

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
  /** How the connection is, when it was lost, and whether the web view has the other side's reports */
  link = 'connected';
  lostAt = 0;
  reports = true;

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
      chromium: 124,
      players: {},
      setups: {},
      extras: { answered: [], closing: [] },
      ending: false,
      sent: {},
      pc: {
        signalingState: 'stable',
        // the other side reports once a second, but not to an old web view, and answers the checks of the way every 2.5 seconds
        getStats: async () => {
          const last = page.link === 'connected' ? page.now : page.lostAt;
          return new Map([['way', { type: 'candidate-pair', responsesReceived: 1 + Math.floor(last / 2500) }]]
            .concat(page.reports ? [['report', { type: 'remote-inbound-rtp', timestamp: page.now, totalRoundTripTime: 1 + Math.floor(last / 1000) }]] : []));
        },
      },
      media: { video: { sender: {
        replaceTrack: async (track) => { page.sent = track; },
      } } },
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
      post: (type, value, number) => page.posts.push([type, String(value).replace('\n', ' ').trim(), number].filter((it) => it !== undefined && it !== '').join(' ')),
      ask: (of) => of.getStats(),
      later: (ms) => new Promise((done) => page.timers.push({ at: page.now + ms, done })),
      document: { createElement: (name) => { if (name === 'canvas') return page.canvas(); page.made++; return element; }, body: { appendChild() {} } },
      MediaStream: class {},
      window: {},
      performance: { now: () => page.now },
      /** `data` has the size of the picture after its type, or nothing if it isn't one */
      Image: class {
        async decode() {
          [this.naturalWidth, this.naturalHeight] = this.src.split(',')[1].split('x').map(Number);
          if (!this.naturalHeight) throw new Error('No picture');
        }
      },
      /** A line the other side sends in */
      line: { receiver: { track: {}, getStats: async () => new Map([['video', { type: 'inbound-rtp', framesDecoded: page.pictures }], ['more', { type: 'codec' }]]) } },
    });
    vm.runInContext(SENDING + SCRIPT, this.context);
  }

  /** Something to draw on, whose track counts what was drawn */
  canvas() {
    const canvas = { captureStream: () => ({ getVideoTracks: () => [canvas.track] }), track: { drawn: [], stopped: false, stop() { this.stopped = true; } } };
    canvas.getContext = () => ({ canvas, drawImage: () => canvas.track.drawn.push(`${canvas.width}x${canvas.height}`), fillRect: () => canvas.track.drawn.push(`black ${canvas.width}x${canvas.height}`) });
    return canvas;
  }

  js(script) {
    return vm.runInContext(script, this.context);
  }

  /** Whether black is sent */
  get isBlack() { return !!this.sent && !this.sent.stopped && !!this.sent.drawn && this.sent.drawn.every((it) => it.startsWith('black')); }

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
  // at once, whatever is still sent
  assert.ok(track.stopped);
  await settle();
  assert.equal(page.told.at(-1), 'camera OFF');
  const before = page.posts.length;
  await page.run(14000, 0);
  assert.equal(page.posts.length, before);
  assert.equal(page.sent, null);
});

test('black is sent after the camera, as large as it was, and then nothing', async () => {
  const { page, track } = await filming();
  track.getSettings = () => ({ width: 480, height: 640 });
  page.js('stopCamera()');
  await settle();
  const black = page.sent;
  assert.ok(page.isBlack);
  assert.equal(black.drawn[0], 'black 480x640');
  await page.run(1000, 0);
  // more than the 8 that iOS waits for before it shows one
  assert.ok(black.drawn.length >= 10, String(black.drawn.length));
  // stopping again changes nothing
  page.js('stopCamera(); stopPictures(series)');
  await settle();
  assert.equal(page.sent, black);
  await page.run(7000, 0);
  assert.ok(page.isBlack);
  await page.run(5000, 0);
  assert.deepEqual([page.sent, black.stopped, page.js('shade')], [null, true, null]);
  const drawn = black.drawn.length;
  await page.run(3000, 0);
  assert.equal(black.drawn.length, drawn);
});

test('black goes on until the other side reports again, but not for good', async () => {
  const { page } = await filming();
  page.link = 'disconnected';
  page.js('stopCamera()');
  await page.run(20000, 0);
  assert.ok(page.isBlack);
  page.link = 'connected';
  // the other side has to catch up first
  await page.run(7000, 0);
  assert.ok(page.isBlack);
  await page.run(3000, 0);
  assert.equal(page.sent, null);
  // one that never reports, though it takes the video
  const other = (await filming()).page;
  other.link = 'disconnected';
  other.js('stopCamera()');
  await other.run(62000, 0);
  assert.equal(other.sent, null);
});

test('an old web view without reports goes by the answers to the checks of the way', async () => {
  const { page } = await filming();
  page.reports = false;
  page.js('stopCamera()');
  await page.run(1500, 0);
  assert.ok(page.isBlack);
  await page.run(14000, 0);
  assert.equal(page.sent, null);
});

test('a camera or pictures that start while black is sent take its place', async () => {
  const { page } = await filming();
  page.js('stopCamera()');
  await page.run(300, 0);
  const black = page.sent;
  page.js('startCamera(2, {})');
  await settle();
  const again = page.asked.shift()();
  await settle();
  assert.equal(page.sent, again);
  await page.run(5000, 0);
  assert.deepEqual([page.sent, black.stopped], [again, true]);
  page.js('stopCamera()');
  await page.run(300, 0);
  page.js("drawPicture(3, 3, '320x240')");
  await settle();
  const pictures = page.sent;
  assert.equal(pictures.drawn[0], '320x240');
  await page.run(5000, 0);
  assert.equal(page.sent, pictures);
  page.js('stopPictures(3)');
  await settle();
  assert.ok(page.isBlack);
  assert.equal(page.sent.drawn[0], 'black 320x240');
});

test('leaving the screen leaves nobody on it, also if the system takes the camera first', async () => {
  const { page } = await filming();
  page.js('pauseCamera()');
  await settle();
  assert.ok(page.isBlack);
  const other = await filming();
  other.page.js('away = true');
  other.track.onended();
  await settle();
  assert.ok(other.page.isBlack);
  assert.equal(other.page.told.at(-1), 'camera PAUSED');
});

test('no black is sent to a side that takes no video, or once the connection is over', async () => {
  const { page } = await filming();
  page.js("media.video.currentDirection = 'inactive'; stopCamera()");
  await settle();
  assert.equal(page.sent, null);
  const other = (await filming()).page;
  other.js('stopCamera()');
  await other.run(200, 0);
  const black = other.sent;
  other.js("pc.signalingState = 'closed'");
  await other.run(200, 0);
  assert.ok(black.stopped);
});

test('a camera that the web view refuses to send films no more, also if another was asked for meanwhile', async () => {
  for (const isReplaced of [false, true]) {
    const page = new Page();
    page.js("var works = media.video.sender.replaceTrack, refuse; media.video.sender.replaceTrack = () => new Promise((_, no) => { refuse = no; })");
    page.js('startCamera(1, {})');
    await settle();
    const track = page.asked.shift()();
    await settle();
    page.js('media.video.sender.replaceTrack = works');
    if (isReplaced) page.js('startCamera(2, {})');
    page.js("refuse('Its line ended')");
    await settle();
    assert.ok(track.stopped);
    assert.ok(page.told.includes('rejected Its line ended 1'), page.told.join());
    if (!isReplaced) {
      assert.equal(page.told.at(-2), 'camera OFF');
      assert.ok(page.isBlack);
      continue;
    }
    const second = page.asked.shift()();
    await settle();
    assert.deepEqual([page.sent, second.stopped, page.told.slice(-2)], [second, false, ['camera ON', 'accepted 2']]);
  }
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
  assert.ok(page.isBlack);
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
  await settle();
  assert.ok(page.isBlack);
  await page.run(14000, 0);
  assert.equal(page.sent, null);
  track.muted = false;
  track.onunmute();
  assert.equal(page.told.at(-1), 'camera ON');
  await settle();
  assert.equal(page.sent, track);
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

test('what a video leaves free is black where the web view would paint it white, unless the app chose a color', () => {
  const page = new Page();
  for (const [chrome, rest, color] of [[89, '', ''], [90, '', 'black'], [94, '', 'black'], [94, 'red', 'red'], [95, '', ''], [NaN, '', '']]) {
    page.context.window = { open: () => ({}) };
    page.context.chromium = chrome;
    page.js(`show('local', 'contain', '${rest}')`);
    assert.equal(page.js('opening.pop().rest'), color, chrome);
  }
});

test('pictures are sent instead of the camera, one after another, and the last one stays', async () => {
  const { page, track } = await filming();
  page.js("drawPicture(2, 2, '320x240')");
  await page.run(200, 0);
  assert.ok(track.stopped);
  assert.deepEqual(page.told.slice(2), ['camera OFF', 'accepted 2']);
  const pictures = page.sent;
  assert.equal(pictures.contentHint, 'detail');
  page.js("drawPicture(3, 2, '240x320')");
  await page.run(50, 0);
  assert.equal(pictures.drawn.at(-1), '240x320');
  // again and again at first, to get it through the encoder, and then each second, as the other side takes it after 3 that there are none
  let before = pictures.drawn.length;
  await page.run(1100, 0);
  assert.ok(pictures.drawn.length - before >= 9, `${pictures.drawn.length - before}`);
  await page.run(1000, 0);
  before = pictures.drawn.length;
  await page.run(5000, 0);
  assert.equal(pictures.drawn.length - before, 5);
  assert.ok(pictures.drawn.slice(1).every((it, i, all) => i < all.indexOf('240x320') || it === '240x320'));
  // stopping a camera that's off, or ending a series before this one, leaves them
  page.js('stopCamera(); stopPictures(1)');
  assert.equal(page.sent, pictures);
  before = pictures.drawn.length;
  page.js('stopPictures(2)');
  await page.run(14000, 0);
  assert.deepEqual([page.sent, pictures.stopped, pictures.drawn.length], [null, true, before]);
});

test('iOS is asked to keep the size of the pictures in another way, and only for as long as they are sent', async () => {
  for (const isIos of [true, false]) {
    const page = new Page();
    page.context.window = isIos ? { webkit: {} } : {};
    page.js("media.video.sender.getParameters = () => ({ encodings: [] }); media.video.sender.setParameters = async (it) => { media.set = it; }");
    page.js("drawPicture(1, 1, '320x240')");
    await page.run(200, 0);
    assert.equal(page.js('media.set && media.set.degradationPreference'), isIos ? 'maintain-resolution' : undefined);
    assert.ok(page.told.includes('accepted 1'));
    page.js('stopPictures(1)');
    await page.run(100, 0);
    if (!isIos) continue;
    assert.equal(page.js('media.set.degradationPreference'), 'balanced');
    // also when the camera takes over
    page.js("drawPicture(2, 2, '320x240')");
    await page.run(200, 0);
    assert.equal(page.js('media.set.degradationPreference'), 'maintain-resolution');
    page.js('startCamera(3, {})');
    await settle();
    page.asked.shift()();
    await page.run(1500, 0);
    assert.equal(page.js('media.set.degradationPreference'), 'balanced');
  }
});

test('what started last is sent, and the other is told that it is over', async () => {
  const page = new Page();
  page.js("drawPicture(1, 1, '320x240'); drawPicture(2, 2, '320x240')");
  await page.run(200, 0);
  const second = page.sent;
  page.js("drawPicture(3, 1, '320x240')");
  await page.run(100, 0);
  assert.ok(page.told.includes('undone 3'));
  // the pictures go on while the camera opens, and if it can't
  page.js('startCamera(4, {})');
  await settle();
  assert.equal(page.sent, second);
  page.asked.shift()('NotAllowedError');
  await settle();
  assert.equal(page.sent, second);
  page.js('startCamera(5, {})');
  await settle();
  const camera = page.asked.shift()();
  await settle();
  page.js("drawPicture(6, 2, '320x240'); stopPictures(2)");
  await page.run(100, 0);
  assert.ok(page.told.includes('undone 6'));
  assert.equal(page.sent, camera);
});

test('closing ends the pictures at once, also those that were only being read, though messages still go out', async () => {
  const page = new Page();
  page.js("drawPicture(1, 1, '320x240')");
  await page.run(200, 0);
  const pictures = page.sent;
  page.js("drawPicture(2, 1, '320x240'); ending = true; extras.closing.forEach((it) => it())");
  await settle();
  const before = pictures.drawn.length;
  await page.run(14000, 0);
  assert.deepEqual([page.sent, pictures.stopped, pictures.drawn.length], [null, true, before]);
  // the first of a series, whose picture is read after that
  const late = new Page();
  late.js("drawPicture(1, 1, '320x240'); ending = true; extras.closing.forEach((it) => it())");
  await late.run(200, 0);
  assert.equal(late.sent, null);
  assert.ok(late.told.includes('undone 1'));
});

test('a picture that is none, is too large or that nobody could see changes nothing', async () => {
  const { page, track } = await filming();
  page.js("drawPicture(2, 2, 'x'); drawPicture(3, 3, '5000x4000')");
  await page.run(100, 0);
  page.js("media.video.currentDirection = 'recvonly'; drawPicture(4, 4, '320x240')");
  await page.run(100, 0);
  assert.deepEqual(page.told.slice(2), [
    'rejected Error: No picture 2', 'rejected A picture can have 16 megapixels at most, and it has 5000 by 4000 3', 'rejected The other side takes no video 4',
  ]);
  assert.equal(page.sent, track);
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

test("H.265 is left out of what the web view sees of the other side's description, as it sends what's in there", () => {
  const page = new Page(), seen = (sdp) => page.js(`prepare(${JSON.stringify(sdp)})`);
  const start = 'v=0\r\n', audio = 'm=audio 9 X 111\r\na=rtpmap:111 opus/48000/2\r\n', data = 'm=application 9 X webrtc-datachannel\r\na=sctp-port:5000\r\n';
  const h265 = 'a=rtpmap:49 H265/90000\r\na=rtcp-fb:49 nack pli\r\na=fmtp:49 level-id=93;tx-mode=SRST\r\na=rtpmap:50 rtx/90000\r\na=fmtp:50 apt=49\r\n';
  // a number that only begins like one that goes
  const vp8 = 'a=rtpmap:96 VP8/90000\r\na=rtcp-fb:96 nack\r\na=rtpmap:97 rtx/90000\r\na=fmtp:97 apt=96\r\na=rtpmap:4 VP9/90000\r\na=mid:1\r\n';
  const video = (numbers, text) => `m=video 9 X ${numbers}\r\nc=IN IP4 0.0.0.0\r\n${text}`;
  assert.equal(seen(start + audio + video('49 50 96 97 4', h265 + vp8) + data + video('96 49 97 50 4', vp8 + h265)),
    start + audio + video('96 97 4', vp8) + data + video('96 97 4', vp8));
  // without it, all stays as it is, and so does a line that has nothing else, which the answer turns down
  for (const sdp of [start + audio + video('96 97 4', vp8) + data, start + data, start + video('49 50', h265), start + video('49 50', h265).trimEnd()]) assert.equal(seen(sdp), sdp);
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
  // servers.js comes into a page later
  const page = ['channels', 'peer', 'media', 'playing', 'audio', 'senders', 'limits', 'outputs', 'sound', 'taps', 'samples', 'video', 'pictures', 'layers', 'cryptor', 'encryption', 'codecs', 'clocks', 'tones', 'servers'];
  const all = page.flatMap(names);
  assert.ok(all.length > 80);
  assert.deepEqual(all.filter((name, i) => all.indexOf(name) !== i), []);
  // that only knows the first name of a line; this throws for the others, unless both are functions
  const owner = (name) => (['video', 'pictures'].includes(name) ? 'VideoScript' : 'PeerPage');
  assert.doesNotThrow(() => new vm.Script(page.map((name) => script(name, owner(name))).join('\n')));
});
