// Tests of what has the engine's connections that encrypt play nothing as it is, whatever sources the other side names (page/covers.js), with a fake connection that knows of each line whether all
// its sources go through what decrypts. Real web views are asked in EngineTests.kt. Run with `node --test tiny-webrtc/src/pageTest/covers.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { FakeSources, own, page } from './engine.mjs';

const SCRIPT = own('covers');
/** How many ids the pages made up */
let made = 0;

/** The same numbers for the same seed, from 0 to 1 */
const chance = (seed) => () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };

/** The other side's description, with a line for each of `parts`: its mid, its direction, and the sources it names */
const theirs = (version, ...parts) => `v=0\r\no=- 1 ${version} IN IP4 127.0.0.1\r\n` + parts.map(([mid, direction, ...sources]) => `m=audio ${direction === 'gone' ? 0 : 9} UDP 111\r\na=mid:${mid}\r\na=${direction === 'gone' ? 'inactive' : direction}\r\na=rtpmap:111 opus/48000/2\r\n`
  + (direction.startsWith('send') ? `a=msid:them ${mid}\r\n` : '') + sources.map((it) => `a=ssrc:${it} cname:them\r\n`).join('')).join('');
const remote = (type, sdp) => `setRemote(${JSON.stringify({ type, sdp })})`;
const back = 'setRemote({ type: "rollback", sdp: "" })', backHere = 'setLocal({ type: "rollback", sdp: "" })';

/** The answer `sdp`, but with the other side sending nothing in lines in which this side receives nothing in the offer `own`, and the other way round, as WebRTC refuses that; servers know */
const fitting = (sdp, own) => sdp.split(/^(?=m=)/m).map((part) => {
  const mid = /^a=mid:.*\r$/m.exec(part)?.[0], line = mid && own.split(/^(?=m=)/m).find((it) => it.includes(mid)), way = line && /^a=(sendrecv|sendonly|recvonly|inactive)\r$/m.exec(line)?.[1];
  if (!way) return part;
  const heard = /recv/.test(way) ? part : part.replace(/^a=(ssrc|msid).*\r\n/gm, '').replace(/^a=sendrecv\r$/m, 'a=recvonly\r').replace(/^a=sendonly\r$/m, 'a=inactive\r');
  return /send/.test(way) ? heard : heard.replace(/^a=sendrecv\r$/m, 'a=sendonly\r').replace(/^a=recvonly\r$/m, 'a=inactive\r');
}).join('');

/** A page of this Chrome with the connection 1, which encrypts, and 2, which doesn't; `change` makes something else of the script */
function sealed(change = (it) => it, chrome = 124) {
  // nobody waits for long here
  const all = [], it = page({ connection: FakeSources, chrome });
  const { setTimeout: later } = it.context;
  it.context.setTimeout = (what, ms) => (ms === 50 ? setImmediate(what) : later(what, ms));
  // what the web view needs for it
  Object.assign(it.context, { RTCRtpScriptTransform: class {} });
  Object.assign(it.context.window, { RTCPeerConnection: class extends FakeSources { constructor() { super(); this.chrome = chrome; all.push(this); } }, isSecureContext: true, crypto: { subtle: {}, getRandomValues: (all) => all.fill(4242), randomUUID: () => `made-up-${++made}` }, RTCRtpScriptTransform: class {} });
  it.js('crypto = window.crypto; newTrack(7, {}, true); newTrack(8, {}, true); connections.clear(); sealed.add(1)');
  it.js(change(SCRIPT));
  // a page's window is its global object, which the fake one isn't
  it.context.RTCPeerConnection = it.context.window.RTCPeerConnection;
  all.length = 0;
  it.posts.length = 0;
  it.js('begin(1, {}, true); begin(2, {}, true)');
  let steps = 0;
  Object.assign(all[0], { told: () => it.last('lines'), run: (what) => it.js(what) });
  return Object.assign(it, {
    first: all[0], second: all[1],
    /** Does a step of a connection, and returns how it went */
    async does(what, number = 1) {
      const step = ++steps;
      it.js(`at(${number}).step(${step}, () => at(${number}).${what})`);
      const mine = () => it.posts.find((post) => new RegExp(`^${number} (un)?done ${step}\n`).test(post));
      for (let i = 0; i < 300 && !mine(); i++) await null;
      // it may wait a few times for what comes
      for (let i = 0; i < 60 && (!i || !mine()); i++) await new Promise(setImmediate);
      return mine()?.replace(` ${step}\n`, ' ').slice(2).split('\n')[0];
    },
  });
}

/**
 * A call in which both sides offer, with lines that come, pause, go on, end and are taken up again, and descriptions that nobody can take back; returns what would have been played as it is, and `<mid> silently` for what's only
 * decoded, but not in lines that were stopped before their answer was given: nothing can hold that back from 133 on. And `<mid> too loud`, `strays too loud` or `too quiet` for what's heard once it's decrypted, unlike the app has it
 */
async function call(it, random, isWhole = true) {
  const some = (...all) => all[Math.floor(random() * all.length)], leaked = [], mids = [];
  let version = 0, source = 10;
  // some servers don't say which stream and track it is
  const told = (...all) => { const sdp = theirs(...all); return random() < 0.2 ? sdp.replace(/a=msid:.*\r\n/g, '') : sdp; };
  it.first.isEarly = random() < 0.5;
  it.first.saysLine = some(true, false, 'at first');
  const refused = async (what) => { const how = await does(what); if (isWhole) assert.match(how, /^undone /); };
  const known = new Set();
  // the app plays a line, or changes how it does
  const turn = (line, place) => {
    if (line.direction === 'stopped') return;
    it.first.turn(line, place < 0.5 ? { volume: line.wants.volume ? 0 : 1 } : { isOn: !line.wants.isOn });
  };
  const does = async (what) => {
    const how = await it.does(what);
    if (it.first.lines.length && random() < 0.5) turn(some(...it.first.lines), random());
    leaked.push(...it.first.wrong(), ...it.first.plain(), ...it.first.silent().filter((line) => !known.has(line)).map((line) => `${line.mid} silently`));
    return how;
  };
  // the same with a description of the other side, but the app may stop a line a moment after WebRTC's function for it was called
  const takes = async (what) => {
    const stops = random() < 0.4, turns = random() < 0.3, place = random(), way = random(), moments = 1 + Math.floor(random() * 6);
    let isOver = false;
    it.first.setRemoteDescription = function (...all) {
      delete this.setRemoteDescription;
      this.lines.filter((line) => line.direction === 'stopped').forEach((line) => known.add(line));
      const taken = this.setRemoteDescription(...all);
      // before the page does anything for its lines
      taken.then(() => leaked.push(...this.wrong()), () => {});
      (async () => {
        for (let i = 0; i < moments; i++) await new Promise(setImmediate);
        const line = this.lines[Math.floor(place * this.lines.length)];
        if (isOver || !line) return;
        if (stops) line.stop(); else if (turns) turn(line, way);
      })();
      return taken;
    };
    const how = await does(what);
    isOver = true;
    delete it.first.setRemoteDescription;
    return how;
  };
  // the first line's sound comes from any source, which is named or not
  const send = () => { if (mids.length && random() < 0.5) it.first.sending.set(mids[0], random() < 0.5 ? source : source + 1); };
  const parts = () => (send(), mids).map((mid) => [mid, some('sendrecv', 'sendonly', 'sendonly', 'recvonly', 'inactive', 'gone'), ...(random() < 0.7 ? [++source] : [])]).map(([mid, way, ...ids]) => [mid, way, ...(way.startsWith('send') ? ids : [])]);
  if (random() < 0.6) it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  // one in which this side only sends at first
  if (it.first.lines.length && random() < 0.3) {
    it.js("at(1).setDirection(1, 'sendonly')");
    await does('setLocal(null)');
    await does(remote('answer', told(++version, ['0', 'recvonly'])));
    it.js("at(1).setDirection(1, 'sendrecv')");
    await does(remote('offer', told(++version, ['0', 'sendrecv', ++source])));
    await does('setLocal(null)');
  }
  for (let round = 0; round < 6; round++) {
    mids.splice(0, mids.length, ...it.first.lines.filter((line) => line.mid !== null).map((line) => line.mid));
    if (random() < 0.3) it.js(`at(1).addTransceiver(${10 + round}, 'audio', null, null, [], 'recvonly', [])`);
    if (random() < 0.3 && it.first.lines.length) it.js(`at(1).setDirection(${some(1, -1, -2)}, '${some('sendrecv', 'recvonly', 'sendonly', 'inactive')}')`);
    if (random() < 0.4 && it.first.lines.length) {
      await does('setLocal(null)');
      const names = it.first.lines.map((line) => line.mid);
      // either would take back this one, whose lines the other side doesn't know
      if (random() < 0.3) await refused(backHere);
      if (random() < 0.3) await refused(remote('offer', told(++version, ...parts())));
      if (random() < 0.2) await refused(remote('pranswer', told(++version, ...parts())));
      mids.splice(0, mids.length, ...names);
      if (random() < 0.2) it.first.lines[Math.floor(random() * it.first.lines.length)].stop();
      await takes(remote('answer', fitting(told(++version, ...parts()), it.first.localDescription?.sdp ?? '')));
      continue;
    }
    if (random() < 0.1 && it.first.lines.length) it.first.lines[Math.floor(random() * it.first.lines.length)].stop();
    if (random() < 0.7) mids.push(`m${++source}`);
    if (!mids.length) continue;
    await takes(remote('offer', told(++version, ...parts())));
    if (random() < 0.3) await refused(back);
    if (random() < 0.2) await takes(remote('offer', told(++version, ...parts())));
    await does('setLocal(null)');
  }
  return leaked;
}

test('in calls of all kinds, nothing is played as it is, whatever sources are named', async () => {
  let seen = 0;
  for (let seed = 1; seed <= 300; seed++) {
    const it = sealed(undefined, [109, 124, 133, 140, 159][seed % 5]), leaked = await call(it, chance(seed * 7919));
    assert.deepEqual([leaked, it.posts.filter((one) => /^1 failed/.test(one))], [[], []], `seed ${seed}`);
    seen += it.first.given.filter(({ sdp }) => /a=ssrc/.test(sdp)).length;
  }
  // the sources got there in the end
  assert.ok(seen > 300, seen);
});

/** Ways in which a server had its sound or pictures played as they are in calls that encrypt, each measured in Chrome (109 where it says so); the steps, with what the app does in between */
const WAYS = {
  'a line that was safe, an offer of this side, and one of the server instead of an answer': [
    (offer) => offer(1, ['a', 'sendonly', 5]), 'setLocal(null)', "at(1).addTrack(1, 7, 'mic', ['me'])", 'setLocal(null)', (offer) => offer(2, ['a', 'sendonly', 6])],
  'a line that was safe, an offer of this side that the app takes back, and one of the server': [
    (offer) => offer(1, ['a', 'sendonly', 5]), 'setLocal(null)', "at(1).addTrack(1, 7, 'mic', ['me'])", 'setLocal(null)', backHere, (offer) => offer(2, ['a', 'sendonly', 6]), 'setLocal(null)'],
  'an offer without sources that the app takes back, and one with some': [
    "at(1).addTrack(1, 7, 'mic', ['me'])", (offer) => offer(1, ['a', 'sendrecv']), back, (offer) => offer(2, ['a', 'sendrecv', 5]), 'setLocal(null)'],
  'an offer with sources that the app takes back, an offer of this side, and an answer': [
    "at(1).addTrack(1, 7, 'mic', ['me'])", (offer) => offer(1, ['a', 'sendrecv', 5]), back, 'setLocal(null)', (_, answer) => answer(2, ['0', 'sendrecv', 5])],
  'a line of this side that the first offer takes': ["at(1).addTrack(1, 7, 'mic', ['me'])", (offer) => offer(1, ['a', 'sendrecv', 5]), 'setLocal(null)'],
  'a first answer in which the server sends nothing yet, and an offer in which it does': [
    "at(1).addTrack(1, 7, 'mic', ['me'])", 'setLocal(null)', (_, answer) => answer(1, ['0', 'recvonly']), (offer) => offer(2, ['0', 'sendrecv', 5]), 'setLocal(null)'],
  'a first answer': ["at(1).addTrack(1, 7, 'mic', ['me'])", 'setLocal(null)', (_, answer) => answer(1, ['0', 'sendrecv', 5])],
  'a line that an offer turns down and the next one takes up before there is an answer': [
    (offer) => offer(1, ['a', 'sendonly', 5]), 'setLocal(null)', (offer) => offer(2, ['a', 'gone']), (offer) => offer(3, ['a', 'sendonly', 6]), 'setLocal(null)'],
  'a line that is turned down and taken up again while the server goes on sending': [
    (offer) => offer(1, ['a', 'sendonly', 5]), 'setLocal(null)', (offer) => offer(2, ['a', 'gone']), 'setLocal(null)', (offer) => offer(3, ['a', 'sendonly']), 'setLocal(null)'],
};
for (const [what, steps] of Object.entries(WAYS)) {
  test(`plays nothing as it is: ${what}`, async () => {
    for (const chrome of [109, 124, 133, 140, 159]) for (const isEarly of [false, true]) {
      const it = sealed(undefined, chrome);
      it.first.isEarly = isEarly;
      for (const step of steps) {
        const code = typeof step === 'string' ? step : step((...all) => remote('offer', theirs(...all)), (...all) => remote('answer', theirs(...all)));
        if (code.startsWith('at(')) it.js(code); else await it.does(code);
        assert.deepEqual(it.first.plain(), [], `Chrome ${chrome}${isEarly ? ', sent early' : ''}, after ${code}`);
      }
    }
  });
}

