// Tests of the engine's script for audio (page/tracks.js and page/lines.js): when the microphone is open, what's sent, and whose ids are where. WebRTC is fake. Run
// with `node --test tiny-webrtc/src/pageTest/lines.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { FakeAudio, FakeMedia, FakeTrack, page, theirs } from './engine.mjs';

/** A page whose microphones are in `microphones`, and open when `opens` says so */
function speaking({ opens = async () => {}, ...rest } = {}) {
  const microphones = [];
  const mediaDevices = {
    async getUserMedia() {
      await opens();
      const it = new FakeTrack('microphone');
      microphones.push(it);
      return { getAudioTracks: () => [it] };
    },
  };
  const it = page({ connection: FakeMedia, mediaDevices, ...rest });
  it.js("newTrack(7, { echoCancellation: true }, true)");
  return Object.assign(it, { microphones, open: () => microphones.filter((one) => !one.stopped) });
}
/** What the app was told last of all lines */
const told = (it) => it.last('lines').split('\n').map((line) => {
  const [key, kind, track, direction, mid, now, tones, stopped, receives, ...streams] = line.split(' ');
  return { key: Number(key), kind, track, direction, mid: mid || null, now: now || null, tones: tones === 'true', stopped: stopped === 'true', receives: receives === 'true', streams };
});
const set = (type, sdp, who = 'Remote') => `set${who}(${JSON.stringify({ type, sdp })})`;
/** What the other side hears in the line `i`: the microphone if it's on, silence, or nothing */
const heard = (it, i = 0) => {
  const track = it.pc.lines[i].sender.track;
  return !track ? 'nothing' : track.name === 'microphone' && track.enabled && !track.stopped ? 'the microphone' : 'silence';
};
/** Sends the app's track 7 in a connection that both sides agreed on */
async function talking(options) {
  const it = speaking(options);
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'sendrecv', 'them their-mic'])));
  await it.settled();
  return it;
}

test('the microphone opens once both sides agreed that it is sent, and not before', async () => {
  const it = speaking();
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.steps('setLocal(null)');
  assert.equal(it.microphones.length, 0);
  assert.equal(heard(it), 'silence');
  await it.steps(set('answer', theirs(['0', 'recvonly'])));
  await it.settled();
  assert.equal(it.open().length, 1);
  assert.equal(heard(it), 'the microphone');
  assert.equal(it.last('recording'), 'true');
});

test('it stays closed if the other side takes no audio', async () => {
  const it = speaking();
  it.js("at(1).addTrack(1, 7, 'mic', [])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'inactive'])));
  await it.settled();
  assert.equal(it.microphones.length, 0);
});

for (const [what, script, sent] of [
  ['turned off', 'turnTrack(7, false)', 'silence'],
  ['muted with all others', 'muteMicrophone(true)', 'silence'],
  ['ended', 'endTrack(7)', 'silence'],
  ['taken out of its line', 'at(1).setTrack(1, null)', 'nothing'],
  ['removed', 'at(1).removeTrack(1)', 'nothing'],
  ['in a line that is stopped', 'at(1).stopLine(1)', 'nothing'],
  ['in a connection that closes', 'at(1).close()', 'silence'],
  ['in a connection that failed', 'at(1).cut()', 'silence'],
]) {
  test(`a track that's ${what} isn't heard any more`, async () => {
    const it = await talking();
    it.js(script);
    await it.settled();
    assert.equal(heard(it), sent);
    const stays = /^(turnTrack|mute)/.test(script);
    assert.equal(it.open().length, stays ? 1 : 0);
    assert.equal(it.last('recording'), String(stays));
  });

  test(`nor one that's ${what} while the microphone opens`, async () => {
    let open;
    const it = await talking({ opens: () => new Promise((done) => { open = done; }) });
    it.js(script);
    open();
    await it.settled();
    assert.equal(heard(it), sent);
    assert.equal(it.open().length, /^(turnTrack|mute)/.test(script) ? 1 : 0);
  });
}

test('the other side hears of a track that was removed, with the next offer', async () => {
  const it = await talking();
  it.js('at(1).removeTrack(1)');
  assert.equal(it.pc.lines[0].direction, 'recvonly');
});

test('turned on again, it is heard again', async () => {
  const it = await talking();
  it.js('turnTrack(7, false)');
  it.js('turnTrack(7, true)');
  assert.equal(heard(it), 'the microphone');
});

test('a microphone that could not be opened is told, and gets another try when the app turns its track on', async () => {
  let refuses = true;
  const it = await talking({ opens: async () => { if (refuses) throw new Error('NotAllowedError'); } });
  assert.equal(it.last('refused'), 'Error: NotAllowedError');
  assert.equal(heard(it), 'silence');
  refuses = false;
  it.js('turnTrack(7, true)');
  await it.settled();
  assert.equal(heard(it), 'the microphone');
});

test('a microphone that the system takes is told, and nothing is sent of it', async () => {
  const it = await talking();
  it.open()[0].onended();
  await it.settled();
  assert.equal(it.last('lost'), 'The system ended it');
  assert.equal(heard(it), 'silence');
  assert.equal(it.last('recording'), 'false');
});

test('nothing goes on recording if the line ends just as the microphone opens', async () => {
  const it = speaking();
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  await it.steps('setLocal(null)');
  it.pc.lines[0].sender.replaceTrack = async () => { throw new Error('InvalidStateError'); };
  await it.steps(set('answer', theirs(['0', 'sendrecv'])));
  await it.settled();
  assert.notEqual(it.microphones.length, 0);
  assert.equal(it.open().length, 0);
});

test('one track in two connections opens the microphone once, and it closes with the last one', async () => {
  const it = await talking();
  const first = it.pc;
  it.js("begin(2, {}, false); at(2).addTrack(1, 7, 'mic', ['me'])");
  it.js('at(2).step(1, () => at(2).setLocal(null))');
  it.js(`at(2).step(2, () => at(2).${set('answer', theirs(['0', 'sendrecv']))})`);
  await it.settled();
  assert.equal(it.microphones.length, 1);
  assert.equal(heard(it), 'the microphone');
  it.js('at(2).close()');
  await it.settled();
  assert.equal(it.open().length, 1);
  assert.equal(first.lines[0].sender.track, it.open()[0]);
  it.js('at(1).removeTrack(1)');
  await it.settled();
  assert.equal(it.open().length, 0);
});

test('another track takes the place of the one before', async () => {
  const it = await talking();
  it.js("newTrack(8, {}, true); at(1).setTrack(1, 8)");
  await it.settled();
  assert.equal(it.microphones.length, 2);
  assert.deepEqual(it.open(), [it.microphones[1]]);
  assert.equal(it.pc.lines[0].sender.track, it.microphones[1]);
});

test('a track that is added right after one was removed is there, and in the same line if nothing was sent yet', async () => {
  const it = speaking();
  it.js("at(1).addTrack(1, 7, 'mic', [])");
  it.js("at(1).removeTrack(1); newTrack(8, {}, true); at(1).addTrack(1, 8, 'mic-2', [])");
  await it.settled();
  assert.equal(it.pc.lines.length, 1);
  assert.equal(heard(it), 'silence');
});

test('a track that went into another line can be stopped before the app hears of that', async () => {
  for (const stop of ['setTrack(5, null)', 'removeTrack(5)', 'stopLine(5)']) {
    const it = speaking();
    await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t'])));
    it.js("at(1).addTrack(5, 7, 'mic', ['me'])");
    await it.steps('setLocal(null)');
    assert.equal(it.js('tracks.get(7).users.size'), 1);
    it.js(`at(1).${stop}`);
    assert.equal(it.js('tracks.get(7).users.size'), 0, stop);
    // by then it's called by its own key, and the other one is free
    it.js("at(1).settled(5); at(1).setTrack(5, 7)");
    assert.equal(it.js('tracks.get(7).users.size'), 0);
  }
});

test('the app hears that tones can be sent, though the web view only takes them a moment after it is connected', async () => {
  const it = speaking(), tones = () => told(it)[0].tones;
  it.js("at(1).addTrack(1, 7, 'mic', ['me'])");
  const dtmf = it.pc.lines[0].sender.dtmf = { canInsertDTMF: false };
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'sendrecv', 'them t'])));
  assert.equal(tones(), false);
  it.pc.connectionState = 'connected';
  it.pc.onconnectionstatechange();
  assert.equal(tones(), false);
  dtmf.canInsertDTMF = true;
  await new Promise((done) => setTimeout(done, 100));
  assert.equal(tones(), true);
  // it looks no more after that
  const count = it.posts.length;
  dtmf.canInsertDTMF = false;
  await new Promise((done) => setTimeout(done, 300));
  assert.equal(it.posts.length, count);
});

