// Tests of the engine's script (page/factory.js and page/connection.js) for what only some web views do. The connection is fake. Run with
// `node --test tiny-webrtc/src/pageTest/connection.test.mjs`.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { names, script } from './script.mjs';
import { own, page, sdp } from './engine.mjs';

const description = (type, text = sdp('them')) => JSON.stringify({ type, sdp: text });

test('an offer of the other side only takes back this one if the app says so', async () => {
  const strict = page();
  assert.deepEqual(await strict.steps('setLocal(null)', `setRemote(${description('offer')})`), ['done 1', 'undone 2']);
  assert.equal(strict.pc.signalingState, 'have-local-offer');
  const yielding = page({ rollsBack: true });
  assert.deepEqual(await yielding.steps('setLocal(null)', `setRemote(${description('offer')})`), ['done 1', 'done 2']);
});

test('a connection that is cut off ends at once, but in Chrome 69 only once it was answered, as the page locks up otherwise', async () => {
  for (const chrome of [69, 124]) {
    let answer, closed = 0;
    const it = page({ chrome, adds: { getStats: () => new Promise((done) => { answer = done; }), close() { closed++; } } });
    it.js('at(1).tellStats(7)');
    it.js('at(1).cut()');
    assert.deepEqual([closed, it.posts.includes('1 asking 0\n')], chrome === 69 ? [0, true] : [1, false]);
    answer(new Map());
    await new Promise((done) => setTimeout(done, 5));
    assert.equal(closed, 1);
  }
});

test('a question to one connection holds up no other one that ends in the same page', async () => {
  const closed = [];
  const it = page({ chrome: 69, adds: { getStats: () => new Promise(() => {}), close() { closed.push(this); } } });
  const first = it.pc;
  it.js('begin(2, {}, false)');
  it.js('begin(3, {}, false)');
  it.js('at(1).tellStats(7); at(2).cut(); at(3).close()');
  await it.settled();
  assert.equal(closed.length, 2);
  assert.ok(!closed.includes(first));
  assert.ok(it.posts.includes('3 shut 0\n') && !it.posts.some((post) => / asking /.test(post)));
});

test('steps wait for each other, and one that fails holds up none', async () => {
  const it = page();
  const candidate = `addCandidate({ candidate: 'x', sdpMid: 'data', sdpMLineIndex: 5 })`;
  assert.deepEqual(await it.steps(candidate, `setRemote(${description('offer', 'bad')})`, `setRemote(${description('offer')})`, candidate, 'setLocal(null)'),
    ['undone 1', 'undone 2', 'done 3', 'done 4', 'done 5']);
  // by its mid, whatever the app says
  assert.equal(it.pc.candidate.sdpMLineIndex, 0);
  assert.equal(it.pc.localDescription.type, 'answer');
});

test('the app knows the descriptions before it hears that they were set', async () => {
  const it = page();
  await it.steps('setLocal(null)');
  const order = it.posts.map((post) => post.split('\n')[0]);
  assert.ok(order.indexOf('1 local 0') < order.indexOf('1 signaling 1'));
  assert.ok(order.indexOf('1 signaling 1') < order.indexOf('1 done 1'));
});

test('the app hears once that an offer is needed until it makes one, however often the web view says so', async () => {
  const it = page(), told = () => it.posts.filter((post) => post.startsWith('1 needed')).length;
  it.pc.onnegotiationneeded();
  it.pc.onnegotiationneeded();
  assert.equal(told(), 1);
  await it.steps('offer({})');
  // for something that this offer doesn't have
  it.pc.onnegotiationneeded();
  assert.equal(told(), 2);
  await it.steps('setLocal(null)', `setRemote(${description('answer')})`);
  it.pc.onnegotiationneeded();
  assert.equal(told(), 3);
});

test('web views without restartIce get it with the next offer', async () => {
  const old = page();
  old.js('at(1).restart()');
  assert.ok(old.posts.includes('1 needed 0\n'));
  await old.steps('offer({ iceRestart: false })', 'offer({ iceRestart: false })');
  assert.deepEqual(old.pc.asked.map((it) => it.iceRestart), [true, false]);
  let restarts = 0;
  const today = page({ adds: { restartIce() { restarts++; } } });
  today.js('at(1).restart()');
  await today.steps('offer({ iceRestart: false })');
  assert.deepEqual([restarts, today.pc.asked[0].iceRestart], [1, false]);
});

