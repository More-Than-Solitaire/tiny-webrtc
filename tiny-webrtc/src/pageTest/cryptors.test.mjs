// Tests of the engine's encryption (page/cryptors.js): what its worker lets through, with the runtime's own crypto, and what its page lets the senders of a fake connection have. Real
// web views, and Google's library as Stream has it, are tried in compare/. Run with `node --test tiny-webrtc/src/pageTest/cryptors.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { FakeMedia, own, page, theirs } from './engine.mjs';
import { functionOf, names, script } from './script.mjs';

const soon = () => new Promise(setImmediate);
const text = (it) => new TextEncoder().encode(it);
const hex = (it) => it && Buffer.from(it).toString('hex');
const SALT = text('a salt'), KEY = text('a secret nobody may see'), OTHER = text('another one'), PICTURE = new Uint8Array(60).map((_, i) => i * 7);
const RULES = { salt: SALT, window: 0, tolerance: -1, trailer: [], drops: false };

/** An encoded picture or, with `opus`, sound; `number` stands for the codec in old web views, whose frames don't say its name */
function frame(data = PICTURE, codec = 'VP8', number) {
  const it = { data: data.slice().buffer, getMetadata: () => (number ? { payloadType: number } : { mimeType: `${codec === 'opus' ? 'audio' : 'video'}/${codec}` }) };
  if (codec !== 'opus') it.type = 'delta';
  return it;
}

/** The part in the worker, whose lines take frames one by one */
class Sealer {
  reports = [];
  lines = new Map();
  /** What deriving a key waits for */
  hold = null;
  /** Whether it ever began to encrypt a frame */
  isEncrypting = false;

  constructor() {
    const subtle = {};
    for (const name of ['importKey', 'deriveBits', 'digest', 'decrypt', 'encrypt']) subtle[name] = crypto.subtle[name].bind(crypto.subtle);
    subtle.deriveKey = async (...all) => { await this.hold; return crypto.subtle.deriveKey(...all); };
    subtle.encrypt = (...all) => { this.isEncrypting = true; return crypto.subtle.encrypt(...all); };
    this.now = 100_000;
    const context = { crypto: { subtle, getRandomValues: crypto.getRandomValues.bind(crypto) }, TransformStream, TextEncoder, Uint8Array, Date: { now: () => this.now } };
    this.it = vm.runInNewContext(`${script('cryptor', 'PeerPage')}\n${functionOf('cryptors', 'sealer')}; sealer`, context)((...all) => this.reports.push(all));
  }

  /** What the app hears of the cryptor `number` */
  states(number) { return this.reports.filter(([what, its]) => what === 'state' && its === number).map(([, , state]) => state); }

  /** Makes the cryptor `number` for the line `line` that sends or receives, on, with KEY as its key 0, unless told otherwise */
  async add(number, line, encrypts, { keys = { 0: KEY }, is = true, ...rules } = {}) {
    this.it.make(number, { ...RULES, ...rules });
    this.it.bind(line, number);
    for (const [index, key] of Object.entries(keys)) await this.it.key(number, Number(index), key);
    if (is !== null) this.it.turn(number, is);
    if (this.lines.has(line)) return;
    const its = { out: [] };
    this.it.run(line, encrypts, { readable: new ReadableStream({ start: (to) => { its.in = to; } }), writable: new WritableStream({ write: (it) => { its.out.push(new Uint8Array(it.data)); } }) });
    this.lines.set(line, its);
  }

  /** What comes out of the line for `it`, or null if that's nothing */
  async through(line, it) {
    const its = this.lines.get(line);
    its.in.enqueue(it);
    // an empty one always comes through, so what was before it is done by then
    its.in.enqueue({ data: new ArrayBuffer(0) });
    for (const end = Date.now() + 5000; Date.now() < end && !its.out.some((one) => one.length === 0);) await soon();
    return its.out.splice(0).find((one) => one.length > 0) ?? null;
  }