test('the app hears of a line it did not expect its track in', async () => {
  const it = speaking();
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t'])));
  it.js("at(1).addTrack(5, 7, 'mic', ['me'])");
  assert.equal(it.posts.filter((one) => one.startsWith('1 sender ')).pop(), '1 sender 5\n-1 false');
  assert.equal(it.pc.lines.length, 1);
  // and the other way round: the line it expected had been used
  it.pc.lines[0].hasSent = true;
  it.js("at(1).removeTrack(-1); newTrack(8, {}, true); at(1).addTrack(-1, 8, 'mic-2', [])");
  assert.equal(it.posts.filter((one) => one.startsWith('1 sender ')).pop(), '1 sender -1\n-2 true');
  assert.equal(it.pc.lines.length, 2);
});

test("what's in the lines is told before a description counts as set", async () => {
  const it = speaking();
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t', 'all t'], ['1', 'recvonly'])));
  const lines = told(it);
  assert.deepEqual(lines.map(({ key, mid, receives, streams }) => ({ key, mid, receives, streams })),
    [{ key: -1, mid: '0', receives: true, streams: ['them', 'all'] }, { key: -2, mid: '1', receives: false, streams: [] }]);
  const kinds = it.posts.map((one) => one.split(' ')[1]);
  assert.ok(kinds.indexOf('signaling') < kinds.indexOf('lines') && kinds.indexOf('lines') < kinds.indexOf('done'), kinds.join());
});

test('what arrives is played, as loud as the app wants, until it ends', async () => {
  FakeAudio.all = [];
  const it = speaking();
  await it.steps(set('offer', theirs(['0', 'sendonly', 'them t'])), 'setLocal(null)');
  const [audio] = FakeAudio.all;
  assert.equal(audio.paused, false);
  it.js('at(1).hear(-1, true, 0.5)');
  assert.deepEqual([audio.volume, audio.muted, it.pc.lines[0].receiver.track.enabled], [0.5, false, true]);
  it.js('mutePlaying(true)');
  assert.equal(audio.muted, true);
  it.js('mutePlaying(false); at(1).hear(-1, false, 1)');
  assert.deepEqual([audio.muted, it.pc.lines[0].receiver.track.enabled], [true, false]);
  await it.steps(set('offer', theirs(['0', 'inactive'])));
  assert.equal(audio.paused, true);
  assert.equal(told(it)[0].receives, false);
});

for (const [chrome, isShared] of [[74, true], [91, true], [92, false], [159, false]]) {
  test(`what plays ${isShared ? 'lets go of the output for a moment' : 'goes on'} in Chrome ${chrome} when another page of the app is gone`, async () => {
    FakeAudio.all = [];
    const it = speaking({ chrome });
    await it.steps(set('offer', theirs(['0', 'sendonly', 'them t'])), 'setLocal(null)');
    const [audio] = FakeAudio.all, before = audio.srcObject;
    assert.ok(before);
    it.js('playAgain()');
    assert.equal(audio.srcObject, isShared ? null : before);
    await new Promise((done) => setTimeout(done, 300));
    assert.ok(audio.srcObject);
    assert.equal(audio.paused, false);
  });
}

test('only a page that is silent gives what it plays new streams, as loud as before, and none to a line that ended meanwhile', async () => {
  for (const chrome of [74, 159]) {
    FakeAudio.all = [];
    const it = speaking({ chrome });
    await it.steps(set('offer', theirs(['0', 'sendonly', 'them t'], ['1', 'sendonly', 'them u'])), 'setLocal(null)');
    const [one, other] = FakeAudio.all, before = one.srcObject;
    it.js('at(1).hear(-1, true, 0.5); mutePlaying(true); playSilent()');
    assert.equal(one.srcObject, before);
    it.js('sounding.mayStart = () => true; playSilent()');
    assert.deepEqual([one.srcObject, other.srcObject], [null, null]);
    it.js('playSilent()');
    await it.steps(set('offer', theirs(['0', 'sendonly', 'them t'], ['1', 'inactive'])));
    await new Promise((done) => setTimeout(done, 300));
    assert.ok(one.srcObject && one.srcObject !== before);
    assert.deepEqual([one.volume, one.muted, one.paused, other.srcObject], [0.5, true, false, null]);
    it.js('playSilent(); at(1).close()');
    await new Promise((done) => setTimeout(done, 300));
    assert.equal(one.srcObject, null);
  }
});

