// Encryption for the engine's connections, sender by sender and receiver by receiver, as Stream's version of Google's library has it. The engine only runs this, after cryptor.js, in
// an app that asks for it, and has put its connections into `sealed`. What a line sends and receives goes through a worker, where each has a cryptor by a number that the app gave.
// The part of it in the worker, which has cryptor.js too and tells the page with [report]. A new cryptor lets nothing through until the app switches it on or off.
function sealer(report) {
  const all = new Map(), lines = new Map();
  // Tells the app of a cryptor's state, once for each change.
  const say = (it, state) => {
    if (it.said === state) return;
    it.said = state;
    report('state', it.number, state);
  };
  const isEnd = (data, end) => end.length > 0 && data.length >= end.length && end.every((it, i) => data[data.length - end.length + i] === it);
  // the material after [material], which both sides can find out by themselves
  const next = (it, material) => crypto.subtle.importKey('raw', material, 'PBKDF2', false, ['deriveBits'])
    .then((key) => crypto.subtle.deriveBits({ name: 'PBKDF2', salt: it.rules.salt, hash: 'SHA-256', iterations: 100000 }, key, 256)).then((bits) => new Uint8Array(bits));
  // Tries whether the other side went on to one of the next keys, and goes on with that one too. That takes a while, so what can't be decrypted at all starts it once a second.
  const follow = (it, frame, index) => {
    const now = Date.now();
    if (!it.rules.window || !it.materials[index] || now - it.triedAt < 1000) return Promise.resolve(null);
    it.triedAt = now;
    const attempt = (material, count) => (count > it.rules.window ? null : next(it, material).then((after) => {
      const trial = cryptor(() => {}, it.rules.salt);
      trial.codecs(it.codecs);
      return trial.key(0, index, after.slice(), false).then(() => trial.decrypt(frame)).then((found) => (found ? install(it, index, after).then(() => {
        report('ratcheted', it.number, index + ' ' + count);
        say(it, 'KEYRATCHETED');
        return found;
      }) : attempt(after, count + 1)));
    }));
    return Promise.resolve(attempt(it.materials[index], 1));
  };
  const install = (it, index, material) => it.own.key(0, index, material.slice(), index === it.index).then(() => {
    // only needed to find the next one
    it.materials[index] = it.rules.window ? material : true;
    it.failures = 0;
    it.isValid = true;
  });
  // Old web views' frames only have a number for their codec, whose name the page knows. They wait until it's told.
  let asks = null;
  const named = (it, frame) => {
    const about = frame.getMetadata();
    if (about.mimeType || it.codecs.some(([payloadType]) => payloadType === about.payloadType)) return null;
    if (!asks) {
      asks = {};
      asks.answer = new Promise((done) => { asks.done = done; });
      report('codecs', 0);
    }
    return asks.answer;
  };
  const send = (it, frame, pass) => {
    // pass(0) lets the frame go empty, so a held-back one still gives the encoder its buffer back; the frame isn't touched while it's being encrypted, only once that's failed or there's no key
    if (!it.materials[it.index]) { pass(0); return say(it, 'MISSINGKEY'); }
    return it.own.encrypt(frame).then((data) => {
      pass(data);
      // it can be off by now, and the app would take that for news of the next time that it's on
      if (it.isOn) say(it, 'OK');
    }).catch(() => { pass(0); return say(it, 'ENCRYPTIONFAILED'); });
  };
  const receive = (it, frame, pass) => {
    const data = new Uint8Array(frame.data), index = data[data.length - 1];
    // the app said that what ends like this isn't encrypted, such as silence that a server puts in
    if (isEnd(data, it.rules.trailer)) return pass(data.slice(0, data.length - it.rules.trailer.length));
    if (data[data.length - 2] !== 12) return say(it, 'DECRYPTIONFAILED');
    if (!it.materials[index]) return say(it, 'MISSINGKEY');
    // until there's another key
    if (!it.isValid) return undefined;
    return it.own.decrypt(frame).catch(() => null).then((found) => found || follow(it, frame, index)).then((found) => {
      if (found) {
        it.failures = 0;
        pass(found.data);
        return say(it, 'OK');
      }
      if (it.rules.tolerance < 0 || ++it.failures <= it.rules.tolerance) return undefined;
      it.isValid = false;
      return say(it, 'DECRYPTIONFAILED');
    });
  };
  // Tells the page whether what arrives gets through, which it doesn't if nothing did for a second
  const passes = (it, is) => {
    if (is) it.passedAt = Date.now(); else if (Date.now() - it.passedAt < 1000) return;
    if (it.passes !== is) report('passes', it.number, it.passes = is);
  };
  return {
    // Makes the cryptor [number]: with the [salt] of its keys, how many keys further it looks for one that fits ([window]), after how many failures in a row it gives up on a key
    // ([tolerance], or never below 0), how a frame ends that isn't encrypted ([trailer]), and whether nothing goes through while it's switched off ([drops])
    make: (number, rules) => {
      const it = { number: number, rules: rules, own: cryptor(() => {}, rules.salt), index: 0, isOn: null, materials: {}, codecs: [], failures: 0, isValid: true, triedAt: 0, said: '', passes: false, passedAt: 0 };
      it.own.use(0);
      all.set(number, it);
    },
    // both wait for what's before them, and it can be dropped meanwhile
    key: (number, index, material) => all.has(number) && install(all.get(number), index, material).then(() => report('key', number, index)),
    use: (number, index) => {
      if (!all.has(number)) return;
      all.get(number).index = index;
      all.get(number).own.use(index);
    },
    // forgets the cryptor [number]; nothing goes through its line any more unless that has another one
    drop: (number) => {
      lines.forEach((it, line) => { if (it.number === number) lines.delete(line); });
      all.delete(number);
    },
    // The page waits for the answer before anything is sent that has to be encrypted now. The app hears of it once that's so, also if it was so before.
    turn: (number, is) => {
      const it = all.get(number);
      it.isOn = is;
      it.said = '';
      report('turned', number, is);
    },
    // the page keeps back what a sender without its key would send, so nothing comes by here that would show it
    miss: (number) => say(all.get(number), 'MISSINGKEY'),
    trailer: (number, bytes) => { all.get(number).rules.trailer = bytes; },
    // the codecs by their numbers, for web views whose frames don't say the name
    codecs: (list) => {
      all.forEach((it) => {
        it.codecs = it.codecs.concat(list);
        it.own.codecs(list);
      });
      if (asks) asks.done();
      asks = null;
    },
    // has the line [line] go through the cryptor [number] from now on
    bind: (line, number) => { lines.set(line, all.get(number)); },
    run: (line, encrypts, streams) => {
      streams.readable.pipeThrough(new TransformStream({
        transform: (frame, to) => {
          const it = lines.get(line);
          // there's nothing in it to hide
          if (frame.data.byteLength === 0) return to.enqueue(frame);
          if (it && !encrypts) passes(it, false);
          // A sender gives a held-back frame's buffer back to the web view's encoder at once by emptying it and passing it on; an empty frame is packetized into nothing, so nothing of it goes
          // out. Without this a held-back frame keeps the buffer until the worker is next collected, and a phone has so few that the encoder then stops for good. Emptied before it's enqueued,
          // and if emptying throws the frame is dropped as before, never passed on. A receiver keeps back as before.
          const drop = () => {
            if (!encrypts) return;
            try { frame.data = new ArrayBuffer(0); } catch (e) { return; }
            to.enqueue(frame);
          };
          if (!it || it.isOn === null || (!it.isOn && it.rules.drops)) return drop();
          // the app asked for just this
          if (!it.isOn) {
            if (!encrypts) passes(it, true);
            return to.enqueue(frame);
          }
          const pass = (data) => {
            if (!data) return drop();
            if (!encrypts) passes(it, true);
            frame.data = data.buffer;
            to.enqueue(frame);
          };
          const go = () => (encrypts ? send : receive)(it, frame, pass), waits = named(it, frame);
          return waits ? waits.then(go) : go();
        },
      })).pipeTo(streams.writable).catch(() => {});
    },
  };
}
const seal = new Worker(URL.createObjectURL(new Blob(['const cryptor = ' + cryptor + ', it = (' + sealer + ')((...all) => postMessage(all)); let last = Promise.resolve();'
  // A key takes a while to make, and what chooses one comes after it. The rest doesn't wait for that: if switching it on did, what's sent until then would go out as before.
  + 'const run = (e) => it[e.data[0]](...e.data.slice(1)), failed = (x) => postMessage(["failed", 0, String(x)]);'
  + 'onmessage = (e) => { if (e.data[0] === "key" || e.data[0] === "use") last = last.then(() => run(e)).catch(failed); else try { run(e); } catch (x) { failed(x); } };'
  + 'onrtctransform = (e) => it.run(...e.transformer.options, e.transformer);'], { type: 'text/javascript' })));
