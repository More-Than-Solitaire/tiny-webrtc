// Tests of what encrypts audio and video: page/cryptor.js with the runtime's own crypto, also against frames that LiveKit's code made, and
// page/encryption.js, which has to leave no way around it, with a fake connection. A real web view is tried in EncryptionTests.kt. Run with
// `node --test tiny-webrtc/src/pageTest/encryption.test.mjs`.
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';
import { script } from './script.mjs';

/** The secret of most tests, which LiveKit's frames below are encrypted with too, as the key 3 */
const SECRET = new TextEncoder().encode('a password that everyone has');

/** Frames that FrameCryptor.ts of livekit-client 2.26.3 encrypted: the codec, the kind, what it was given as the other side gets it, and what it made of that */
const LIVEKIT = [
  ['opus', 'delta', 'd2f5', 'd277a4918a796611c55295d6db908f89494c000004d200000bb8ffffe4260c03'],
  ['vp8', 'key', 'b1249f0bb00ed115a6ac397f', 'b1249f0bb00ed115a6ac0a96d739f28de937cc70d716cf6d7eaf1e4d000004d200000000ffffd2930c03'],
  ['vp8', 'delta', '1ec6b094b4df608373008c0e920c5d786005b1af61b23fc62cc022112b2c77652290d8e15d12', '1ec6b0359751813703c45848d69e8fd93521beb6a6c4c6a91295cad206c10f1860effabab9110b32110d300bc3365d64d98d47386488000004d200000bb8ffffde4a0c03'],
  ['vp9', 'key', 'b43edc38f1ac58cc4ae52df0', 'f0586841eac54cc1e6cba9ce236f4f81e507afb908ee603d5a646af7000004d200000000ffffccb70c03'],
  ['h264', 'key', '00000001674560b600ddd8087788d129f0800000000168bbac9fc3bc8000000001658884cb80', '00000001674560b600ddd8087788d129f0800000000168bbac9fc3bc80000000016588f44c7bad50889a13ff9ba3a0c0ffe233c5ed8e000004d20000030000ffffc6db0c03'],
  ['h264', 'delta', '00000001419a249a00000300a80000d600ca93970200008faabbe2b900000300e30000b9f500aad00000030003009cfc80', '00000001419a12d5073fcdf8858551d5f4cb398a708bc71c47a21b152d05339b7e59e849bb8a51be4a6adb423e25ea0d8e5f6ca7e4988dcff4dc16b2c8ca7de55c000004d200000bb8ffffd2920c03'],
  ['h264', 'key', '0000000167cf5a83b58432489b1139a98e800000000168420d2febe280000000016588840380', '0000000167cf5a83b58432489b1139a98e800000000168420d2febe280000000016588d70a140469359f9ed3adde57ec8b1793757e53000004d20000030000ffffc0820c03'],
];

const soon = () => new Promise(setImmediate);
const later = (ms) => new Promise((done) => setTimeout(done, ms));
const bytes = (hex) => new Uint8Array(Buffer.from(hex, 'hex'));
const hex = (data) => data && Buffer.from(data).toString('hex');
const random = (length) => crypto.getRandomValues(new Uint8Array(length));

/** An encoded frame as a web view has them; `number` stands for the codec in old ones, whose frames don't say its name */
function frame(codec, type, data, number) {
  const it = { data: data.buffer.slice(data.byteOffset, data.byteOffset + data.length), getMetadata: () => (number ? { payloadType: number } : { mimeType: `${codec === 'opus' ? 'audio' : 'video'}/${codec.toUpperCase()}` }) };
  if (codec !== 'opus') it.type = type;
  return it;
}

/** The script of the worker, whose lines take frames one by one */
class Cryptor {
  reports = [];
  /** The IV of each frame it encrypted */
  ivs = [];
  lines = new Map();
  /** What encrypting waits for, if anything, and what's called once it does */
  hold = null;
  begun = () => {};

  constructor({ most } = {}) {
    let code = script('cryptor', 'PeerPage');
    if (most) code = code.replace('> 268435456', `> ${most}`);
    const subtle = { importKey: crypto.subtle.importKey.bind(crypto.subtle), deriveKey: crypto.subtle.deriveKey.bind(crypto.subtle), digest: crypto.subtle.digest.bind(crypto.subtle), decrypt: crypto.subtle.decrypt.bind(crypto.subtle),
      encrypt: async (how, ...rest) => { this.ivs.push(hex(how.iv)); this.begun(); await this.hold; return crypto.subtle.encrypt(how, ...rest); } };
    const context = { crypto: { subtle, getRandomValues: crypto.getRandomValues.bind(crypto) }, TransformStream, TextEncoder, Uint8Array };
    this.it = vm.runInNewContext(`${code}; cryptor`, context)((...all) => this.reports.push(all));
  }

  /** The cryptor with [secret] as the key [index] in use */
  static async with(secret = SECRET, index = 3, options) {
    const it = new Cryptor(options);
    await it.it.key(1, index, secret.slice(), true);
    return it;
  }

  /** What comes out of the line that sends or receives, or null if that's nothing */
  async through(name, encrypts, it) {
    if (!this.lines.has(name)) {
      const line = { out: [] };
      const readable = new ReadableStream({ start: (to) => { line.in = to; } });
      this.it.run(name, encrypts, name, { readable, writable: new WritableStream({ write: (frame) => { line.out.push(new Uint8Array(frame.data)); } }) });
      this.lines.set(name, line);
    }
    const line = this.lines.get(name);
    line.in.enqueue(it);
    // an empty one always comes through, so what was before it is done by then
    const mark = { data: new ArrayBuffer(0), getMetadata: () => ({}) };
    line.in.enqueue(mark);
    for (const end = Date.now() + 2000; Date.now() < end && !line.out.some((o) => o.length === 0) && !this.reports.some(([what]) => what === 'broken');) await soon();
    const [got] = line.out.splice(0).filter((o) => o.length > 0);
    return got ?? null;
  }

  /** The lengths of the frames `it` comes out as for a line that sends or receives, [] if it's kept back and [0] if it's let go empty; the empty frame that flushes the line isn't counted */
  async outOf(name, encrypts, it) {
    if (!this.lines.has(name)) {
      const line = { out: [] };
      const readable = new ReadableStream({ start: (to) => { line.in = to; } });
      this.it.run(name, encrypts, name, { readable, writable: new WritableStream({ write: (frame) => { line.out.push(new Uint8Array(frame.data)); } }) });
      this.lines.set(name, line);
    }
    const line = this.lines.get(name), at = line.out.length;
    line.in.enqueue(it);
    // the line takes one frame at a time, so this empty one comes out last, after anything `it` leaves
    line.in.enqueue({ data: new ArrayBuffer(0), getMetadata: () => ({}) });
    for (const end = Date.now() + 2000; Date.now() < end;) {
      const n = line.out.length;
      await later(25);
      if (n > at && line.out.length === n) break;
    }
    return line.out.splice(at).slice(0, -1).map((one) => one.length);
  }

  /** Has encrypting wait for `hold`; the promise is done once a frame does */
  encryptsSlowly(hold) { this.hold = hold; return new Promise((done) => { this.begun = done; }); }

  encrypt(it) { return this.through('sends', true, it); }

  decrypt(it) { return this.through('reads', false, it); }
}

/** A frame of H.264 whose first part starts with these bits, after a unit of another kind if it's a key frame */
function h264(bits, rest, isKey = true) {
  const start = bits.padEnd(Math.ceil(bits.length / 8) * 8, '1').match(/.{8}/g).map((it) => parseInt(it, 2));
  return new Uint8Array([...(isKey ? [0, 0, 0, 1, 0x67, 1, 2, 3] : []), 0, 0, 0, 1, isKey ? 0x65 : 0x41, ...start, ...rest]);
}
/** A number as H.264 writes it */
const golomb = (it) => { const bits = (it + 1).toString(2); return '0'.repeat(bits.length - 1) + bits; };

