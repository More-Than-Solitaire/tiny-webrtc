// Goes after audio.js in the pages whose app can have the sound as samples
extras.closing.push(() => { listeners.clear(); rest(); });
// who listens, by the number the app gave: to which of voices, or to the microphone if that's null; how many blocks there were; and while it's
// heard, its track and how to stop that
const listeners = new Map();
// what the sound goes through while somebody listens, and a promise of it once it can take any
let hearing = null, heard = null;
// Runs in an AudioWorklet, on a thread of its own, so a page that's busy loses nothing. It collects 20 ms at a time, and takes nothing for
// silence, so the blocks go on while a voice has nothing to say.
function tapper() {
  const none = new Float32Array(128), size = Math.round(sampleRate / 50);
  registerProcessor('tap', class extends AudioWorkletProcessor {
    constructor() {
      super();
      this.block = new Int16Array(size);
      this.filled = 0;
      this.port.onmessage = () => { this.isOver = true; };
    }
    process(inputs) {
      const sound = inputs[0][0] || none;
      for (let i = 0; i < sound.length; i++) {
        this.block[this.filled++] = Math.max(-32768, Math.min(32767, Math.round(sound[i] * 32768)));
        if (this.filled < size) continue;
        this.port.postMessage(this.block.buffer, [this.block.buffer]);
        this.block = new Int16Array(size);
        this.filled = 0;
      }
      return !this.isOver;
    }
  });
}
function openEars() {
  const it = hearing = new (window.AudioContext || window.webkitAudioContext)();
  it.resume().catch(() => {});
  heard = new Promise((done) => {
    if (!it.audioWorklet) throw 'The web view gives no samples: that takes Chrome 66 or iOS 14.5';
    done(it.audioWorklet.addModule(URL.createObjectURL(new Blob(['(' + tapper + ')()'], { type: 'text/javascript' }))));
  }).then(() => it);
}
// ends it once nobody listens
function rest() {
  if (listeners.size || !hearing) return;
  hearing.close().catch(() => {});
  hearing = heard = null;
}
// Gives the app the sound of the track [key], or of the microphone if that's null, for the one who listens as [number]
function listen(number, key) {
  const it = { key: key, count: 0, track: null, stop: () => {} };
  listeners.set(number, it);
  if (!hearing) openEars();
  const mine = hearing;
  heard.then(() => {
    // it may have been closed, or opened anew, meanwhile
    if (listeners.get(number) === it && mine === hearing) attend(number, it);
  }).catch((e) => leave(number, e));
}
// Hears what [it] listens to now. A microphone that's off is heard once it's on.
function attend(number, it) {
  const voice = voices.get(it.key), track = it.key === null ? microphone : voice && voice.line.receiver.track;
  if (it.key !== null && !track) return leave(number, '');
  if (track === it.track) return;
  it.stop();
  it.track = track;
  it.stop = () => {};
  if (!track) return;
  const from = hearing.createMediaStreamSource(new MediaStream([track]));
  const tap = new AudioWorkletNode(hearing, 'tap', { channelCount: 1, channelCountMode: 'explicit' });
  const rate = hearing.sampleRate;
  tap.port.onmessage = (e) => post('heard', it.count++ + ' ' + rate + ' ' + encode(e.data), number);
  // it only runs if it leads somewhere, and that mustn't be aloud: on iOS another page would stop playing
  from.connect(tap).connect(hearing.createMediaStreamDestination());
  it.stop = () => {
    tap.port.onmessage = null;
    tap.port.postMessage('');
    from.disconnect();
    tap.disconnect();
  };
}
// tells the app that this one hears nothing more, because of [reason] if there's one
function leave(number, reason) {
  if (!listeners.has(number)) return;
  stopListening(number);
  post('unheard', reason, number);
}
function stopListening(number) {
  const it = listeners.get(number);
  if (!it) return;
  listeners.delete(number);
  it.stop();
  rest();
}
const endTrack = players.audio.end;
players.audio.end = (track) => {
  endTrack(track);
  listeners.forEach((it, number) => { if (it.key === track.key) leave(number, ''); });
};
onMicrophone = () => listeners.forEach((it, number) => { if (it.key === null && heard) heard.then(() => { if (listeners.get(number) === it && hearing) attend(number, it); }).catch(() => {}); });
// iOS can stop it while the app isn't on screen
document.addEventListener('visibilitychange', () => { if (hearing && !document.hidden) hearing.resume().catch(() => {}); });
