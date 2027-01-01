function sealer(report) {
  const all = new Map(), lines = new Map();
  const say = (it, state) => {
    if (it.said === state) return;
    it.said = state;
    report('state', it.number, state);
  };
  const isEnd = (data, end) => end.length > 0 && data.length >= end.length && end.every((it, i) => data[data.length - end.length + i] === it);
  const next = (it, material) => crypto.subtle.importKey('raw', material, 'PBKDF2', false, ['deriveBits'])
    .then((key) => crypto.subtle.deriveBits({ name: 'PBKDF2', salt: it.rules.salt, hash: 'SHA-256', iterations: 100000 }, key, 256)).then((bits) => new Uint8Array(bits));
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
    it.materials[index] = it.rules.window ? material : true;
    it.failures = 0;
    it.isValid = true;
  });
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
    if (!it.materials[it.index]) return say(it, 'MISSINGKEY');
    return it.own.encrypt(frame).then((data) => {
      pass(data);
      if (it.isOn) say(it, 'OK');
    }).catch(() => say(it, 'ENCRYPTIONFAILED'));
  };
  const receive = (it, frame, pass) => {
    const data = new Uint8Array(frame.data), index = data[data.length - 1];
    if (isEnd(data, it.rules.trailer)) return pass(data.slice(0, data.length - it.rules.trailer.length));
    if (data[data.length - 2] !== 12) return say(it, 'DECRYPTIONFAILED');
    if (!it.materials[index]) return say(it, 'MISSINGKEY');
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
  const passes = (it, is) => {
    if (is) it.passedAt = Date.now(); else if (Date.now() - it.passedAt < 1000) return;
    if (it.passes !== is) report('passes', it.number, it.passes = is);
  };
  return {
    make: (number, rules) => {
      const it = { number: number, rules: rules, own: cryptor(() => {}, rules.salt), index: 0, isOn: null, materials: {}, codecs: [], failures: 0, isValid: true, triedAt: 0, said: '', passes: false, passedAt: 0 };
      it.own.use(0);
      all.set(number, it);
    },
    key: (number, index, material) => all.has(number) && install(all.get(number), index, material).then(() => report('key', number, index)),
    use: (number, index) => {
      if (!all.has(number)) return;
      all.get(number).index = index;
      all.get(number).own.use(index);
    },
    drop: (number) => {
      lines.forEach((it, line) => { if (it.number === number) lines.delete(line); });
      all.delete(number);
    },
    turn: (number, is) => {
      const it = all.get(number);
      it.isOn = is;
      it.said = '';
      report('turned', number, is);
    },
    miss: (number) => say(all.get(number), 'MISSINGKEY'),
    trailer: (number, bytes) => { all.get(number).rules.trailer = bytes; },
    codecs: (list) => {
      all.forEach((it) => {
        it.codecs = it.codecs.concat(list);
        it.own.codecs(list);
      });
      if (asks) asks.done();
      asks = null;
    },
    bind: (line, number) => { lines.set(line, all.get(number)); },
    run: (line, encrypts, streams) => {
      streams.readable.pipeThrough(new TransformStream({
        transform: (frame, to) => {
          const it = lines.get(line);
          if (frame.data.byteLength === 0) return to.enqueue(frame);
          if (it && !encrypts) passes(it, false);
          if (!it || it.isOn === null || (!it.isOn && it.rules.drops)) return undefined;
          if (!it.isOn) {
            if (!encrypts) passes(it, true);
            return to.enqueue(frame);
          }
          const pass = (data) => {
            if (!data) return;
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
  + 'const run = (e) => it[e.data[0]](...e.data.slice(1)), failed = (x) => postMessage(["failed", 0, String(x)]);'
  + 'onmessage = (e) => { if (e.data[0] === "key" || e.data[0] === "use") last = last.then(() => run(e)).catch(failed); else try { run(e); } catch (x) { failed(x); } };'
  + 'onrtctransform = (e) => it.run(...e.transformer.options, e.transformer);' + (window.sealMore || '')], { type: 'text/javascript' })));
const cryptors = new Map();
const sealedLines = new Map(), wanted = new Map();
const bytesOf = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
const tellSeal = (type, number, value) => bridge.post('0 seal ' + number + '\n' + type + ' ' + (value === undefined ? '' : value));
let isSure = () => true;
const isReady = (it) => isSure(it.end) && it.isTurned && (it.isOn ? it.keys.has(it.index) || (it.sends && it.given.has(it.index)) : it.isOn === false && !it.drops);
function settleSender(sender) {
  const it = Array.from(cryptors.values()).filter((one) => one.sender === sender).pop();
  if (it) it.sends = isReady(it);
  return sender.replaceTrack(it && it.sends ? wanted.get(sender) || null : null);
}
const settleOf = (it) => { if (it.sender) settleSender(it.sender).catch(() => {}); };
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
let sealedCount = 0;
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
      sealedLines.set(end, line);
    }
    cryptors.set(number, { end: end, sender: sends ? end : null, given: new Set(), keys: new Set(), index: 0, isOn: null, isTurned: false, sends: false, drops: rules.drops });
  } catch (e) { tellSeal('failed', number, String(e)); }
}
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
function setCryptorKey(number, index, material) {
  const it = cryptors.get(number), bytes = bytesOf(material);
  if (!it) return;
  it.given.add(index);
  seal.postMessage(['key', number, index, bytes], [bytes.buffer]);
}
function setCryptorIndex(number, index) {
  const it = cryptors.get(number);
  if (!it) return;
  it.index = index;
  seal.postMessage(['use', number, index]);
  settleOf(it);
  tellMissing(number, it);
}
const tellMissing = (number, it) => { if (it.sender && it.isOn && !it.given.has(it.index)) seal.postMessage(['miss', number]); };
function turnCryptor(number, is) {
  const it = cryptors.get(number);
  if (!it) return;
  it.isOn = is;
  it.isTurned = false;
  settleOf(it);
  seal.postMessage(['turn', number, is]);
  tellMissing(number, it);
}
function setCryptorTrailer(number, bytes) {
  if (!cryptors.has(number)) return;
  seal.postMessage(['trailer', number, bytesOf(bytes)]);
}
