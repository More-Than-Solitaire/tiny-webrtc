// Tests of what has the engine's connections that encrypt play nothing as it is, whatever sources the other side names (page/covers.js), with a fake connection that knows of each line whether all
// its sources go through what decrypts. Real web views are asked in EngineTests.kt. Run with `node --test tiny-webrtc/src/pageTest/covers.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { FakeSources, own, page } from './engine.mjs';

const SCRIPT = `${own('sources')}\n${own('covers')}`;

/** The same numbers for the same seed, from 0 to 1 */
const chance = (seed) => () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };

/** The other side's description, with a line for each of `parts`: its mid, its direction, and the sources it names */
const theirs = (version, ...parts) => `v=0\r\no=- 1 ${version} IN IP4 127.0.0.1\r\n` + parts.map(([mid, direction, ...sources]) => `m=audio 9 UDP 111\r\na=mid:${mid}\r\na=${direction}\r\na=rtpmap:111 opus/48000/2\r\n`
  + (direction.startsWith('send') ? `a=msid:them ${mid}\r\n` : '') + sources.map((it) => `a=ssrc:${it} cname:them\r\n`).join('')).join('');
const remote = (type, sdp) => `setRemote(${JSON.stringify({ type, sdp })})`;
const back = 'setRemote({ type: "rollback", sdp: "" })', backHere = 'setLocal({ type: "rollback", sdp: "" })';

/** A page of this Chrome with the connection 1, which encrypts, and 2, which doesn't; `change` makes something else of the script */
function sealed(change = (it) => it, chrome = 124) {
  const all = [], it = page({ connection: FakeSources, chrome });
  // what the web view needs for it
  Object.assign(it.context, { RTCRtpScriptTransform: class {} });
  Object.assign(it.context.window, { RTCPeerConnection: class extends FakeSources { constructor() { super(); this.startsWithOffer = chrome >= 124; all.push(this); } }, isSecureContext: true, crypto: { subtle: {} }, RTCRtpScriptTransform: class {} });
  it.js('crypto = window.crypto; newTrack(7, {}, true); newTrack(8, {}, true); connections.clear(); sealed.add(1)');
  it.js(change(SCRIPT));
  // a page's window is its global object, which the fake one isn't
  it.context.RTCPeerConnection = it.context.window.RTCPeerConnection;
  all.length = 0;
  it.posts.length = 0;
  it.js('begin(1, {}, true); begin(2, {}, true)');
  let steps = 0;
  return Object.assign(it, {
    first: all[0], second: all[1],
    /** Does a step of a connection, and returns how it went */
    async does(what, number = 1) {
      const step = ++steps;
      it.js(`at(${number}).step(${step}, () => at(${number}).${what})`);
      const mine = () => it.posts.find((post) => new RegExp(`^${number} (un)?done ${step}\n`).test(post));
      for (let i = 0; i < 300 && !mine(); i++) await null;
      await new Promise(setImmediate);
      return mine()?.replace(` ${step}\n`, ' ').slice(2).split('\n')[0];
    },
  });
}

/** A call in which both sides offer, with lines that come, pause, go on and end, and descriptions that are taken back; returns the lines that would have played something as it is */
async function call(it, random) {
  const some = (...all) => all[Math.floor(random() * all.length)], leaked = [], mids = [];
  let version = 0, source = 10;
  const does = async (what) => { const how = await it.does(what); leaked.push(...it.first.plain()); return how; };
  const parts = () => mids.map((mid) => [mid, some('sendrecv', 'sendonly', 'sendonly', 'recvonly', 'inactive'), ...(random() < 0.7 ? [++source] : [])]).map(([mid, way, ...ids]) => [mid, way, ...(way.startsWith('send') ? ids : [])]);
  if (random() < 0.6) it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  // one in which this side only sends at first
  if (it.first.lines.length && random() < 0.3) {
    it.js("at(1).setDirection(1, 'sendonly')");
    await does('setLocal(null)');
    await does(remote('answer', theirs(++version, ['0', 'recvonly'])));
    it.js("at(1).setDirection(1, 'sendrecv')");
    await does(remote('offer', theirs(++version, ['0', 'sendrecv', ++source])));
    await does('setLocal(null)');
  }
  for (let round = 0; round < 6; round++) {
    const known = it.first.lines.filter((line) => line.mid !== null).map((line) => line.mid);
    mids.splice(0, mids.length, ...known);
    if (random() < 0.3 && it.first.lines.length) it.js(`at(1).setDirection(${some(1, -1, -2)}, '${some('sendrecv', 'recvonly', 'sendonly', 'inactive')}')`);
    if (random() < 0.4 && it.first.lines.length) {
      await does('setLocal(null)');
      if (random() < 0.3) { await does(backHere); continue; }
      mids.splice(0, mids.length, ...it.first.lines.map((line) => line.mid));
      if (random() < 0.6) { await does(remote('answer', theirs(++version, ...parts()))); continue; }
      // both offered: theirs takes back this one, whose lines they don't know
      mids.splice(0, mids.length, ...known);
    }
    if (random() < 0.7) mids.push(`m${++source}`);
    if (!mids.length) continue;
    await does(remote('offer', theirs(++version, ...parts())));
    if (random() < 0.3) { await does(back); if (random() < 0.5) continue; await does(remote('offer', theirs(++version, ...parts()))); }
    if (random() < 0.2) await does(remote('offer', theirs(++version, ...parts())));
    await does('setLocal(null)');
  }
  return leaked;
}

