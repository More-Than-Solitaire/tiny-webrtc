// People in a call on a real server: a headless Chrome sends each one's pictures, whose size says who it is, and a tone
import { spawn } from 'node:child_process';
import { createHmac } from 'node:crypto';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { encryptingClient } from './client.mjs';

export const later = (ms) => new Promise((done) => setTimeout(done, ms));
export async function until(what, check, ms = 20_000) {
  for (const end = Date.now() + ms; Date.now() < end; await later(50)) { const it = await check(); if (it) return it; }
  throw new Error(`Waited ${ms} ms for ${what}`);
}

/** A page in a headless Chrome, at `address` or none, whose script `run` runs */
export async function chrome(html = '', address = null) {
  const it = spawn(process.env.CHROME || 'google-chrome', ['--headless=new', '--mute-audio', '--no-sandbox', '--no-first-run', '--autoplay-policy=no-user-gesture-required',
    '--disable-features=WebRtcHideLocalIpsWithMdns', '--remote-debugging-port=0', '--user-data-dir=' + mkdtempSync(join(tmpdir(), 'chrome-')), 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  let text = '';
  const port = await new Promise((done) => it.stderr.on('data', (d) => { text += d; const m = /ws:\/\/[^:]+:(\d+)/.exec(text); if (m) done(m[1]); }));
  const page = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find((p) => p.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((done) => { ws.onopen = done; });
  let number = 0;
  const waiting = new Map();
  ws.onmessage = (m) => { const r = JSON.parse(m.data); waiting.get(r.id)?.(r); waiting.delete(r.id); if (r.method === 'Runtime.exceptionThrown') console.log('PAGE', JSON.stringify(r.params).slice(0, 500)); };
  const call = (method, params) => new Promise((done) => { waiting.set(++number, done); ws.send(JSON.stringify({ id: number, method, params })); });
  await call('Runtime.enable', {});
  if (address) await call('Page.navigate', { url: address });
  const run = async (expression) => {
    const r = await call('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.result?.exceptionDetails) throw new Error(`${expression.slice(0, 80)}: ${JSON.stringify(r.result.exceptionDetails).slice(0, 600)}`);
    return r.result?.result?.value;
  };
  if (html) await run(`document.open(); document.write(${JSON.stringify(html)}); document.close()`);
  return { run, close: () => it.kill() };
}

/** What the senders' page can do: `make(name, number, options)` gives the tracks of a person and the connection that sends them */
export const SENDER = `
var context = new AudioContext(), people = {};
function drawn(number) {
  const canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), colors = ['#f00', '#0f0', '#00f', '#fff'];
  const width = canvas.width = 160 + 16 * number, height = canvas.height = 120;
  let frame = 0;
  setInterval(() => {
    for (let i = 0; i < 4; i++) { pen.fillStyle = colors[(i + number) % 4]; pen.fillRect(i % 2 * width / 2, Math.floor(i / 2) * height / 2, width / 2, height / 2); }
    pen.fillStyle = '#000'; pen.fillRect(width * 0.45, frame++ * 4 % height, width * 0.1, height * 0.1);
  }, 66);
  return canvas.captureStream(15).getVideoTracks()[0];
}
function voice(gain) {
  const from = context.createOscillator(), quiet = context.createGain(), to = context.createMediaStreamDestination();
  quiet.gain.value = gain; from.connect(quiet); quiet.connect(to); from.start();
  return to.stream.getAudioTracks()[0];
}
function make(name, number, options) {
  const pc = new RTCPeerConnection(), stream = new MediaStream();
  const audio = voice(0.1 * (number + 1)), video = drawn(number);
  if (options.audio !== false) pc.addTransceiver(audio, { direction: 'sendonly', streams: [stream] });
  if (options.video !== false) pc.addTransceiver(video, { direction: 'sendonly', streams: [stream], sendEncodings: options.simulcast ? [{ rid: 'h' }, { rid: 'l', scaleResolutionDownBy: 2 }] : undefined });
  if (options.data) pc.createDataChannel('data');
  return people[name] = { pc, audio, video };
}
const gathered = (pc) => new Promise((done) => { const look = () => pc.iceGatheringState === 'complete' ? done(pc.localDescription.sdp) : setTimeout(look, 20); look(); });
`;

/** A connection to Janus with one handle of a plugin, its VideoRoom unless another is given; `ask` gives the event that answers a message, and `onEvent` gets the others */
export async function janus(url, onEvent = () => {}, plugin = 'janus.plugin.videoroom') {
  const ws = new WebSocket(url, 'janus-protocol');
  await new Promise((done, failed) => { ws.onopen = done; ws.onerror = failed; });
  const waiting = new Map();
  let number = 0, session, handle;
  const send = (body, isDone) => new Promise((done) => {
    const transaction = String(++number);
    waiting.set(transaction, (it) => { if (isDone(it)) { waiting.delete(transaction); done(it); } });
    ws.send(JSON.stringify({ ...body, transaction, session_id: session, handle_id: handle }));
  });
  ws.onmessage = (m) => { const it = JSON.parse(m.data); if (waiting.has(it.transaction)) waiting.get(it.transaction)(it); else onEvent(it); };
  session = (await send({ janus: 'create' }, () => true)).data.id;
  handle = (await send({ janus: 'attach', plugin }, () => true)).data.id;
  const alive = setInterval(() => send({ janus: 'keepalive' }, () => true), 20_000);
  return {
    ask: async (body, jsep) => {
      const it = await send({ janus: 'message', body, jsep }, (r) => r.janus !== 'ack');
      if (it.janus === 'error' || it.plugindata?.data?.error) throw new Error(`Janus: ${JSON.stringify(it).slice(0, 400)}`);
      return { ...it.plugindata.data, jsep: it.jsep };
    },
    close: () => { clearInterval(alive); if (ws.readyState === 1) send({ janus: 'destroy' }, () => true); ws.close(); },
  };
}

/** A token for LiveKit's development mode, whose key and secret are in its documentation */
export function token(identity, room) {
  const encode = (it) => Buffer.from(JSON.stringify(it)).toString('base64url');
  const now = Math.floor(Date.now() / 1000);
  const text = encode({ alg: 'HS256', typ: 'JWT' }) + '.' + encode({ iss: 'devkey', sub: identity, name: identity, nbf: now - 10, exp: now + 3600, video: { room, roomJoin: true } });
  return text + '.' + createHmac('sha256', 'secret').update(text).digest('base64url');
}

/** The fields of a protobuf message, by their numbers: numbers and bytes */
function fields(bytes) {
  const all = {};
  let at = 0;
  const number = () => { let it = 0, factor = 1; for (;;) { const b = bytes[at++]; it += (b & 127) * factor; if (b < 128) return it; factor *= 128; } };
  while (at < bytes.length) {
    const tag = number(), kind = tag % 8;
    if (kind === 0) all[tag >> 3] = number();
    else if (kind === 2) { const size = number(); all[tag >> 3] = bytes.subarray(at, at += size); } else throw new Error(`Protobuf type ${kind}`);
  }
  return all;
}
/** What a listener needs of a message LiveKit sent before it knew that this side speaks JSON: the first offer and its candidates */
function early(bytes) {
  const text = (it) => Buffer.from(it ?? []).toString(), it = fields(new Uint8Array(bytes));
  if (it[3]) { const offer = fields(it[3]); return { offer: { type: text(offer[1]), sdp: text(offer[2]), id: offer[3] } }; }
  if (it[4]) { const trickle = fields(it[4]); return { trickle: { candidateInit: text(trickle[1]), target: trickle[2] ? 'SUBSCRIBER' : undefined } }; }
  return {};
}

/** A connection to LiveKit as `identity`, which speaks JSON once the first message of this side has got there; `onMessage` gets what comes after that */
export async function liveKit(url, room, identity, onMessage, subscribes = false) {
  const ws = new WebSocket(`${url}/rtc?access_token=${token(identity, room)}&auto_subscribe=${subscribes ? 1 : 0}&protocol=15&sdk=js&version=2.0.0`);
  ws.binaryType = 'arraybuffer';
  await new Promise((done, failed) => { ws.onopen = done; ws.onerror = (e) => failed(new Error('LiveKit: ' + (e.message || e.error))); });
  ws.onmessage = (m) => { if (typeof m.data === 'string') { const it = JSON.parse(m.data); if (process.env.LOUD && !it.pong && !it.pongResp) console.log(`LIVEKIT ${identity}: ${m.data.slice(0, 160)}`); onMessage(it); } else onMessage(early(m.data)); };
  const send = (it) => ws.send(JSON.stringify(it));
  send({ ping: String(Date.now()) });
  const alive = setInterval(() => send({ ping: String(Date.now()) }), 5_000);
  return { send, close: () => { clearInterval(alive); if (ws.readyState === 1) send({ leave: {} }); ws.close(); } };
}

/**
 * Both servers in the same terms, each made with the page of the senders:
 * - `join(name, number, options)` and `leave(name)`: a person of that page comes or goes
 * - `listen(onOffer, onCandidate)`: a listener that hands on the server's offers and candidates, and takes an `answer`. `update()` has it take
 *   everybody who's there, and `whose(mid, streamId)` is the name of who sends in a line, as this server tells it
 * - `publish(name, sdp, onCandidate, isEncrypted)`: the answer to the offer of somebody who isn't in that page, and has a line for sound and one for video
 */
export const servers = {
  async janus(senders) {
    const url = 'ws://127.0.0.1:8188', room = 1234, sessions = {}, feeds = {}, open = [];
    let echoes;
    const connect = async (...all) => { const it = await janus(url, ...all); open.push(it); return it; };
    const publish = async (name, sdp) => {
      const it = sessions[name] = await connect();
      feeds[name] = (await it.ask({ request: 'join', ptype: 'publisher', room, display: name })).id;
      return (await it.ask({ request: 'publish' }, { type: 'offer', sdp })).jsep.sdp;
    };
    return {
      async join(name, number, options = {}) {
        const offer = await senders.run(`(async () => { const { pc } = make('${name}', ${number}, ${JSON.stringify(options)}); await pc.setLocalDescription(await pc.createOffer()); return gathered(pc); })()`);
        await connected(senders, name, await publish(name, offer));
      },
      async leave(name) {
        delete feeds[name];
        await sessions[name].ask({ request: 'leave' });
        await senders.run(`people['${name}'].pc.close()`);
      },
      publish,
      async echo(sdp) {
        const it = echoes = await connect(() => {}, 'janus.plugin.echotest');
        return (await it.ask({ audio: true, video: true }, { type: 'offer', sdp })).jsep.sdp;
      },
      // of the video that comes in several sizes, Janus sends back this one from now on, of which 0 is the smallest
      size: (number) => echoes.ask({ substream: number }),
      async listen(onOffer) {
        let subscriber, taken = [], lines = {};
        const got = async (it) => {
          for (const line of it.streams ?? []) lines[line.mid] = line.feed_display;
          if (it.jsep) await onOffer(it.jsep.sdp);
        };
        return {
          // Janus leaves it to the listener whom it takes
          async update() {
            const now = Object.values(feeds);
            const added = now.filter((id) => !taken.includes(id)).map((feed) => ({ feed })), gone = taken.filter((id) => !now.includes(id)).map((feed) => ({ feed }));
            taken = now;
            if (!subscriber) {
              subscriber = await connect();
              return got(await subscriber.ask({ request: 'join', ptype: 'subscriber', room, use_msid: true, streams: added }));
            }
            if (added.length + gone.length === 0) return;
            return got(await subscriber.ask({ request: 'update', ...(added.length && { subscribe: added }), ...(gone.length && { unsubscribe: gone }) }));
          },
          whose: (mid) => lines[mid],
          answer: async (sdp) => { await subscriber.ask({ request: 'start' }, { type: 'answer', sdp }); },
          close: () => subscriber?.close(),
        };
      },
      close: () => open.forEach((it) => it.close()),
    };
  },
  async livekit(senders) {
    const url = 'ws://127.0.0.1:7880', room = 'call-' + Date.now(), sessions = {}, identities = {};
    const videos = {};
    const learn = (m) => {
      for (const p of m.update?.participants ?? []) {
        identities[p.sid] = p.identity;
        videos[p.identity] = (p.tracks ?? []).filter((it) => it.type === 'VIDEO' || it.type === 1).map((it) => it.sid);
      }
    };
    const publish = async (name, sdp, onCandidate, tracks, isEncrypted) => {
      let published = 0, answered;
      const answer = new Promise((done) => { answered = done; });
      const it = sessions[name] = await liveKit(url, room, name, (m) => {
        learn(m);
        if (m.trackPublished) published++;
        if (m.answer) answered(m.answer.sdp);
        if (m.trickle && m.trickle.target !== 'SUBSCRIBER') answer.then(() => onCandidate(JSON.parse(m.trickle.candidateInit)));
      });
      // until it has taken the first message, and speaks JSON
      await later(300);
      for (const track of tracks) it.send({ addTrack: isEncrypted ? { ...track, encryption: 'GCM' } : track });
      await until(name + "'s tracks to be taken", () => published === tracks.length);
      it.send({ offer: { type: 'offer', sdp } });
      return answer;
    };
    return {
      async join(name, number, options = {}) {
        const { sdp, audio, video } = await senders.run(`(async () => { const { pc, audio, video } = make('${name}', ${number}, ${JSON.stringify(options)}); await pc.setLocalDescription(await pc.createOffer()); return { sdp: await gathered(pc), audio: audio.id, video: video.id }; })()`);
        const width = 160 + 16 * number, layers = options.simulcast ? [{ quality: 'HIGH', width, height: 120 }, { quality: 'LOW', width: width / 2, height: 60 }] : undefined;
        const ready = Promise.withResolvers();
        const answer = await publish(name, sdp, (it) => ready.promise.then(() => senders.run(`people['${name}'].pc.addIceCandidate(${JSON.stringify(it)})`)), [
          { cid: audio, name: 'voice', type: 'AUDIO', source: 'MICROPHONE' }, { cid: video, name: 'pictures', type: 'VIDEO', source: 'CAMERA', width, height: 120, layers },
        ]);
        await connected(senders, name, answer, ready.resolve);
      },
      async leave(name) {
        sessions[name].close();
        await senders.run(`people['${name}'].pc.close()`);
      },
      // LiveKit is told of each track by its id in the offer
      publish: (name, sdp, onCandidate, isEncrypted) => publish(name, sdp, onCandidate, sdp.split(/^m=/m).slice(1).filter((it) => /^(audio|video)/.test(it)).map((it) => {
        const cid = /^a=msid:\S+ (\S+)/m.exec(it)[1];
        const layers = /^a=simulcast:send/m.test(it) ? ['HIGH', 'MEDIUM', 'LOW'].map((quality, i) => ({ quality, width: 960 >> i, height: 540 >> i })) : undefined;
        return it.startsWith('audio') ? { cid, name: 'voice', type: 'AUDIO', source: 'MICROPHONE' } : { cid, name: 'pictures', type: 'VIDEO', source: 'CAMERA', width: layers ? 960 : 640, height: layers ? 540 : 480, layers };
      }), isEncrypted),
      /** Somebody with LiveKit's own client, who encrypts: see client.mjs */
      joinEncrypting: (name, number, options) => encryptingClient(url, room, name, number, options),
      async listen(onOffer, onCandidate) {
        let id;
        const it = await liveKit(url, room, 'listener', (m) => {
          learn(m);
          if (m.offer) { id = m.offer.id; onOffer(m.offer.sdp); }
          if (m.trickle?.target === 'SUBSCRIBER') onCandidate(JSON.parse(m.trickle.candidateInit));
        }, true);
        return {
          // LiveKit takes everybody by itself
          update: async () => {},
          // it has the id it gave the person, and that of the track, in the id of the stream
          whose: (mid, streamId) => identities[streamId?.split('|')[0]],
          answer: async (sdp) => it.send({ answer: { type: 'answer', sdp, id } }),
          // has the video of `name` come in this size from now on, of which 0 is the smallest
          size: (name, number) => it.send({ trackSetting: { trackSids: videos[name], quality: ['LOW', 'MEDIUM', 'HIGH'][number] } }),
          close: () => it.close(),
        };
      },
      close: () => Object.values(sessions).forEach((it) => it.close()),
    };
  },
};

/** Gives the page of the senders the server's answer for somebody, and returns once they're connected */
async function connected(senders, name, sdp, onAnswered = () => {}) {
  await senders.run(`people['${name}'].pc.setRemoteDescription(${JSON.stringify({ type: 'answer', sdp })})`);
  onAnswered();
  await until(name + ' to connect', () => senders.run(`people['${name}'].pc.connectionState === 'connected'`));
}
