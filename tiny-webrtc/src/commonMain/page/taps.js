// Goes after outputs.js. Gives the sound of any track as samples. It knows nothing of a connection, so any page can have it.
// how many tracks are tapped, and what for meanwhile: the AudioContext that their sound goes through, once there's one, and a promise of it once it can take any
let taps = 0, ears = null;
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
  const it = ears = { context: null, ready: null };
  it.ready = Promise.resolve().then(() => {
    if (!window.AudioWorkletNode) throw 'The web view gives no samples: that takes Chrome 66 or iOS 14.5';
    return openOutput(() => ears !== it, () => post('warn', 'samples\nThe web view gives this connection no sound output yet, so its samples wait. All web views of an app have some 10 '
      + 'together, and the system may also keep sound for itself. They go on by themselves once there is one'), (context) => context.audioWorklet.addModule(URL.createObjectURL(new Blob(['(' + tapper + ')()'], { type: 'text/javascript' }))));
  }).then((context) => {
    it.context = context;
    // on iOS, by another page, see shares.js; nothing else would say that no more samples come
    context.onstatechange = () => {
      if (context.state === 'interrupted') post('warn', 'interrupted\nThe system stopped the sound of this page, so no samples come until it goes on. On iOS, only one page of an app is heard at a time, '
        + 'and each connection of TinyWebRtc has its own, while an RtcEngine has one for all');
    };
    return context;
  });
}
// Calls [give] with each 20 ms of [track], 16-bit samples of one channel, and how many there are a second, or [fail] once if it can't. Returns what
// ends that.
function tap(track, give, fail) {
  let isOver = false, stop = () => {};
  taps++;
  if (!ears) openEars();
  ears.ready.then((context) => {
    if (isOver) return;
    const from = context.createMediaStreamSource(new MediaStream([track]));
    const node = new AudioWorkletNode(context, 'tap', { channelCount: 1, channelCountMode: 'explicit' });
    node.port.onmessage = (e) => give(e.data, context.sampleRate);
    // it only runs if it leads somewhere, and that mustn't be aloud: on iOS another page would stop playing
    from.connect(node).connect(context.createMediaStreamDestination());
    stop = () => {
      node.port.onmessage = null;
      node.port.postMessage('');
      from.disconnect();
      node.disconnect();
    };
  }).catch((e) => { if (!isOver) fail(e); });
  return () => {
    if (isOver) return;
    isOver = true;
    stop();
    if (--taps) return;
    if (ears.context) ears.context.close().catch(() => {});
    ears = null;
  };
}
// iOS can stop it while the app isn't on screen
document.addEventListener('visibilitychange', () => { if (ears && ears.context && !document.hidden) ears.context.resume().catch(() => {}); });