test('looks at lines that WebRTC writes with the port 0 although they are in use, as one of their candidates has it', async () => {
  const candidate = 'a=candidate:1 1 udp 2130706431 127.0.0.1 0 typ host\r\n';
  for (const chrome of [109, 124, 133, 140, 159]) for (const isEarly of [false, true]) for (const isAnswer of [false, true]) for (const isLater of [false, true]) {
    const it = sealed(undefined, chrome), name = `Chrome ${chrome}${isEarly ? ', sent early' : ''}, ${isAnswer ? 'answer' : 'offer'}${isLater ? ', candidate on its own' : ''}`;
    it.first.isEarly = isEarly;
    if (isAnswer) { it.js("at(1).addTrack(1, 7, 'mic', ['me'])"); await it.does('setLocal(null)'); }
    // it can also come by itself, while the description takes effect
    if (isLater) it.first.meanwhile = () => { if (it.first.remote && !it.first.remote.sdp.includes(candidate)) it.first.remote = { type: it.first.remote.type, sdp: it.first.remote.sdp + candidate }; };
    const sdp = theirs(1, ['0', 'sendrecv', 5]) + (isLater ? '' : candidate);
    assert.equal(await it.does(remote(isAnswer ? 'answer' : 'offer', sdp)), 'done ', name);
    if (!isAnswer) await it.does('setLocal(null)');
    assert.deepEqual(it.first.plain(), [], name);
    assert.equal(it.first.covered.size, 1, name);
  }
});

test('a line that the app stopped is no reason to end the call, and plays nothing', async () => {
  for (const isAsked of [false, true]) {
    const it = sealed();
    await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5], ['b', 'sendrecv', 6])));
    await it.does('setLocal(null)');
    if (isAsked) await it.does('setLocal(null)');
    it.first.lines[0].stop();
    // the server doesn't know yet
    assert.equal(await it.does(remote(isAsked ? 'answer' : 'offer', theirs(2, ...(isAsked ? [['a', 'sendonly', 5], ['b', 'sendonly', 6]] : [['a', 'sendrecv', 5], ['b', 'sendrecv', 6]])))), 'done ');
    assert.deepEqual([it.first.plain(), it.last('failed')], [[], undefined]);
  }
});

/** Has `what` happen once, while the connection's next description of this side takes effect */
const during = (it, what) => { const { start } = it.first; it.first.start = function () { delete this.start; start.call(this); what(); }; };

test('a line of its own offer that the app stops plays nothing of the sources that are named, whenever it does that', async () => {
  for (const chrome of [109, 124, 133, 140, 159]) for (const when of ['before the offer is set', 'while the offer is set', 'before the answer', 'while the answer is set']) for (const isEarly of [false, true]) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}, ${when}`;
    it.first.isEarly = isEarly;
    it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', []); at(1).addTransceiver(2, 'audio', null, null, [], 'recvonly', [])");
    const stop = () => it.js('at(1).stopLine(2)');
    if (when === 'before the offer is set') {
      await it.does('offer({})');
      stop();
      await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: it.last('done').split('\n').slice(1).join('\n') })})`);
    } else {
      if (when === 'while the offer is set') during(it, stop);
      await it.does('setLocal(null)');
    }
    if (when === 'before the answer') stop();
    let count = 0;
    if (when === 'while the answer is set') it.first.meanwhile = () => { if (++count === 2) stop(); };
    assert.equal(await it.does(remote('answer', theirs(1, ['0', 'sendonly', 5], ['1', 'sendonly', 6]))), 'done ', what);
    assert.deepEqual([it.first.lines[1].direction, it.first.plain(), it.last('failed')], ['stopped', [], undefined], what);
    assert.deepEqual(it.first.lines.map((one) => it.first.covered.has(one)), [true, false], what);
    // The web view still decodes what comes in one that's stopped before the answer is given, but in none that's stopped later. Measured right before the answer and in it.
    const isDecoded = [133, 140].includes(chrome) && ['while the offer is set', 'before the answer'].includes(when);
    assert.deepEqual(it.first.silent().map((line) => line.mid), isDecoded ? ['1'] : [], what);
    // WebRTC isn't told of the sources, and the other line is as ever
    assert.deepEqual(lines(it.first.given.at(-1)), ['0 sendonly 5', '1 inactive'], what);
  }
});

test('a line that was stopped before it had a channel plays without the step that names a source in it, where turning its track off does not reach WebRTC', async () => {
  for (const chrome of [133, 140, 144]) {
    const it = sealed((text) => { const next = text.replace('named === bare ? [bare, made] : [named, bare, made]', '[bare, made]'); assert.notEqual(next, text); return next; }, chrome);
    it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', []); at(1).addTransceiver(2, 'audio', null, null, [], 'recvonly', [])");
    await it.does('offer({})');
    it.js('at(1).stopLine(2)');
    await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: it.last('done').split('\n').slice(1).join('\n') })})`);
    await it.does(remote('answer', theirs(1, ['0', 'sendonly', 5], ['1', 'sendonly', 6])));
    assert.deepEqual(it.first.plain(), ['1 sound'], `Chrome ${chrome}`);
  }
});

test('plays nothing of the lines of a later answer, whether it names the right sources, others or none', async () => {
  for (const chrome of [109, 124, 133, 140, 144, 159]) for (const isEarly of [false, true]) for (const names of [[[5], [6]], [[], []], [[5], []], [[], [6]]]) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}, ${JSON.stringify(names)}`;
    it.first.isEarly = isEarly;
    for (const round of [1, 2]) {
      it.js(`at(1).addTransceiver(${round}, 'audio', null, null, [], 'recvonly', [])`);
      await it.does('setLocal(null)');
      const parts = names.slice(0, round).map((all, i) => [String(i), 'sendonly', ...all]);
      assert.equal(await it.does(remote('answer', theirs(round, ...parts))), 'done ', what);
      assert.deepEqual([it.first.plain(), it.last('failed'), it.first.lines.every((one) => it.first.covered.has(one))], [[], undefined, true], what);
    }
  }
});

test('takes several lines at once, with none, one or several streams each', async () => {
  for (const chrome of [109, 124, 133, 140, 144, 159]) for (const isOffer of [true, false]) for (const streams of [0, 1, 3]) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}, ${isOffer ? 'offers' : 'answers'}, ${streams} streams`;
    for (const round of [1, 2]) {
      if (!isOffer) {
        for (const key of [2 * round - 1, 2 * round]) it.js(`at(1).addTransceiver(${key}, 'audio', null, null, [], 'recvonly', [])`);
        await it.does('setLocal(null)');
      }
      const told = theirs(round, ...Array.from({ length: 2 * round }, (_, i) => [String(i), 'sendonly', 10 + i]))
        .replace(/^a=msid:them (\S+)\r\n/gm, (_, mid) => (streams ? Array.from({ length: streams }, (_, i) => `a=msid:s${mid}${i} t${mid}\r\n`).join('') : `a=msid:- t${mid}\r\n`));
      assert.equal(await it.does(remote(isOffer ? 'offer' : 'answer', told)), 'done ', what);
      if (isOffer) await it.does('setLocal(null)');
      assert.deepEqual([it.first.plain(), it.last('failed'), it.first.covered.size], [[], undefined, 2 * round], what);
    }
  }
});

test('the fake connection refuses what WebRTC does: the same track in two lines, two tracks in one, and sending where nothing is received', async () => {
  const told = (change, ...parts) => async () => {
    const it = sealed((text) => { const next = change(text); assert.notEqual(next, text); return next; });
    parts.forEach((way, i) => it.js(`at(1).addTransceiver(${i + 1}, 'audio', null, null, [], '${way}', [])`));
    await it.does('setLocal(null)');
    return it.does(remote('answer', theirs(1, ...parts.map((way, i) => [String(i), way === 'recvonly' ? 'sendonly' : 'recvonly']))));
  };
  assert.match(await told((it) => it.replace("'a=msid:- ' + crypto.randomUUID()", "'a=msid:- -'"), 'recvonly', 'recvonly')(), /Duplicate a=msid/);
  assert.match(await told((it) => it.replace('tracked(nameless(part))', "part + 'a=msid:- other\\r\\n'"), 'recvonly')(), /Two different track IDs/);
  assert.match(await told((it) => it.replace('? receiving(part) : part;', '? part : part;'), 'sendonly')(), /Incompatible receive direction/);
});

test('a line in which this side only sends, or nothing, is made safe like any, which neither side hears of', async () => {
  for (const chrome of [109, 124, 133, 140, 144, 159]) for (const way of ['sendonly', 'inactive']) for (const names of [[], [5]]) for (const isBeside of [false, true]) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}, ${way}, names ${names}`, answer = theirs(1, ['0', way === 'sendonly' ? 'recvonly' : 'inactive'], ...(isBeside ? [['1', 'sendonly', 7]] : []));
    it.first.isEarly = true;
    it.js(`at(1).addTransceiver(1, 'audio', 7, 'mic', ['me'], '${way}', [])`);
    if (isBeside) it.js("at(1).addTransceiver(2, 'audio', null, null, [], 'recvonly', [])");
    await it.does('setLocal(null)');
    const own = () => [it.first.localDescription.sdp, it.last('local')].map((sdp) => sdp.match(/^a=(sendrecv|sendonly|recvonly|inactive)(?=\r$)/gm)[0]);
    assert.deepEqual([own(), it.first.local.sdp.match(/^a=(sendrecv|recvonly)(?=\r$)/gm)[0]], [[`a=${way}`, `a=${way}`], way === 'sendonly' ? 'a=sendrecv' : 'a=recvonly'], what);
    assert.equal(await it.does(remote('answer', answer)), 'done ', what);
    assert.deepEqual([it.first.covered.has(it.first.lines[0]), it.first.lines[0].currentDirection, it.first.plain(), it.last('remote'), own()[0]], [true, way, [], `answer\n${answer}`, `a=${way}`], what);
    // the app's own offer is enough for WebRTC to play it
    it.js("at(1).setDirection(1, 'sendrecv')");
    await it.does('setLocal(null)');
    assert.deepEqual([it.first.plain(), it.first.local.sdp.includes(own()[0])], [[], true], what);
    const given = it.first.given.length;
    assert.equal(await it.does(remote('answer', theirs(2, ['0', 'sendrecv', ...names], ...(isBeside ? [['1', 'sendonly', 7]] : [])))), 'done ', what);
    assert.deepEqual([it.first.given.length - given, it.first.plain(), it.last('failed')], [1, [], undefined], what);
    // nor does it lose its names when it goes to only sending and back, as that would take its sound away
    it.js("at(1).setDirection(1, 'sendonly')");
    await it.does('setLocal(null)');
    const last = theirs(3, ['0', 'recvonly', ...names], ...(isBeside ? [['1', 'sendonly', 7]] : []));
    assert.equal(await it.does(remote('answer', last)), 'done ', what);
    assert.equal(it.first.given.at(-1).sdp, last, what);
  }
});

test('what a server names or sends in a new line in which this side receives nothing never gets to WebRTC, and the call goes on', async () => {
  for (const way of ['sendonly', 'inactive']) for (const [told, ...names] of [['sendrecv', 5], ['sendonly', 5], ['recvonly', 5], ['inactive', 5], ['sendrecv'], ['none', 5]]) {
    const it = sealed(undefined, 133), what = `${way}, ${told} ${names}`, isWrong = way === 'inactive' && ['sendrecv', 'recvonly', 'none'].includes(told);
    it.first.isEarly = true;
    it.js(`at(1).addTransceiver(1, 'audio', 7, 'mic', ['me'], '${way}', [])`);
    await it.does('setLocal(null)');
    const how = await it.does(remote('answer', theirs(1, ['0', told, ...names]).replace(/a=none\r\n/, '').replace(/^(a=ssrc)/m, 'a=msid:them 0\r\n$1').replace(/^(a=msid:them 0\r\n){2}/m, '$1')));
    // one that receives what nobody sends is refused by WebRTC, and leaves the connection as it was
    assert.match(how, isWrong ? /^undone .*Incompatible send direction/ : /^done /, what);
    assert.deepEqual([it.first.given.some(({ sdp }) => /^a=(ssrc|msid:them)/m.test(sdp)), it.first.plain(), it.last('failed')], [false, [], undefined], what);
    if (isWrong) continue;
    it.js("at(1).setDirection(1, 'sendrecv')");
    await it.does('setLocal(null)');
    assert.deepEqual([it.first.lines[0].source, it.first.plain()], [null, []], what);
  }
});