test('nothing is played any more once the app closes the connection', async () => {
  FakeAudio.all = [];
  const it = await talking();
  assert.equal(FakeAudio.all[0].paused, false);
  it.js('at(1).close()');
  assert.equal(FakeAudio.all[0].paused, true);
});

test("the descriptions the app gets have its ids, and the web view gets its own back", async () => {
  const it = speaking();
  it.js("at(1).addTrack(1, 7, 'mic', ['me', 'all$&'])");
  it.js("newTrack(8, {}, true); at(1).addTransceiver(2, 'audio', 8, 'music', [], 'sendonly', [])");
  await it.steps('offer({})');
  const offer = it.last('done');
  assert.deepEqual(offer.match(/^a=(msid|ssrc).*$/gm).map((one) => one.trim()), [
    'a=msid-semantic: WMS me all$&', 'a=msid:me mic', 'a=msid:all$& mic', 'a=ssrc:7 msid:me mic', 'a=msid:- music', 'a=ssrc:7 msid:- music',
  ]);
  assert.doesNotMatch(offer, /web-/);
  let given;
  const before = it.pc.setLocalDescription.bind(it.pc);
  it.pc.setLocalDescription = (one) => { given = one.sdp; return before(one); };
  const text = offer.slice('offer\n'.length).replace('UDP 111', 'UDP 111 0');
  await it.steps(set('offer', text, 'Local'));
  assert.deepEqual(given.match(/^a=(msid:|ssrc).*$/gm).map((one) => one.trim()), it.pc.lines.flatMap((line) =>
    [`a=msid:${line.stream.id} ${line.first}`, `a=ssrc:7 msid:${line.stream.id} ${line.first}`]));
  assert.match(given, /UDP 111 0/);
  assert.match(it.last('local'), /a=msid:me mic/);
  it.js("at(1).setStreams(1, ['me-2'])");
  await it.steps('offer({})');
  assert.match(it.last('done'), /a=msid:me-2 mic\r\n/);
});

test('a line that goes on is not gone for a moment in Chrome 69, where it knows its direction only after the signaling state', async () => {
  const it = speaking({ chrome: 69 });
  const early = it.pc.agree.bind(it.pc);
  it.pc.agree = () => {
    const before = it.pc.lines.map((line) => line.currentDirection);
    early();
    const now = it.pc.lines.map((line) => line.currentDirection);
    it.pc.lines.forEach((line, i) => { line.currentDirection = before[i]; });
    it.pc.catchUp = () => it.pc.lines.forEach((line, i) => { line.currentDirection = now[i]; });
  };
  const setLocal = it.pc.setLocalDescription.bind(it.pc);
  it.pc.setLocalDescription = async (one) => { await setLocal(one); it.pc.catchUp?.(); };
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t'])), 'setLocal(null)');
  const told = it.posts.filter((one) => one.startsWith('1 lines')).map((one) => one.split('\n')[1].split(' ')[8] === 'true');
  assert.ok(told.length > 0 && told.every((one) => one), told.join());
});

test('the app is told once that something arrives', async () => {
  const it = await talking();
  it.js('at(1).watch(1); at(1).watch(1)');
  await it.settled();
  assert.equal(it.posts.filter((one) => one.startsWith('1 arrives 1')).length, 1);
});

/** A page of this Chrome with two lines that both sides agreed on, in which the other side sends `mic` and nothing */
async function withTwoLines(chrome) {
  const it = speaking({ chrome });
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', null, 'x', [], 'sendrecv', [])");
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'sendrecv', 'them mic'], ['1', 'recvonly'])));
  return it;
}
const directions = (it) => it.pc.lines.map((line) => line.direction);

test('the first line of those that share their way rests where the web view could not go on without it, and any other ends', async () => {
  for (const [chrome, first] of [[88, 'inactive'], [93, 'inactive'], [94, 'stopped'], [159, 'stopped']]) {
    const it = await withTwoLines(chrome);
    it.js('at(1).stopLine(2)');
    assert.deepEqual(directions(it), ['sendrecv', 'stopped'], chrome);
    it.js("at(1).stopLine(1); at(1).setDirection(1, 'sendrecv')");
    assert.deepEqual(directions(it), [first, 'stopped'], chrome);
    assert.equal(heard(it), 'nothing');
    await it.steps('setLocal(null)');
    // for the app, it's the same in all of them
    assert.deepEqual(told(it).map((line) => [line.key, line.stopped, line.receives]), [[1, true, false], [2, true, false]], chrome);
    await it.steps(set('answer', theirs(['0', 'inactive'], ['1', 'inactive'])));
    assert.equal(it.last('lines'), '', chrome);
  }
});

test('a line that ended is gone once both sides know, also where the web view still has it, as on iOS', async () => {
  const it = await withTwoLines(null);
  it.pc.keepsEnded = true;
  it.js('at(1).stopLine(1)');
  await it.steps('setLocal(null)');
  assert.deepEqual(told(it).map(({ key, stopped }) => [key, stopped]), [[1, true], [2, false]]);
  await it.steps(set('answer', theirs(['0', 'inactive'], ['1', 'inactive'])));
  assert.equal(it.pc.lines.length, 2);
  assert.deepEqual(told(it).map(({ key, stopped }) => [key, stopped]), [[2, false]]);
});

/** A transport for lines, which tells those that listen once it's in another state: of DTLS, and of ICE below it */
class FakeTransport {
  constructor(below) { Object.assign(this, { state: 'new', iceTransport: below, hearers: [] }); }
  addEventListener(type, it) { if (type === 'statechange') this.hearers.push(it); }
  is(state) { this.state = state; this.hearers.forEach((it) => it()); }
}
const transport = () => new FakeTransport(new FakeTransport());