test('in calls of all kinds, nothing is played as it is, whatever sources are named', async () => {
  let seen = 0;
  for (let seed = 1; seed <= 300; seed++) {
    const it = sealed(undefined, seed % 2 ? 124 : 109), leaked = await call(it, chance(seed * 7919));
    assert.deepEqual([leaked, it.posts.filter((one) => /^1 (failed|undone)/.test(one))], [[], []], `seed ${seed}`);
    seen += it.first.given.filter(({ sdp }) => /a=ssrc/.test(sdp)).length;
  }
  // the sources got there in the end
  assert.ok(seen > 300, seen);
});

test('the same calls play something if any part of it is missing', async () => {
  const without = {
    'sources stay out at first': [/const sdp = withoutSources\(.*/, 'const sdp = it.sdp;'],
    'what this side takes back is forgotten': ["if (this.covered && it.type === 'rollback') this.settle(false);", ''],
    'what the other side takes back is forgotten': ['if (isBack || (isOffer', 'if (false || (isOffer'],
    "an offer takes back this side's": [" || (isOffer && this.signalingState === 'have-local-offer')", ''],
    'an offer of this side counts nowhere it was not seen to': [">= 124", '>= 1'],
    'only lines in which this side offers to receive are covered by that': ['if (!/^a=(sendonly|inactive)/m.test(part)) ', ''],
  };
  for (const [what, [from, to]] of Object.entries(without)) {
    let leaked = 0;
    for (let seed = 1; seed <= 300 && !leaked; seed++) {
      // the look at what WebRTC made of it would notice some of that
      const it = sealed((text) => [[from, to], ['(isNamed && !this.covered.has(this.lineOf(mid))) || ', '']].reduce((now, [one, other]) => {
        const next = now.replace(one, other);
        assert.notEqual(next, now, `${what} isn't written like that any more`);
        return next;
      }, text), seed % 2 ? 124 : 109);
      leaked = (await call(it, chance(seed * 7919))).length;
    }
    assert.ok(leaked > 0, what);
  }
});

test('the web view gets a line without its sources first, then as it is, and the app only sees that', async () => {
  const it = sealed(), given = theirs(1, ['a', 'sendrecv', 5], ['b', 'sendonly', 6, 7]);
  assert.equal(await it.does(remote('offer', given)), 'done ');
  assert.deepEqual(it.first.given.map(({ sdp }) => sdp.includes('a=ssrc')), [false, true]);
  assert.deepEqual(it.posts.filter((one) => /^1 (remote|signaling|lines|done)/.test(one)).map((one) => one.split('\n')[0].split(' ')[1]), ['remote', 'signaling', 'lines', 'done']);
  assert.equal(it.last('remote'), `offer\n${given}`);
  await it.does('setLocal(null)');
  // from then on it gets them at once, but for a line that's new
  await it.does(remote('offer', theirs(2, ['a', 'sendrecv', 8], ['b', 'sendonly', 6])));
  assert.equal(it.first.given.length, 3);
  await it.does('setLocal(null)');
  await it.does(remote('offer', theirs(3, ['a', 'sendrecv', 8], ['b', 'sendonly', 6], ['c', 'sendonly', 9])));
  assert.deepEqual(it.first.given.slice(3).map(({ sdp }) => sdp.match(/a=ssrc:\d+/g)), [['a=ssrc:8', 'a=ssrc:6'], ['a=ssrc:8', 'a=ssrc:6', 'a=ssrc:9']]);
  // an answer goes there once, as it is
  const other = sealed();
  other.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await other.does('setLocal(null)');
  assert.equal(await other.does(remote('answer', theirs(1, ['0', 'sendrecv', 5]))), 'done ');
  assert.deepEqual([other.first.given.map(({ sdp }) => sdp.includes('a=ssrc:5')), other.first.plain()], [[true], []]);
});

test('in an old web view, an answer goes there without its sources, which the app still sees, and the next offer brings them', async () => {
  const it = sealed(undefined, 109), answer = theirs(1, ['0', 'sendrecv', 5]);
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.does('setLocal(null)');
  assert.equal(await it.does(remote('answer', answer)), 'done ');
  assert.deepEqual([it.first.given.map(({ sdp }) => sdp.includes('a=ssrc')), it.first.plain()], [[false], []]);
  assert.equal(it.last('remote'), `answer\n${answer}`);
  // WebRTC adds candidates to it
  it.first.remote = { type: 'answer', sdp: `${it.first.remote.sdp}a=candidate:1\r\n`.replace(/^o=.*/m, 'o=- 1 1 IN IP4 0.0.0.0') };
  it.first.onicegatheringstatechange();
  assert.equal(it.last('remote'), `answer\n${answer.replace(/^o=.*/m, 'o=- 1 1 IN IP4 0.0.0.0').replace('a=ssrc', 'a=candidate:1\r\na=ssrc')}`);
  // also once an offer was taken back
  const offer = theirs(2, ['0', 'sendrecv', 8], ['b', 'sendonly', 9]), unnamed = theirs(2, ['0', 'sendrecv']);
  await it.does(remote('offer', unnamed));
  assert.equal(it.last('remote'), `offer\n${unnamed}`);
  await it.does(back);
  assert.match(it.last('remote'), /^answer[^]*a=ssrc:5 /);
  await it.does(remote('offer', offer));
  await it.does('setLocal(null)');
  assert.deepEqual([it.first.remote.sdp, it.first.plain(), it.last('remote')], [offer, [], `offer\n${offer}`]);
  // a later answer goes there as it is, and nothing of the first is left in it
  const later = theirs(3, ['0', 'sendrecv'], ['b', 'sendonly', 12]);
  await it.does('setLocal(null)');
  assert.equal(await it.does(remote('answer', later)), 'done ');
  assert.deepEqual([it.first.remote.sdp, it.last('remote'), it.first.plain()], [later, `answer\n${later}`, []]);
});

test('a line starts with the stream and the track of its server, also if only its sources say them', async () => {
  const it = sealed(), line = (mid, ...more) => ['m=audio 9 UDP 111', `a=mid:${mid}`, 'a=sendonly', ...more, ''].join('\r\n'), old = ['a=ssrc:5 cname:x', 'a=ssrc:5 msid:anna voice', 'a=ssrc:6 msid:anna voice'];
  await it.does(remote('offer', `v=0\r\n${line('a', ...old)}${line('b', 'a=msid:ben sound', 'a=ssrc:7 msid:ben sound')}`));
  assert.equal(it.first.given[0].sdp, `v=0\r\n${line('a', 'a=msid:anna voice')}${line('b', 'a=msid:ben sound')}`);
  await it.does('setLocal(null)');
  // it has them by then
  await it.does(remote('offer', `v=0\r\n${line('a', ...old)}${line('b', 'a=msid:ben sound', 'a=ssrc:8 msid:ben sound')}`));
  assert.equal(it.first.given.length, 3);
});

test('one that WebRTC refuses leaves the connection as it was, and one that it refuses halfway ends it', async () => {
  const it = sealed();
  assert.match(await it.does(remote('offer', `${theirs(1, ['a', 'sendrecv', 5])}a=refused\r\n`)), /^undone /);
  assert.deepEqual([it.first.signalingState, it.posts.filter((one) => /^1 (failed|remote|signaling)/.test(one))], ['stable', []]);
  assert.equal(await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), 'done ');
  const other = sealed((text) => text.replace('super.setRemoteDescription(it).then(() => this.examine())', "Promise.reject(new Error('Not like this'))"));
  assert.match(await other.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), /^undone /);
  await other.settled();
  assert.deepEqual([other.first.signalingState, other.last('failed')], ['closed', 'Error: Not like this']);
});