test('the app hears that candidates are looked for before the first one, also after an ICE restart, and never twice', () => {
  const it = page();
  const found = (ufrag) => it.pc.onicecandidate({ candidate: { candidate: 'candidate:1', sdpMid: 'data', sdpMLineIndex: 0, usernameFragment: ufrag } });
  const now = (state) => { it.pc.iceGatheringState = state; it.pc.onicegatheringstatechange(); };
  const told = () => it.posts.splice(0).map((one) => /^1 (gathering|candidate) \d+\n(\w+)/.exec(one)).filter(Boolean).map(([, type, what]) => (type === 'gathering' ? what : type));
  // a busy web view tells of the first candidate too early
  found('a');
  now('gathering');
  found('a');
  now('complete');
  assert.deepEqual(told(), ['gathering', 'candidate', 'candidate', 'complete']);
  // one that comes late, such as from a network that wasn't there before, begins nothing
  found('a');
  assert.deepEqual(told(), ['candidate']);
  for (const isEarly of [true, false]) {
    const ufrag = `after ${isEarly}`;
    if (isEarly) found(ufrag);
    now('gathering');
    found(ufrag);
    now('complete');
    assert.deepEqual(told(), ['gathering', ...(isEarly ? ['candidate'] : []), 'candidate', 'complete']);
  }
});

test('the news that there are no more candidates never fails', async () => {
  const it = page();
  assert.deepEqual(await it.steps(`setRemote(${description('offer')})`, `addCandidate({ candidate: '', sdpMid: 'data', sdpMLineIndex: 0 })`), ['done 1', 'done 2']);
});

test('an answer without channels ends those that were offered', async () => {
  const it = page();
  it.js(`at(1).openChannel(3, 'x', {})`);
  await it.steps('setLocal(null)', `setRemote(${description('answer', sdp('them', 0))})`);
  assert.ok(it.posts.includes('1 closed 3\n'), it.posts.join());
});

/** An SDP with a line for video, whose text looks like a size too, and one for channels that says `size` */
const sized = (size) => `v=0\r\no=- us 2 IN IP4 127.0.0.1\r\nm=video 9 X 96\r\na=mid:0\r\na=max-message-size:7\r\n${sdp('us').split('\r\n').slice(2).join('\r\n')}${size === null ? '' : `a=max-message-size:${size}\r\n`}`;

/** What the app gets of an offer that says `size`, and of the description once it set that; and what the web view gets then */
async function handed(size, web, change = (it) => it) {
  const it = page({ ...web, adds: { createOffer: async () => ({ type: 'offer', sdp: sized(size) }) } });
  await it.steps('offer({})');
  const made = it.last('done').split('\n').slice(1).join('\n');
  await it.steps(`setLocal(${description('offer', change(made))})`);
  return [made, it.last('local').split('\n').slice(1).join('\n'), it.pc.localDescription.sdp];
}

test('a web view that tears large messages asks for none, and still sends as large ones itself', async () => {
  for (const web of [{ chrome: 74 }, { chrome: 91 }, { chrome: 99 }, { chrome: 'none' }, { chrome: 124, window: { getsWhole: false } }]) {
    // 0 is no limit
    for (const size of [262144, 0, 65537]) assert.deepEqual(await handed(size, web), [sized(65536), sized(65536), sized(size)], JSON.stringify(web));
    for (const size of [65536, 1000, null]) assert.deepEqual(await handed(size, web), [sized(size), sized(size), sized(size)], JSON.stringify(web));
  }
  for (const web of [{ chrome: 100 }, { chrome: 124 }, { chrome: 'none', window: { getsWhole: true } }, { chrome: 91, window: { getsWhole: true } }]) {
    assert.deepEqual(await handed(262144, web), [sized(262144), sized(262144), sized(262144)], JSON.stringify(web));
  }
});

test('a smaller size that the app writes itself stays', async () => {
  const smaller = (it) => it.replace('size:65536', 'size:1000');
  assert.deepEqual(await handed(262144, { chrome: 91 }, smaller), [sized(65536), sized(1000), sized(1000)]);
});