test('a line that ended before the answer does not keep the connection from being connected, as WebKit goes on counting its transport', async () => {
  const it = speaking(), all = (type) => it.posts.filter((one) => one.startsWith(`1 ${type} `)).map((one) => one.split('\n')[1]);
  it.pc.keepsEnded = true;
  it.js("at(1).addTrack(1, 7, 'mic', ['me']); at(1).addTransceiver(2, 'audio', 0, '', [], 'recvonly', [])");
  await it.steps('setLocal(null)');
  const [used, left] = it.pc.lines.map((line) => line.sender.transport = transport());
  it.js('at(1).stopLine(2)');
  await it.steps(set('answer', theirs(['0', 'sendrecv', 'them t'], ['1', 'inactive'])));
  // what it calls itself from here on
  Object.assign(it.pc, { connectionState: 'connecting', iceConnectionState: 'checking' });
  it.pc.onconnectionstatechange();
  used.iceTransport.is('checking');
  used.is('connecting');
  used.iceTransport.is('connected');
  assert.deepEqual([all('connection'), all('ice')], [['connecting'], ['checking', 'connected']]);
  used.is('connected');
  assert.deepEqual([all('connection'), all('ice')], [['connecting', 'connected'], ['checking', 'connected']]);
  // an outage counts, and its end
  used.iceTransport.is('disconnected');
  used.iceTransport.is('failed');
  used.iceTransport.is('completed');
  assert.deepEqual([all('connection').slice(2), all('ice').slice(2)], [['disconnected', 'failed', 'connected'], ['disconnected', 'failed', 'completed']]);
  // the next descriptions don't change it, and what has a transport of its own from then on counts as well
  it.js("at(1).addTransceiver(3, 'audio', 0, '', [], 'recvonly', [])");
  const added = it.pc.lines[2].sender.transport = transport();
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'sendrecv', 'them t'], ['1', 'inactive'], ['2', 'sendonly', 'them u'])));
  assert.equal(all('connection').pop(), 'connecting');
  added.iceTransport.is('connected');
  added.is('connected');
  assert.equal(all('connection').pop(), 'connected');
  assert.equal(left.hearers.length, 0);
  // the other side ended DTLS, which ICE doesn't know
  [used, added].forEach((one) => { one.state = 'closed'; one.iceTransport.state = 'completed'; });
  used.is('closed');
  assert.deepEqual([it.last('connection'), it.last('ice')], ['connected', 'completed']);
  // nothing is told of one that closed
  const count = it.posts.length;
  it.pc.connectionState = 'closed';
  used.is('closed');
  assert.equal(it.posts.length, count);
});

test('the state is what the web view says as long as every transport is in use, or none is', async () => {
  for (const uses of [(one) => [one, one], (one) => [one, null], () => [null, null]]) {
    const it = await withTwoLines(null), one = transport();
    it.pc.lines.forEach((line, i) => { line.sender.transport = uses(one)[i]; });
    it.js('at(1).stopLine(2)');
    await it.steps('setLocal(null)');
    it.pc.connectionState = 'disconnected';
    it.pc.onconnectionstatechange();
    const now = [it.last('connection'), one.hearers.length];
    // or the page waits for the end of the outage
    it.pc.connectionState = 'closed';
    assert.deepEqual(now, ['disconnected', 0]);
  }
  // both lines are over
  const it = await withTwoLines(null);
  it.pc.lines.forEach((line) => { line.sender.transport = transport(); });
  it.js('at(1).stopLine(1); at(1).stopLine(2)');
  it.pc.connectionState = 'connected';
  it.pc.onconnectionstatechange();
  assert.equal(it.last('connection'), 'connected');
});

test('a new track of the app gets another line than the one that rests', async () => {
  const it = await withTwoLines(91), [line] = it.pc.lines;
  it.js("at(1).stopLine(1); at(1).stopLine(2)");
  // as if nothing had ever been sent in it, so that the web view takes it for a free one
  line.hasSent = false;
  it.js("newTrack(8, {}, true); at(1).addTrack(3, 8, 'new', ['me'])");
  assert.deepEqual(directions(it), ['inactive', 'stopped', 'sendrecv']);
  assert.deepEqual(told(await (async () => { await it.steps('offer({})'); return it; })()).map(({ key, stopped }) => [key, stopped]), [[1, true], [2, true], [3, false]]);
});

test('a line that rests is a new one once the other side sends another track in it, with nothing left of the one before', async () => {
  const it = await withTwoLines(91), [line] = it.pc.lines, codecs = [];
  Object.assign(line, { setCodecPreferences: (all) => codecs.push(all.length) });
  Object.assign(line.sender, { getParameters: () => ({ encodings: [{ active: false, maxBitrate: 9 }] }), setParameters: async (all) => { line.parameters = all; } });
  it.js('at(1).hear(1, false, 0); at(1).stopLine(1)');
  await it.steps('setLocal(null)', set('answer', theirs(['0', 'inactive'], ['1', 'recvonly'])));
  assert.deepEqual(told(it).map((one) => one.key), [2]);
  // the other side's track from before is still there, but the line has ended
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them mic'], ['1', 'recvonly'])));
  assert.deepEqual(told(it).map((one) => one.key), [2]);
  assert.equal(line.direction, 'inactive');
  await it.steps('setLocal(null)', set('offer', theirs(['0', 'sendonly', 'them another'], ['1', 'recvonly'])));
  const [again] = told(it);
  assert.deepEqual([again.key, again.mid, again.direction, again.stopped, again.receives, again.streams], [-1, '0', 'recvonly', false, true, ['them']]);
  assert.deepEqual([line.receiver.track.enabled, codecs], [true, [0]]);
  await it.settled();
  assert.deepEqual(JSON.parse(JSON.stringify(line.parameters)), { encodings: [{ active: true }] });
});

test('a line prefers the codecs that the app chose, as the web view has them, and the app hears if there is no such one', async () => {
  const it = speaking(), opus = { mimeType: 'audio/opus', clockRate: 48000, channels: 2, sdpFmtpLine: 'minptime=10;useinbandfec=1' }, g722 = { mimeType: 'audio/G722', clockRate: 8000, channels: 1 };
  it.context.RTCRtpSender = { getCapabilities: () => ({ codecs: [opus, g722], headerExtensions: [] }) };
  it.context.RTCRtpReceiver = { getCapabilities: () => null };
  it.js("at(1).addTransceiver(1, 'audio', null, 'x', [], 'sendrecv', [])");
  const chosen = [];
  it.pc.lines[0].setCodecPreferences = (all) => chosen.push([...all]);
  it.js("at(1).preferCodecs(1, [['audio/g722', ''], ['audio/OPUS', 'useinbandfec=1; minptime=10']])");
  await it.settled();
  assert.deepEqual(chosen, [[g722, opus]]);
  it.js("at(1).preferCodecs(1, [['audio/opus', 'minptime=20']])");
  await it.settled();
  assert.equal(chosen.length, 1);
  assert.match(it.last('preferences'), /There is no such codec/);
});