test('an answer whose lines have no mids is taken as WebRTC takes it, by their place', async () => {
  for (const chrome of [109, 133, 144, 159]) for (const ways of [['sendonly', 'recvonly'], ['sendrecv', 'inactive'], ['recvonly', 'sendonly']]) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}, ${ways}`, back = { sendonly: 'recvonly', recvonly: 'sendonly', sendrecv: 'sendrecv', inactive: 'inactive' };
    it.first.isEarly = true;
    ways.forEach((way, i) => it.js(`at(1).addTransceiver(${i + 1}, 'audio', null, null, [], '${way}', [])`));
    await it.does('setLocal(null)');
    const answer = theirs(1, ...ways.map((way, i) => [String(i), back[way], ...(/recv/.test(way) ? [5 + i] : [])])).replace(/^a=mid:.*\r\n/gm, '');
    assert.equal(await it.does(remote('answer', answer)), 'done ', what);
    assert.deepEqual([it.first.lines.map((line) => it.first.covered.has(line)), it.first.plain(), it.last('remote').replace(/^a=mid:.*\r\n/gm, ''), it.last('failed')], [[true, true], [], `answer\n${answer}`, undefined], what);
  }
});

test('WebRTC gets a line for pictures as the app has it, as it may not be able to decode what the device encodes, and takes the same answers', async () => {
  for (const chrome of [109, 124, 133, 140, 144, 159]) for (const way of ['sendonly', 'inactive']) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}, ${way}`, ways = ({ sdp }) => sdp.match(/^(m=\w+|a=(sendrecv|sendonly|recvonly|inactive)(?=\r$))/gm).map((text) => text.slice(2)).join(' ');
    [1, 2].forEach((key) => it.js(`at(1).addTransceiver(${key}, 'audio', null, null, [], '${way}', [])`));
    const asVideo = ({ type, sdp }) => ({ type, sdp: sdp.replace('m=audio', 'm=video') });
    await it.first.setLocalDescription(asVideo(await it.first.createOffer()));
    assert.deepEqual([it.first.local, it.first.localDescription].map(ways), [`video ${way} audio ${way === 'sendonly' ? 'sendrecv' : 'recvonly'}`, `video ${way} audio ${way}`], what);
    // from a server that says that it sends all the same, and does
    await it.first.setRemoteDescription(asVideo({ type: 'answer', sdp: theirs(1, ['0', 'sendonly', 5], ['1', 'sendonly', 6]) }));
    assert.deepEqual([ways(it.first.given.at(-1)), /^a=(ssrc|msid)/m.test(it.first.given.at(-1).sdp), it.first.plain(), it.first.covered.size], ['video inactive audio inactive', false, [], 2], what);
  }
});

test('whoever asks for the own description never sees what only WebRTC is told, while the next one is set or refused either', async () => {
  const it = sealed(), seen = [], ways = () => it.first.localDescription?.sdp.match(/^a=(sendrecv|sendonly|recvonly|inactive)(?=\r$)/gm).map((way) => way.slice(2)).join(' ');
  it.js("at(1).addTransceiver(1, 'audio', 7, 'mic', ['me'], 'sendonly', [])");
  await it.does('setLocal(null)');
  await it.does(remote('answer', theirs(1, ['0', 'recvonly'])));
  it.first.meanwhileOwn = () => {
    // candidates come at any time, and WebRTC puts them into the text
    if (it.first.local) it.first.local = { type: it.first.local.type, sdp: `${it.first.local.sdp}a=candidate:1\r\n` };
    seen.push(ways());
  };
  // which comes before the step is done, and has the page tell the app
  it.first.addEventListener('signalingstatechange', () => seen.push(`${it.first.signalingState}: ${ways()}`));
  it.js("at(1).addTransceiver(2, 'audio', null, null, [], 'inactive', [])");
  await it.does('setLocal(null)');
  assert.deepEqual([seen, it.first.local.sdp.includes('a=recvonly')], [['sendonly', 'have-local-offer: sendonly inactive', 'sendonly inactive'], true]);
  await assert.rejects(it.first.setLocalDescription({ type: 'offer', sdp: 'v=0\r\no=- 7 99 refused\r\n' }));
  assert.equal(ways(), 'sendonly inactive');
  await it.does(remote('answer', theirs(2, ['0', 'recvonly'], ['1', 'inactive'])));
  // the line that was opened before is one that this side really receives in now
  it.js("at(1).setDirection(1, 'sendrecv')");
  seen.length = 0;
  await it.does('setLocal(null)');
  assert.deepEqual(seen, ['sendonly inactive', 'have-local-offer: sendrecv inactive', 'sendrecv inactive']);
  const told = it.posts.filter((one) => /^1 local/.test(one)).map((one) => one.match(/^a=(sendrecv|sendonly|recvonly|inactive)(?=\r$)/gm).join(' ').replace(/a=/g, ''));
  assert.deepEqual(told.filter((one, i) => one !== told[i - 1]), ['sendonly', 'sendonly inactive', 'sendrecv inactive']);
});

test('an own offer is shown as the app has it also if that names itself in another way, or is set again', async () => {
  for (const chrome of [124, 133, 144, 159]) {
    const it = sealed(undefined, chrome), what = `Chrome ${chrome}`, way = ({ sdp }) => sdp.match(/^a=(sendrecv|sendonly|recvonly|inactive)(?=\r$)/gm).join(' '), given = () => way(it.first.local), shown = () => way(it.first.localDescription);
    // WebRTC keeps only the numbers
    const set = async (sdp) => { await it.first.setLocalDescription({ type: 'offer', sdp }); it.first.local = { type: 'offer', sdp: it.first.local.sdp.replace(/^o=.*(?=\r$)/m, (text) => `o=- ${text.split(' ').slice(1, 3).join(' ')} IN IP4 127.0.0.1`) }; };
    const answer = (...line) => it.first.setRemoteDescription({ type: 'answer', sdp: theirs(1, line) });
    it.js("at(1).addTransceiver(1, 'audio', 7, 'mic', ['me'], 'sendonly', [])");
    const offer = (await it.first.createOffer()).sdp.replace(/^o=- (\S+ \S+) .*(?=\r$)/m, 'o=me $1 IN IP6 ::1');
    await set(offer);
    assert.deepEqual([given(), shown()], ['a=sendrecv', 'a=sendonly'], what);
    await answer('0', 'recvonly');
    // refused, while WebRTC still has the first
    await assert.rejects(it.first.setLocalDescription({ type: 'offer', sdp: `${offer}a=refused\r\n` }));
    assert.deepEqual([given(), shown()], ['a=sendrecv', 'a=sendonly'], what);
    // one that says something else than what it was, and is refused too
    await assert.rejects(it.first.setLocalDescription({ type: 'offer', sdp: `${offer.replace('a=sendonly', 'a=sendrecv')}a=refused\r\n` }));
    assert.equal(shown(), 'a=sendonly', what);
    let seen;
    it.first.meanwhileOwn = () => { seen ??= shown(); };
    for (let i = 0; i < 3; i++) await set(offer);
    assert.deepEqual([seen, given(), shown(), Array.from(it.first.shut.values(), (all) => all.length)], ['a=sendonly', 'a=sendonly', 'a=sendonly', [1]], what);
    // what the other side names in a line that was made safe goes to WebRTC as it is
    await answer('0', 'recvonly', 5);
    assert.match(it.first.remoteDescription.sdp, /^a=ssrc:5 /m, what);
    // the same one again, but with it receiving by now
    await set(offer.replace('a=sendonly', 'a=sendrecv'));
    assert.deepEqual([given(), shown()], ['a=sendrecv', 'a=sendrecv'], what);
    await answer('0', 'sendrecv', 5);
    assert.deepEqual([shown(), it.first.plain()], ['a=sendrecv', []], what);
  }
});

test('nobody hears a new line before the whole answer is there, and what the app chose for it meanwhile counts then', async () => {
  for (const chrome of [109, 133, 144, 159]) for (const isRefused of [false, true]) {
    const it = sealed(undefined, chrome), heard = [];
    it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', []); at(1).addTransceiver(2, 'audio', null, null, [], 'recvonly', [])");
    const [first, second] = it.first.lines, really = () => [first.isOn ?? true, second.isOn ?? true];
    it.js('at(1).hear(2, false, 1)');
    assert.equal(await it.does('setLocal(null)'), 'done ');
    const plain = Object.getPrototypeOf(Object.getPrototypeOf(it.first)), real = plain.setRemoteDescription;
    plain.setRemoteDescription = function (to) {
      if (this === it.first) { heard.push(really()); it.js('at(1).hear(1, false, 1); at(1).hear(2, true, 1)'); }
      if (this === it.first && isRefused) return Promise.reject(new Error('No'));
      return real.call(this, to);
    };
    const said = await it.does(remote('answer', theirs(1, ['0', 'sendonly', 5], ['1', 'sendonly', 6])));
    plain.setRemoteDescription = real;
    assert.equal(/^done/.test(said), !isRefused, said);
    assert.ok(heard.length > 1 && heard.every((all) => !all[0] && !all[1]), `Chrome ${chrome}: ${JSON.stringify(heard)}`);
    assert.deepEqual([really(), first.receiver.track.enabled, second.receiver.track.enabled], [[false, true], false, true]);
  }
});

test('nobody hears a line of an answer that is refused halfway, as the connection ends first', async () => {
  const it = sealed(undefined, 144);
  it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
  assert.equal(await it.does('setLocal(null)'), 'done ');
  const [line] = it.first.lines, plain = Object.getPrototypeOf(Object.getPrototypeOf(it.first)), real = plain.setRemoteDescription, close = it.first.close;
  let heard;
  it.first.close = function () { heard = line.isOn ?? true; return close.call(this); };
  plain.setRemoteDescription = function (to) { return this === it.first && to.type === 'answer' ? Promise.reject(new Error('No')) : real.call(this, to); };
  const said = await it.does(remote('answer', theirs(1, ['0', 'sendonly', 5])));
  plain.setRemoteDescription = real;
  assert.ok(!/^done/.test(said), said);
  assert.equal(heard, false);
  assert.equal(line.receiver.track.enabled, true);
});

test('what the app stops while its offer takes effect is stopped right after, and its tracks stay on or off', async () => {
  const it = sealed();
  it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', []); at(1).addTransceiver(2, 'audio', null, null, [], 'recvonly', [])");
  const [first, second] = it.first.lines;
  second.receiver.track.enabled = false;
  during(it, () => { it.js('at(1).stopLine(1)'); assert.equal(first.direction, 'recvonly'); });
  assert.equal(await it.does('setLocal(null)'), 'done ');
  assert.deepEqual([first.direction, second.direction, first.receiver.track.enabled, second.receiver.track.enabled], ['stopped', 'recvonly', true, false]);
  // and from then on at once
  it.js('at(1).stopLine(2)');
  assert.equal(second.direction, 'stopped');
});

test('a line can be stopped after two of its offers took effect at once', async () => {
  const it = sealed();
  it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
  const offer = await it.first.createOffer();
  await Promise.all([it.first.setLocalDescription(offer), it.first.setLocalDescription(offer)]);
  const [line] = it.first.lines;
  it.js('at(1).stopLine(1)');
  assert.equal(line.direction, 'stopped');
});

test('closing while a description takes effect is no failure', async () => {
  const it = sealed();
  let count = 0;
  it.first.meanwhile = () => {
    if (++count !== 3) return;
    it.js('at(1).cut(); connections.delete(1)');
    throw new Error('It is closed');
  };
  it.js(`at(1).step(1, () => at(1).${remote('offer', theirs(1, ['a', 'sendrecv', 5]))})`);
  await it.settled();
  assert.deepEqual([it.last('failed'), it.last('undone')], [undefined, 'Error: It is closed']);
});

test('sound that the server sends before this side knows of it is heard once it is decrypted', async () => {
  const offer = (version, ...parts) => remote('offer', theirs(version, ...parts)), sound = ['a', 'sendonly', 5];
  const calls = {
    'a new line': [offer(1, sound), 'setLocal(null)'],
    'a line of this side': ["addTransceiver(1, 'audio', null, null, [], 'recvonly', [])", 'setLocal(null)', remote('answer', theirs(1, ['0', 'sendonly', 5]))],
    'one that is taken up again': [offer(1, sound), 'setLocal(null)', offer(2, ['a', 'gone']), 'setLocal(null)', offer(3, sound), 'setLocal(null)'],
  };
  for (const [what, steps] of Object.entries(calls)) for (const isOld of [false, true]) {
    // with a made-up source in between, as for pictures, WebRTC would drop all of it
    const it = sealed((text) => (isOld ? text.replace('/^audio/.test(part) ? nameless(part)', 'false ? nameless(part)').replace('one.isSound ? !one.isNamed && !one.hasTrack : one.isNamed', 'one.isNamed') : text));
    it.first.isEarly = true;
    for (const step of steps) if (step.startsWith('add')) it.js(`at(1).${step}`); else assert.equal(await it.does(step), 'done ', what);
    assert.deepEqual([it.first.deaf().length, it.first.plain()], [isOld ? 1 : 0, []], what);
  }
});