test('decrypts what LiveKit encrypted', async () => {
  const it = await Cryptor.with();
  for (const [codec, type, plain, encrypted] of LIVEKIT) assert.equal(hex(await it.decrypt(frame(codec, type, bytes(encrypted)))), plain, `${codec} ${type}`);
});

test('decrypts what it encrypted itself, whatever is in it, and leaves only the start readable', async () => {
  const it = await Cryptor.with();
  for (let i = 0; i < 60; i++) {
    // zeros and small numbers are what H.264 has to change
    const data = random(40 + i * 7).map((b) => (b < 128 ? b & 3 : b));
    const slice = h264(golomb(0) + golomb(2) + golomb(1), [], i % 2 === 0);
    for (const [codec, type, plain, readable] of [
      ['opus', undefined, data, 1], ['vp8', 'key', data, 10], ['vp8', 'delta', data, 3], ['vp9', 'key', data, 0],
      // with the 3s that H.264 has already, and an end it can have
      ['h264', i % 2 ? 'delta' : 'key', new Uint8Array([...slice, ...bytes(hex(data).replace(/(0000)(0[0-3])/g, '$103$2')).map((b) => b || 1), 0x80]), slice.length - (slice.length - slice.lastIndexOf(i % 2 ? 0x41 : 0x65)) + 2],
    ]) {
      const sent = await it.encrypt(frame(codec, type, plain));
      assert.equal(hex(sent.slice(0, readable)), hex(plain.slice(0, readable)), codec);
      assert.ok(!hex(sent).includes(hex(plain.slice(readable, readable + 12))), codec);
      assert.equal(hex(await it.decrypt(frame(codec, type, sent))), hex(plain), codec);
    }
  }
});

test('never uses an IV twice, and tells it with the frame', async () => {
  const it = await Cryptor.with();
  const sent = [];
  for (let i = 0; i < 300; i++) sent.push(await it.encrypt(frame('opus', undefined, new Uint8Array(20))));
  assert.equal(new Set(it.ivs).size, 300);
  assert.deepEqual(sent.map((data) => hex(data.slice(-14, -2))), it.ivs);
  // each part of it is random, not a counter or a time
  for (let at = 0; at < 24; at += 4) assert.ok(new Set(it.ivs.map((iv) => iv.slice(at, at + 4))).size > 280);
});

test('sends nothing more with a key that encrypted as much as it safely can, and goes on with another', async () => {
  const it = await Cryptor.with(SECRET, 3, { most: 5 });
  for (let i = 0; i < 4; i++) assert.ok(await it.encrypt(frame('opus', undefined, random(20))));
  await it.it.key(1, 4, random(16), true);
  for (let i = 0; i < 5; i++) assert.ok(await it.encrypt(frame('opus', undefined, random(20))));
  assert.equal(await it.encrypt(frame('opus', undefined, random(20))), null);
  assert.match(it.reports.at(-1).join(' '), /^broken sends .*as many frames as it safely can/);
  assert.equal(it.ivs.length, 9);
});

test('goes on counting for the same secret, whatever index it has, and starts anew for another', async () => {
  const it = await Cryptor.with(SECRET, 3, { most: 5 }), send = () => it.encrypt(frame('opus', undefined, random(20)));
  for (let i = 0; i < 2; i++) assert.ok(await send());
  await it.it.key(1, 3, SECRET.slice(), true);
  for (let i = 0; i < 2; i++) assert.ok(await send());
  // another one meanwhile, which has a count of its own
  await it.it.key(1, 3, random(16), true);
  for (let i = 0; i < 5; i++) assert.ok(await send());
  it.it.remove(1, 3);
  await it.it.key(1, 9, SECRET.slice(), true);
  assert.ok(await send());
  assert.equal(await send(), null);
  assert.match(it.reports.at(-1).join(' '), /^broken .*safely can/);
});

test('keeps the settings of a key frame of H.264 readable, which Chrome looks at before it is decrypted', async () => {
  const it = await Cryptor.with();
  // a number of settings that's behind the readable bytes, so that it's right by chance only
  let tries = 0;
  for (const [first, id] of [[0, 1], [0, 0], [3, 2], [40, 1], [300, 0]]) {
    for (let i = 0; i < 20; i++) {
      const bits = golomb(first) + golomb(7) + golomb(id), plain = h264(bits, random(60).map((b) => b | 16));
      const before = it.ivs.length, sent = await it.encrypt(frame('h264', 'key', plain));
      tries += it.ivs.length - before - 1;
      const slice = sent.lastIndexOf(0x65, 13);
      assert.equal(slice, 12);
      const read = hex(sent.slice(slice + 1, slice + 12)).replace(/(0000)03/g, '$1').match(/../g).map((b) => parseInt(b, 16).toString(2).padStart(8, '0')).join('');
      let at = 0;
      const number = () => { const zeros = read.slice(at).indexOf('1'); const value = parseInt(read.slice(at + zeros, at + 2 * zeros + 1), 2) - 1; at += 2 * zeros + 1; return value; };
      number(); number();
      if (it.ivs.length - before < 16) assert.equal(number(), id);
      assert.equal(hex(await it.decrypt(frame('h264', 'key', sent))), hex(plain));
    }
  }
  assert.ok(tries > 0, 'It never had to encrypt again, so this tests nothing');
});

test('passes on nothing that is not encrypted, or with a key it does not have', async () => {
  const it = await Cryptor.with(), other = await Cryptor.with(random(16)), later = await Cryptor.with(SECRET, 4);
  it.it.follow('reads', 5);
  const plain = random(60);
  for (const [codec, type] of [['opus'], ['vp8', 'key'], ['vp8', 'delta'], ['vp9', 'key']]) {
    assert.equal(await it.decrypt(frame(codec, type, plain)), null);
    for (const who of [other, later]) assert.equal(await it.decrypt(frame(codec, type, await who.encrypt(frame(codec, type, plain)))), null);
    // LiveKit's native library takes a frame that ends like this for one of its server, and plays it as it is
    assert.equal(await it.decrypt(frame(codec, type, new Uint8Array([...plain, ...Buffer.from('LK-ROCKS')]))), null);
  }
  assert.deepEqual(it.reports.filter(([what]) => what === 'decrypted'), [['decrypted', 5, undefined]]);
});

test('goes on after anything the other side can send', async () => {
  const it = await Cryptor.with();
  const plain = random(50), good = await it.encrypt(frame('vp8', 'delta', plain));
  const changed = (at, value) => { const copy = good.slice(); copy[(copy.length + at) % copy.length] = value ?? copy[(copy.length + at) % copy.length] ^ 1; return copy; };
  const bad = [
    ...Array.from({ length: 34 }, (_, n) => good.slice(0, n + 1)), ...Array.from({ length: 34 }, (_, n) => random(n + 1)),
    // unknown keys, also ones that are no key's number
    ...Array.from({ length: 16 }, (_, n) => n).filter((n) => n !== 3).map((n) => changed(-1, n)), ...[16, 17, 128, 255].map((n) => changed(-1, n)),
    // other lengths of the IV
    ...[0, 1, 11, 13, 16, 255].map((n) => changed(-2, n)),
    // one bit of the start, the text, what vouches for it, and the IV
    ...[0, 2, 3, 20, -16, -20, -30].map((at) => changed(at)),
    new Uint8Array(100_000), new Uint8Array(100_000).fill(3), new Uint8Array(100_000).fill(255), new Uint8Array([0, 0, 1]), new Uint8Array([0, 0, 0, 1, 0x65]), new Uint8Array([0, 0, 1, 0x41, 0, 0, 3]),
  ];
  for (const codec of ['vp8', 'vp9', 'h264', 'opus', 'av1', 'nonsense']) {
    for (const data of bad) {
      for (const type of ['key', 'delta']) {
        // a frame of VP9 or of sound can't tell which bytes it was meant to leave readable, but has to refuse it all the same
        assert.equal(await it.decrypt(frame(codec, type, data)), null, `${codec} ${type} ${hex(data.slice(-20))}`);
      }
    }
    assert.equal(hex(await it.decrypt(frame('vp8', 'delta', good))), hex(plain), `After ${codec}`);
  }
  for (const about of [() => ({}), () => null, () => { throw new Error('No metadata'); }]) assert.equal(await it.decrypt({ ...frame('vp8', 'delta', good), getMetadata: about }), null);
  assert.equal(hex(await it.decrypt(frame('vp8', 'delta', good))), hex(plain));
  assert.ok(it.reports.every(([what]) => what !== 'broken'));
});