// What the page knows of each cryptor: the sender it's for, or null for a receiver; which keys the worker has; the one in use; and whether it's on, off, or neither yet
const cryptors = new Map();
// the lines that go through the worker, by their sender or receiver, and what each sender should send
const sealedLines = new Map(), wanted = new Map();
const bytesOf = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
const tellSeal = (type, number, value) => bridge.post('0 seal ' + number + '\n' + type + ' ' + (value === undefined ? '' : value));
// Whether what a sender gets now can go out as the app wants it. A phone's encoder whose first pictures are dropped never sends any more, so until then it gets nothing.
// While the worker makes the next key, it goes on with the one before.
const isReady = (it) => it.isTurned && (it.isOn ? it.keys.has(it.index) || (it.sends && it.given.has(it.index)) : it.isOn === false && !it.drops);
function settleSender(sender) {
  const it = Array.from(cryptors.values()).filter((one) => one.sender === sender).pop();
  if (it) it.sends = isReady(it);
  return sender.replaceTrack(it && it.sends ? wanted.get(sender) || null : null);
}
const settleOf = (it) => { if (it.sender) settleSender(it.sender).catch(() => {}); };
// other connections are the web view's to send with as always
const gave = gives;
gives = (sender, track, connection) => {
  if (!sealed.has(connection)) return gave(sender, track);
  wanted.set(sender, track);
  return settleSender(sender);
};
isReadable = (receiver) => Array.from(cryptors.values()).some((it) => it.end === receiver && it.passes);
seal.onmessage = (e) => {
  const [type, number, value] = e.data, it = cryptors.get(number);
  if (type === 'key') {
    if (!it) return;
    it.keys.add(value);
    settleOf(it);
  } else if (type === 'turned') {
    // unless the app changed its mind meanwhile
    if (!it || it.isOn !== value) return;
    it.isTurned = true;
    settleOf(it);
  } else if (type === 'passes') {
    if (!it) return;
    it.passes = value;
    if (value) sounding.begin();
  } else if (type === 'codecs') {
    const list = [];
    sealedLines.forEach((line, end) => end.getParameters().codecs.forEach((one) => list.push([one.payloadType, one.mimeType.replace(/^\w+\//, '')])));
    seal.postMessage(['codecs', list]);
  } else tellSeal(type, number, value);
};
seal.onerror = () => tellSeal('failed', 0, 'The worker that encrypts failed');
// how many lines ever went through the worker, which is what it calls the last one
let sealedCount = 0;
// Has the line [key] of the connection [connection] go through a new cryptor, which the app calls [number]: what it sends, or what it receives. The one it had before is out of use, also if this
// fails. Then the line has none, so it never sends anything, whatever the app does with this number.
function addCryptor(number, connection, key, sends, rules) {
  try {
    const its = at(connection), end = sends ? its.senderOf(key) : its.receiverOf(key);
    if (!sealed.has(connection)) throw new Error('The connection was made without encryption');
    cryptors.forEach((it, old) => { if (it.end === end) cryptors.delete(old); });
    if (sends) settleSender(end).catch(() => {});
    const isNew = !sealedLines.has(end), line = isNew ? ++sealedCount : sealedLines.get(end);
    seal.postMessage(['make', number, rules]);
    seal.postMessage(['bind', line, number]);
    if (isNew) {
      if (window.RTCRtpScriptTransform) end.transform = new RTCRtpScriptTransform(seal, [line, sends]);
      else {
        const streams = end.createEncodedStreams();
        seal.postMessage(['run', line, sends, { readable: streams.readable, writable: streams.writable }], [streams.readable, streams.writable]);
      }
      // only now, or the next cryptor would take it for one that goes through the worker
      sealedLines.set(end, line);
    }
    cryptors.set(number, { end: end, sender: sends ? end : null, given: new Set(), keys: new Set(), index: 0, isOn: null, isTurned: false, sends: false, drops: rules.drops });
  } catch (e) { tellSeal('failed', number, String(e)); }
}
// The line of the cryptor [number] has ended, or has another one. Nothing goes through this one any more.
function dropCryptor(number) {
  const it = cryptors.get(number);
  cryptors.delete(number);
  if (it) {
    settleOf(it);
    sealedLines.delete(it.end);
    wanted.delete(it.end);
  }
  seal.postMessage(['drop', number]);
}
// gives the cryptor [number] the key [index], made from [material] in base64; nothing of it stays here
function setCryptorKey(number, index, material) {
  const it = cryptors.get(number), bytes = bytesOf(material);
  if (!it) return;
  it.given.add(index);
  // one that takes the place of another encrypts what comes from now on
  seal.postMessage(['key', number, index, bytes], [bytes.buffer]);
}
function setCryptorIndex(number, index) {
  const it = cryptors.get(number);
  if (!it) return;
  it.index = index;
  // what's under way with the one before is encrypted all the same
  seal.postMessage(['use', number, index]);
  settleOf(it);
  tellMissing(number, it);
}
// says so if a sender has no key for what it should encrypt, not even one that's being made
const tellMissing = (number, it) => { if (it.sender && it.isOn && !it.given.has(it.index)) seal.postMessage(['miss', number]); };
function turnCryptor(number, is) {
  const it = cryptors.get(number);
  if (!it) return;
  it.isOn = is;
  // nothing is sent until the worker says that it knows
  it.isTurned = false;
  settleOf(it);
  seal.postMessage(['turn', number, is]);
  tellMissing(number, it);
}
function setCryptorTrailer(number, bytes) {
  if (!cryptors.has(number)) return;
  seal.postMessage(['trailer', number, bytesOf(bytes)]);
}
