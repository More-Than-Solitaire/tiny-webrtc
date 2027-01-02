// What encrypts and decrypts frames, in LiveKit's format: a few bytes that stay readable, the rest with AES-GCM, the IV, its length and the
// number of the key. It runs in a worker of its own (encryption.js, cryptors.js), so it uses nothing of the other scripts, and tells the page with [report]. Keys are derived with
// [own], as bytes, or with LiveKit's salt.
function cryptor(report, own) {
  // the keys by their numbers, as the key itself and what its secret is known by here; how many frames each secret encrypted, also one that comes
  // back; which key is in use, or -1 for none; the codecs by their numbers in the SDP; and what each line does with its frame now
  const keys = [], counts = {}, states = {}, codecs = {}, doing = {}, salt = crypto.getRandomValues(new Uint8Array(16));
  let current = -1;
  const join = (parts) => {
    const all = new Uint8Array(parts.reduce((sum, it) => sum + it.length, 0));
    let at = 0;
    parts.forEach((it) => { all.set(it, at); at += it.length; });
    return all;
  };
  // where the next unit of an H.264 frame starts, which is after 0 0 1, or -1
  const next = (data, from) => {
    for (let i = from; i + 3 < data.length; i++) if (data[i + 2] === 1 && !data[i] && !data[i + 1]) return i + 3;
    return -1;
  };
  // Where the first part of the picture itself starts in an H.264 frame, or -1 if there's anything before it but units that a picture can need: more
  // about it (6), its settings (7 and 8), and what only separates or fills (9 and 12). All of that stays readable.
  const slice = (data) => {
    let at = data[0] || data[1] ? -1 : data[2] === 1 ? 3 : !data[2] && data[3] === 1 ? 4 : -1;
    while (at > 0) {
      const kind = data[at] & 31;
      if (kind === 1 || kind === 5) return at;
      at = [6, 7, 8, 9, 12].indexOf(kind) < 0 ? -1 : next(data, at);
    }
    return -1;
  };
  // How many bytes at the start stay readable, as WebRTC and servers look at them, or -1 if that's not known. In H.264 it's up to 2 bytes into
  // the first part of the picture itself. Of sound it's a byte that says how it's cut up, but only with Opus, also if RED repeats that.
  const clear = (frame, data, codec) => {
    if (!('type' in frame)) return codec === 'opus' || codec === 'red' ? 1 : -1;
    if (codec === 'vp8') return frame.type === 'key' ? 10 : 3;
    if (codec === 'vp9') return 0;
    const at = codec === 'h264' ? slice(data) : -1;
    return at < 0 ? -1 : at + 2;
  };
  // the other side's WebRTC puts 0 0 0 1 before each unit, whatever this one's encoder did, and both have to vouch for the same bytes
  const spell = (data) => {
    const parts = [];
    let from = 0;
    for (let it = next(data, 0); it > 0; it = next(data, it)) if (it < 4 || data[it - 4]) { parts.push(data.subarray(from, it - 3), [0]); from = it - 3; }
    return join(parts.concat([data.subarray(from)]));
  };
  // H.264 has a 3 after two zeros if the next byte is 3 at most, so that nothing looks like a new unit; puts them in, or takes them out
  const escape = (data, takesOut) => {
    // one can come after every second byte
    const out = new Uint8Array(takesOut ? data.length : data.length + (data.length >> 1) + 1);
    let zeros = 0, at = 0;
    for (let i = 0; i < data.length; i++) {
      const it = data[i];
      if (zeros >= 2 && (takesOut ? it === 3 : it <= 3)) {
        zeros = 0;
        if (takesOut) continue;
        out[at++] = 3;
      }
      out[at++] = it;
      zeros = it ? 0 : zeros + 1;
    }
    return out.slice(0, at);
  };
  // Which settings the first part of a key frame of H.264 is for, from the bytes of it, or -1 for another frame. It's the third of the numbers it
  // starts with, each of which has as many zeros before it as it has bits after its first one.
  const settings = (unit) => {
    if ((unit[0] & 31) !== 5) return -1;
    const bits = escape(unit.slice(1, 17), true);
    let at = 0;
    const bit = () => bits[at >> 3] >> (7 - (at++ & 7)) & 1;
    const number = () => {
      let zeros = 0, it = 1;
      while (at < bits.length * 8 && !bit()) zeros++;
      while (zeros-- > 0) it = it * 2 + bit();
      return it - 1;
    };
    number();
    number();
    return number();
  };
  const codecOf = (frame) => {
    const about = frame.getMetadata();
    // old web views don't have the first
    return String(about.mimeType || codecs[about.payloadType]).toLowerCase().replace(/^(audio|video)\//, '');
  };
  // the encrypted frame, or null while there's no key
  const encrypt = (frame) => {
    const data = new Uint8Array(frame.data), codec = codecOf(frame), length = clear(frame, data, codec), index = current, key = keys[index];
    if (!key) return Promise.resolve(null);
    if (data.length > $LARGEST_FRAME) return Promise.reject(new Error('A frame is too large'));
    if (length < 0) return Promise.reject(new Error('The codec ' + codec + " can't be encrypted"));
    const isH264 = codec === 'h264' && 'type' in frame;
    const head = isH264 ? spell(data.subarray(0, length)) : data.slice(0, length), wanted = isH264 ? settings(data.subarray(length - 2)) : -1;
    const attempt = (left) => {
      // more than a key can take safely, as two frames with the same IV would give both away
      if (++counts[key.id] > $MOST_FRAMES) return Promise.reject(new Error('The key has encrypted as many frames as it safely can'));
      const iv = crypto.getRandomValues(new Uint8Array(12));
      return crypto.subtle.encrypt({ name: 'AES-GCM', iv: iv, additionalData: head }, key.itself, data.subarray(length)).then((body) => {
        const rest = join([new Uint8Array(body), iv, [12, index]]), all = join([head, isH264 ? escape(rest) : rest]);
        // Chrome reads this before it's decrypted, and drops a key frame whose settings it doesn't know. It can be past the readable bytes, and
        // then it's right by chance.
        return wanted < 0 || left === 0 || settings(all.subarray(head.length - 2)) === wanted ? all : attempt(left - 1);
      });
    };
    return attempt(15);
  };
  // the decrypted frame and the number of its key, or null if it isn't one this side has the key for; the other side can send anything
  const decrypt = (frame) => {
    if (frame.data.byteLength > $LARGEST_FRAME) return Promise.resolve(null);
    const data = new Uint8Array(frame.data), codec = codecOf(frame), length = clear(frame, data, codec);
    if (length < 0) return Promise.resolve(null);
    const head = data.slice(0, length), rest = codec === 'h264' && 'type' in frame ? escape(data.subarray(length), true) : data.slice(length);
    const end = rest.length - 14, index = rest[end + 13], key = keys[index];
    // what AES-GCM adds is 16 bytes, so there's nothing shorter
    if (!key || end < 16 || rest[end + 12] !== 12) return Promise.resolve(null);
    return crypto.subtle.decrypt({ name: 'AES-GCM', iv: rest.slice(end, end + 12), additionalData: head }, key.itself, rest.slice(0, end))
      .then((body) => ({ data: join([head, new Uint8Array(body)]), index: index }), () => null);
  };
  // once the frames that are being encrypted or decrypted now are done
  const settled = () => Promise.all(Object.keys(doing).map((it) => doing[it].catch(() => {})));
  return {
    // for cryptors.js, which has rules of its own for when to do which
    encrypt: encrypt,
    decrypt: decrypt,
    // encrypts with the key [index] from now on
    use: (index) => { current = index; },
    // Makes the key [index] from [secret], and forgets the one before it, and that text. As the step [number], it's done once nothing goes on with
    // another key any more.
    key: (number, index, secret, isUsed) => {
      const salted = join([salt, secret]);
      return Promise.all([crypto.subtle.importKey('raw', secret, 'PBKDF2', false, ['deriveKey']), crypto.subtle.digest('SHA-256', salted)])
        .then(([it, digest]) => crypto.subtle.deriveKey({ name: 'PBKDF2', salt: own || new TextEncoder().encode('LKFrameEncryptionKey'), hash: 'SHA-256', iterations: 100000 }, it,
          { name: 'AES-GCM', length: 128 }, false, ['encrypt', 'decrypt']).then((itself) => ({ itself: itself, id: new Uint8Array(digest).join() })))
        .then((it) => {
          secret.fill(0);
          salted.fill(0);
          keys[index] = it;
          counts[it.id] = counts[it.id] || 0;
          if (isUsed) current = index;
          return settled();
        }).then(() => report('ready', number, isUsed));
    },
    // forgets the key [index] as the step [number]
    remove: (number, index) => {
      delete keys[index];
      return settled().then(() => report('ready', number, false));
    },
    // Takes note of the numbers of codecs, as pairs. One that ever had two names has none any more: a server could have a frame taken for one of
    // another codec that way, which leaves other bytes readable.
    codecs: (all) => all.forEach(([number, name]) => { codecs[number] = [undefined, name.toLowerCase()].indexOf(codecs[number]) < 0 ? '' : name.toLowerCase(); }),
    // from now on, tells of the line [name] which key its frames can be decrypted with as something about [track], who has it now
    follow: (name, track) => { states[name] = { track: track }; },
    // answers the page, once all before it is done
    echo: (name, left) => report('echo', name, left),
    // Has the frames of a line go through, those it sends if [encrypts], and passes on nothing else. An empty one has nothing to hide. The page
    // knows this as [both], the line and which way.
    run: (name, encrypts, both, streams) => {
      // [index] is that of the key it could be decrypted with, or undefined
      const tell = (index) => {
        const it = states[name];
        if (!it || ('index' in it && it.index === index)) return;
        it.index = index;
        report('decrypted', it.track, index);
      };
      streams.readable.pipeThrough(new TransformStream({
        transform: (frame, to) => {
          if (frame.data.byteLength === 0) return to.enqueue(frame);
          const pass = (data) => {
            // A sender gives a held-back frame's buffer back to the web view's encoder at once by emptying it and passing it on; an empty frame is packetized into nothing, so nothing of it
            // goes out. Without this a phone's encoder, which has few buffers, can stop for good. Emptied only once encrypting is done, before enqueuing, and dropped as before if that throws.
            // A receiver keeps back as before.
            if (!data) {
              if (!encrypts) return;
              try { frame.data = new ArrayBuffer(0); } catch (e) { return; }
              to.enqueue(frame);
              return;
            }
            frame.data = data.buffer;
            to.enqueue(frame);
          };
          doing[both] = encrypts ? encrypt(frame).then(pass)
            // whatever it is, those after it mustn't suffer
            : Promise.resolve().then(() => decrypt(frame)).catch(() => null).then((it) => {
              pass(it && it.data);
              tell(it ? it.index : undefined);
            });
          return doing[both];
        },
      })).pipeTo(streams.writable).catch((e) => { if (encrypts) report('broken', name, String(e)); else tell(); });
      report('running', both);
    },
  };
}