test('iOS leaves out H.265 in every line for video, whoever made it, also if the app asks for it', async () => {
  for (const [chrome, leaves] of [['iOS', true], [140, false]]) {
    const it = speaking({ chrome }), codecs = ['H264', 'rtx', 'H265', 'VP8'].map((name) => ({ mimeType: 'video/' + name })), chosen = [];
    it.context.RTCRtpSender = it.context.RTCRtpReceiver = { getCapabilities: () => ({ codecs, headerExtensions: [] }) };
    const add = it.pc.addTransceiver.bind(it.pc);
    it.pc.addTransceiver = (kind, init) => {
      const line = add(kind, init);
      line.receiver.track.kind = kind;
      line.setCodecPreferences = (all) => chosen.push(all.map((one) => one.mimeType.slice(6)).join(' '));
      return line;
    };
    it.js("at(1).addTransceiver(1, 'video', null, 'x', [], 'recvonly', []); at(1).addTransceiver(2, 'audio', null, 'x', [], 'recvonly', [])");
    assert.deepEqual(chosen, leaves ? ['H264 rtx VP8'] : []);
    // the app's own choice counts for all others, and none is what it was before
    it.js("at(1).preferCodecs(1, [['video/H265', '']])");
    await it.settled();
    it.js("at(1).preferCodecs(1, [['video/H265', ''], ['video/VP8', '']])");
    await it.settled();
    it.js('at(1).preferCodecs(1, [])');
    await it.settled();
    assert.deepEqual(chosen.slice(leaves ? 1 : 0), leaves ? ['', 'H264 rtx VP8', 'VP8', '', 'H264 rtx VP8'] : ['H265', 'H265 VP8', '']);
  }
});

/** A page with a line, 1, for audio without a track, whose sender is `sender` */
function sending(adds = {}) {
  const it = speaking(adds);
  it.js("at(1).addTransceiver(1, 'audio', null, 'x', [], 'sendrecv', [])");
  return Object.assign(it, { sender: it.pc.lines[0].sender });
}

test('how a track is sent is changed as the app wants, and null takes a limit away again', async () => {
  const it = sending(), set = [];
  it.sender.getParameters = () => ({ transactionId: 'a', encodings: [{ active: true, maxBitrate: 5, maxFramerate: 7 }] });
  it.sender.setParameters = async (all) => { set.push(JSON.parse(JSON.stringify(all))); };
  it.js("at(1).setParameters(1, { encodings: [{ active: false, maxBitrate: null, scaleResolutionDownBy: 2 }], degradationPreference: 'balanced' }, 3)");
  await it.settled();
  assert.deepEqual(set, [{ transactionId: 'a', encodings: [{ active: false, maxFramerate: 7, scaleResolutionDownBy: 2 }], degradationPreference: 'balanced' }]);
});

test('how a track is sent can be changed before Chrome 74 has any encodings', async () => {
  const it = sending({ chrome: 74 }), set = [];
  it.sender.getParameters = () => ({ encodings: [] });
  it.sender.setParameters = async (all) => { set.push(JSON.parse(JSON.stringify(all))); };
  it.js('at(1).setParameters(1, { encodings: [{ active: true, maxBitrate: 9 }], degradationPreference: null }, 3)');
  await it.settled();
  assert.deepEqual(set, [{ encodings: [{ active: true, maxBitrate: 9 }] }]);
});

/**
 * Has the sender of `it` take a moment for each, and refuse one that comes meanwhile but not the next after that, as was seen in Chrome 159; `refuses` says which it never takes. What counts is in the `rate`
 * it gives back, and all that ever did in `rates`.
 */
function slowly(it, { refuses = () => false } = {}) {
  const now = { rate: null, rates: [] };
  let busy = 0, isOut = false;
  it.sender.getParameters = () => ({ encodings: [{}] });
  it.sender.setParameters = async (all) => {
    const { maxBitrate } = all.encodings[0];
    if (refuses(maxBitrate)) throw Object.assign(new Error(`${maxBitrate} is wrong`), { name: 'RangeError' });
    isOut = busy > 0 && !isOut;
    if (isOut) throw Object.assign(new Error('Not now'), { name: 'InvalidStateError' });
    busy++;
    await new Promise((done) => setTimeout(done, 5));
    busy--;
    now.rate = maxBitrate;
    now.rates.push(maxBitrate);
  };
  return now;
}
const rate = (most, tries = 4) => `at(1).setParameters(1, { encodings: [{ active: true, maxBitrate: ${most} }], degradationPreference: null }, ${tries})`;
const passed = (ms) => new Promise((done) => setTimeout(done, ms));

test('the last of several quick parameters counts, though WebRTC refuses some for a moment', async () => {
  for (const count of [2, 3, 5]) {
    const it = sending(), now = slowly(it);
    for (let i = 1; i <= count; i++) it.js(rate(i));
    await passed(700);
    assert.deepEqual([now.rate, now.rates.slice().sort(), it.last('parameters')], [count, now.rates, undefined], `${count}: ${now.rates}`);
  }
});

test('parameters that waited for a description do not come after newer ones', async () => {
  const it = sending(), now = slowly(it);
  const real = it.pc.setLocalDescription.bind(it.pc);
  let goOn;
  it.pc.setLocalDescription = (all) => new Promise((done) => { goOn = () => done(real(all)); });
  it.js(rate(1));
  await passed(20);
  it.js('at(1).step(9, () => at(1).setLocal(null))');
  await it.settled();
  // refused, and then it waits for the description
  it.sender.setParameters = ((set) => async (all) => { it.sender.setParameters = set; throw Object.assign(new Error('Not now'), { name: 'InvalidStateError' }); })(it.sender.setParameters);
  it.js(rate(2));
  goOn();
  await passed(20);
  it.js(rate(3));
  await passed(500);
  assert.deepEqual([now.rate, now.rates, it.last('parameters')], [3, [1, 2, 3], undefined]);
});