test('stops sending for good if a frame can not be encrypted, rather than leave it as it is', async () => {
  for (const it of [frame('av1', 'key', random(50)), frame('h264', 'key', random(50).map((b) => b | 128)), { ...frame('vp8', 'key', random(50)), getMetadata: () => { throw new Error('No metadata'); } }]) {
    const cryptor = await Cryptor.with();
    assert.equal(await cryptor.encrypt(it), null);
    assert.equal(cryptor.reports.at(-1)[0], 'broken');
    assert.equal(cryptor.lines.get('sends').out.length, 0);
  }
});

test('knows the codec by its number where frames do not say its name', async () => {
  const it = await Cryptor.with(), plain = random(50);
  it.it.codecs([[96, 'VP8'], [98, 'VP9']]);
  const sent = await it.encrypt(frame('vp8', 'key', plain, 96));
  assert.equal(hex(sent.slice(0, 10)), hex(plain.slice(0, 10)));
  assert.equal(hex(await it.decrypt(frame('vp8', 'key', sent, 96))), hex(plain));
  assert.notEqual(hex((await it.encrypt(frame('vp9', 'key', plain, 98))).slice(0, 4)), hex(plain.slice(0, 4)));
  assert.equal(await it.encrypt(frame('vp8', 'key', plain, 97)), null);
});

test('sends nothing without a key', async () => {
  const it = new Cryptor(), plain = random(50);
  for (const [codec, type] of [['opus'], ['vp8', 'key'], ['vp9', 'delta']]) assert.equal(await it.encrypt(frame(codec, type, plain)), null);
  // one that only decrypts doesn't change that
  await it.it.key(1, 2, SECRET.slice(), false);
  assert.equal(await it.encrypt(frame('opus', undefined, plain)), null);
  await it.it.key(1, 2, SECRET.slice(), true);
  assert.ok(await it.encrypt(frame('opus', undefined, plain)));
  it.it.remove(1, 2);
  assert.equal(await it.encrypt(frame('opus', undefined, plain)), null);
});

test('a sender lets a frame it keeps back for want of a key go out empty, so the encoder gets its buffer back', async () => {
  // a phone's encoder has so few output buffers that a frame kept back until the worker is collected stops it for good; an empty frame goes nowhere on the wire
  const it = new Cryptor();
  assert.deepEqual(await it.outOf('sends', true, frame('vp8', 'key', random(50))), [0], 'a sender without a key lets it go empty');
  for (const set of [() => { throw new Error('the frame is gone'); }, () => {}]) {
    const nasty = frame('vp8', 'key', random(50)), data = nasty.data;
    Object.defineProperty(nasty, 'data', { get: () => data, set });
    assert.deepEqual(await it.outOf('sends', true, nasty), [], 'one that can not be emptied is dropped');
  }
  // sound has no encoder of the phone
  assert.deepEqual(await it.outOf('sound', true, frame('opus', undefined, random(50))), [], 'sound is dropped');
  // a receiver is left as it is: what it can't decrypt stays kept back
  assert.deepEqual(await it.outOf('reads', false, frame('vp8', 'key', random(50))), [], 'a receiver keeps it back');
  // and once it has the key, what is encrypted still goes out, not empty
  await it.it.key(1, 3, SECRET.slice(), true);
  assert.deepEqual((await it.outOf('sends', true, frame('vp8', 'key', random(50)))).map((one) => one > 0), [true]);
});

test('takes a number with two names for no codec at all, for ever', async () => {
  const page = new Page().offers();
  // what a server can answer to H264 with the same number
  const codecs = (...all) => ({ codecs: all.map(([payloadType, name]) => ({ payloadType, mimeType: `video/${name}` })) });
  page.pc.lines[1].sender.getParameters = () => codecs([102, 'VP8'], [96, 'vp8']);
  page.pc.lines[1].receiver.getParameters = () => codecs([102, 'H264'], [96, 'VP8']);
  page.run('extras.answered.slice(-1)[0]()');
  const [, told] = page.told.at(-1);
  const it = await Cryptor.with();
  it.it.codecs(told);
  // later descriptions don't make up for it
  it.it.codecs([[102, 'VP8']]);
  // zeros and a one in the middle would have been a start of H.264
  const plain = random(5000);
  plain.set([0, 0, 1, 0x65], 4000);
  const good = await it.encrypt(frame('vp8', 'key', plain, 96));
  assert.equal(hex(good.slice(0, 10)), hex(plain.slice(0, 10)));
  assert.ok(!hex(good).includes(hex(plain.slice(100, 130))));
  assert.equal(await it.decrypt(frame('vp8', 'key', good, 102)), null);
  assert.equal(await it.encrypt(frame('vp8', 'key', plain, 102)), null);
  assert.equal(it.reports.at(-1)[0], 'broken');
});

test('leaves nothing of H.264 readable but what comes before a picture', async () => {
  const slice = [0, 0, 0, 1, 0x65, ...random(60)];
  // something before the first unit, a unit that's no kind of settings, and a second picture's part
  for (const start of [[9], [0], [0, 0, 0, 0, 1, 0x67, 1], [...random(4000).map((b) => b | 128)], [0, 0, 1, 0x62, 5, 5], [0, 0, 0, 1, 0x78, 5], [0, 0, 1]]) {
    const it = await Cryptor.with();
    assert.equal(await it.encrypt(frame('h264', 'key', new Uint8Array([...start, ...slice]))), null, hex(new Uint8Array(start)).slice(0, 30));
    assert.equal(it.reports.at(-1)[0], 'broken');
  }
  for (const start of [[], [0, 0, 0, 1, 0x09, 0x10], [0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 3, 0, 0, 1, 0x06, 4]]) {
    const it = await Cryptor.with();
    assert.ok(await it.encrypt(frame('h264', 'key', new Uint8Array([...start, ...slice]))), hex(new Uint8Array(start)));
  }
});

test('is not kept busy by a frame that is made for that, and refuses one that is too large', async () => {
  const it = await Cryptor.with();
  const spiteful = new Uint8Array(4_000_000).map((_, i) => (i % 3 === 2 ? 3 : 0));
  spiteful.set([0, 0, 0, 1, 0x65, 0x88]);
  spiteful.set([12, 3], spiteful.length - 2);
  const time = async (data, codec) => { const from = performance.now(); assert.equal(await it.decrypt(frame(codec, 'key', data)), null); return performance.now() - from; };
  const usual = new Uint8Array(4_000_000).map((_, i) => i * 7 | 1);
  usual.set([0, 0, 0, 1, 0x65, 0x88]);
  usual.set([12, 3], usual.length - 2);
  // the best of several, in turns, as other tests run at the same time
  let took = Infinity, normal = Infinity;
  for (let i = 0; i < 8; i++) {
    took = Math.min(took, await time(spiteful, 'h264'));
    normal = Math.min(normal, await time(usual, 'h264'));
  }
  // it was some 27 times as long with a piece for each
  assert.ok(took < 10 * normal, `${took} ms, and ${normal} for a usual one`);
  // one that's too large isn't even looked at
  assert.equal(await it.decrypt({ type: 'key', getMetadata: () => ({ mimeType: 'video/H264' }), data: { byteLength: 30_000_000 } }), null);
  // which this side doesn't send either
  assert.equal(await it.encrypt(frame('vp8', 'key', new Uint8Array(9_000_000))), null);
  assert.match(it.reports.at(-1).join(' '), /^broken .*too large/);
});