  /** The lengths of the frames `it` comes out as, [] if it's dropped and [0] if it's let go empty; the empty frame that flushes the line isn't counted */
  async outOf(line, it) {
    const its = this.lines.get(line), at = its.out.length;
    its.in.enqueue(it);
    // the line takes one frame at a time, so this empty one comes out last, after anything `it` leaves
    its.in.enqueue({ data: new ArrayBuffer(0) });
    for (const end = Date.now() + 5000; Date.now() < end;) {
      const n = its.out.length;
      await new Promise((done) => setTimeout(done, 25));
      if (n > at && its.out.length === n) break;
    }
    return its.out.splice(at).slice(0, -1).map((one) => one.length);
  }
}

test('nothing goes out of a new cryptor before the app switched it on or off', async () => {
  const it = new Sealer();
  await it.add(1, 1, true, { is: null });
  assert.equal(await it.through(1, frame()), null);
  it.it.turn(1, true);
  const got = await it.through(1, frame());
  // the start of a picture of VP8 stays readable, and nothing else
  assert.deepEqual([hex(got.slice(0, 3)), got.length, hex(got).includes(hex(PICTURE.slice(3, 20)))], [hex(PICTURE.slice(0, 3)), PICTURE.length + 16 + 14, false]);
  assert.deepEqual(it.states(1), ['OK']);
});

test('what is switched off goes out as it is, as the app asked for that, unless it said to drop it', async () => {
  for (const drops of [false, true]) {
    const it = new Sealer();
    await it.add(1, 1, true, { drops });
    it.it.turn(1, false);
    assert.equal(hex(await it.through(1, frame())), drops ? null : hex(PICTURE));
    it.it.turn(1, true);
    assert.notEqual(hex(await it.through(1, frame())), hex(PICTURE));
  }
});

test('nothing goes out without the key in use, nor of a codec that can not be encrypted, and the app hears of each once', async () => {
  const it = new Sealer();
  await it.add(1, 1, true, { keys: { 0: KEY, 2: OTHER } });
  it.it.use(1, 1);
  assert.deepEqual([await it.through(1, frame()), await it.through(1, frame())], [null, null]);
  it.it.use(1, 2);
  assert.equal((await it.through(1, frame())).at(-1), 2);
  assert.deepEqual([await it.through(1, frame(PICTURE, 'AV1')), await it.through(1, frame(PICTURE, 'H265'))], [null, null]);
  // and it goes on after that
  assert.ok(await it.through(1, frame()));
  assert.deepEqual(it.states(1), ['MISSINGKEY', 'OK', 'ENCRYPTIONFAILED', 'OK']);
});

test('a side with the same key gets everything back, and one with another or none gets nothing', async () => {
  const it = new Sealer();
  await it.add(1, 1, true);
  await it.add(2, 2, false);
  await it.add(3, 3, false, { keys: { 0: OTHER }, tolerance: 2 });
  await it.add(4, 4, false, { keys: {} });
  for (const codec of ['VP8', 'VP9', 'opus']) {
    const sealed = await it.through(1, frame(PICTURE, codec));
    assert.equal(hex(await it.through(2, frame(sealed, codec))), hex(PICTURE));
    assert.deepEqual([await it.through(3, frame(sealed, codec)), await it.through(4, frame(sealed, codec))], [null, null]);
  }
  // only after as many failures as the app takes
  assert.deepEqual([it.states(2), it.states(3), it.states(4)], [['OK'], ['DECRYPTIONFAILED'], ['MISSINGKEY']]);
});

test('what arrives as it is is not played, unless it ends as the app said', async () => {
  const it = new Sealer();
  const trailer = Array.from(text('LK-ROCKS'));
  await it.add(1, 1, false);
  await it.add(2, 2, false, { trailer });
  const marked = new Uint8Array([...PICTURE, ...trailer]);
  assert.deepEqual([await it.through(1, frame()), await it.through(1, frame(marked)), await it.through(2, frame())], [null, null, null]);
  assert.equal(hex(await it.through(2, frame(marked))), hex(PICTURE));
});