test('sound goes on when the other side changes its source, whichever of the old one and the offer comes last', async () => {
  const MID = 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\n';
  for (const [what, count, saysLine, claims] of [['it sends the mids', 3, true, true], ['it only says so', 3, false, true], ['it has no mids', 3, false, false], ['there is one line, without a mid', 1, false, false]]) {
    for (const isAnswer of [false, true]) {
      const it = sealed(), mids = ['0', '1', '2'].slice(0, count), of = {};
      it.first.saysLine = saysLine;
      const tells = async (version, type = 'offer') => {
        const sdp = theirs(version, ...mids.map((mid) => [mid, 'sendonly', of[mid]])), given = claims ? sdp.replace(/a=rtpmap/g, `${MID}a=rtpmap`) : sdp;
        assert.equal(await it.does(remote(type, given)), 'done ', what);
        assert.equal(it.last('remote'), `${type}\n${given}`, what);
        if (type === 'offer') await it.does('setLocal(null)');
      };
      mids.forEach((mid, i) => { of[mid] = 10 + i; it.first.sending.set(mid, 10 + i); });
      await tells(1);
      for (let round = 0; round < 6; round++) {
        const source = 100 + round;
        if (isAnswer) await it.does('setLocal(null)');
        of['0'] = source;
        if (round % 2) it.first.sending.set('0', source);
        it.posts.length = 0;
        await tells(2 + round, isAnswer ? 'answer' : 'offer');
        it.first.packets();
        it.first.sending.set('0', source);
        assert.deepEqual([mids.map((mid) => it.first.isHeard(mid)), it.first.plain(), it.last('failed')], [mids.map(() => true), [], undefined], `${what}, ${isAnswer ? 'answer' : 'offer'} ${round}`);
        // it's told the names unless the old one was seen to come in without
        assert.equal(it.first.given.at(-1).sdp.includes(`a=ssrc:${source} `), !!(round % 2) || !(saysLine || count < 2), `${what}, ${round}`);
        // and the app hears of nothing in between
        assert.deepEqual(it.posts.filter((one) => /^1 (lines|remote)/.test(one)).map((one) => one.split(/[\n ]/)[1]).filter((one, i, all) => one !== 'lines' || i > all.length), ['remote']);
      }
      // the same again changes nothing
      const before = it.first.given.length;
      if (isAnswer) await it.does('setLocal(null)');
      await tells(9, isAnswer ? 'answer' : 'offer');
      assert.deepEqual([it.first.given.length, it.first.isHeard('0')], [before + 1, true], what);
    }
  }
});

test('what the app makes silent stays so whatever comes in that line, whenever it does that and however the sources change', async () => {
  const how = {
    muted: [(it, line) => it.first.turn(line, { volume: 0 }), (it, line) => it.first.turn(line, { volume: 1 })],
    'turned off': [(it, line) => it.first.turn(line, { isOn: false }), (it, line) => it.first.turn(line, { isOn: true })],
    'turned off and muted': [(it, line) => it.first.turn(line, { isOn: false }) && it.first.turn(line, { volume: 0 }), (it, line) => it.first.turn(line, { volume: 1 }) && it.first.turn(line, { isOn: true })],
    'turned off, muted and turned on': [(it, line) => it.first.turn(line, { isOn: false }) && it.first.turn(line, { volume: 0 }) && it.first.turn(line, { isOn: true }), (it, line) => it.first.turn(line, { volume: 1 })],
    stopped: [(it, line) => line.stop()],
  };
  // the sources that the other side names one after another, and those that it sends from then
  const calls = { 'changes early': [[10, 10], [20, 20]], 'changes late': [[10, 10], [20, 10], [20, 20]], 'is named later': [[null, 10], [10, 10]], 'is named again after a pause': [[10, 10], [20, 10], [null, null], [20, 20]] };
  for (const [what, all] of Object.entries(calls)) {
    for (const [way, [off, on]] of Object.entries(how)) {
      for (const isAnswer of [false, true]) {
        // so many moments into the last description, or after it
        for (const moments of [0, 1, 2, 3, 5, 8, 12, null]) {
          const it = sealed(undefined, 159), name = `${what}, ${way} at ${moments}, ${isAnswer ? 'answer' : 'offer'}`;
          let line = null;
          const last = all.at(-1)[0], type = isAnswer ? 'answer' : 'offer';
          for (const [i, [named, sent]] of all.entries()) {
            const isLast = i === all.length - 1;
            if (isAnswer && i) await it.does('setLocal(null)');
            if (sent) it.first.sending.set('0', sent); else it.first.sending.delete('0');
            const sdp = theirs(i + 1, ['0', sent ? 'sendonly' : 'inactive', ...(named ? [named] : [])]), taken = it.does(remote(i ? type : 'offer', sdp));
            if (isLast && moments !== null) {
              for (let one = 0; one < moments; one++) await new Promise(setImmediate);
              off(it, line);
            }
            assert.equal(await taken, 'done ', name);
            if (!i || !isAnswer) await it.does('setLocal(null)');
            line = line ?? it.first.lines[0];
            it.first.packets();
            // up to then it's as loud as ever, but for what comes besides the source that's named
            if (!isLast || moments === null) assert.deepEqual(it.first.wrong(), [], name);
          }
          if (moments === null) off(it, line);
          const { named, others } = line.levels;
          assert.ok((line.source === null || named <= 1e-6) && others <= 1e-6, `${name}: ${named} ${others}`);
          if (!on) continue;
          on(it, line);
          assert.deepEqual([it.first.wrong(), Number(line.source), line.levels.named, it.first.isHeard('0')], [[], last, 1, true], name);
        }
      }
    }
  }
});

test('a line is as loud as before if WebRTC refuses a description that changes its source', async () => {
  for (const volume of [1, 0]) {
    const it = sealed(undefined, 159);
    it.first.sending.set('0', 10);
    await it.does(remote('offer', theirs(1, ['0', 'sendonly', 10])));
    await it.does('setLocal(null)');
    const [line] = it.first.lines;
    it.first.turn(line, { volume });
    assert.match(await it.does(remote('offer', `${theirs(2, ['0', 'sendonly', 20])}a=refused\r\n`)), /^undone /);
    assert.deepEqual([line.receiver.track.enabled, line.levels.named, line.levels.others], [true, volume, 0]);
  }
});

test('sound goes on in all lines that change their sources at once, whenever the old ones send again after a pause', async () => {
  const MID = 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\n', mids = ['0', '1', '2'];
  // At which look at the stats each old source sends again: the first is before anything is told, and the others come after that, one after another.
  const all = [1, 2, 3, 4], pauses = all.flatMap((a) => all.flatMap((b) => all.map((c) => [a, b, c])));
  // as if it was over with the first find
  const onlyFirst = (text) => { const next = text.replace('.then(() => look(times - 1));', '.then(() => (found.size ? undefined : look(times - 1)));'); assert.notEqual(next, text); return next; };
  let silent = 0;
  for (const change of [undefined, onlyFirst]) for (const isAnswer of [false, true]) for (const pause of pauses) {
    const it = sealed(change), tells = async (version, type, first) => {
      assert.equal(await it.does(remote(type, theirs(version, ...mids.map((mid, i) => [mid, 'sendonly', first + i])).replace(/a=rtpmap/g, `${MID}a=rtpmap`))), 'done ');
      if (type === 'offer') await it.does('setLocal(null)');
    };
    mids.forEach((mid, i) => it.first.sending.set(mid, 10 + i));
    await tells(1, 'offer', 10);
    if (isAnswer) await it.does('setLocal(null)');
    const real = it.first.getStats;
    let looks = 0;
    it.first.getStats = function () {
      looks++;
      mids.forEach((mid, i) => { if (looks >= pause[i]) this.sending.set(mid, 10 + i); });
      return real.call(this);
    };
    it.first.sending.clear();
    await tells(2, isAnswer ? 'answer' : 'offer', 100);
    it.first.getStats = real;
    // whether or not anybody looked for that long
    mids.forEach((mid, i) => it.first.sending.set(mid, 10 + i));
    it.first.packets();
    mids.forEach((mid, i) => it.first.sending.set(mid, 100 + i));
    const heard = mids.map((mid) => it.first.isHeard(mid));
    assert.deepEqual([it.first.plain(), it.last('failed')], [[], undefined], `${pause}`);
    if (change) silent += heard.filter((is) => !is).length; else assert.deepEqual(heard, [true, true, true], `${isAnswer ? 'answer' : 'offer'}, they send again at look ${pause}`);
  }
  assert.ok(silent > 0);
});