test('takes no sound but Opus, by itself or in RED, as one byte of others would be heard', async () => {
  for (const [name, isTaken] of [['opus', true], ['red', true], ['PCMU', false], ['G722', false], ['telephone-event', false], ['CN', false]]) {
    const it = await Cryptor.with(), sound = random(60), about = () => ({ mimeType: 'audio/' + name });
    const sent = await it.encrypt({ data: sound.buffer.slice(0), getMetadata: about });
    assert.equal(!!sent, isTaken, name);
    assert.equal(it.reports.at(-1)[0] === 'broken', !isTaken, name);
    const theirs = await (await Cryptor.with()).encrypt(frame('opus', undefined, sound));
    assert.equal(hex(await it.decrypt({ data: theirs.buffer.slice(0), getMetadata: about })), isTaken ? hex(sound) : null, name);
  }
});

test('has the other side use no sound but Opus and RED either', () => {
  const page = new Page(), codecs = ['opus', 'red', 'G722', 'PCMU', 'PCMA', 'CN', 'telephone-event'].map((it) => ({ mimeType: 'audio/' + it }));
  page.context.RTCRtpReceiver = { getCapabilities: (kind) => (kind === 'audio' ? { codecs } : null) };
  page.run('taken = null; setups.audio({ setCodecPreferences: (all) => { taken = all; } })');
  assert.deepEqual(page.context.taken.map((it) => it.mimeType), ['audio/opus', 'audio/red']);
});

test('has a new key once nothing goes on with the old one', async () => {
  const it = await Cryptor.with(SECRET, 3), order = [];
  // a frame that takes its time is under way when the key changes
  let go;
  const slow = it.encryptsSlowly(new Promise((done) => { go = done; }));
  const sent = it.encrypt(frame('opus', undefined, random(20))).then((data) => { order.push('sent with ' + data.at(-1)); });
  await slow;
  const changed = it.it.key(1, 4, random(16), true).then(() => { order.push('changed'); });
  await later(100);
  assert.deepEqual(order, []);
  go();
  await Promise.all([sent, changed]);
  assert.deepEqual(it.reports.at(-1), ['ready', 1, true]);
  assert.equal(order.indexOf('changed') >= 0 && it.lines.get('sends').out.length === 0, true);
  assert.equal((await it.encrypt(frame('opus', undefined, random(20)))).at(-1), 4);
});

test('forgets a key that is replaced or removed, and the secret of each', async () => {
  const it = await Cryptor.with(), plain = random(50), old = await it.encrypt(frame('opus', undefined, plain));
  assert.equal(hex(await it.decrypt(frame('opus', undefined, old))), hex(plain));
  const secret = random(32);
  // one that isn't used yet only decrypts
  await it.it.key(1, 5, secret, false);
  assert.equal(hex(secret), '00'.repeat(32));
  assert.equal((await it.encrypt(frame('opus', undefined, plain))).at(-1), 3);
  await it.it.key(1, 3, random(32), true);
  assert.equal(await it.decrypt(frame('opus', undefined, old)), null);
  const theirs = await Cryptor.with(random(16), 5);
  await it.it.key(1, 5, SECRET.slice(), false);
  const fifth = await (await Cryptor.with(SECRET, 5)).encrypt(frame('opus', undefined, plain));
  assert.equal(await it.decrypt(frame('opus', undefined, await theirs.encrypt(frame('opus', undefined, plain)))), null);
  assert.equal(hex(await it.decrypt(frame('opus', undefined, fifth))), hex(plain));
  it.it.remove(1, 5);
  assert.equal(await it.decrypt(frame('opus', undefined, fifth)), null);
});

/** What WebRTC makes of an SDP, as far as it's looked at: it only takes a line feed for the end of a line, the last mid of each part, and leaves out what it doesn't know */
function reads(sdp) {
  const parts = [[]];
  for (const line of sdp.split('\n').map((it) => it.replace(/\r$/, ''))) {
    if (line.startsWith('m=')) parts.push([line]);
    const part = parts.at(-1);
    if (line.startsWith('a=mid:')) part.mid = line;
    else if (/^a=(msid:|ssrc|sendrecv$|sendonly$|recvonly$|inactive$|bundle-only$|fmtp:)/.test(line)) part.push(line);
  }
  return parts.map((part, i) => (i ? [part[0], part.mid, ...part.slice(1)] : ['v=0'])).flat().join('\r\n') + '\r\n';
}

/** A page with the scripts for media and encryption, with this side's lines; `has` leaves out what a web view may not have, and `change` changes a script */
class Page {
  posts = [];
  /** What the worker was told */
  told = [];
  workers = [];
  timers = [];
  /** What a connection was given of the other side's descriptions: the type, or `trial` if it was only the one that tries them */
  given = [];
  /** What the worker has to say that it runs, by the names it was given: a line and which way */
  runs = [];

  constructor({ has = {}, change = (code) => code } = {}) {
    const page = this;
    const parameters = { codecs: [] };
    class Sender { track = null; async replaceTrack(track) { this.track = track; } getParameters() { return parameters; } }
    class Receiver { constructor(kind) { this.track = { kind }; } getParameters() { return parameters; } }
    if (has.streams !== false) for (const end of [Sender, Receiver]) end.prototype.createEncodedStreams = function () { this.piped = true; return { readable: {}, writable: {} }; };
    const context = {
      TinyWebRtcBridge: { post: (text) => { const [head, ...rest] = text.split('\n'); page.posts.push(`${head.split(' ')[0]} ${rest.join(' ')}`); } },
      setTimeout: (block, ms) => page.timers.push({ block, ms }),
      performance,
      isSecureContext: has.address !== false, crypto: has.subtle === false ? {} : crypto,
      RTCRtpSender: Sender, URL: { createObjectURL: (it) => it }, Blob: class { constructor([text]) { this.text = text; } },
      Worker: class {
        constructor(code) { if (has.worker === false) throw new Error('No workers'); this.code = code.text; page.workers.push(this); }
        postMessage(it, moved) { page.told.push(it); if (moved) page.moved = moved; if (it[0] === 'run') page.runs.push(it[3]); }
        terminate() { this.isOver = true; }
      },
      RTCPeerConnection: class {
        lines = [];
        local = null;
        remote = { sdp: 'v=0\r\n' };
        state = 'stable';
        constructor(configuration) { if (!page.pc) { page.configuration = configuration; page.pc = this; } }
        // the class's own, as in a web view
        get localDescription() { return this.local; }
        get remoteDescription() { return this.remote; }
        get signalingState() { return this.state; }
        addEventListener() {}
        close() {}
        async setLocalDescription() {}
        // one after another, and the page hears of each before the next one counts for it
        setRemoteDescription(it) {
          const mine = this.taking ? this.taking.then(() => new Promise((done) => { setImmediate(done); })).then(() => this.take(it)) : this.take(it), end = mine.catch(() => {});
          this.taking = end;
          end.then(() => { if (this.taking === end) this.taking = null; });
          return mine;
        }
        async take({ type, sdp }) {
          page.given.push([this === page.pc ? type : 'trial', sdp]);
          this.remote = { type, sdp: reads(sdp) };
          this.remote.sdp.split('\r\nm=').slice(1).forEach((part) => {
            const mid = /\r\na=mid:([^\r]*)/.exec(part)?.[1];
            if (this !== page.pc || type !== 'offer') return;
            const line = this.lines.find((it) => it.mid === mid && !it.stopped);
            if (!/^\S+ 0 (?![^]*a=bundle-only)/.test(part)) (line || this.addTransceiver(part.split(' ')[0])).mid = mid;
            // one that's turned down
            else if (line) Object.assign(line, { stopped: true, direction: 'stopped' });
          });
        }
        getTransceivers() { return this.lines; }
        async getStats() { return new Map(); }
        addTransceiver(kind, { direction } = {}) { const it = { mid: String(this.lines.length), direction, stopped: false, sender: new Sender(), receiver: new Receiver(kind) }; this.lines.push(it); return it; }
        createDataChannel() { return {}; }
      },
      MediaStream: class {}, Audio: class { play() { return Promise.resolve(); } pause() {} }, document: { addEventListener() {}, createElement: () => ({ play: () => Promise.resolve() }) }, addEventListener() {},
      navigator: { userAgent: has.webkit ? 'iPhone' : `Chrome/${has.chrome || 159}.0` }, atob, btoa, Uint8Array,
    };
    if (has.transform !== false) context.RTCRtpScriptTransform = class { constructor(worker, options) { this.options = options; page.runs.push(options[2]); } };
    context.window = context;
    vm.createContext(context);
    this.context = context;
    this.run([['channels', 'PeerPage'], ['peer', 'PeerPage'], ['media', 'PeerPage'], ['senders', 'PeerPage'], ['limits', 'PeerPage'], ['playing', 'PeerPage'], ['audio', 'PeerPage'], ['outputs', 'PeerPage'], ['sound', 'PeerPage'], ['video', 'VideoScript'], ['pictures', 'VideoScript'], ['cryptor', 'PeerPage'], ['covers', 'PeerPage'], ['encryption', 'PeerPage']].map((it) => change(script(...it), it[0])).join('\n'));
    this.run('wants = { audio: { most: 2, sends: true }, video: { most: 2, sends: true } }; setups.video = null');
  }