test('it says whether what arrives gets through, once nothing did for a second, and nothing of what is sent', async () => {
  const sends = new Sealer(), gets = new Sealer(), told = () => gets.reports.filter(([what]) => what === 'passes').map(([, , is]) => is);
  await sends.add(1, 1, true);
  await gets.add(1, 1, false, { keys: {} });
  const encrypted = async () => ({ ...frame(), data: (await sends.through(1, frame())).slice().buffer });
  await gets.through(1, await encrypted());
  assert.deepEqual(told(), []);
  await gets.it.key(1, 0, KEY);
  await gets.through(1, await encrypted());
  assert.deepEqual(told(), [true]);
  // one that's broken now and then isn't news
  await gets.through(1, frame());
  assert.deepEqual(told(), [true]);
  gets.now += 1500;
  await gets.through(1, frame());
  assert.deepEqual(told(), [true, false]);
  // switched off, it comes through as it is
  gets.it.turn(1, false);
  await gets.through(1, frame());
  assert.deepEqual(told(), [true, false, true]);
  assert.deepEqual(sends.reports.filter(([what]) => what === 'passes'), []);
});

test('a key the other side went on to is found, and used from then on, as many steps away as the app allows', async () => {
  // what both sides make of a key
  const next = async (key) => new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', salt: SALT, hash: 'SHA-256', iterations: 100000 }, await crypto.subtle.importKey('raw', key, 'PBKDF2', false, ['deriveBits']), 256));
  const second = await next(await next(KEY)), fourth = await next(await next(second));
  const it = new Sealer();
  await it.add(1, 1, true, { keys: { 0: second } });
  await it.add(2, 2, false, { window: 2 });
  await it.add(3, 3, false, { window: 1 });
  const sealed = await it.through(1, frame());
  assert.equal(hex(await it.through(2, frame(sealed))), hex(PICTURE));
  assert.equal(await it.through(3, frame(sealed)), null);
  assert.deepEqual([it.states(2), it.reports.filter(([what]) => what === 'ratcheted')], [['KEYRATCHETED', 'OK'], [['ratcheted', 2, '0 2']]]);
  // it goes on from there
  await it.it.key(1, 0, fourth);
  const after = await it.through(1, frame());
  assert.equal(await it.through(2, frame(after)), null, 'it looks for one only once a second');
  it.now += 1000;
  assert.equal(hex(await it.through(2, frame(after))), hex(PICTURE));
});

test('switching it on counts at once, also while a key is being made', async () => {
  const it = new Sealer();
  await it.add(1, 1, true, { is: false });
  let go;
  it.hold = new Promise((done) => { go = done; });
  const making = it.it.key(1, 0, OTHER);
  it.it.turn(1, true);
  assert.notEqual(hex(await it.through(1, frame())), hex(PICTURE));
  go();
  await making;
});

test('a frame that was still being encrypted when it was switched off tells the app nothing, and the next one after it is on again does', async () => {
  const it = new Sealer();
  await it.add(1, 1, true);
  const last = it.through(1, frame());
  // the frame is in work by now
  while (!it.isEncrypting) await soon();
  it.it.turn(1, false);
  assert.notDeepEqual(await last, PICTURE);
  assert.deepEqual(it.states(1), []);
  assert.deepEqual(await it.through(1, frame()), PICTURE);
  it.it.turn(1, true);
  assert.notDeepEqual(await it.through(1, frame()), PICTURE);
  assert.deepEqual(it.states(1), ['OK']);
});

test('frames that only have a number for their codec wait until its name is known', async () => {
  const it = new Sealer();
  await it.add(1, 1, true);
  const going = it.through(1, frame(PICTURE, '', 96));
  for (let i = 0; i < 20; i++) await soon();
  assert.deepEqual([it.reports.filter(([what]) => what === 'codecs').length, it.lines.get(1).out], [1, []]);
  it.it.codecs([[96, 'VP8'], [97, 'rtx']]);
  assert.equal((await going).length, PICTURE.length + 30);
});