test('an offer is refused if one of this side comes while it waits for the stats, as it would take that back', async () => {
  const it = sealed(), offer = (version) => theirs(version, ['0', 'sendonly', 5]);
  assert.equal(await it.does(remote('offer', offer(1))), 'done ');
  await it.does('setLocal(null)');
  // as if something didn't wait for its turn
  let go;
  it.first.getStats = () => new Promise((done) => { go = done; });
  const given = it.first.given.length, taken = it.first.setRemoteDescription({ type: 'offer', sdp: offer(2) });
  const own = await it.first.createOffer();
  await it.first.setLocalDescription(own);
  assert.equal(it.first.signalingState, 'have-local-offer');
  go(new Map());
  await assert.rejects(taken, /can't take back its offer/);
  assert.deepEqual([it.first.given.length, it.first.signalingState], [given, 'have-local-offer']);
});

test('the sources that WebRTC is not told are shown with the line ends that it gives all others', async () => {
  const it = sealed(), tells = async (version, source, end) => { assert.equal(await it.does(remote('offer', theirs(version, ['0', 'sendonly', source]).replace(/\r\n/g, end))), 'done '); await it.does('setLocal(null)'); };
  it.first.sending.set('0', 5);
  await tells(1, 5, '\r\n');
  await tells(2, 6, '\n');
  assert.doesNotMatch(it.first.given.at(-1).sdp, /^a=ssrc/m);
  assert.equal(it.first.remoteDescription.sdp, theirs(2, ['0', 'sendonly', 6]));
});

test('sound is heard whether or not its packets and its description say which line it is for, whoever offers', async () => {
  const MID = 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\n';
  for (const isMine of [false, true]) for (const [saysLine, claims] of [[true, true], ['at first', true], [false, true], [false, false]]) {
    const it = sealed(), what = `${isMine ? 'this side' : 'the other side'} offers, says ${saysLine}, claims ${claims}`, tells = (version, type) => {
      const sdp = theirs(version, ['0', 'sendonly', 5]);
      return it.does(remote(type, claims ? sdp.replace(/a=rtpmap/g, `${MID}a=rtpmap`) : sdp));
    };
    it.first.saysLine = saysLine;
    it.first.sending.set('0', 5);
    if (isMine) it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
    for (const version of [1, 2]) {
      if (isMine) await it.does('setLocal(null)');
      assert.equal(await tells(version, isMine ? 'answer' : 'offer'), 'done ', what);
      if (!isMine) await it.does('setLocal(null)');
      assert.deepEqual([it.first.isHeard('0'), it.first.plain()], [true, []], `${what}, ${version}`);
    }
  }
});

/** The same, with the lines that weren't turned down going together */
const bundled = (sdp) => sdp.replace(/^m=/m, `a=group:BUNDLE ${sdp.split(/^m=/m).slice(1).filter((it) => !/^\S+ 0 /.test(it)).map((it) => /^a=mid:(\S+)/m.exec(it)[1]).join(' ')}\r\nm=`);

test('sound goes on when the pictures that it goes along with end, though its packets say no more which line they are for', async () => {
  const MID = 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\n';
  for (const isMine of [false, true]) for (const isChanged of [false, true]) {
    const it = sealed(), what = `${isMine ? 'this side' : 'the other side'} offers, ${isChanged ? 'another' : 'the same'} source`;
    const tells = async (version, type, ...parts) => assert.equal(await it.does(remote(type, bundled(theirs(version, ...parts)).replace(/a=rtpmap/g, `${MID}a=rtpmap`).replace('m=audio', 'm=video'))), 'done ', what);
    it.first.saysLine = 'at first';
    it.first.sending.set('1', 6);
    await tells(1, 'offer', ['0', 'sendonly', 5], ['1', 'sendonly', 6]);
    await it.does('setLocal(null)');
    assert.equal(it.first.isHeard('1'), true, what);
    // the old source of the second line still sends when a new one is told, so it goes on without a name
    if (isChanged) {
      await tells(2, 'offer', ['0', 'sendonly', 5], ['1', 'sendonly', 7]);
      await it.does('setLocal(null)');
      it.first.sending.set('1', 7);
      assert.equal(it.first.isHeard('1'), true, what);
      assert.doesNotMatch(it.first.given.at(-1).sdp, /^a=ssrc:7 /m, what);
    }
    const source = isChanged ? 7 : 6;
    if (isMine) await it.does('setLocal(null)');
    await tells(3, isMine ? 'answer' : 'offer', ['0', 'gone'], ['1', 'sendonly', source]);
    if (!isMine) await it.does('setLocal(null)');
    assert.deepEqual([it.first.isHeard('1'), it.first.plain(), it.last('failed')], [true, [], undefined], what);
  }
});

test('whatever is heard if WebRTC is always told the names is heard as well, in calls of all kinds', async () => {
  const MID = 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\n', plainly = (text) => { const next = text.replace('unsure.size && settle()', 'undefined'); assert.notEqual(next, text); return next; };
  let better = 0;
  for (let seed = 1; seed <= 400; seed++) {
    const heard = [];
    for (const change of [undefined, plainly]) {
      const random = chance(seed * 7919), some = (...all) => all[Math.floor(random() * all.length)], it = sealed(change, some(109, 124, 133, 159)), of = new Map(), gone = new Set(), log = [];
      const claims = random() < 0.7;
      it.first.saysLine = claims ? some(true, 'at first', false) : false;
      let source = 10;
      for (let i = some(1, 1, 2, 3); i > 0; i--) of.set(`${of.size}`, ++source);
      of.forEach((one, mid) => it.first.sending.set(mid, one));
      for (let version = 1; version <= 7; version++) {
        // at any time, one gets another source, whose sound comes before or after it's told, or a line comes or goes
        const mids = Array.from(of.keys()).filter((mid) => !gone.has(mid)), mid = some(...mids), what = version > 1 ? some('same', 'source', 'source', 'more', 'less') : 'same', isEarly = random() < 0.5, isMine = version > 1 && random() < 0.5;
        if (what === 'more') of.set(`${of.size}`, ++source);
        if (what === 'less' && mids.length > 1) { gone.add(mid); it.first.sending.delete(mid); }
        if (what === 'source') of.set(mid, ++source);
        if (what === 'source' && isEarly) it.first.sending.set(mid, source);
        const sdp = bundled(theirs(version, ...Array.from(of, ([one, number]) => (gone.has(one) ? [one, 'gone'] : [one, 'sendonly', number])))), given = claims ? sdp.replace(/a=rtpmap/g, `${MID}a=rtpmap`) : sdp;
        const type = isMine && what !== 'more' ? 'answer' : 'offer';
        if (type === 'answer') await it.does('setLocal(null)');
        assert.equal(await it.does(remote(type, given)), 'done ');
        if (type === 'offer') await it.does('setLocal(null)');
        of.forEach((number, one) => { if (!gone.has(one)) it.first.sending.set(one, number); });
        assert.deepEqual([it.first.plain(), it.last('failed')], [[], undefined], `seed ${seed}`);
        log.push(Array.from(of.keys()).filter((one) => !gone.has(one) && it.first.isHeard(one)));
      }
      heard.push(log);
    }
    heard[1].forEach((all, i) => all.forEach((mid) => assert.ok(heard[0][i].includes(mid), `seed ${seed}: line ${mid} is silent after description ${i + 1}`)));
    better += heard[0].flat().length - heard[1].flat().length;
  }
  assert.ok(better > 0);
});

test('sound that was alone goes on when more lines come, whether or not the packets say which line they are for', async () => {
  for (const [saysLine, claims] of [[true, true], [false, true], [false, false]]) for (const count of [2, 3]) {
    const it = sealed(), of = [10, 11, 12], what = `${count} lines, says ${saysLine}, claims ${claims}`;
    it.first.saysLine = saysLine;
    const tells = async (version, now) => {
      const sdp = theirs(version, ...of.slice(0, now).map((source, i) => [`${i}`, 'sendonly', source])), given = claims ? sdp.replace(/a=rtpmap/g, 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\na=rtpmap') : sdp;
      of.slice(0, now).forEach((source, i) => it.first.sending.set(`${i}`, source));
      assert.equal(await it.does(remote('offer', given)), 'done ', what);
      assert.equal(it.last('remote'), `offer\n${given}`, what);
      await it.does('setLocal(null)');
      it.first.packets();
      assert.deepEqual([of.slice(0, now).map((source, i) => it.first.isHeard(`${i}`)), it.first.plain(), it.last('failed')], [Array(now).fill(true), [], undefined], `${what}, offer ${version}`);
    };
    await tells(1, 1);
    await tells(2, count);
    await tells(3, count);
  }
});

test('sound is heard once its line gets the right names, also if that is the first change there but not in the call', async () => {
  const it = sealed(), tells = (version, ...sources) => it.does(remote('offer', theirs(version, ...sources.map((one, i) => [`${i}`, 'sendonly', one])).replace(/a=rtpmap/g, 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\na=rtpmap')));
  it.first.sending.set('0', 1).set('1', 2);
  await tells(1, 1, 90);
  await it.does('setLocal(null)');
  // the second one names a source that never sends, and may stay silent until it's named rightly
  assert.equal(it.first.isHeard('0'), true);
  await tells(2, 3, 90);
  await it.does('setLocal(null)');
  it.first.sending.set('0', 3);
  assert.equal(it.first.isHeard('0'), true);
  await tells(3, 3, 2);
  assert.deepEqual([it.first.isHeard('0'), it.first.isHeard('1'), it.first.plain()], [true, true, []]);
});

test('sound goes on in WebKit too, with the steps of rule.js, each time the other side changes its source', async () => {
  const MID = 'a=extmap:3 urn:ietf:params:rtp-hdrext:sdes:mid\r\n';
  for (const count of [1, 3]) for (const isAnswer of [true, false]) for (const isEarly of [true, false, null]) {
    const it = sealed((text) => { const next = text.replace('/Chrome\\//.test(navigator.userAgent)', 'false').replace('!!window.holdsBack', 'true'); assert.equal(next.length, text.length - '/Chrome\\//.test(navigator.userAgent)!!window.holdsBack'.length + 'falsetrue'.length); return next; }, 159);
    const mids = ['0', '1', '2'].slice(0, count), of = {}, what = `${count} lines, ${isAnswer ? 'answers' : 'offers'}, early: ${isEarly}`;
    const tells = async (version, type) => {
      if (type === 'answer') await it.does('setLocal(null)');
      const given = theirs(version, ...mids.map((mid) => [mid, 'sendonly', of[mid]])).replace(/a=rtpmap/g, `${MID}a=rtpmap`);
      assert.equal(await it.does(remote(type, given)), 'done ', what);
      assert.equal(it.last('remote'), `${type}\n${given}`, what);
      if (type === 'offer') await it.does('setLocal(null)');
    };
    mids.forEach((mid, i) => { of[mid] = 10 + i; it.first.sending.set(mid, 10 + i); it.js(`at(1).addTransceiver(${i + 1}, 'audio', null, null, [], 'recvonly', [])`); });
    await tells(1, 'answer');
    it.first.packets();
    // more than WebRTC keeps at once
    for (let round = 0; round < 12; round++) {
      const source = 100 + round, sendsFirst = isEarly ?? round % 2 === 0;
      of['0'] = source;
      if (sendsFirst) { it.first.sending.set('0', source); it.first.packets(); }
      await tells(2 + round, isAnswer ? 'answer' : 'offer');
      it.first.packets();
      it.first.sending.set('0', source);
      assert.deepEqual([mids.map((mid) => it.first.isHeard(mid)), it.last('failed')], [mids.map(() => true), undefined], `${what}, round ${round}`);
    }
  }
});

test('the same calls play something if any part of it is missing', async () => {
  const without = {
    'new lines are made safe first': ['(made !== bare ? cover() : Promise.resolve())', 'Promise.resolve()'],
    'a source that nobody sends from': ['made = eachLine(silent, ', 'made = eachLine(bare, (part) => part + "a=x\\r\\n"), unused = eachLine(silent, '],
    'a track for every line': ['return /^a=msid:/m.test(text) ? text : tracked(text);', 'return text;'],
    'a line that is stopped stays silent': ['      if (this.isStopped(mid)) return unnamed(quiet(part));\n', ''],
    'a new line is kept back before the answer': ['      lookAgain(lines);\n      stopped.forEach', '      stopped.forEach'],
    'nobody takes back an offer of this side': ["if (it.type !== 'offer' && it.type !== 'answer') return 'A connection that encrypts takes no ' + it.type;", ''],
    'nor does an offer of the other side': ["if (isTheirs && it.type === 'offer' && this.signalingState === 'have-local-offer') return", 'if (false) return'],
    // which only has what's stopped meanwhile decoded, not heard
    'an answer does not wait for the stats': ["it.type === 'offer' ? strays.then(take) : take()", 'true ? strays.then(take) : take()', 'silently'],
    // these only have the app's own volume not count for all that's decrypted
    'a line is silent while its names change': ['unheard.indexOf(t) < 0));', 'false));', 'heard'],
    'also where turning its track off does nothing': ['pc.hushLine(t, true);', '', 'heard'],
    'and as it gets its first one': ['!this.covered.has(t) || late.has(t.mid)', '!this.covered.has(t)', 'heard'],
  };
  for (const [what, [from, to, how = 'aloud']] of Object.entries(without)) {
    let leaked = 0;
    for (let seed = 1; seed <= 300 && !leaked; seed++) {
      // the look at what WebRTC made of it would notice some of that
      const it = sealed((text) => [[from, to], ['if (!one.isOff && !isSafe', 'if (false && !isSafe']].reduce((now, [one, other]) => {
        const next = now.replace(one, other);
        assert.notEqual(next, now, `${what} isn't written like that any more`);
        return next;
      }, text), [109, 124, 133, 140, 159][seed % 5]);
      leaked = (await call(it, chance(seed * 7919), false)).filter((one) => (/ silently$/.test(one) ? 'silently' : / too (loud|quiet)$/.test(one) ? 'heard' : 'aloud') === how).length;
    }
    assert.ok(leaked > 0, what);
  }
});

/** What the web view is told of each line in `sdp`: its mid, what the other side does in it, and the sources, or `-` if there's no track either */
const lines = ({ sdp }) => sdp.split(/^m=/m).slice(1).map((it) => [/^a=mid:(.*)\r$/m.exec(it)?.[1], /^a=(sendrecv|sendonly|recvonly|inactive)\r$/m.exec(it)[1], ...(/^a=(msid|ssrc):/m.test(it) ? [] : ['-']),
  ...Array.from(it.matchAll(/^a=ssrc:(\d+) /gm), ([, source]) => source)].join(' '));

test('the web view gets a line silent and without its sources first, then as if nobody sent, then as it is, and the app only sees that', async () => {
  const it = sealed(), given = theirs(1, ['a', 'sendrecv', 5], ['b', 'sendonly', 6, 7]);
  assert.equal(await it.does(remote('offer', given)), 'done ');
  assert.deepEqual(it.first.given.map(lines), [['a sendrecv', 'b sendonly'], ['a recvonly -', 'b inactive -'], ['a sendrecv 5', 'b sendonly 6 7']]);
  assert.equal(it.first.given[2].sdp, given);
  assert.deepEqual(it.posts.filter((one) => /^1 (remote|signaling|lines|done)/.test(one)).map((one) => one.split('\n')[0].split(' ')[1]), ['remote', 'signaling', 'lines', 'done']);
  assert.equal(it.last('remote'), `offer\n${given}`);
  await it.does('setLocal(null)');
  // from then on it gets them at once, but for a line that's new
  await it.does(remote('offer', theirs(2, ['a', 'sendrecv', 5], ['b', 'sendonly', 6])));
  assert.equal(it.first.given.length, 4);
  await it.does('setLocal(null)');
  await it.does(remote('offer', theirs(3, ['a', 'sendrecv', 5], ['b', 'sendonly', 6], ['c', 'sendonly', 9])));
  assert.deepEqual(it.first.given.slice(4).map((one) => lines(one)), [['a sendrecv 5', 'b sendonly 6', 'c sendonly'], ['a sendrecv 5', 'b sendonly 6', 'c inactive -'], ['a sendrecv 5', 'b sendonly 6', 'c sendonly 9']]);
  await it.does('setLocal(null)');
  // and one with another source
  await it.does(remote('offer', theirs(4, ['a', 'sendrecv', 8], ['b', 'sendonly', 6], ['c', 'sendonly', 9])));
  assert.deepEqual(it.first.given.slice(7).map((one) => lines(one)), [['a sendrecv', 'b sendonly 6', 'c sendonly 9'], ...Array(2).fill(['a sendrecv 8', 'b sendonly 6', 'c sendonly 9'])]);
});

test('an answer goes there the same way, with provisional ones that the app never hears of', async () => {
  for (const chrome of [109, 124, 133, 140, 159]) {
    const it = sealed(undefined, chrome), answer = theirs(1, ['0', 'sendrecv', 5]), states = [];
    it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
    await it.does('setLocal(null)');
    it.first.meanwhile = () => states.push(it.first.signalingState);
    it.posts.length = 0;
    assert.equal(await it.does(remote('answer', answer)), 'done ');
    assert.deepEqual(it.first.given.map((one) => [one.type, ...lines(one)]), [['pranswer', '0 sendrecv'], ['pranswer', '0 recvonly -'], ['answer', '0 sendrecv 5']]);
    assert.deepEqual([it.first.plain(), it.last('remote')], [[], `answer\n${answer}`]);
    assert.deepEqual(states.filter((one, i) => one !== states[i - 1]), ['have-local-offer', 'stable']);
    assert.deepEqual(it.posts.filter((one) => /^1 signaling/.test(one)).map((one) => one.split('\n')[1]), ['stable']);
  }
});

test('an answer is given in both steps before the page does anything else, as new lines are played from the first one on', async () => {
  const offered = async (change) => {
    const it = sealed(change);
    it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
    await it.does('setLocal(null)');
    return it;
  };
  const it = await offered(), answer = theirs(1, ['0', 'sendrecv', 5]);
  // how many it has as it begins with one and when it's through with it
  const has = [];
  it.first.meanwhile = () => has.push(it.first.given.length);
  await it.does(remote('answer', answer));
  assert.deepEqual(has, [1, 2, 2, 2, 3, 3]);
  // also one that comes later in the call, though it asks for the stats, as the app could stop the new line meanwhile
  const later = await offered(), look = later.first.getStats;
  await later.does(remote('answer', answer));
  later.js("at(1).addTransceiver(2, 'audio', null, null, [], 'recvonly', [])");
  await later.does('setLocal(null)');
  let go;
  later.first.getStats = function () { const all = look.call(this); return new Promise((done) => { go = () => done(all); }); };
  later.first.given.length = 0;
  const taken = later.first.setRemoteDescription({ type: 'answer', sdp: theirs(2, ['0', 'sendrecv', 5], ['1', 'sendonly', 6]) });
  assert.deepEqual(later.first.given.map((one) => [one.type, ...lines(one)]), [['pranswer', '0 sendrecv 5', '1 sendonly'], ['pranswer', '0 sendrecv 5', '1 inactive -']]);
  later.first.getStats = look;
  go();
  await taken;
  assert.deepEqual([lines(later.first.given.at(-1)), later.first.plain()], [['0 sendrecv 5', '1 sendonly 6'], []]);
  // nothing of the server's is only in the first, so that WebRTC can't refuse that one alone
  const [first, second] = it.first.given.map((one) => one.sdp.split('\r\n').filter((text) => !/^a=(sendonly|sendrecv|recvonly|inactive|msid:- made-up-\d+)$/.test(text)));
  assert.deepEqual(first, second);
  // and if it does all the same, that's the end
  const other = await offered((text) => { const next = text.replace('.map((sdp) => give(type, sdp));', ".map((sdp, i) => (i ? give(type, sdp) : Promise.reject(new Error('Not like this'))));"); assert.notEqual(next, text); return next; });
  assert.match(await other.does(remote('answer', theirs(1, ['0', 'sendrecv', 5]))), /^undone /);
  await other.settled();
  assert.deepEqual([other.first.signalingState, other.last('failed')], ['closed', 'Error: Not like this']);
  // also if the second one is refused before it has taken the first
  const third = await offered((text) => { const next = text.replace('.map((sdp) => give(type, sdp));', ".map((sdp, i) => (i ? Promise.reject(new Error('Not like this')) : give(type, sdp)));"); assert.notEqual(next, text); return next; });
  assert.match(await third.does(remote('answer', theirs(1, ['0', 'sendrecv', 5]))), /^undone /);
  await third.settled();
  assert.deepEqual([third.first.signalingState, third.last('failed')], ['closed', 'Error: Not like this']);
});

test('an offer takes the lines that the app added just as without encryption, whatever each side does in them', async () => {
  const ways = ['sendrecv', 'sendonly', 'recvonly', 'inactive'];
  for (const offered of ways) for (const mine of ways) for (const count of [1, 2]) {
    const [sealedOne, plainOne] = await Promise.all([1, 2].map(async (number) => {
      const it = sealed(), mids = ['a', 'b'].slice(0, count);
      it.js(`at(${number}).addTrack(1, 7, 'mic', ['me']); at(${number}).setDirection(1, '${mine}')`);
      assert.equal(await it.does(remote('offer', theirs(1, ...mids.map((mid) => [mid, offered]))), number), 'done ');
      const all = number === 1 ? it.first : it.second;
      return all.lines.map((one) => [one.mid, one.direction, !!one.isAdded]);
    }));
    assert.deepEqual(sealedOne, plainOne, `${offered}, ${mine}, ${count}`);
    assert.equal(plainOne.find((one) => one[2])[0], offered.includes('recv') ? 'a' : null);
  }
});

test('nobody takes a description back or gives a provisional one, and the connection goes on as it was', async () => {
  const it = sealed(), offer = theirs(1, ['a', 'sendrecv', 5]);
  await it.does(remote('offer', offer));
  const given = it.first.given.length;
  assert.match(await it.does(back), /^undone /);
  assert.match(it.posts.at(-1), /takes no rollback/);
  await it.does('setLocal(null)');
  it.js("at(1).setDirection(-1, 'sendrecv')");
  await it.does('setLocal(null)');
  for (const what of [backHere, remote('offer', theirs(2, ['a', 'sendrecv', 6])), remote('pranswer', offer)]) assert.match(await it.does(what), /^undone /);
  assert.deepEqual([it.first.given.length, it.first.signalingState, it.last('failed')], [given, 'have-local-offer', undefined]);
  assert.equal(await it.does(remote('answer', offer)), 'done ');
  // another offer in place of one that has no answer yet takes nothing back
  await it.does(remote('offer', theirs(3, ['a', 'sendrecv', 7])));
  assert.equal(await it.does(remote('offer', theirs(4, ['a', 'sendrecv', 8], ['b', 'sendrecv', 9]))), 'done ');
  assert.equal(await it.does('setLocal(null)'), 'done ');
  assert.deepEqual([it.first.plain(), it.last('failed')], [[], undefined]);
  // one that doesn't encrypt can do all of that
  await it.does(remote('offer', offer), 2);
  assert.equal(await it.does(back, 2), 'done ');
});

test('a line starts with the stream and the track of its server, also if only its sources say them', async () => {
  const it = sealed(), line = (mid, ...more) => ['m=audio 9 UDP 111', `a=mid:${mid}`, 'a=sendonly', ...more, ''].join('\r\n'), old = ['a=ssrc:5 cname:x', 'a=ssrc:5 msid:anna voice', 'a=ssrc:6 msid:anna voice'];
  await it.does(remote('offer', `v=0\r\n${line('a', ...old)}${line('b', 'a=msid:ben sound', 'a=ssrc:7 msid:ben sound')}${line('c')}`));
  assert.deepEqual(it.first.given.map(({ sdp }) => sdp.replace(/made-up-\d+/g, 'made-up').match(/^a=msid:.*(?=\r$)/gm)), [['a=msid:anna voice', 'a=msid:ben sound', 'a=msid:- made-up'], null, ['a=msid:ben sound']]);
  assert.deepEqual(it.first.given[0].sdp.match(/a=ssrc/g), null);
});

test('one that WebRTC refuses leaves the connection as it was, and one that it refuses halfway ends it', async () => {
  const it = sealed();
  assert.match(await it.does(remote('offer', `${theirs(1, ['a', 'sendrecv', 5])}a=refused\r\n`)), /^undone /);
  assert.deepEqual([it.first.signalingState, it.posts.filter((one) => /^1 (failed|remote|signaling)/.test(one))], ['stable', []]);
  assert.equal(await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), 'done ');
  // in the second and the third step, and in the second for a line that changes its source
  for (const [what, by] of [['(isOffer ? give(type, made) : Promise.resolve())', 5], ['goOn(it.type, real())', 5], ['look(carrier(sdp) === carrier(this.before) ? 3 : 0)', 6]]) {
    const other = sealed((text) => { const next = text.replace(what, "Promise.reject(new Error('Not like this'))"); assert.notEqual(next, text); return next; });
    if (by === 6) {
      assert.equal(await other.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), 'done ');
      other.first.sending.set('a', 5);
    }
    assert.match(await other.does(remote('offer', theirs(2, ['a', 'sendrecv', by]))), /^undone /);
    await other.settled();
    assert.deepEqual([other.first.signalingState, other.last('failed')], ['closed', 'Error: Not like this']);
  }
});

/** A call of this Chrome in which both sides send in the line 0, and a second one of the server's, `a`; `change` makes something else of the script */
async function talking(chrome, change) {
  const it = sealed(change, chrome);
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.does('setLocal(null)');
  assert.equal(await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5]))), 'done ');
  assert.equal(await it.does(remote('offer', theirs(2, ['0', 'sendrecv', 5], ['a', 'sendonly', 6]))), 'done ');
  assert.equal(await it.does('setLocal(null)'), 'done ');
  // that's what cryptors.js does, which isn't here
  it.first.lines[0].sender.track = { kind: 'audio' };
  assert.deepEqual(it.first.plain(), []);
  return it;
}
/** The other side's description `sdp`, which WebRTC refuses at its last line, or for what's in `how` */
const halfway = (sdp, how = 'a=halfway') => `${sdp}${how}\r\n`;
/** Without what ends a connection for a line that could be lost */
const unasked = (code) => { const next = code.replace('mayLose = this.mayLose(sdp, isOffer)', 'mayLose = false'); assert.notEqual(next, code); return next; };
const CHROMES = [109, 113, 124, 133, 140, 146, 159];