  run(code) { return vm.runInContext(code, this.context); }

  /** Makes the first offer as far as the lines, which the worker takes */
  offers() {
    this.run('connect({}); each("offering")');
    this.takes();
    return this;
  }

  /** Has the worker say that it runs all it was given, and answer everything */
  takes() {
    this.runs.splice(0).forEach((it) => this.hears('running', it));
    while (this.answers());
  }

  /** Has the worker answer what it was asked, and returns how much that was */
  answers() {
    const all = this.told.filter(([what]) => what === 'echo');
    this.told = this.told.filter(([what]) => what !== 'echo');
    all.forEach(([, name, left]) => this.hears('echo', name, left));
    return all.length;
  }

  hears(...what) { this.workers.at(-1).onmessage({ data: what }); }
}

test('has every line go through the worker before anything can be sent in it', async () => {
  for (const has of [{}, { transform: false }]) {
    const page = new Page({ has }).offers();
    const isGuarded = (end) => (has.transform === false ? end.piped : !!end.transform);
    assert.equal(page.configuration.encodedInsertableStreams, true);
    assert.equal(page.pc.lines.length, 2);
    for (const line of page.pc.lines) assert.ok(isGuarded(line.sender) && isGuarded(line.receiver) && line.sender.track === null);
    // the other side's lines, before the answer to its offer
    page.pc.addTransceiver('video');
    page.run('theirs = ""; each("answering", pc.getTransceivers())');
    page.takes();
    assert.ok(isGuarded(page.pc.lines[2].sender) && isGuarded(page.pc.lines[2].receiver));
    // each of them only once, as web views refuse a second time
    assert.equal(page.told.filter(([what]) => what === 'run').length, has.transform === false ? 6 : 0);
  }
});

test('makes no offer or answer before the worker takes every line, which it only does with its second answer', async () => {
  for (const has of [{}, { transform: false }]) {
    for (const [what, when] of [['offering', []], ['answering', ['1 sends', '1 receives', '2 sends', '2 receives']]]) {
      const page = new Page({ has });
      if (what === 'answering') {
        page.offers();
        page.pc.addTransceiver('audio');
      } else page.run('connect({})');
      const line = page.run(`waited = false; theirs = ''; Promise.all(each('${what}', pc.getTransceivers())).then(() => { waited = true; }); pc.getTransceivers().slice(-1)[0]`);
      const isReady = async () => { await soon(); return page.context.waited; };
      const tries = () => line.sender.replaceTrack({ kind: 'audio' }).then(() => true, () => false);
      assert.ok(page.runs.every((it) => !when.includes(it)) && page.runs.length === (what === 'offering' ? 4 : 2));
      const [last, ...others] = page.runs.splice(0).reverse();
      others.forEach((it) => page.hears('running', it));
      while (page.answers());
      assert.equal(await isReady(), false);
      page.hears('running', last);
      assert.equal(await isReady(), false);
      assert.equal(page.answers(), 1);
      // Safari has only told the worker to go on by now
      assert.equal(await isReady(), false);
      page.hears('ready', 0, true);
      if (last.endsWith('sends')) assert.equal(await tries(), false);
      assert.equal(page.answers(), 1);
      assert.equal(await isReady(), true);
      assert.equal(await tries(), true);
    }
  }
});

/** A part of an SDP for a line in which the other side sends from the source `source`, unless `rest` says something else */
const part = (kind, mid, source, rest = '') => `m=${kind} 9 X 0\r\na=mid:${mid}\r\na=msid:anna t\r\na=ssrc-group:FID ${source} 9\r\na=ssrc:${source} cname:c\r\n${rest}`;

/** What the web view is told of each line in `sdp`: its mid, what the other side does in it, and the sources, with `*` for one that was made up */
const lines = (sdp) => sdp.split(/^m=/m).slice(1).map((it) => [/^a=mid:(.*)\r$/m.exec(it)[1], (/^a=(sendrecv|sendonly|recvonly|inactive)\r$/m.exec(it) || [, 'sendrecv'])[1],
  ...(/^a=(msid|ssrc):/m.test(it) ? [] : ['-']),
  ...Array.from(it.matchAll(/^a=ssrc:(\d+) cname:(.*)\r$/gm), ([, source, name]) => (name === '-' ? '*' : source))].join(' '));

/** Has a page answer offers as peer.js does: tried first, and then on the connection; gives what the connection was given, or why it refused */
function answering() {
  const page = new Page({ change: quiet });
  page.run('connect({}); steps = null');
  return { page, answers: async (sdp) => {
    page.context.sdp = sdp;
    page.given.length = 0;
    let result = null;
    page.run(`(extras.checking.map((it) => it(sdp)).find((it) => it) ? Promise.reject(new Error(extras.checking.map((it) => it(sdp)).find((it) => it))) : attempt(sdp))
      .then(() => { theirs = sdp; return take(pc, 'offer', sdp); }).then(() => Promise.all(each('answering', pc.getTransceivers())))`).then(() => { result = 'done'; }, (e) => { result = e.message; });
    for (let i = 0; i < 6 && !result; i++) { await soon(); page.takes(); }
    const given = page.given.filter(([type]) => type !== 'trial').map(([, it]) => it);
    return result === 'done' ? given : [result, given.length];
  } };
}

/** For a page that isn't to show or play anything */
const quiet = (code, name) => (/audio|video/.test(name) ? `${code}\nplayers.${name}.start = () => {};` : code);

test('has every source of a new line go through the worker, also those the other side does not name', async () => {
  const { page, answers } = answering();
  const first = 'v=0\r\n' + part('audio', 0, 11) + part('video', 1, 12);
  // silent and without them until the worker has the lines, then with one that nobody sends from, or none for sound, and then as it is
  const given = await answers(first);
  assert.deepEqual(given.map(lines), [['0 sendrecv', '1 recvonly'], ['0 recvonly -', '1 recvonly *'], ['0 sendrecv 11', '1 sendrecv 12']]);
  assert.equal(given[2], first);
  // a line in use would be interrupted, so only the new one is without
  const second = first + part('audio', 2, 13);
  assert.deepEqual((await answers(second)).map(lines), [['0 sendrecv 11', '1 sendrecv 12', '2 sendrecv'], ['0 sendrecv 11', '1 sendrecv 12', '2 recvonly -'], ['0 sendrecv 11', '1 sendrecv 12', '2 sendrecv 13']]);
  assert.deepEqual(await answers(second), [second]);
  // one that was turned down and is taken up again is new, whatever it's called
  await answers(second.replace('audio 9', 'audio 0'));
  // the web view leaves it out once the answer is there
  page.pc.lines = page.pc.lines.filter((it) => !it.stopped);
  assert.deepEqual((await answers(second)).map((it) => lines(it)[0]), ['0 sendrecv', '0 recvonly -', '0 sendrecv 11']);
  // one that is silent is made safe as well, so that nothing has to be done once it isn't
  await answers(second + part('video', 5, 15, 'a=inactive\r\n'));
  assert.deepEqual(await answers(second + part('video', 5, 15)), [second + part('video', 5, 15)]);
  assert.deepEqual(page.posts.filter((it) => it.startsWith('failed')), []);
});