test('nothing goes through a dropped cryptor, and a key or an index that still waited for it breaks nothing', async () => {
  const it = new Sealer();
  await it.add(1, 1, true);
  await it.add(2, 2, true);
  assert.ok(await it.through(1, frame()));
  it.it.drop(1);
  await it.it.key(1, 1, OTHER);
  it.it.use(1, 1);
  assert.equal(await it.through(1, frame()), null);
  assert.ok(await it.through(2, frame()));
});

test('a line goes on through another cryptor if it gets one', async () => {
  const it = new Sealer();
  await it.add(1, 1, true);
  await it.add(2, 1, true, { is: null });
  assert.equal(await it.through(1, frame()), null);
  it.it.turn(2, false);
  assert.equal(hex(await it.through(1, frame())), hex(PICTURE));
});

test('a sender lets every frame it keeps back go out empty, so the web view gives its encoder the buffer back', async () => {
  // a phone's encoder has so few output buffers that a frame kept back until the worker is collected stops it for good; an empty frame goes nowhere on the wire
  const not = new Sealer();
  await not.add(1, 1, true, { is: null });
  assert.deepEqual(await not.outOf(1, frame()), [0], 'before it is switched on or off');
  const off = new Sealer();
  await off.add(1, 1, true, { drops: true });
  off.it.turn(1, false);
  assert.deepEqual(await off.outOf(1, frame()), [0], 'switched off where the app drops it');
  const none = new Sealer();
  await none.add(1, 1, true, { keys: {} });
  assert.deepEqual([await none.outOf(1, frame()), none.states(1)], [[0], ['MISSINGKEY']], 'without the key');
  const gone = new Sealer();
  await gone.add(1, 1, true, { keys: { 0: KEY } });
  gone.it.use(1, 1);
  assert.deepEqual(await gone.outOf(1, frame()), [0], 'without the key of the index in use');
  const fails = new Sealer();
  await fails.add(1, 1, true);
  assert.deepEqual([await fails.outOf(1, frame(PICTURE, 'AV1')), fails.states(1)], [[0], ['ENCRYPTIONFAILED']], 'what can not be encrypted');
  // and what is encrypted still goes out, not empty
  assert.deepEqual((await fails.outOf(1, frame())).map((one) => one > 0), [true]);
});

test('a sender drops the sound it keeps back, as that has no encoder of the phone', async () => {
  const it = new Sealer();
  await it.add(1, 1, true, { keys: {} });
  const sound = frame(PICTURE, 'opus');
  delete sound.type;
  assert.deepEqual([await it.outOf(1, sound), it.states(1)], [[], ['MISSINGKEY']]);
});

test('a receiver still keeps back what it can not decrypt, as received frames are left as they are', async () => {
  const it = new Sealer();
  await it.add(1, 1, false, { keys: {} });
  assert.deepEqual([await it.outOf(1, frame()), it.states(1)], [[], ['DECRYPTIONFAILED']]);
  for (const rules of [{ is: null }, { drops: true }]) {
    const other = new Sealer();
    await other.add(1, 1, false, rules);
    if (rules.drops) other.it.turn(1, false);
    assert.deepEqual(await other.outOf(1, frame()), [], JSON.stringify(rules));
  }
});

test('a sender whose cryptor is gone lets its pictures go out empty', async () => {
  const it = new Sealer();
  await it.add(1, 1, true);
  it.it.drop(1);
  assert.deepEqual(await it.outOf(1, frame()), [0]);
});

test('a sender that can not be emptied keeps the frame back as before, never passing it on with anything in it', async () => {
  const it = new Sealer();
  await it.add(1, 1, true, { is: null });
  const nasty = frame();
  Object.defineProperty(nasty, 'data', { get: () => PICTURE.slice().buffer, set: () => { throw new Error('the frame is gone'); } });
  assert.deepEqual(await it.outOf(1, nasty), []);
  const deaf = frame();
  Object.defineProperty(deaf, 'data', { get: () => PICTURE.slice().buffer, set: () => {} });
  assert.deepEqual(await it.outOf(1, deaf), [], 'nor if the web view ignores it');
});