test('parameters from before, during and after a description are set one after another, in the order the app gave them', async () => {
  const it = sending(), set = [], ends = [];
  it.sender.getParameters = () => ({ encodings: [{}] });
  it.sender.setParameters = (all) => new Promise((done) => { set.push(all.encodings[0].maxBitrate); ends.push(done); });
  const real = it.pc.setLocalDescription.bind(it.pc);
  let goOn;
  it.pc.setLocalDescription = (all) => new Promise((done) => { goOn = () => done(real(all)); });
  it.js('at(1).step(9, () => at(1).setLocal(null))');
  await it.settled();
  it.js(rate(1));
  it.js("at(1).step(10, () => at(1).setDirection(1, 'sendrecv'))");
  it.js(rate(2));
  goOn();
  await it.settled();
  it.js(rate(3));
  await it.settled();
  assert.deepEqual(set, [1]);
  for (const all of [[1, 2], [1, 2, 3]]) {
    ends.pop()();
    await it.settled();
    assert.deepEqual(set, all);
  }
  ends.pop()();
  assert.equal(it.last('parameters'), undefined);
});

test('quick parameters that change different things all count, also if one in between is refused at first', async () => {
  for (const isRefused of [false, true]) {
    const it = sending();
    let now = { encodings: [{ active: true }] }, count = 0;
    it.sender.getParameters = () => JSON.parse(JSON.stringify(now));
    it.sender.setParameters = async (all) => {
      if (isRefused && ++count === 2) throw Object.assign(new Error('Not now'), { name: 'InvalidStateError' });
      await passed(5);
      now = JSON.parse(JSON.stringify(all));
    };
    const says = (one, preference) => it.js(`at(1).setParameters(1, { encodings: [${one}], degradationPreference: ${preference} }, 4)`);
    says('{ active: true, maxBitrate: 1 }', 'null');
    says('{ active: true, maxBitrate: 2, scaleResolutionDownBy: 2 }', "'balanced'");
    says("{ active: true, maxBitrate: 3, networkPriority: 'high' }", 'null');
    await passed(300);
    assert.deepEqual(now, { encodings: [{ active: true, maxBitrate: 3, scaleResolutionDownBy: 2, networkPriority: 'high' }], degradationPreference: 'balanced' }, `${isRefused}`);
  }
});

test('nothing is being set when a line, a connection or a step comes to its turn, though the app goes on setting', async () => {
  const ways = { 'at(1).stopLine(1)': (it) => [it.pc.lines[0], 'stop'], 'at(1).cut()': (it) => [it.pc, 'close'], 'at(1).step(9, () => at(1).setLocal(null))': (it) => [it.pc, 'setLocalDescription'] };
  for (const [what, end] of Object.entries(ways)) {
    const it = sending(), [on, name] = end(it), real = on[name];
    let from = 0, busy = 0, seen = null, count = 0, isGoing = false, late = 0;
    it.sender.getParameters = () => ({ encodings: [{}] });
    it.sender.setParameters = async () => { late += isGoing; busy++; count++; await passed(5); busy--; };
    on[name] = function (...all) {
      seen = seen ?? [busy, performance.now() - from < 200];
      isGoing = true;
      const done = real.apply(this, all);
      return /step/.test(what) ? passed(50).then(() => { isGoing = false; return done; }) : done;
    };
    for (let i = 0; i < 40; i++) {
      // more than it can set, so some always wait
      for (let j = 0; j < 4; j++) it.js(rate(4 * i + j));
      if (i === 20) {
        from = performance.now();
        it.js(what);
      }
      await passed(1);
    }
    for (let last = -1; last !== count;) {
      last = count;
      await passed(100);
    }
    assert.deepEqual([seen, late, it.last('parameters')], [[0, true], 0, undefined], what);
    assert.equal(count === 160, /step/.test(what), `${what}: ${count}`);
  }
});

test('one that WebRTC never finishes holds up the next ones for a while only, and the app hears of it', async () => {
  const it = page({ connection: FakeMedia, soon: 100 });
  it.js("at(1).addTransceiver(1, 'audio', null, 'x', [], 'sendrecv', [])");
  const { sender } = it.pc.lines[0], set = [];
  sender.getParameters = () => ({ encodings: [{}] });
  sender.setParameters = (all) => { set.push(all.encodings[0].maxBitrate); return set.length === 1 ? new Promise(() => {}) : Promise.resolve(); };
  it.js(rate(1));
  it.js(rate(2));
  await it.settled();
  assert.deepEqual(set, [1]);
  await passed(200);
  assert.deepEqual(set, [1, 2]);
  assert.match(it.last('parameters'), /No answer/);
});

test('parameters that are wrong take no others with them, and the app hears of those alone', async () => {
  for (const wrong of [2, 3]) {
    const it = sending(), now = slowly(it, { refuses: (one) => one === wrong });
    for (const one of [1, 2, 3]) it.js(rate(one, 2));
    await passed(700);
    assert.equal(now.rate, wrong === 3 ? 2 : 3, `${wrong}`);
    assert.deepEqual(it.posts.filter((one) => one.startsWith('1 parameters ')).map((one) => /\d is wrong/.exec(one)?.[0]), [`${wrong} is wrong`]);
  }
});

test('parameters that WebRTC refuses for a moment are tried again, and the app hears if it never takes them', async () => {
  const it = sending();
  let tries = 0, most = 1;
  it.sender.getParameters = () => ({ encodings: [{}] });
  it.sender.setParameters = async () => { if (++tries <= most) throw new Error('InvalidStateError'); };
  const change = 'at(1).setParameters(1, { encodings: [{ active: true }], degradationPreference: null }, 1)';
  it.js(change);
  await new Promise((done) => setTimeout(done, 300));
  assert.deepEqual([tries, it.last('parameters')], [2, undefined]);
  tries = 0;
  most = 9;
  it.js(change);
  await new Promise((done) => setTimeout(done, 300));
  assert.equal(tries, 2);
  assert.match(it.last('parameters'), /InvalidStateError/);
});

test('a step that comes just as a stopped line can end still comes after that', async () => {
  for (const isAnswered of [true, false]) {
    for (let turns = 0; turns < (isAnswered ? 20 : 2); turns++) {
      const it = sending(), said = [], [line] = it.pc.lines, make = it.pc.createOffer.bind(it.pc);
      let done = null;
      it.sender.getParameters = () => ({ encodings: [{}] });
      it.sender.setParameters = () => new Promise((end) => { done = end; });
      line.stop = () => { said.push('stop'); };
      it.pc.createOffer = (...all) => { said.push('createOffer'); return make(...all); };
      it.js('at(1).setParameters(1, { encodings: [{ active: true }], degradationPreference: null }, 1)');
      await it.settled();
      // a clock that's past the time of whoever looks second
      let now = 0;
      if (!isAnswered) it.context.performance = { now: () => { now += 200.5; return now; } };
      it.js('at(1).stopLine(1)');
      if (isAnswered) done();
      for (let i = 0; i < turns; i++) await null;
      it.js('at(1).step(7, () => at(1).offer({}))');
      for (let i = 0; i < 100 && said.length < 2; i++) await new Promise((end) => setTimeout(end, 10));
      assert.deepEqual(said, ['stop', 'createOffer'], `${isAnswered}, ${turns} turns later`);
    }
  }
});

