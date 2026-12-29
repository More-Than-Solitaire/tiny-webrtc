// Lets the tests in an emulator (OtherVersionTest.kt) have pages in this computer's Chrome, so that one side of a connection has today's WebRTC and the
// other the emulator's. Each connection to PORT is a page: it gets a line of JSON for what to load and for each script to run, and gives one for each text
// the page posts. A script with a number gets a line with what it ends with, for tests whose other side is a web page of their own. Run with `node servers/pages.mjs`.
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const PORT = 8101;

/** A headless Chrome with a made-up microphone and camera, whose `call` runs a command of its protocol and whose `on` tells of each event of a page */
async function chrome() {
  const it = spawn(process.env.CHROME || 'google-chrome', ['--headless=new', '--mute-audio', '--no-sandbox', '--no-first-run', '--autoplay-policy=no-user-gesture-required',
    '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream', '--disable-features=WebRtcHideLocalIpsWithMdns', '--remote-debugging-port=0',
    '--user-data-dir=' + mkdtempSync(join(tmpdir(), 'pages-')), 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  process.on('exit', () => it.kill());
  let text = '';
  const url = await new Promise((done) => it.stderr.on('data', (d) => { text += d; const m = /ws:\/\/\S+/.exec(text); if (m) done(m[0]); }));
  const socket = new WebSocket(url);
  await new Promise((done, failed) => { socket.onopen = done; socket.onerror = failed; });
  let number = 0;
  const waiting = new Map(), listeners = new Map();
  socket.onmessage = (m) => {
    const it = JSON.parse(m.data);
    if (!it.id) return listeners.get(it.sessionId)?.(it.method, it.params);
    const [done, failed] = waiting.get(it.id);
    waiting.delete(it.id);
    if (it.error) failed(new Error(it.error.message)); else done(it.result);
  };
  return {
    call: (method, params = {}, sessionId = undefined) => new Promise((done, failed) => {
      waiting.set(++number, [done, failed]);
      socket.send(JSON.stringify({ id: number, method, params, sessionId }));
    }),
    on: (sessionId, listener) => (listener ? listeners.set(sessionId, listener) : listeners.delete(sessionId)),
  };
}

const browser = await chrome();
console.log('PAGES', (await browser.call('Browser.getVersion')).product);

/** Opens `html` at `address`, or at none if that's null, and calls `onPosted` with what its script posts */
async function open({ html, address, bridge }, onPosted) {
  const { targetId } = await browser.call('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await browser.call('Target.attachToTarget', { targetId, flatten: true });
  const call = (method, params) => browser.call(method, params, sessionId);
  browser.on(sessionId, (method, params) => {
    if (method === 'Runtime.bindingCalled') onPosted(params.payload);
    if (method === 'Runtime.exceptionThrown') console.log('PAGE', JSON.stringify(params).slice(0, 600));
    // the address leads nowhere, so the page comes from here
    if (method === 'Fetch.requestPaused') {
      const isPage = params.request.url === address;
      const answer = { requestId: params.requestId, responseCode: isPage ? 200 : 404, responseHeaders: [{ name: 'content-type', value: 'text/html; charset=utf-8' }] };
      call('Fetch.fulfillRequest', { ...answer, body: isPage ? Buffer.from(html).toString('base64') : '' }).catch(() => {});
    }
  });
  await call('Runtime.enable');
  await call('Page.enable');
  // only the page in front runs its timers more than once a second, and a test's pictures come from one
  await call('Emulation.setFocusEmulationEnabled', { enabled: true });
  await call('Runtime.addBinding', { name: 'postToTests' });
  await call('Page.addScriptToEvaluateOnNewDocument', { source: `window.${bridge} = { post: (text) => postToTests(text) };` });
  const url = address ?? 'http://pages.invalid/';
  address = url;
  await call('Fetch.enable', { patterns: [{ urlPattern: '*' }] });
  await call('Page.navigate', { url });
  return {
    run: (script) => call('Runtime.evaluate', { expression: script, returnByValue: true }).then((it) => {
      if (it.exceptionDetails) console.log('SCRIPT', JSON.stringify(it.exceptionDetails).slice(0, 600));
      return String(it.result?.value ?? '');
    }),
    close: () => { browser.on(sessionId, null); return browser.call('Target.closeTarget', { targetId }); },
  };
}

createServer((socket) => {
  let text = '', page = null, last = Promise.resolve();
  const send = (it) => { if (!socket.destroyed) socket.write(JSON.stringify(it) + '\n'); };
  socket.setEncoding('utf8');
  socket.on('data', (data) => {
    text += data;
    const lines = text.split('\n');
    text = lines.pop();
    for (const line of lines) {
      const it = JSON.parse(line);
      last = last.then(async () => {
        if (it.html !== undefined) page = await open(it, (posted) => send({ posted }));
        else if (it.number === undefined) await page.run(it.run);
        else send({ number: it.number, result: await page.run(it.run) });
      }).catch((e) => { console.log(e.stack); send({ gone: String(e.message ?? e) }); });
    }
  });
  socket.on('close', () => { last.then(() => page?.close()).catch(() => {}); });
  socket.on('error', () => {});
// for this computer only, which an emulator calls 10.0.2.2: whoever gets here can have this Chrome run any script
}).listen(PORT, '127.0.0.1', () => console.log(`Waiting for tests at ${PORT}`));
process.on('unhandledRejection', (e) => console.log('LOST', e?.stack ?? e));