test('a description that turns a line down and is refused halfway ends the connection, before the next one that waits already has the line go on without what encrypts', async () => {
  const gone = [['0', 'gone'], ['a', 'sendonly', 6]], next = remote('offer', theirs(4, ['0', 'sendrecv', 5], ['a', 'sendonly', 6]));
  for (const chrome of CHROMES) for (const how of ['a=halfway', 'a=too-late', 'a=refused']) for (const type of ['offer', 'answer']) {
    for (const change of [undefined, unasked]) {
      const it = await talking(chrome, change), what = `${type} with ${how} in Chrome ${chrome}`;
      if (type === 'answer') await it.does('setLocal(null)');
      const all = [it.does(remote(type, halfway(theirs(3, ...gone), how))), it.does(next)];
      if (type === 'answer') all.splice(1, 1, it.does(remote('answer', theirs(4, ['0', 'sendrecv', 5], ['a', 'sendonly', 6]))));
      const said = await Promise.all(all);
      if (type === 'offer') await it.does('setLocal(null)');
      if (change) {
        // or this shows nothing
        assert.deepEqual([it.first.plain(), it.last('failed')], [how === 'a=halfway' && chrome < 150 ? ['0 sound', '0 pictures', '0 sends'] : [], undefined], `${what}, if nobody asks`);
        continue;
      }
      assert.ok(said.every((one) => /^undone /.test(one)), what);
      await it.settled();
      assert.match(it.last('failed'), /^Error: A refused offer or answer turned a line down, .*: Error: \w+/, what);
      assert.deepEqual([it.first.state, it.first.given.at(-1).sdp.includes(how)], ['closed', true], `${what}: the next one got there`);
    }
  }
});

test('nothing goes out as it is while a connection that failed takes a moment to close', async () => {
  for (const chrome of CHROMES) {
    const it = await talking(chrome);
    it.first.close = () => {};
    assert.match(await it.does(remote('offer', halfway(theirs(3, ['0', 'gone'], ['a', 'sendonly', 6])))), /^undone /);
    const had = it.first.given.length;
    for (const what of [remote('offer', theirs(4, ['0', 'sendrecv', 5], ['a', 'sendonly', 6])), 'setLocal(null)', 'setLocal({ type: "offer", sdp: "v=0\\r\\n" })']) assert.match(await it.does(what), /^undone /, what);
    assert.deepEqual([it.first.plain(), it.first.given.length], [[], had]);
  }
});

