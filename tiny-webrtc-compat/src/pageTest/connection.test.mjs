// Tests of the page's script (page/page.js and page/connection.js) for what only some web views do. The connection is fake. Run with
// `node --test tiny-webrtc-compat/src/pageTest/connection.test.mjs`.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';
import { names, script } from '../../../tiny-webrtc/src/pageTest/script.mjs';

/** The script `page/${name}.js` of this artifact */
const own = (name) => readFileSync(new URL(`../main/page/${name}.js`, import.meta.url), 'utf8');

/** The page's script, as HiddenPage puts it together */
const SCRIPT = `${own('page')}\nfunction make(number) {\n${script('channels', 'PeerPage')}\n${own('connection')}\n}`;

/** An SDP as far as the script reads it */
const sdp = (id, data = 9) => ['v=0', `o=- ${id} 2 IN IP4 127.0.0.1`, `m=application ${data} X webrtc-datachannel`, 'a=mid:data', ''].join('\r\n');

/** What WebRTC does with offers and answers */
class FakeConnection {
  localDescription = null;
  remoteDescription = null;
  signalingState = 'stable';
  connectionState = 'new';
  iceConnectionState = 'new';
  iceGatheringState = 'new';
  sctp = null;
  asked = [];

  addEventListener() {}
  getTransceivers() { return []; }
  createDataChannel(label) { return { label, id: null, readyState: 'connecting', bufferedAmount: 0, addEventListener() {}, close() { this.readyState = 'closed'; } }; }
  async createOffer(options) { this.asked.push(options); return { type: 'offer', sdp: sdp('us') }; }
  async createAnswer() { return { type: 'answer', sdp: sdp('us') }; }
  change(state) { this.signalingState = state; this.onsignalingstatechange?.(); }
  async setLocalDescription(it) {
    if (!it) throw new Error('Old web views want one');
    this.localDescription = it;
    this.change(it.type === 'offer' ? 'have-local-offer' : 'stable');
  }
  async setRemoteDescription(it) {
    if (it.sdp === 'bad') throw new Error('Not an SDP');
    this.remoteDescription = it;
    this.change(it.type === 'offer' ? 'have-remote-offer' : 'stable');
  }
  async addIceCandidate(it) { this.candidate = it; if (!it.candidate) throw new Error('Chrome 74 wants one'); }
  async getStats() { return new Map(); }
  setConfiguration() {}
  close() { this.connectionState = 'closed'; }
}

/** A page with one connection, which is `pc`; `adds` is what this web view has besides */
function page({ rollsBack = false, adds = {}, chrome = 124 } = {}) {
  const posts = [];
  let pc;
  const context = vm.createContext({
    bridge: { post: (it) => posts.push(it) },
    window: {}, navigator: { userAgent: `Chrome/${chrome}.0` }, setTimeout, atob, btoa,
    RTCPeerConnection: function () { pc = Object.assign(new FakeConnection(), adds); return pc; },
  });
  vm.runInContext(`${SCRIPT}\nbegin(1, {}, ${rollsBack});`, context);
  return {
    pc, posts,
    js: (it) => vm.runInContext(it, context),
    /** Runs steps, and returns what the app is told of how they went */
    async steps(...all) {
      all.forEach((it, i) => vm.runInContext(`at(1).step(${i + 1}, () => at(1).${it})`, context));
      await new Promise((done) => setTimeout(done, 20));
      return posts.filter((it) => /^1 (un)?done /.test(it)).map((it) => it.split('\n')[0].slice(2));
    },
  };
}

const description = (type, text = sdp('them')) => JSON.stringify({ type, sdp: text });

test('an offer of the other side only takes back this one if the app says so', async () => {
  const strict = page();
  assert.deepEqual(await strict.steps('setLocal(null)', `setRemote(${description('offer')})`), ['done 1', 'undone 2']);
  assert.equal(strict.pc.signalingState, 'have-local-offer');
  const yielding = page({ rollsBack: true });
  assert.deepEqual(await yielding.steps('setLocal(null)', `setRemote(${description('offer')})`), ['done 1', 'done 2']);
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
  assert.ok(order.indexOf('1 local 0') < order.indexOf('1 signaling 0'));
  assert.ok(order.indexOf('1 signaling 0') < order.indexOf('1 done 1'));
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
  assert.deepEqual(events, ['1 text -1 first', '1 closing -1', '1 text -1 last', '1 closing -1', '1 closed -1']);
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

test('the connection has no function or variable by the name of one of channels.js', () => {
  const mine = Array.from(own('connection').matchAll(/^(?:function|const|let) (\w+)/gm), ([, it]) => it);
  const all = [...names('channels'), ...mine];
  assert.deepEqual(all.filter((it, i) => all.indexOf(it) !== i), []);
});