/** The engine's page with an old connection, 1, and one from after the app asked for encryption, 2; `standard` web views have a transform for each line, and the others streams */
function sealed({ standard = true, loads = true, streams = true, chrome = 124, secure = true } = {}) {
  const messages = [], configurations = [], transforms = [];
  const it = page({ connection: FakeMedia, chrome });
  it.js('newTrack(7, {}, true); newTrack(8, {}, true)');
  const make = it.context.RTCPeerConnection;
  let worker = null;
  Object.assign(it.context, {
    RTCPeerConnection: function (configuration) { configurations.push(configuration); return Object.assign(make(), { guardAs: () => {} }); },
    Worker: class { constructor() { worker = this; } postMessage(message) { messages.push(message); } },
    Blob: class {}, URL: { createObjectURL: () => 'blob:' }, crypto: { subtle: {} },
    RTCRtpSender: streams ? class { createEncodedStreams() {} } : class {},
  });
  Object.assign(it.context.window, { isSecureContext: secure, crypto: it.context.crypto });
  if (standard) it.context.window.RTCRtpScriptTransform = it.context.RTCRtpScriptTransform = class { constructor(_, options) { transforms.push(options); } };
  it.js('sealed.add(2)');
  if (loads) it.js(`${script('cryptor', 'PeerPage')}\n${own('cryptors')}`);
  it.js('begin(2, {}, false)');
  return Object.assign(it, {
    messages, configurations, transforms,
    /** What the worker was told, without what belongs to it, since the last time */
    told: () => messages.splice(0).map(([what, ...rest]) => [what, ...rest.filter((one) => typeof one !== 'object')].join(' ')),
    says: async (...message) => { worker.onmessage({ data: message }); await it.settled(); },
    breaks: () => worker.onerror(),
    /** The track that the first line of the connection has now */
    sends: () => it.pc.lines[0].sender.track,
  });
}
const cryptor = (it, number = 5, more = '') => it.js(`addCryptor(${number}, 2, 1, true, { salt: [], window: 0, tolerance: -1, trailer: [], drops: false${more} })`);
const KEY64 = Buffer.from(KEY).toString('base64');

test('a connection that encrypts sends nothing before its cryptor, the key and the switch', async () => {
  const it = sealed();
  assert.deepEqual(it.configurations.map((one) => one.encodedInsertableStreams), [true]);
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  await it.settled();
  assert.equal(it.sends(), null);
  cryptor(it);
  assert.deepEqual([it.told(), it.transforms.map(([line, sends]) => [line, sends])], [['make 5', 'bind 1 5'], [[1, true]]]);
  it.js(`setCryptorKey(5, 0, '${KEY64}'); turnCryptor(5, true)`);
  assert.deepEqual(it.told(), ['key 5 0', 'turn 5 true']);
  await it.settled();
  assert.equal(it.sends(), null);
  // whichever comes first
  await it.says('turned', 5, true);
  assert.equal(it.sends(), null);
  await it.says('key', 5, 0);
  assert.ok(it.sends());
});

test('it sends nothing either if what encrypts never loads, whatever the web view makes of its setting', async () => {
  const it = sealed({ loads: false });
  assert.deepEqual(it.configurations.map((one) => one.encodedInsertableStreams), [true]);
  // this one makes nothing of it, as WebKit and Chrome before 86
  it.js("at(2).addTrack(1, 7, 'mic', ['me']); at(2).setTrack(1, 8)");
  await it.settled();
  // and what it plays is silent for that, and not for want of a sound output
  assert.equal(it.js('isReadable(at(2).receiverOf(1))'), false);
  assert.equal(it.sends(), null);
});