test('no line gets its sources before the worker has it', async () => {
  const page = new Page({ change: quiet });
  page.run("connect({}); theirs = 'v=0\\r\\n'");
  page.context.sdp = 'v=0\r\n' + part('audio', 0, 11);
  page.run("take(pc, 'offer', sdp)");
  await soon();
  assert.deepEqual([page.given.map(([, it]) => lines(it)), page.runs], [[['0 sendrecv']], ['1 sends', '1 receives']]);
  page.takes();
  await soon();
  assert.equal(page.given.length, 3);
});

test('does the same for the first answer that sends in a line of this side, but that WebKit never gets its sources', async () => {
  for (const webkit of [false, true]) {
    const page = new Page({ has: { webkit }, change: quiet }).offers();
    page.pc.lines.forEach((line, i) => { line.mid = String(i); });
    const answered = async (sdp) => { page.context.sdp = sdp; page.given.length = 0; await page.run("take(pc, 'answer', sdp)"); page.run("each('answered')"); return page.given.map(([type, it]) => [type, ...lines(it)]); };
    const heard = 'v=0\r\n' + part('audio', 0, 20) + part('video', 1, 21);
    assert.deepEqual(await answered(heard), webkit ? [['answer', '0 sendrecv', '1 sendrecv']]
      : [['pranswer', '0 sendrecv', '1 recvonly'], ['pranswer', '0 recvonly -', '1 recvonly *'], ['answer', '0 sendrecv 20', '1 sendrecv 21']]);
    // from then on nothing is played as it is, whatever is named
    assert.deepEqual(await answered(heard), [['answer', '0 sendrecv 20', '1 sendrecv 21']]);
    assert.deepEqual(page.posts.filter((it) => it.startsWith('failed')), []);
  }
});

test('refuses an offer whose lines WebRTC takes for others than they seem to be, or ends if that only shows then', async () => {
  const known = 'v=0\r\n' + part('audio', 0, 11), named = 'a=ssrc:66 cname:c\r\n';
  const tricks = [
    `m=audio 9 X 0\r\na=mid:0\r\na=mid:3\r\n${named}`,
    ...['\r', '\u2028', '\u2029'].map((end) => `m=audio 9 X 0\r\na=mid:3\r\na=x-foo:${end}m=audio${end}a=mid:0\r\n${named}`),
    // names and sources that the script would look for elsewhere
    ...['a=mid::3', 'a=mid mid:3', 'a=mid:3\r\na=ssrc::77 cname:c', 'a=mid:3\r\na=recvonlyx'].map((it) => `m=audio 9 X 0\r\n${it}\r\n${named}`),
    // in what WebRTC keeps as it is
    ...['\r', '\u2028'].map((end) => `m=audio 9 X 0\r\na=mid:3\r\na=fmtp:111 x=1${end}m=audio${end}a=mid:0\r\n${named}`),
  ];
  for (const trick of tricks) {
    const { page, answers } = answering();
    await answers(known);
    const [reason, given] = await answers(known + trick);
    assert.match(reason, /odd line breaks|several names|in an odd way/, trick);
    assert.equal(given, 0, 'The connection got to see it');
    // and goes on
    const next = known + part('audio', 4, 14);
    assert.equal((await answers(next)).at(-1), next);
  }
  // if nobody looked at the text
  const { page, answers } = answering();
  await answers(known);
  page.run('oddityOf = () => undefined; extras.checking.length = 0');
  assert.match((await answers(known + tricks[0]))[0], /What comes in the line 3 could be played/);
  assert.match(page.posts.at(-1), /^failed Error: What comes in the line 3 could be played/);
});

test('ends if an offer can not be answered or taken back, as WebRTC would make its lines anew', async () => {
  const { page } = answering();
  await page.run("pc.setRemoteDescription({ type: 'rollback' }).then(() => { said = ''; }, (e) => { said = e.message; })");
  assert.match(page.run('said'), /takes no rollback/);
  await page.run("pc.setLocalDescription({ type: 'rollback' }).then(() => { said = ''; }, (e) => { said = e.message; })");
  assert.match(page.run('said'), /takes no rollback/);
  for (const [state, isAsked, ends] of [['stable', false, false], ['have-local-offer', true, false], ['have-local-offer', false, true], ['have-remote-offer', false, true]]) {
    page.posts.length = 0;
    page.pc.state = state;
    page.run(`asked = ${isAsked ? '{}' : 'null'}; each('refused')`);
    assert.equal(page.posts.some((it) => /^failed An offer failed/.test(it)), ends, state);
  }
});

test('ends if the web view refuses an offer that turns a line down though another connection took it, and takes no other one until it is closed', async () => {
  const known = 'v=0\r\n' + part('audio', 0, 11) + part('video', 1, 12), refuses = (page) => {
    const take = page.pc.take;
    page.pc.take = async function (it) { page.pc.take = take; page.given.push(['refused', it.sdp]); throw new Error('Not like this'); };
  };
  for (const [next, ends] of [[known.replace('video 9', 'video 0'), true], [known, false]]) {
    const { page, answers } = answering();
    await answers(known);
    refuses(page);
    assert.deepEqual(await answers(next), ['Not like this', 1]);
    assert.equal(page.posts.some((it) => /^failed Error: A refused offer or answer turned a line down/.test(it)), ends);
    assert.deepEqual(await answers(known), ends ? ['The connection failed', 0] : [known]);
  }
});

test('takes the next offer only once the first one is answered, though the app gave up on that', async () => {
  const page = new Page({ change: quiet });
  const first = 'v=0\r\n' + part('audio', 0, 11), second = first + part('audio', 1, 12);
  const Connection = Object.getPrototypeOf(page.context.RTCPeerConnection.prototype), take = Connection.setRemoteDescription;
  // a web view takes one description after another; the second offer takes a while
  let go = null, last = Promise.resolve();
  Object.assign(Connection, {
    setRemoteDescription(it) {
      if (this !== page.pc) return take.call(this, it);
      return last = last.then(async () => {
        if (lines(it.sdp).length === 2 && !go) await new Promise((done) => { go = done; });
        await take.call(this, it);
      });
    },
    async createAnswer() { return { type: 'answer', sdp: 'v=0\r\n' }; },
    async setLocalDescription(it) { this.local = it; },
  });
  page.run(`answer({}, ${JSON.stringify(first)})`);
  await soon();
  page.run(`answerAgain(1, ${JSON.stringify(second)})`);
  await soon();
  // the worker only has the first line now
  for (let i = 0; i < 12; i++) {
    page.takes();
    await soon();
    if (i > 2 && go) go();
  }
  assert.deepEqual(page.posts.filter((it) => /^(failed|rejected)/.test(it)), []);
  assert.deepEqual(page.given.filter(([type]) => type !== 'trial').map(([, sdp]) => lines(sdp).length), [1, 1, 1, 2, 2, 2]);
});

test('gives the web view each description only once it is done with the one before, and none of this side after one that ended the connection', async () => {
  const known = 'v=0\r\n' + part('audio', 0, 11) + part('video', 1, 12), gone = known.replace('video 9', 'video 0');
  for (const isOwnFirst of [true, false]) {
    const { page, answers } = answering();
    await answers(known);
    await page.run("steps = Promise.resolve(); pc.local = { type: 'answer', sdp: 'v=0\\r\\n' }; pc.state = 'stable'");
    const Connection = Object.getPrototypeOf(page.context.RTCPeerConnection.prototype), take = Connection.setRemoteDescription, happened = [];
    const slowly = async (what) => { happened.push(what); for (let i = 0; i < 5; i++) await new Promise(setImmediate); };
    Object.assign(Connection, {
      async createOffer() { return { type: 'offer', sdp: 'v=0\r\no=- 7 2 IN IP4 127.0.0.1\r\n' }; },
      async setLocalDescription(it) { await slowly('own'); Object.assign(this, { local: it, state: 'have-local-offer' }); happened.push('own is there'); },
      async setRemoteDescription(it) { if (this !== page.pc) return take.call(this, it); await slowly('theirs'); happened.push('theirs is refused'); throw new Error('Not like this'); },
    });
    const [own, other] = ['offerAgain(1)', `${isOwnFirst ? 'accept' : 'answerAgain'}(2, ${JSON.stringify(gone)})`];
    page.run(isOwnFirst ? `${own}; ${other}` : `${other}; ${own}`);
    for (let i = 0; i < 12; i++) { page.takes(); await soon(); }
    assert.ok(page.posts.some((it) => /^failed Error: A refused offer or answer turned a line down/.test(it)), page.posts.join('\n'));
    assert.deepEqual(happened.filter((one, i) => one !== happened[i - 1]), isOwnFirst ? ['own', 'own is there', 'theirs', 'theirs is refused'] : ['theirs', 'theirs is refused']);
  }
});