test('WebRTC gets each description only once it is done with the one before, so an answer that comes too early is judged right, and nothing of this side waits behind one that is refused', async () => {
  for (const chrome of CHROMES) {
    const gone = halfway(theirs(3, ['0', 'gone'], ['a', 'recvonly']));
    for (const [all, seen] of [
      [['setLocal(null)', remote('answer', gone)], ['own', 'own is there', 'theirs', 'theirs is refused']],
      [[remote('offer', gone), 'setLocal(null)', `setLocal(${JSON.stringify({ type: 'offer', sdp: theirs(4, ['0', 'sendrecv'], ['a', 'recvonly']) })})`], ['theirs', 'theirs is refused']],
    ]) {
      const it = await talking(chrome), plain = Object.getPrototypeOf(Object.getPrototypeOf(it.first)), { setLocalDescription, setRemoteDescription } = plain, happened = [];
      // it takes a while for each
      const slowly = (what, set) => async function (to) {
        happened.push(what);
        for (let i = 0; i < 5; i++) await new Promise(setImmediate);
        await set.call(this, to).then(() => happened.push(`${what} is there`), (e) => { happened.push(`${what} is refused`); throw e; });
      };
      Object.assign(plain, { setLocalDescription: slowly('own', setLocalDescription), setRemoteDescription: slowly('theirs', setRemoteDescription) });
      await Promise.all(all.map((what) => it.does(what)));
      await it.settled();
      assert.match(it.last('failed') ?? 'nothing', /^Error: A refused offer or answer turned a line down/);
      // an answer comes in steps, which are given at once
      assert.deepEqual(happened.filter((one, i) => one !== happened[i - 1]), seen);
    }
  }
});

test('a refused description ends no connection if it turns nothing down that is in use, or if nobody waits for it', async () => {
  for (const chrome of CHROMES) {
    const it = await talking(chrome), all = [['0', 'sendrecv', 5], ['a', 'sendonly', 6]];
    for (const text of [halfway(theirs(3, ...all)), halfway(theirs(3, ...all, ['b', 'gone'])), halfway(theirs(3, ...all), 'a=refused'), 'bad', `v=0\r\n${'x'.repeat(50)} 0 refused`]) assert.match(await it.does(remote('offer', text)), /^undone /);
    // with the port 0, but it goes along with another one
    assert.match(await it.does(remote('offer', halfway(theirs(3, ...all).replace('m=audio 9', 'm=audio 0').replace('a=mid:0', 'a=mid:0\r\na=bundle-only')))), /^undone /);
    // an answer that comes twice, or late
    assert.match(await it.does(remote('answer', halfway(theirs(3, ['0', 'gone'], ['a', 'gone'])))), /^undone /);
    assert.deepEqual([it.last('failed'), it.first.plain()], [undefined, []]);
    // one that ended for both
    assert.equal(await it.does(remote('offer', theirs(4, ['0', 'sendrecv', 5], ['a', 'gone']))), 'done ');
    assert.equal(await it.does('setLocal(null)'), 'done ');
    assert.match(await it.does(remote('offer', halfway(theirs(5, ['0', 'sendrecv', 5], ['a', 'gone'], ['b', 'sendonly', 7])))), /^undone /);
    assert.equal(await it.does(remote('offer', theirs(6, ['0', 'sendrecv', 5], ['a', 'gone'], ['b', 'sendonly', 7]))), 'done ');
    assert.equal(await it.does('setLocal(null)'), 'done ');
    assert.deepEqual([it.last('failed'), it.first.plain()], [undefined, []]);
  }
});

test('nothing goes out as it is after a description of this side is refused halfway, as WebRTC takes none any more', async () => {
  for (const chrome of CHROMES) {
    const it = await talking(chrome);
    // one that keeps every line, as one that turns a line in use down is refused before WebRTC gets it (see the test below)
    assert.match(await it.does(`setLocal(${JSON.stringify({ type: 'offer', sdp: halfway(theirs(3, ['0', 'sendrecv', 5], ['a', 'recvonly'])) })})`), /^undone /);
    assert.match(await it.does(remote('offer', theirs(4, ['0', 'sendrecv', 5], ['a', 'sendonly', 6]))), /^undone /);
    assert.match(await it.does('setLocal(null)'), /^undone /);
    assert.deepEqual(it.first.plain(), []);
  }
});

test('a description that WebRTC reads in another way than the script ends the connection, and an odd one never gets there', async () => {
  // it finds a source where the script finds none, or a line where the script finds another
  for (const [from, to] of [['a=recvonly\r\n', 'a=recvonly\r\na=ssrc:9 cname:x\r\n'], ['a=mid:a\r\n', 'a=mid:b\r\n'], ['a=mid:a\r\n', '']]) {
    const it = sealed(), meanwhile = () => { if (it.first.remote) it.first.remote = { type: 'offer', sdp: it.first.remote.sdp.replace(from, to) }; };
    it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
    it.first.meanwhile = meanwhile;
    assert.match(await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), /^undone /, to);
    await it.settled();
    assert.match(it.last('failed'), /What comes in the line \w+ could be played without being decrypted/, to);
    assert.equal(it.first.signalingState, 'closed');
  }
  const odd = sealed();
  for (const [from, to] of [['a=mid:a', 'a=mid:a\r\na=mid:b'], ['a=mid:a', 'a=mid:a\ra=x'], ['a=mid:a', 'a=mid:a\u2028']]) {
    assert.match(await odd.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]).replace(from, to))), /^undone /);
  }
  assert.deepEqual(odd.first.given, []);
});

/** Forms of lines that WebRTC reads in another way than a script, each as what makes it of the plain one */
const ODD = {
  'a name after two colons': (it) => it.replace('a=mid:', 'a=mid::'),
  'a name after another one': (it) => it.replace(/a=mid:(\S+)/, 'a=mid:x\r\na=mid mid:$1'),
  'a source after two colons': (it) => it.replace('a=ssrc:', 'a=ssrc::'),
  'a direction that is none': (it) => it.replace(/a=(sendrecv|sendonly)/, 'a=recvonlyx'),
  'a direction with a tab': (it) => it.replace(/a=(sendrecv|sendonly)/, 'a=inactive\t'),
  'another direction before': (it) => it.replace(/a=(sendrecv|sendonly)/, 'a=recvonly\r\na=$1'),
};

test('what the app makes silent or stops is silent, also if the server tries to hide that it names another source', async () => {
  const off = { muted: (it, line) => it.first.turn(line, { volume: 0 }), 'turned off': (it, line) => it.first.turn(line, { isOn: false }), stopped: (it, line) => line.stop() };
  for (const chrome of [109, 113, 124, 133, 140, 159]) for (const [form, odd] of Object.entries(ODD)) for (const [way, does] of Object.entries(off)) {
    const it = sealed(undefined, chrome), name = `Chrome ${chrome}, ${form}, ${way}`;
    it.first.sending.set('0', 10);
    assert.equal(await it.does(remote('offer', theirs(1, ['0', 'sendonly']))), 'done ', name);
    await it.does('setLocal(null)');
    it.first.packets();
    const [line] = it.first.lines;
    assert.deepEqual([it.first.isHeard('0'), line.levels.others], [true, 1], name);
    assert.match(await it.does(remote('offer', odd(theirs(2, ['0', 'sendonly', 20])))), /^undone /, name);
    // the call goes on as it was
    assert.deepEqual([it.first.signalingState, it.last('failed'), it.first.isHeard('0'), line.levels.others], ['stable', undefined, true, 1], name);
    does(it, line);
    it.first.packets();
    assert.ok(line.levels.others <= 1e-6 && (line.source === null || line.levels.named <= 1e-6), `${name}: ${JSON.stringify(line.levels)}`);
  }
});

test('a server can not have a line play in which the app only sends, however it writes its answer', async () => {
  for (const chrome of [109, 113, 124, 133, 140, 159]) for (const [form, odd] of Object.entries({ 'nothing odd': (it) => it, ...ODD })) for (const sources of [[], [5]]) {
    const it = sealed(undefined, chrome), name = `Chrome ${chrome}, ${form}, ${sources.length} sources`;
    it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'sendonly', [])");
    await it.does('setLocal(null)');
    // some say nothing of streams
    const how = await it.does(remote('answer', odd(theirs(1, ['0', 'sendrecv', ...sources])).replace(sources.length ? '' : /a=msid:.*\r\n/, '')));
    if (form !== 'nothing odd' && (sources.length || form !== 'a source after two colons')) assert.match(how, /^undone Error: One of its lines /, name);
    assert.doesNotMatch(it.first.lines[0].currentDirection ?? '', /recv/, name);
  }
});

test('refuses empty lines with something after them, as WebRTC does', async () => {
  const plain = theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]);
  for (const end of ['\r\n', '\n']) for (const place of ['v=0', 'o=', 'm=audio', 'a=mid:1', 'a=ssrc:6']) {
    const it = sealed(), sdp = plain.replace(place, () => end + place);
    assert.equal(await it.does(remote('offer', sdp)), 'undone Error: It has empty lines', JSON.stringify(end + place));
    assert.equal(await it.does(remote('offer', plain)), 'done ', 'The call goes on');
  }
});

/** How long this runs on the processor, in ms, whatever else the computer does */
const busy = async (run) => { const from = process.cpuUsage(); await run(); const { user, system } = process.cpuUsage(from); return (user + system) / 1000; };

test('a very long description keeps the page busy for a moment at most, in connections that encrypt and in others', async () => {
  const many = (what, size = 200_000) => { const all = []; for (let i = 0, length = 0; length < size; i++) { all.push(typeof what === 'string' ? what : what(i)); length += all[i].length; } return all.join(''); };
  const plain = theirs(1, ['0', 'sendrecv', 5]), types = many((i) => `${i} `).trim();
  const long = {
    'empty lines': `${plain}${many('\r\n')}a=x\r\n`, 'empty lines that end otherwise': `${plain}${many('\n')}a=x\r\n`, 'empty lines at the end': plain + many('\r\n'), 'empty lines before the first line': plain.replace('m=', () => `${many('\r\n')}m=`),
    'a line that says msid again and again': `${plain}a=x:${many('msid:')}\r\n`, 'a stream with such a name': plain.replace(/a=msid:.*/, () => `a=msid:${many('msid:')}`), 'many streams': plain.replace(/a=msid:.*/, () => many((i) => `a=msid:x${i} 0\r\n`, 400_000).trim()),
    'many codecs': plain.replace('UDP 111', () => `UDP 111 ${types}`), 'many codecs for tones': plain.replace('UDP 111', () => `UDP 111 ${types}`) + many((i) => `a=rtpmap:${i} telephone-event/${i % 2 ? 8000 : 48000}\r\n`),
    'spaces': `${plain}a=x:${many(' ')}x\r\n`, 'spaces after the direction': plain.replace('a=sendrecv', () => `a=sendrecv${many(' ')}`), 'many groups': plain.replace('m=', () => `a=group:BUNDLE${many(' 0')}\r\nm=`), 'many sources': plain + many((i) => `a=ssrc:${i + 10} cname:x\r\n`), 'many candidates': plain + many((i) => `a=candidate:${i} 1 udp 1 1.1.1.1 9 typ host\r\n`),
  };
  for (const [what, sdp] of Object.entries(long)) for (const number of [1, 2]) {
    const it = sealed();
    await it.does(remote('offer', plain), number);
    let how;
    const ms = await busy(async () => { how = await it.does(remote('offer', sdp.replace('o=- 1 1', 'o=- 1 2')), number); });
    assert.ok(how, `${what}: nothing is said of it`);
    // these descriptions are 200 KB ('many streams' 400 KB). The patterns there were before grew with the square of the length, one of only 60 KB taking up to 16 s, so at this size a regression in any case here runs into minutes, far past 5000 ms: the limit still catches every one. The slowest here, 'many sources', takes about 600 ms, but a slower CI machine reached 2400, so 1500 was too tight.
    assert.ok(ms < 5000, `${what} in the connection ${number}: ${Math.round(ms)} ms, ${how.slice(0, 80)}`);
    if (process.env.TIMES) console.log(number, what, Math.round(ms), how.slice(0, 60));
  }
});