test('a web view that can not encrypt gets no connection, and says why, also without what encrypts', async () => {
  const none = { standard: false, streams: false };
  // Chrome 86 is the first with the rule that keeps a line silent, and 109 the first that was tried
  for (const what of [{ chrome: 69, ...none }, { chrome: 74, ...none }, { chrome: 85, ...none }, { chrome: 86, standard: false }, { chrome: 91, standard: false }, { chrome: 108, standard: false },
    { chrome: 'none' }, { chrome: 124, ...none }, { chrome: 124, secure: false }]) {
    for (const loads of [true, false]) {
      const it = sealed({ ...what, loads }), about = JSON.stringify({ ...what, loads });
      assert.deepEqual(it.configurations, [], about);
      assert.match(it.posts.at(-1), /^2 failed .*\n?.*can't encrypt audio and video/, about);
      // nor does anything the app does after that make one
      it.js("at(2).addTrack(1, 7, 'mic', ['me']); at(2).addTransceiver(2, 'audio', 8, 'mic', [], 'sendrecv', [])");
      if (loads) cryptor(it);
      await it.settled();
      assert.deepEqual(it.configurations, [], about);
    }
  }
  for (const what of [{ chrome: 109, standard: false }, { chrome: 159 }]) assert.equal(sealed(what).configurations.length, 1);
});

test('a sender whose frames could not be handed over never sends, whatever the app does', async () => {
  const it = sealed({ standard: false });
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  it.pc.lines[0].sender.createEncodedStreams = () => { throw new Error('InvalidStateError'); };
  // the second one isn't to think that the first one had done it
  for (const number of [5, 6]) {
    cryptor(it, number);
    assert.match(it.posts.at(-1), new RegExp(`^0 seal ${number}\nfailed .*InvalidStateError`));
    it.js(`setCryptorKey(${number}, 0, '${KEY64}'); turnCryptor(${number}, true)`);
    await it.says('key', number, 0);
    await it.says('turned', number, true);
    assert.equal(it.sends(), null);
    it.js(`turnCryptor(${number}, false)`);
    await it.says('turned', number, false);
    assert.equal(it.sends(), null);
    it.js('at(2).setTrack(1, 8)');
    await it.settled();
    assert.equal(it.sends(), null);
  }
});

test('one that failed takes the one before along, which sent until then', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it);
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.ok(it.sends());
  it.js("seal.postMessage = () => { throw new Error('DataCloneError'); }");
  cryptor(it, 6);
  await it.settled();
  assert.equal(it.sends(), null);
});

test('a dropped cryptor is forgotten, and its sender sends nothing', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it);
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.ok(it.sends());
  it.told();
  it.js('dropCryptor(5)');
  await it.settled();
  assert.deepEqual([it.sends(), it.told(), it.js('[cryptors.size, sealedLines.size, wanted.size].join()')], [null, ['drop 5'], '0,0,0']);
  it.js(`setCryptorKey(5, 0, '${KEY64}'); setCryptorIndex(5, 0); setCryptorTrailer(5, ''); turnCryptor(5, false)`);
  await it.says('turned', 5, false);
  assert.deepEqual([it.sends(), it.told()], [null, []]);
});

test('it sends no dial tones, which would go past what encrypts, whatever its cryptor does, and never says that it could', async () => {
  const it = sealed(), sent = [], dtmf = { canInsertDTMF: true, toneBuffer: '', insertDTMF: (...all) => sent.push(all) };
  // the same line in the connection without encryption, which can
  for (const number of [1, 2]) {
    it.js(`at(${number}).addTrack(1, 7, 'mic', ['me'])`);
    it.js(`at(${number}).senderOf(1)`).dtmf = dtmf;
  }
  const says = (number) => it.posts.filter((one) => one.startsWith(`${number} lines`)).pop().split('\n')[1].split(' ')[6];
  it.js("at(1).step(3, () => {}); at(2).step(4, () => {})");
  await it.settled();
  assert.deepEqual([says(1), says(2)], ['true', 'false']);
  it.js("at(1).sendTones(1, '1', 100, 50)");
  assert.equal(sent.splice(0).length, 1);
  it.js("at(2).sendTones(1, '1', 100, 50)");
  cryptor(it);
  for (const is of [true, false]) {
    it.js(`turnCryptor(5, ${is}); at(2).sendTones(1, '1', 100, 50)`);
    await it.says('turned', 5, is);
    it.js("at(2).sendTones(1, '1', 100, 50)");
  }
  assert.deepEqual(sent, []);
});