test("sends no codec that can't be encrypted, also once the web view gets to see the sources", async () => {
  const { page, answers } = answering();
  // what a script after this one changes stays changed as well
  page.run("const before = prepare; prepare = (sdp) => before(sdp).replace('level-1', 'level-2')");
  const codecs = (av1, level) => `m=video 9 X ${av1 ? '45 46 ' : ''}96\r\na=mid:0\r\n${av1 ? 'a=rtpmap:45 AV1/90000\r\na=rtpmap:46 rtx/90000\r\na=fmtp:46 apt=45\r\n' : ''}a=rtpmap:96 VP8/90000\r\na=fmtp:96 ${level}\r\n`;
  const sources = 'a=ssrc:12 cname:c\r\n';
  const given = await answers('v=0\r\n' + codecs(true, 'level-1') + sources);
  assert.ok(given.every((it) => it.startsWith('v=0\r\n' + codecs(false, 'level-2'))));
  assert.equal(given.at(-1), 'v=0\r\n' + codecs(false, 'level-2') + sources);
});

test('goes on after a line that ended, though it still names its sources', async () => {
  const { page, answers } = answering();
  const ended = 'v=0\r\n' + part('audio', 0, 11) + part('audio', 1, 12).replace('audio 9', 'audio 0');
  await answers('v=0\r\n' + part('audio', 0, 11) + part('audio', 1, 12));
  for (let i = 0; i < 2; i++) assert.equal((await answers(ended)).at(-1), ended);
  // one that only goes along with another line isn't over
  const along = ended + part('audio', 3, 66, 'a=bundle-only\r\n').replace('audio 9', 'audio 0');
  assert.deepEqual((await answers(along)).map((it) => lines(it)[2]), ['3 sendrecv', '3 recvonly -', '3 sendrecv 66']);
});

test('sends a track that is started while a new line waits for the worker once it has it, and tells the truth about it', async () => {
  // what the page has for the microphone, so far without a device
  const asks = () => {
    const page = new Page().offers(), tracks = [];
    page.context.navigator.mediaDevices = { getUserMedia: async () => { const track = { live: true, stop() { this.live = false; } }; tracks.push(track); return { getAudioTracks: () => [track] }; } };
    page.hears('ready', 0, true);
    const line = page.pc.addTransceiver('audio');
    page.context.line = line;
    page.run("theirs = ''; Promise.all(each('answering', pc.getTransceivers())); media.audio = line; startMicrophone(7, true)");
    return { page, line, tracks, told: () => page.posts.filter((it) => /^(accepted|rejected|microphone)/.test(it)) };
  };
  {
    const { page, line, tracks, told } = asks();
    await soon();
    assert.deepEqual([line.sender.track, tracks[0].live, told()], [null, true, []]);
    page.takes();
    await soon();
    assert.deepEqual([line.sender.track, tracks[0].live, told()], [tracks[0], true, ['microphone ON', 'accepted ']]);
  }
  // stopped, started anew, or closed meanwhile
  for (const what of ['stopMicrophone()', 'startMicrophone(8, true)', "each('closing')"]) {
    const { page, line, tracks, told } = asks();
    await soon();
    page.run(what);
    await soon();
    if (!what.includes('closing')) page.takes();
    await soon();
    assert.equal(tracks[0].live, false, what);
    assert.ok(told().some((it) => it.startsWith('rejected It was turned off')), what);
    assert.equal(line.sender.track, tracks[1] || null, what);
  }
});

test('fails if a line can not be guarded, and takes it for none that is', async () => {
  for (const [end, has] of [['sender', {}], ['receiver', {}], ['sender', { transform: false }], ['receiver', { transform: false }]]) {
    const page = new Page({ has }).offers(), line = page.pc.addTransceiver('video');
    if (has.transform === false) line[end].createEncodedStreams = () => { throw new Error('Too late'); };
    else Object.defineProperty(line[end], 'transform', { set() { throw new Error('Too late'); } });
    let isDone = false;
    page.run("theirs = ''; Promise.all(each('answering', pc.getTransceivers()))").then(() => { isDone = true; });
    page.takes();
    await soon();
    assert.equal(isDone, false);
    assert.match(page.posts.at(-1), /^failed Encrypting failed: Error: Too late/);
    page.context.line = line;
    assert.equal(page.run('nameOf(line)'), undefined);
  }
});