test('a description that WebRTC reads in another way than the script ends the connection, and an odd one never gets there', async () => {
  // it finds a source where the script finds none
  const it = sealed(), agree = it.first.change;
  it.first.change = function (state) { this.remote = { type: 'offer', sdp: this.remote.sdp.replace('a=sendrecv\r\n', 'a=sendrecv\r\na=ssrc:9 cname:x\r\n') }; agree.call(this, state); };
  assert.match(await it.does(remote('offer', theirs(1, ['a', 'sendrecv']))), /^undone /);
  await it.settled();
  assert.match(it.last('failed'), /names the sources of the line a in a way/);
  assert.equal(it.first.signalingState, 'closed');
  const odd = sealed();
  for (const [from, to] of [['a=mid:a', 'a=mid:a\r\na=mid:b'], ['a=mid:a', 'a=mid:a\ra=x'], ['a=mid:a', 'a=mid:a\u2028']]) {
    assert.match(await odd.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]).replace(from, to))), /^undone /);
  }
  assert.deepEqual(odd.first.given, []);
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

test('a line that WebRTC gives no name ends the connection, also if another one has none yet', async () => {
  const it = sealed(), agree = it.first.change;
  it.js("at(1).addTransceiver(1, 'audio', null, null, [], 'recvonly', [])");
  it.first.change = function (state) { this.remote = { type: 'offer', sdp: this.remote.sdp.replace('a=mid:a\r\n', '') }; agree.call(this, state); };
  assert.match(await it.does(remote('offer', theirs(1, ['a', 'sendrecv', 5]))), /^undone /);
  await it.settled();
  assert.match(it.last('failed'), /names the sources of the line null in a way/);
  assert.equal(it.first.signalingState, 'closed');
});

test('a connection that does not encrypt gets everything at once', async () => {
  const it = sealed(), given = theirs(1, ['a', 'sendrecv', 5]);
  assert.equal(await it.does(remote('offer', given), 2), 'done ');
  assert.deepEqual(it.second.given.map(({ sdp }) => sdp), [given]);
});