test('Chrome 69 does not get the line it refuses', async () => {
  const offer = sdp('them').replace('m=application', 'a=extmap-allow-mixed\r\nm=application');
  for (const [chrome, wanted] of [[69, sdp('them')], [74, offer]]) {
    const it = page({ chrome });
    await it.steps(`setRemote(${description('offer', offer)})`);
    assert.equal(it.pc.remoteDescription.sdp, wanted);
  }
});

test('messages that come after the end of a channel come before it for the app', async () => {
  const it = page();
  const listeners = [];
  it.pc.sctp = { state: 'connected', addEventListener() {} };
  const channel = { label: 'x', id: 0, readyState: 'open', ordered: true, protocol: '', maxRetransmits: null, maxPacketLifeTime: null, bufferedAmount: 0,
    addEventListener(type, run) { if (type === 'message') listeners.push(run); }, close() {} };
  const say = (data) => { channel.onmessage({ data }); listeners.forEach((run) => run()); };
  it.pc.ondatachannel({ channel });
  channel.onopen();
  say('first');
  channel.readyState = 'closed';
  channel.onclose();
  await new Promise((done) => setTimeout(done, 200));
  say('last');
  await new Promise((done) => setTimeout(done, 200));
  assert.ok(!it.posts.includes('1 closed -1\n'), 'It waits again after each message');
  await new Promise((done) => setTimeout(done, 300));
  const events = it.posts.map((post) => post.split('\n').join(' ').trim()).filter((post) => /^1 (text|clos)/.test(post));
  assert.deepEqual(events, ['1 text -1 first', '1 closing -1', '1 text -1 last', '1 closed -1']);
});

test('stats after closing are the last ones, and Chrome 69 is not asked then', async () => {
  for (const [chrome, times] of [[69, 0], [124, 1]]) {
    let asked = 0;
    const it = page({ chrome, adds: { async getStats() { asked++; return new Map([['a', { id: 'a' }]]); } } });
    it.js('at(1).close(); at(1).tellStats(7)');
    await new Promise((done) => setTimeout(done, 20));
    assert.equal(asked, times);
    assert.ok(it.posts.includes(`1 stats 7\n${times ? '[{"id":"a"}]' : '[]'}`), it.posts.join());
    assert.ok(it.posts.includes('1 shut 0\n'));
  }
});

test('the app is told which step changed the signaling state', async () => {
  const it = page();
  await it.steps('offer({})', 'setLocal(null)');
  assert.deepEqual(it.posts.filter((one) => one.startsWith('1 signaling')), ['1 signaling 2\nhave-local-offer']);
});

test('no function or variable of the scripts has the name of another one that it would hide', () => {
  const all = [...names('channels'), ...['factory', 'playing', 'tracks', 'cameras', 'lines', 'connection'].flatMap((script) =>
    Array.from(own(script).matchAll(/^(?:function (\w+)|(?:const|let) (.*))/gm), ([, name, rest]) => name ? [name] : Array.from(rest.matchAll(/(?:^|, )(\w+)(?= =|,|;)/g), ([, it]) => it)).flat())];
  assert.deepEqual(all.filter((it, i) => all.indexOf(it) !== i), []);
});

/** The other side's description number `version` with sound in Opus and tones by both clocks, or only by `clocks` */
const withTones = (version, clocks = [48000, 8000]) => ['v=0', `o=- 7 ${version} IN IP4 127.0.0.1`, 's=-', `m=audio 9 UDP/TLS/RTP/SAVPF 111 0${clocks.includes(48000) ? ' 110' : ''}${clocks.includes(8000) ? ' 126' : ''}`,
  'a=mid:0', 'a=rtpmap:111 opus/48000/2', 'a=fmtp:111 minptime=10', ...(clocks.includes(48000) ? ['a=rtpmap:110 telephone-event/48000'] : []), ...(clocks.includes(8000) ? ['a=rtpmap:126 telephone-event/8000', 'a=fmtp:126 0-15'] : []),
  'a=sendrecv', ''].join('\r\n');