test('a line or its connection only ends once nothing is being set about its senders, or after a while', async () => {
  const change = 'at(1).setParameters(1, { encodings: [{ active: true }], degradationPreference: null }, 1)', wait = (ms) => new Promise((done) => setTimeout(done, ms));
  /** A page that sets something about its sender until `done` is called, and `said` is what it did meanwhile */
  const setting = async () => {
    const it = sending(), said = [], [line] = it.pc.lines, { pc } = it;
    Object.assign(it, { said, done: () => {} });
    it.sender.getParameters = () => ({ encodings: [{}] });
    it.sender.setParameters = () => { said.push('set'); return new Promise((done) => { it.done = done; }); };
    line.stop = () => { said.push('stop'); };
    for (const what of ['close', 'createOffer', 'setRemoteDescription']) {
      const real = pc[what].bind(pc);
      pc[what] = (...all) => { said.push(what); return real(...all); };
    }
    it.js(change);
    await it.settled();
    assert.deepEqual(said, ['set']);
    return it;
  };
  const ways = {
    // the offer after that has to know that it ended
    'at(1).stopLine(1); at(1).step(7, () => at(1).offer({}))': ['stop', 'createOffer'],
    "at(1).step(7, () => at(1).setRemote({ type: 'offer', sdp: 'v=0\\r\\n' }))": ['setRemoteDescription'],
    'at(1).close()': ['close'],
    'at(1).cut()': ['close'],
  };
  for (const [what, does] of Object.entries(ways)) {
    for (const ends of [true, false]) {
      const it = await setting(), { said } = it;
      it.js(what);
      await wait(100);
      assert.deepEqual(said, ['set'], what);
      if (ends) it.done(); else await wait(400);
      await it.settled();
      assert.deepEqual(said, ['set', ...does], `${what} ${ends}`);
    }
    // nothing waits if nothing is being set
    const it = await setting(), { said } = it;
    it.done();
    await it.settled();
    it.js(what);
    if (!what.includes('step')) assert.deepEqual(said, ['set', ...does], what);
  }
  // what's received ends at once all the same
  const stopping = await setting();
  let isHeard = true;
  stopping.pc.lines[0].receiver.track.stop = () => { isHeard = false; };
  stopping.js('at(1).stopLine(1)');
  assert.deepEqual([isHeard, stopping.said], [false, ['set']]);
  // nor is anything set while a description is on its way, which can end the line, not even as a second try
  const it = await setting(), { said, pc } = it;
  it.done();
  await it.settled();
  let goOn;
  pc.setRemoteDescription = () => { said.push('begins'); return new Promise((done) => { goOn = () => { said.push('ends'); done(); }; }); };
  it.js("at(1).step(8, () => at(1).setRemote({ type: 'offer', sdp: 'v=0\\r\\n' }))");
  await it.settled();
  it.js(change);
  await it.settled();
  goOn();
  await it.settled();
  assert.deepEqual(said, ['set', 'begins', 'ends', 'set']);
  it.done();
  await it.settled();
  let refusals = 1;
  const real = it.sender.setParameters;
  it.sender.setParameters = (all) => (refusals-- > 0 ? Promise.reject(new Error('InvalidStateError')) : real(all));
  it.js(change);
  await it.settled();
  it.js("at(1).step(9, () => at(1).setRemote({ type: 'offer', sdp: 'v=0\\r\\n' }))");
  await wait(300);
  assert.deepEqual(said.slice(4), ['begins']);
  goOn();
  await it.settled();
  assert.deepEqual(said.slice(4), ['begins', 'ends', 'set']);
});

/** A connection like `talking`'s that sets something about its line 1 until `done` is called, and the app stopped that line meanwhile */
async function ending() {
  const it = await talking(), [line] = it.pc.lines, set = [];
  Object.assign(line.sender, { getParameters: () => ({ encodings: [{}] }), setParameters: () => new Promise((done) => { set.push(1); it.done = done; }) });
  it.js('newTrack(8, {}, true); at(1).setParameters(1, { encodings: [{ active: true }], degradationPreference: null }, 1)');
  await it.settled();
  assert.deepEqual([set.length, it.open().length], [1, 1]);
  it.js('at(1).stopLine(1)');
  assert.equal(line.direction, 'sendrecv');
  return Object.assign(it, { line });
}

test('nothing that the app does with a line that is about to end opens the microphone', async () => {
  for (const what of ["at(1).setTrack(1, 8)", "at(1).setDirection(1, 'sendonly')", "at(1).addTrack(3, 8, 'mic-2', [])"]) {
    const it = await ending();
    it.js(what);
    await it.settled();
    assert.deepEqual([it.open().length, it.line.direction, heard(it) === 'the microphone'], [0, 'sendrecv', false], what);
    it.done();
    await it.settled();
    assert.deepEqual([it.open().length, it.line.direction, heard(it) === 'the microphone'], [0, 'stopped', false], what);
  }
});

test('a new track gets another line than one that is about to end, or has, though the web view would take that', async () => {
  for (const refuses of [false, true]) {
    const it = speaking();
    it.js("at(1).addTransceiver(1, 'audio', null, 'x', [], 'recvonly', [])");
    const [line] = it.pc.lines, { pc } = it;
    if (refuses) {
      // as Chrome 159 does
      pc.addTrack = () => { throw new Error('The existing transceiver is stopping.'); };
    } else {
      Object.assign(line.sender, { getParameters: () => ({ encodings: [{}] }), setParameters: () => new Promise((done) => { it.done = done; }) });
      it.js('at(1).setParameters(1, { encodings: [{ active: true }], degradationPreference: null }, 1)');
      await it.settled();
    }
    it.js("at(1).stopLine(1); at(1).addTrack(2, 7, 'mic', ['me'])");
    assert.deepEqual([pc.lines.length, line.sender.track, pc.lines[1].direction], [2, null, 'sendrecv'], `${refuses}`);
    if (it.done) it.done();
    await it.steps('setLocal(null)', set('answer', theirs(['0', 'inactive'], ['1', 'recvonly'])));
    await it.settled();
    assert.deepEqual([pc.lines.length, heard(it), it.open().length], [1, 'the microphone', 1], `${refuses}`);
  }
});