test('a cryptor whose sender has another one is dropped without a gap', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it);
  cryptor(it, 6);
  it.js(`turnCryptor(6, true); setCryptorKey(6, 0, '${KEY64}')`);
  await it.says('turned', 6, true);
  await it.says('key', 6, 0);
  it.js('dropCryptor(5)');
  await it.settled();
  assert.ok(it.sends());
});

test('a line that is made with a track has none until its cryptor is ready, not even one without a sound', async () => {
  // an encoder whose first frames are dropped never sends any more on some phones
  const it = sealed();
  it.js("at(2).addTransceiver(1, 'audio', 7, 'mic', [], 'sendrecv', []); at(1).addTransceiver(1, 'audio', 7, 'mic', [], 'sendrecv', [])");
  await it.settled();
  assert.deepEqual([it.sends(), !!it.js('at(1).senderOf(1).track')], [null, true]);
  cryptor(it);
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.ok(it.sends());
});

test('switched on after it was off, nothing is sent until the worker knows', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it);
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.ok(it.sends());
  it.js(`setCryptorKey(5, 0, '${KEY64}')`);
  await it.says('key', 5, 0);
  it.js('turnCryptor(5, true)');
  await it.settled();
  assert.equal(it.sends(), null);
  // an answer to what it was before counts for nothing
  await it.says('turned', 5, false);
  assert.equal(it.sends(), null);
  await it.says('turned', 5, true);
  assert.ok(it.sends());
});

test('switched off, it still sends nothing if the app said so', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it, 5, ', drops: true');
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.equal(it.sends(), null);
});

test('it goes on while the next key is made, and stops for one that nobody gave, which the app hears', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it);
  it.js(`setCryptorKey(5, 0, '${KEY64}'); turnCryptor(5, true)`);
  await it.says('turned', 5, true);
  await it.says('key', 5, 0);
  it.told();
  it.js(`setCryptorKey(5, 1, '${KEY64}'); setCryptorIndex(5, 1)`);
  await it.settled();
  assert.deepEqual([!!it.sends(), it.told()], [true, ['key 5 1', 'use 5 1']]);
  await it.says('key', 5, 1);
  assert.ok(it.sends());
  it.js('setCryptorIndex(5, 2)');
  await it.settled();
  assert.deepEqual([it.sends(), it.told()], [null, ['use 5 2', 'miss 5']]);
  await it.says('state', 5, 'MISSINGKEY');
  assert.equal(it.posts.at(-1), '0 seal 5\nstate MISSINGKEY');
});

test('another track goes the same way, and one that is taken out leaves nothing', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me']); at(2).setTrack(1, 8)");
  await it.settled();
  assert.equal(it.sends(), null);
  cryptor(it);
  it.js(`setCryptorKey(5, 0, '${KEY64}'); turnCryptor(5, true)`);
  await it.says('turned', 5, true);
  await it.says('key', 5, 0);
  assert.ok(it.sends());
  it.js('at(2).setTrack(1, null)');
  await it.settled();
  assert.equal(it.sends(), null);
  it.js('at(2).setTrack(1, 7)');
  await it.settled();
  assert.ok(it.sends());
});

test('another cryptor for the same sender takes its place, and starts shut', async () => {
  const it = sealed();
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  cryptor(it);
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.ok(it.sends());
  it.told();
  cryptor(it, 6);
  await it.settled();
  // the web view gives out a line's frames only once
  assert.deepEqual([it.sends(), it.told(), it.transforms.length], [null, ['make 6', 'bind 1 6'], 1]);
  // the one before has no say any more
  it.js('turnCryptor(5, false)');
  await it.says('turned', 5, false);
  assert.equal(it.sends(), null);
});

test('a connection without encryption sends as always, also beside one with it, and takes no cryptor', async () => {
  const it = sealed();
  const old = it.js('at(1)');
  assert.ok(old);
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(2).addTrack(1, 7, 'mic', ['me'])");
  await it.settled();
  assert.deepEqual([!!it.js('at(1).senderOf(1).track'), it.js('at(2).senderOf(1).track')], [true, null]);
  it.js('addCryptor(5, 1, 1, true, { salt: [], drops: false })');
  assert.match(it.posts.at(-1), /^0 seal 5\nfailed .*made without encryption/);
  assert.deepEqual(it.told(), []);
});