test('the web view gets to see only dial tones that go by the clock of the codec, and the app sees what it set', async () => {
  const it = page({}), set = (type, sdp) => it.steps(`setRemote(${JSON.stringify({ type, sdp })})`);
  await set('offer', withTones(1));
  assert.equal(it.pc.remoteDescription.sdp, withTones(1, [48000]));
  assert.equal(it.last('remote'), 'offer\n' + withTones(1));
  // with a candidate that came since, which goes to the end of the part
  it.pc.remoteDescription.sdp += 'a=candidate:1 1 udp 1 10.0.0.1 9 typ host\r\n';
  await it.steps('answer()');
  assert.equal(it.last('remote'), 'offer\n' + withTones(1) + 'a=candidate:1 1 udp 1 10.0.0.1 9 typ host\r\n');
});

test("on iOS, the web view gets to see a level of H.264 that takes large pictures, and the app sees what it set", async () => {
  for (const onIos of [true, false]) {
    const it = page({}), set = (type, sdp) => it.steps(`setRemote(${JSON.stringify({ type, sdp })})`);
    if (onIos) it.js(own('taller'));
    const video = (...levels) => `m=video 9 UDP/TLS/RTP/SAVPF ${levels.map((_, i) => 96 + i).join(' ')}\r\na=mid:1\r\n${levels.map((level, i) => `a=rtpmap:${96 + i} H264/90000\r\na=fmtp:${96 + i} packetization-mode=1;profile-level-id=${level}\r\n`).join('')}`;
    // one below 3.1 may be meant, and a higher one is enough
    const given = withTones(1, [48000]) + video('640c1f', '42E01F', '42e00d', '640034');
    await set('offer', given);
    assert.equal(it.pc.remoteDescription.sdp, onIos ? withTones(1, [48000]) + video('640c33', '42E033', '42e00d', '640034') : given);
    assert.equal(it.last('remote'), 'offer\n' + given);
    // with tones that are left out as well
    await set('offer', withTones(2) + video('640c1f'));
    assert.equal(it.pc.remoteDescription.sdp, withTones(2, [48000]) + video(onIos ? '640c33' : '640c1f'));
    assert.equal(it.last('remote'), 'offer\n' + withTones(2) + video('640c1f'));
  }
});

test("on iOS, the web view gets to see no H.265 in the other side's descriptions, and the app sees what it set", async () => {
  const it = page({});
  it.js(own('taller'));
  const video = (mid, ...codecs) => {
    const text = { H264: [96, 'H264/90000', 'packetization-mode=1;profile-level-id=640033'], H265: [98, 'H265/90000', 'level-id=93'], rtx: [99, 'rtx/90000', 'apt=98'] };
    return `m=video 9 UDP/TLS/RTP/SAVPF ${codecs.map((name) => text[name][0]).join(' ')}\r\na=mid:${mid}\r\n`
      + codecs.map((name) => { const [number, codec, about] = text[name]; return `a=rtpmap:${number} ${codec}\r\na=rtcp-fb:${number} nack pli\r\na=fmtp:${number} ${about}\r\n`; }).join('');
  };
  const all = withTones(1, [48000]) + video(1, 'H264', 'H265', 'rtx') + video(2, 'H264', 'H265', 'rtx') + video(3, 'H265');
  const hidden = withTones(1, [48000]) + video(1, 'H264') + video(2, 'H264') + video(3, 'H265');
  await it.steps(`setRemote(${JSON.stringify({ type: 'offer', sdp: all })})`);
  assert.equal(it.pc.remoteDescription.sdp, hidden);
  assert.equal(it.last('remote'), 'offer\n' + all);
});

test('a gateway that only has dial tones by the other clock keeps them', async () => {
  const it = page({}), sdp = withTones(1, [8000]);
  await it.steps(`setRemote(${JSON.stringify({ type: 'offer', sdp })})`);
  assert.equal(it.pc.remoteDescription.sdp, sdp);
  assert.equal(it.last('remote'), 'offer\n' + sdp);
});

test('the description from before an offer that was taken back has its dial tones too', async () => {
  const it = page({}), set = (type, sdp) => it.steps(`setRemote(${JSON.stringify({ type, sdp })})`);
  await set('answer', withTones(1));
  const before = it.pc.remoteDescription;
  await set('offer', withTones(2));
  assert.equal(it.last('remote'), 'offer\n' + withTones(2));
  it.pc.remoteDescription = before;
  await it.steps('restart()').catch(() => {});
  assert.equal(it.last('remote'), 'answer\n' + withTones(1));
});