test('takes the forms that others write, and refuses all that WebRTC and a script read in different ways', async () => {
  const plain = theirs(1, ['0', 'sendrecv', 5]), id = '{0b5a0e4c-5f0e-4d5b-9c55-6a3f6b1f2c11}';
  const taken = {
    'no more line breaks than needed': plain.replace(/\r\n/g, '\n'), 'a word as the name': plain.replace('a=mid:0', 'a=mid:audio'), 'a UUID as the name': plain.replace('a=mid:0', 'a=mid:0b5a0e4c-5f0e-4d5b-9c55-6a3f6b1f2c11'),
    'no name': plain.replace('a=mid:0\r\n', ''), 'no direction': plain.replace('a=sendrecv\r\n', ''), 'the same direction twice': plain.replace('a=sendrecv', 'a=sendrecv\r\na=sendrecv'),
    'a space after the direction': plain.replace('a=sendrecv', 'a=sendrecv '), 'a direction for all lines too': plain.replace('m=audio', 'a=recvonly\r\nm=audio'),
    'a stream without a track': plain.replace(/a=msid:.*/, 'a=msid:x'), 'no stream': plain.replace(/a=msid:.*/, `a=msid:- ${id}`), 'ids as Firefox has them': plain.replace(/a=msid:.*/, `a=msid:${id} ${id}`), 'a space after the track': plain.replace(/a=msid:.*/, 'a=msid:a b '),
    'ids as servers have them': plain.replace(/a=msid:.*/, 'a=msid:PA_x|camera TR_y:0/z'), 'streams said twice': plain.replace(/(a=msid:)(\S+) (\S+)/, '$1$2 $3\r\n$1other $3'),
    'all that there is about a source': plain.replace('a=ssrc:5 cname:them', 'a=ssrc:5 cname:them\r\na=ssrc:5 msid:them 0\r\na=ssrc:5 mslabel:them\r\na=ssrc:5 label:0'), 'a name of a source with colons and spaces': plain.replace('cname:them', 'cname:{them}: and others '), 'an empty one': plain.replace('cname:them', 'cname:'),
    'groups': plain.replace('m=audio', 'a=group:BUNDLE 0\r\na=group:LS 0 \r\na=msid-semantic:WMS *\r\nm=audio'), 'none in the group': plain.replace('m=audio', 'a=group:BUNDLE\r\nm=audio'), 'attributes that begin alike': plain.replace('a=mid:0', 'a=mid:0\r\na=midi:x\r\na=ssrc-audio\r\na=msid-x:1\r\na=groups: 1'),
    'line breaks at the end': plain + '\r\n\n\r\n', 'sources for repeating': plain + 'a=ssrc-group:FID 5 6\r\n', 'a line that goes along': plain.replace('audio 9', 'audio 0') + 'a=bundle-only\r\n', 'one that is turned down': plain + 'm=video 0 UDP/TLS/RTP/SAVPF 0\r\na=inactive\r\na=mid:1\r\n', 'one for data': plain + 'm=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\na=mid:1\r\n',
  };
  for (const [what, sdp] of Object.entries(taken)) for (const chrome of [109, 159]) {
    const it = sealed(undefined, chrome);
    // the fake makes up no names, unlike Chrome 159, which takes this one as well
    if (what === 'no name') { assert.equal(it.context.oddityOf(sdp), undefined); continue; }
    assert.deepEqual([await it.does(remote('offer', sdp)), it.last('failed')], ['done ', undefined], `Chrome ${chrome}, ${what}`);
  }
  const lines = {
    'a=mid:0': ['a=mid', 'a=mid:', 'a=mid::0', 'a=mid: 0', 'a=mid:0 ', 'a=mid :0', 'a=mid mid:0', 'a=mid:0:', 'a=mid:0\0', 'a=mid:0\ra=x', 'a=mid:0\u2028', 'a=mid:0\u2029', 'a=mid:0\r\na=mid:0', 'a=mid:0\r\na=mid:1'],
    'a=sendrecv': ['a=sendrecv:', 'a=sendrecv x', 'a=sendrecv:x', 'a=sendrecvx', 'a=sendrecv\t', 'a=sendrecv\0', 'a=recvonly\u00a0', 'a=inactive-x', 'a=recvonly\r\na=sendrecv', 'a=sendrecv\r\na=inactive '],
    'a=ssrc:5 cname:them': ['a=ssrc', 'a=ssrc:', 'a=ssrc:5', 'a=ssrc:5 ', 'a=ssrc:5 x', 'a=ssrc::5 cname:x', 'a=ssrc:5  cname:x', 'a=ssrc:-0 cname:x', 'a=ssrc:+5 cname:x', 'a=ssrc:05 cname:x', 'a=ssrc:5\tcname:x', 'a=ssrc ssrc:5 cname:x', 'a=ssrc:x cname:x', 'a=ssrc-group::FID 5 6', 'a=ssrc-group:FID', 'a=ssrc-group:FID  5', 'a=ssrc-group:FID -0'],
    'a=msid:them 0': ['a=msid', 'a=msid:', 'a=msid::them 0', 'a=msid: them 0', 'a=msid:them  0', 'a=msid:them 0 0', 'a=msid msid:them', 'a=msid:them\t0'],
    'm=audio 9 UDP 111': ['m=audio 00 UDP 111', 'm=audio -0 UDP 111', 'm=audio  9 UDP 111', 'm= audio 9 UDP 111', 'm=audio 9', 'm=audio\t9 UDP 111', 'm=audio 9  UDP 111', 'm=audio:x 9 UDP 111', 'm=audio: 9 UDP 111', 'm= 9 UDP 111'],
  };
  for (const [line, all] of Object.entries(lines)) for (const odd of all) {
    const it = sealed(), sdp = plain.replace(line, () => odd);
    assert.notEqual(sdp, plain, line);
    assert.match(await it.does(remote('offer', sdp)), /^undone Error: (One of its lines |It has odd )/, JSON.stringify(odd));
    // WebRTC never gets it, and takes the next one
    assert.equal(it.first.given.length, 0, JSON.stringify(odd));
    assert.deepEqual([await it.does(remote('offer', plain)), it.last('failed')], ['done ', undefined], JSON.stringify(odd));
  }
  for (const odd of ['a=group::BUNDLE 0', 'a=group: BUNDLE 0', 'a=group:BUNDLE  0', 'a=group x:BUNDLE 0', 'a=bundle-onlyx', 'a=bundle-only:', 'a=bundle-only x']) assert.match(sealed().context.oddityOf(plain.replace('m=audio', `${odd}\r\nm=audio`)) ?? '', /odd way: a=/, odd);
});

test('a line with the port 0 that goes along with another is made safe like any, and its end need not have a line break', async () => {
  const it = sealed(), along = theirs(1, ['a', 'sendrecv', 5]).replace('audio 9', 'audio 0').replace('a=ssrc', 'a=bundle-only\r\na=ssrc');
  await it.does(remote('offer', along.trim()));
  assert.deepEqual(it.first.given.map(lines).slice(0, 2), [['a sendrecv'], ['a recvonly -']]);
});

test('a connection that would not have the guard fails before it begins, whether its script is missing or without effect', async () => {
  for (const isThere of [true, false]) {
    const it = page({ connection: FakeSources }), made = [];
    Object.assign(it.context, { RTCRtpScriptTransform: class {} });
    const wrapped = function () { made.push(new FakeSources()); return made[made.length - 1]; };
    wrapped.prototype = FakeSources.prototype;
    Object.assign(it.context.window, { RTCPeerConnection: wrapped, isSecureContext: true, crypto: { subtle: {} }, RTCRtpScriptTransform: class {} });
    it.js('crypto = window.crypto; connections.clear(); sealed.add(1)');
    if (isThere) it.js(SCRIPT);
    it.context.RTCPeerConnection = it.context.window.RTCPeerConnection;
    it.js('begin(1, {}, true)');
    await it.settled();
    assert.match(it.last('failed'), /guardAs is not a function/, `${isThere}`);
    // and nothing the app does gets to it
    assert.equal(made.length, 1);
    it.js("newTrack(7, {}, true); at(1).addTrack(1, 7, 'mic', ['me']); at(1).cut()");
    assert.deepEqual(made[0].lines, []);
    // one that doesn't encrypt needs none
    it.posts.length = 0;
    it.js('begin(2, {}, true)');
    assert.equal(it.posts.some((one) => /^2 failed/.test(one)), false);
  }
});

test('the app never gets the text without the sources, also if candidates come while it takes effect', async () => {
  const it = sealed(), told = [], seen = () => told.push((it.first.remoteDescription || { sdp: '' }).sdp);
  let number = 0;
  // what has the page tell the app of both descriptions
  it.first.meanwhile = () => { seen(); it.first.onicecandidate({ candidate: { candidate: `candidate:${++number}`, sdpMid: 'a', sdpMLineIndex: 0, usernameFragment: 'x' } }); it.first.onicegatheringstatechange(); };
  const first = theirs(1, ['a', 'sendrecv', 5]), second = theirs(2, ['a', 'sendrecv', 5], ['b', 'sendonly', 6]);
  assert.equal(await it.does(remote('offer', first)), 'done ');
  await it.does('setLocal(null)');
  assert.equal(await it.does(remote('offer', second)), 'done ');
  assert.ok(number >= 8, number);
  // before WebRTC has any of it, it's the one before
  assert.deepEqual(told.filter((one, i) => one !== told[i - 1]), ['', first, second]);
  assert.deepEqual(it.posts.filter((one) => /^1 remote/.test(one)).map((one) => one.split('\n').slice(1).join('\n')), [`offer\n${first}`, `offer\n${second}`]);
});

test('a connection that does not encrypt gets everything at once', async () => {
  const it = sealed(), given = theirs(1, ['a', 'sendrecv', 5]);
  assert.equal(await it.does(remote('offer', given), 2), 'done ');
  assert.deepEqual(it.second.given.map(({ sdp }) => sdp), [given]);
});

test('an own offer that turns a line in use down is refused, and without that guard the other side is played as it is', async () => {
  // The app's own offer turns the second line (mid 1) down without stopping it; WebRTC takes that, and makes the line anew without what encrypts once an offer takes it up again. Seen in Chrome 133 and 144; 159 refuses the offer that takes it up.
  const drop = (sdp) => sdp.split(/^(?=m=)/m).map((part) => (/^a=mid:1\r/m.test(part) ? part.replace(/^(m=\S+) \d+/, '$1 0').replace(/^a=(ssrc|msid).*\r\n/gm, '') : part)).join('').replace(/^a=group:BUNDLE.*/m, 'a=group:BUNDLE 0');
  for (const chrome of [124, 133, 140, 144, 159]) for (const isAsked of [false, true]) {
    if (!isAsked && chrome === 159) continue;
    const change = isAsked ? undefined : (text) => { const next = text.replace(/\n.*it\.type === 'offer' && this\.ownTurnsDown[^\n]*/, ''); assert.notEqual(next, text); return next; };
    const it = sealed(change, chrome), what = `Chrome ${chrome}${isAsked ? ', guarded' : ', without the guard'}`;
    it.first.isEarly = true;
    it.js("at(1).addTransceiver(1, 'audio', 7, 'mic', ['me'], 'sendrecv', []); at(1).addTransceiver(2, 'audio', 8, 'mic', ['me'], 'sendrecv', [])");
    await it.does('setLocal(null)');
    it.first.sending.set('0', 5); it.first.sending.set('1', 6);
    assert.equal(await it.does(remote('answer', theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]))), 'done ', what);
    assert.deepEqual([it.first.plain(), it.first.covered.size], [[], 2], what);
    const munged = drop((await it.first.createOffer()).sdp);
    const how = await it.first.setLocalDescription({ type: 'offer', sdp: munged }).then(() => 'ok', (e) => String(e));
    if (isAsked) {
      assert.match(how, /turns a line in use down/, what);
      // the line is untouched: its direction, what encrypts it and the call all stay, and nothing is played as it is
      assert.deepEqual([it.first.lines[1].direction, it.first.covered.has(it.first.lines[1]), it.first.plain(), it.last('failed')], ['sendrecv', true, [], undefined], what);
    } else {
      assert.equal(how, 'ok', what);
      await it.first.setLocalDescription(await it.first.createOffer());
      await it.first.setRemoteDescription({ type: 'answer', sdp: theirs(1, ['0', 'sendrecv', 5], ['1', 'sendrecv', 6]) });
      assert.deepEqual(it.first.plain(), ['1 sound', '1 pictures'], what);
    }
  }
});

test('once a part of an answer was taken and the rest is refused, the connection fails and takes nothing more', async () => {
  // It must give up, not only end: giving up marks it as failed, so a description that was waiting behind the refused one is refused too.
  const it = sealed(undefined, 144);
  it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
  assert.equal(await it.does('setLocal(null)'), 'done ');
  const plain = Object.getPrototypeOf(Object.getPrototypeOf(it.first)), real = plain.setRemoteDescription;
  let taken = 0;
  // the steps that come as a provisional answer are taken; the answer itself is refused
  plain.setRemoteDescription = function (to) { if (this === it.first) { if (to.type === 'answer') return Promise.reject(new Error('No')); taken++; } return real.call(this, to); };
  const said = await it.does(remote('answer', theirs(1, ['0', 'sendonly', 5])));
  plain.setRemoteDescription = real;
  assert.ok(!/^done/.test(said) && taken > 0, `${said}, taken ${taken}`);
  assert.ok(it.first.hasFailed);
  assert.match(await it.does(remote('offer', theirs(2, ['0', 'sendrecv', 5]))), /The connection failed/);
  assert.ok(it.posts.some((p) => /^1 failed/.test(p)));
});

test('a failure leaves a connection that the app is already closing to finish what still waits to go out', async () => {
  const it = sealed(undefined, 144);
  it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
  await it.does('setLocal(null)');
  const conn = it.js('at(1)');
  let cut = 0;
  const realCut = conn.cut;
  conn.cut = () => { cut++; realCut(); };
  // not closing yet: a failure cuts the connection, so nothing goes on
  it.first.end(new Error('boom'));
  assert.equal(cut, 1);
  // once the app is closing it gracefully, a failure leaves that close to finish
  it.js('at(1).close()');
  it.first.end(new Error('again'));
  assert.equal(cut, 1);
});