test('old web views hand their streams over, and are told the names of their codecs', async () => {
  const it = sealed({ standard: false });
  it.js("at(2).addTrack(1, 7, 'mic', ['me'])");
  let made = 0;
  Object.assign(it.pc.lines[0].sender, {
    createEncodedStreams: () => { made++; return { readable: {}, writable: {} }; },
    getParameters: () => ({ codecs: [{ payloadType: 111, mimeType: 'audio/opus' }] }),
  });
  cryptor(it);
  assert.deepEqual([made, it.told()], [1, ['make 5', 'bind 1 5', 'run 1 true']]);
  await it.says('codecs', 0);
  assert.equal(JSON.stringify(it.messages.pop()), '["codecs",[[111,"opus"]]]');
});

test('only what gets through is looked at for whether it is heard, and that begins with it', async () => {
  const it = sealed();
  // the connection 1 doesn't encrypt; both get somebody's voice
  for (const n of [1, 2]) {
    it.js(`at(${n}).step(1, () => at(${n}).setRemote({ type: 'offer', sdp: ${JSON.stringify(theirs(['0', 'sendonly', 'stream track']))} }))`);
    it.js(`at(${n}).step(2, () => at(${n}).answer().then((made) => at(${n}).setLocal(made)))`);
  }
  await it.settled();
  await it.settled();
  const readable = () => it.js('at(2).playedNow().length') === 1;
  assert.deepEqual([it.js('at(1).playedNow().length'), readable()], [1, false]);
  it.js('begins = 0; sounding.begin = () => { begins++; }');
  it.js('addCryptor(5, 2, -1, false, { salt: [], window: 0, tolerance: -1, trailer: [], drops: false })');
  assert.equal(readable(), false);
  await it.says('passes', 5, true);
  assert.deepEqual([readable(), it.js('begins')], [true, 1]);
  await it.says('passes', 5, false);
  assert.deepEqual([readable(), it.js('begins')], [false, 1]);
  await it.says('passes', 5, true);
  it.js('dropCryptor(5)');
  assert.equal(readable(), false);
  // it isn't for the app
  assert.ok(!it.posts.some((one) => /passes/.test(one)));
});

test('the app hears if the worker is gone', () => {
  const it = sealed();
  it.breaks();
  assert.match(it.posts.at(-1), /^0 seal 0\nfailed /);
});

test('its worker has code that runs by itself', () => {
  const it = page({ connection: FakeMedia });
  let code = '';
  Object.assign(it.context, { Worker: class { postMessage() {} }, Blob: class { constructor([text]) { code = text; } }, URL: { createObjectURL: () => 'blob:' } });
  it.js(`${script('cryptor', 'PeerPage')}\n${script('cryptors', 'PeerPage')}`);
  const said = [], scope = vm.createContext({ postMessage: (one) => said.push(one), crypto, TransformStream, TextEncoder, Uint8Array });
  vm.runInContext(code, scope);
  scope.onmessage({ data: ['make', 1, RULES] });
  scope.onmessage({ data: ['turn', 1, true] });
  assert.equal(JSON.stringify(said), '[["turned",1,true]]');
});

const functionOfOneLine = (name) => /^function later.*$/m.exec(own(name))[0];

test('no two scripts that the engine runs in its page have a function or variable of the same name', () => {
  // one that takes the place of another isn't an error, and breaks that one without a word
  const all = ['factory', 'playing', 'tracks', 'cameras', 'outputs', 'voice', 'taps', 'hearing', 'cryptor', 'cryptors'].flatMap(names);
  assert.ok(all.length > 60);
  // the sound's two scripts have that one word for word
  assert.deepEqual(all.filter((name, i) => all.indexOf(name) !== i), ['later']);
  assert.equal(functionOfOneLine('hearing'), functionOfOneLine('voice'));
});