test('a new track is not lost if the web view would not take it out of a line that is about to end', async () => {
  const it = await ending();
  it.pc.removeTrack = () => { throw new Error('InvalidStateError'); };
  it.pc.addTrack = () => { it.pc.lines[0].sender.track = null; return it.pc.lines[0].sender; };
  it.js("at(1).addTrack(3, 8, 'mic-2', [])");
  assert.deepEqual([it.pc.lines.length, it.pc.lines[1]?.direction], [2, 'sendrecv']);
  it.done();
});

test('what is set while a description is on its way reaches the line that the app meant', async () => {
  const it = speaking(), set = [];
  // the other side's line is there first, so the web view puts the track into it, and not into one of its own
  await it.steps(`setRemote(${JSON.stringify({ type: 'offer', sdp: theirs(['0', 'sendrecv', 'them mic']) })})`);
  it.js("at(1).addTrack(5, 7, 'mic', ['me'])");
  const [line] = it.pc.lines;
  Object.assign(line.sender, { getParameters: () => ({ encodings: [{}] }), setParameters: async (all) => { set.push(all.encodings[0].maxBitrate); } });
  const real = it.pc.setLocalDescription.bind(it.pc);
  let goOn;
  it.pc.setLocalDescription = (all) => new Promise((done) => { goOn = () => done(real(all)); });
  it.js('at(1).step(9, () => at(1).setLocal(null))');
  await it.settled();
  // the app hears where the track is, and says that it knows, before the step is over
  it.js('at(1).setParameters(5, { encodings: [{ active: true, maxBitrate: 9 }], degradationPreference: null }, 1); at(1).settled(5)');
  await it.settled();
  assert.deepEqual(set, []);
  goOn();
  await it.settled();
  assert.deepEqual(set, [9]);
});

test('tones are only sent while they can be, and the app hears after each which still wait', async () => {
  const it = sending(), sent = [], dtmf = { canInsertDTMF: false, toneBuffer: '', insertDTMF: (...all) => sent.push(all) };
  it.sender.dtmf = dtmf;
  it.js("at(1).sendTones(1, '12', 100, 50)");
  assert.deepEqual(sent, []);
  dtmf.canInsertDTMF = true;
  it.js("at(1).sendTones(1, '12', 100, 50)");
  assert.deepEqual(sent, [['12', 100, 50]]);
  for (const left of ['2', '']) {
    dtmf.toneBuffer = left;
    dtmf.ontonechange();
    assert.equal(it.last('tones'), left);
  }
  it.js("at(1).sendTones(7, '12', 100, 50)");
  assert.equal(sent.length, 1);
});

test('a track is in other streams for the other side with the next offer, which the app hears that it needs', async () => {
  const it = sending();
  it.js("at(1).setStreams(1, ['one', 'two'])");
  assert.ok(it.posts.includes('1 needed 0\n'), it.posts.join());
  await it.steps('offer({})');
  assert.match(it.last('done'), /a=msid:one x\r\na=msid:two x\r\n/);
});

test("a line that the other side offered names the app's streams too, and its track as the web view did", async () => {
  const it = speaking();
  await it.steps(set('offer', theirs(['0', 'sendrecv', 'them t'])));
  const [line] = it.pc.lines;
  line.stream = { id: '-' };
  it.js("at(1).setStreams(-1, ['one', 'two'])");
  assert.ok(!it.posts.includes('1 needed 0\n'), it.posts.join());
  await it.steps('answer()');
  const answer = it.last('done');
  assert.ok(answer.includes(`a=msid:one ${line.first}\r\na=msid:two ${line.first}\r\n`) && answer.includes(`a=ssrc:7 msid:one ${line.first}\r\n`), answer);
  // the web view gets back what it wrote
  let given;
  const before = it.pc.setLocalDescription.bind(it.pc);
  it.pc.setLocalDescription = (one) => { given = one.sdp; return before(one); };
  await it.steps(set('answer', answer.slice(answer.indexOf('answer\n') + 7), 'Local'));
  assert.ok(given.includes(`a=msid:- ${line.first}\r\n`) && !given.includes('msid:one'), given);
  it.js('at(1).setStreams(-1, [])');
  assert.ok(it.posts.includes('1 needed 0\n'), it.posts.join());
  await it.steps('offer({})');
  assert.ok(it.last('done').includes(`a=msid:- ${line.first}\r\n`), it.last('done'));
});

test('a line goes the way the app wants with the next description', () => {
  const it = sending();
  it.js("at(1).setDirection(1, 'recvonly')");
  assert.equal(it.pc.lines[0].direction, 'recvonly');
  it.js("at(1).stopLine(1); at(1).setDirection(1, 'sendrecv')");
  assert.equal(it.pc.lines[0].direction, 'stopped');
});

test('a new line has the encodings that the app wants, without the limits it has none for', () => {
  const it = speaking(), add = it.pc.addTransceiver.bind(it.pc), asked = [];
  it.pc.addTransceiver = (track, init) => { asked.push(JSON.parse(JSON.stringify(init.sendEncodings ?? null))); return add(track, init); };
  it.js("at(1).addTransceiver(1, 'video', null, 'x', [], 'sendonly', [{ active: true, rid: 'f', maxBitrate: null, maxFramerate: 15 }, { active: false, rid: 'h', maxBitrate: 9, maxFramerate: null }])");
  it.js("at(1).addTransceiver(2, 'video', null, 'y', [], 'sendonly', [])");
  assert.deepEqual(asked, [[{ active: true, rid: 'f', maxFramerate: 15 }, { active: false, rid: 'h', maxBitrate: 9 }], null]);
});

test('the app gets the stats of what a line sends or receives, and none of one that is not there', async () => {
  const it = sending();
  it.sender.getStats = async () => new Map([['out', { type: 'outbound-rtp' }]]);
  it.js('at(1).tellLineStats(5, 1, true); at(1).tellLineStats(6, 1, false); at(1).tellLineStats(7, 9, true)');
  await it.settled();
  assert.deepEqual(it.posts.filter((one) => one.includes(' stats ')).sort(),
    ['1 stats 5\n[{"type":"outbound-rtp"}]', '1 stats 6\n[{"type":"inbound-rtp","packetsReceived":3}]', '1 stats 7\n[]']);
});