test('sends no track in a line that does not go through the worker', async () => {
  const page = new Page().offers();
  page.hears('ready', 0, true);
  const line = page.pc.addTransceiver('video'), track = { kind: 'video' };
  await assert.rejects(line.sender.replaceTrack(track), /wouldn't be encrypted/);
  assert.equal(line.sender.track, null);
  // which is what the library uses
  await assert.rejects(page.run('media.video = pc.getTransceivers()[2]; transmit')('video', track));
  assert.equal(line.sender.track, null);
  await line.sender.replaceTrack(null);
});

test('keeps tracks until there is a key, and only the last of each line', async () => {
  const page = new Page().offers(), [audio, video] = page.pc.lines.map((it) => it.sender);
  const [first, second, voice] = [{ kind: 'video' }, { kind: 'video' }, { kind: 'audio' }];
  await video.replaceTrack(first);
  await video.replaceTrack(second);
  await audio.replaceTrack(voice);
  await audio.replaceTrack(null);
  assert.deepEqual([audio.track, video.track], [null, null]);
  page.hears('ready', 0, true);
  assert.deepEqual([audio.track, video.track], [null, second]);
  await audio.replaceTrack(voice);
  assert.equal(audio.track, voice);
  // the next key changes nothing
  page.hears('ready', 0, true);
  assert.deepEqual([audio.track, video.track], [voice, second]);
});

test('fails in a web view that can not encrypt, before there is an offer', () => {
  for (const has of [{ transform: false, streams: false }, { transform: false, chrome: 108 }, { address: false }, { subtle: false }, { worker: false }]) {
    const page = new Page({ has });
    page.run('offer({}, "data", {}, "", [])');
    assert.match(page.posts.at(-1), has.worker === false ? /^failed .*No workers/ : /^failed .*can't encrypt audio and video/);
    assert.equal(page.pc, undefined);
  }
});

test('fails if the worker does not start, ends or can not go on sending', () => {
  const timeout = (page) => page.timers.filter((it) => it.ms === 20000).forEach((it) => it.block());
  for (const [what, breaks] of [
    ["didn't take a line", async (page) => { timeout(page); await later(1); }],
    ['its worker did', (page) => page.workers[0].onerror()],
    ['No key', (page) => page.hears('failed', '', 'No key')],
    ['No codec', (page) => page.hears('broken', '1', 'No codec')],
  ]) test(what, async () => {
    const page = new Page();
    page.run('connect({}); each("offering")');
    if (what !== "didn't take a line") page.takes();
    await breaks(page);
    await soon();
    assert.match(page.posts.at(-1), new RegExp(`^failed Encrypting failed: .*${what}`));
  });
  test('but not for a line that ended, also if the web view only says so at the end of the step', async () => {
    const page = new Page().offers();
    page.pc.lines[1].stopped = true;
    page.hears('broken', '2', 'It ended');
    page.context.line = page.pc.lines[0];
    page.run('step(5, () => later(1).then(() => { line.stopped = true; }))');
    page.hears('broken', '1', 'It ended');
    await soon();
    page.timers.filter((it) => it.ms === 1).forEach((it) => it.block());
    await soon();
    timeout(page);
    await later(1);
    assert.deepEqual(page.posts.filter((it) => it.startsWith('failed')), []);
  });
});

test('says of each track by itself whether it can be decrypted, also when a line goes on with somebody else', async () => {
  // nothing is to be shown here
  const page = new Page({ change: (code, name) => (name === 'video' ? `${code}\nplayers.video.start = () => {};` : code) }).offers();
  const it = await Cryptor.with(), plain = random(40), good = await it.encrypt(frame('vp8', 'delta', plain));
  const told = () => page.posts.filter((text) => text.startsWith('decrypted'));
  // what the page tells the worker, and what that says, which gets there later
  const follow = () => { const [what, ...all] = page.told.at(-1); it.it[what](...all); };
  const arrives = () => it.reports.splice(0).forEach((report) => page.hears(...report));
  it.lines.clear();
  const reads = (data) => it.through('2', false, frame('vp8', 'delta', data));
  // from before the page knows of anybody
  assert.ok(await reads(good));
  arrives();
  page.run('players.video.start({ key: 7, line: pc.getTransceivers()[1], stream: "anna" }, false)');
  follow();
  assert.ok(await reads(good));
  arrives();
  assert.deepEqual(told(), ['decrypted 7 3']);
  // anna's last ones are still on their way when ben takes over, who has another key
  assert.equal(await reads(plain), null);
  assert.ok(await reads(good));
  page.run('players.video.start({ key: 8, line: pc.getTransceivers()[1], stream: "ben" }, true)');
  follow();
  arrives();
  assert.equal(await reads(plain), null);
  arrives();
  assert.deepEqual(told(), ['decrypted 7 3', 'decrypted 7 ', 'decrypted 7 3', 'decrypted 8 ']);
});

test('only a voice that can be decrypted is looked at for whether it is heard, and that begins with it', () => {
  const page = new Page().offers();
  page.run('begins = 0; sounding.begin = () => { begins++; }');
  const looked = () => page.run('comesThrough(7)');
  assert.equal(looked(), false);
  page.hears('decrypted', 7, 0);
  assert.deepEqual([looked(), page.run('begins')], [true, 1]);
  page.hears('decrypted', 7, undefined);
  assert.deepEqual([looked(), page.run('begins')], [false, 1]);
});

test('closes where the web view can not encrypt', () => {
  const page = new Page({ has: { transform: false, streams: false } });
  page.run('offer({}, "data", {}, "", []); shut()');
  assert.equal(page.posts.at(-1), 'shut ');
});

test('fails if the worker is gone without a word, and not because the system held the page', async () => {
  const page = new Page().offers();
  const passes = async () => { page.timers.splice(0).filter((it) => it.ms === 10000).forEach((it) => it.block()); await soon(); };
  const failed = () => page.posts.filter((it) => it.startsWith('failed'));
  for (let i = 0; i < 5; i++) { await passes(); assert.equal(page.answers(), 1); }
  // a page that slept finds its timer due before the answer that waits for it
  await passes();
  await passes();
  assert.deepEqual(failed(), []);
  assert.equal(page.answers(), 2);
  for (let i = 0; i < 3; i++) await passes();
  assert.match(failed()[0], /Encrypting failed: its worker doesn't answer/);
  // and that's that
  const count = page.timers.length;
  await passes();
  assert.equal(failed().length, 1);
  assert.ok(page.timers.length <= count);
});

test('plays nothing of a line that does not go through the worker', () => {
  const page = new Page().offers();
  const line = page.pc.addTransceiver('audio');
  page.context.line = line;
  page.run('players.audio.start({ key: 9, line: line, stream: "" }, false)');
  assert.match(page.posts.at(-1), /^failed .*wouldn't be decrypted/);
  assert.equal(page.run('Array.from(guarded.values()).indexOf(line)'), -1);
});

test('hands keys on to the worker and keeps nothing of them', () => {
  const page = new Page().offers();
  page.run(`setKey(4, 2, '${btoa('0123456789abcdef')}', true); removeKey(5, 1)`);
  const [key, removed] = page.told.slice(-2);
  assert.deepEqual([key[0], key[1], key[2], Buffer.from(key[3]).toString(), key[4]], ['key', 4, 2, '0123456789abcdef', true]);
  assert.deepEqual([...removed], ['remove', 5, 1]);
  // moved, not copied
  assert.equal(page.moved[0], key[3].buffer);
  // the first key is no step, and one that isn't used doesn't let tracks go
  page.pc.lines[0].sender.replaceTrack('track');
  page.hears('ready', 0, false);
  page.hears('ready', 5, false);
  assert.equal(page.pc.lines[0].sender.track, null);
  page.hears('ready', 4, true);
  assert.equal(page.pc.lines[0].sender.track, 'track');
  assert.deepEqual(page.posts.filter((it) => it.startsWith('accepted')), ['accepted ', 'accepted ']);
  page.run('each("closing")');
  assert.ok(page.workers[0].isOver);
});

test('takes the numbers of the codecs that WebRTC agreed on, not those in the text', () => {
  const page = new Page().offers();
  page.pc.remote = { sdp: 'v=0\r\na=rtpmap:96 H264/90000\r\n' };
  page.pc.lines[0].sender.getParameters = () => ({ codecs: [{ payloadType: 111, mimeType: 'audio/opus' }] });
  page.pc.lines[1].receiver.getParameters = () => ({ codecs: [{ payloadType: 96, mimeType: 'video/VP8' }] });
  page.run('extras.answered.slice(-1)[0]()');
  assert.equal(JSON.stringify(page.told.at(-1)[1]), '[[111,"opus"],[96,"VP8"]]');
});

test('has a worker whose code runs by itself', async () => {
  const page = new Page().offers(), posted = [];
  const worker = { crypto, TransformStream, TextEncoder, Uint8Array, postMessage: (it) => posted.push(it) };
  vm.runInNewContext(page.workers[0].code, worker);
  worker.onmessage({ data: ['key', 1, 0, SECRET.slice(), true] });
  worker.onmessage({ data: ['nonsense'] });
  worker.onmessage({ data: ['echo', '1 sends', 1] });
  worker.onmessage({ data: ['key', 1, 1, SECRET.slice(), true] });
  for (let i = 0; i < 200 && posted.length < 4; i++) await later(5);
  // a step that fails doesn't hold up those after it
  assert.deepEqual(posted.map(([what]) => what), ['ready', 'failed', 'echo', 'ready']);
});

test('no script sends a track in another way', () => {
  const folder = new URL('../commonMain/page/', import.meta.url);
  // The engine doesn't encrypt, and lets an app send its tracks as it likes. So none of its scripts may get into a page that encrypts.
  const engine = ['factory', 'tracks', 'cameras', 'lines', 'connection', 'rule'], pages = readFileSync(new URL('../commonMain/kotlin/org/morethansolitaire/tinywebrtc/PeerPage.kt', import.meta.url), 'utf8');
  assert.match(pages, /PageScripts\.ENCRYPTION/);
  engine.forEach((name) => assert.ok(!pages.includes(`PageScripts.${name.toUpperCase()}`), name));
  for (const name of readdirSync(folder).filter((it) => !engine.includes(it.slice(0, -3)))) {
    const code = readFileSync(new URL(name, folder), 'utf8');
    // layers.js is never in a page that encrypts, as PeerConfig refuses both: nobody has checked that each size goes through what encrypts
    assert.doesNotMatch(code, name === 'layers.js' ? /addTrack|addStream/ : /addTrack|addStream|sendEncodings/, name);
    for (const [, first] of code.matchAll(/addTransceiver\(([^,)]*)/g)) assert.equal(first, 'kind', `${name} adds a line with a track in it`);
    // null would have it go on without
    for (const [, value] of code.matchAll(/\.transform = ([^;]*)/g)) assert.match(value, /^new RTCRtpScriptTransform\(/, name);
  }
});
