// Gives the sound of any track as samples. It knows nothing of a connection, so any page can have it.
// how many tracks are tapped, what their sound goes through meanwhile, and a promise of it once it can take any
let taps = 0, hearing = null, ears = null;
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
  // without an output, it never starts, and there's no error: Chrome has some ten for all pages of an app, and what comes after that waits for ever
  later($OUTPUT_MS).then(() => {
    if (it.state === 'closed' || it.currentTime) return;
    post('warn', 'samples\nThe web view has no sound output left for this connection, so it gives no samples. All web views of an app have some ten together');
  });
  ears = new Promise((done) => {
    if (!it.audioWorklet) throw 'The web view gives no samples: that takes Chrome 66 or iOS 14.5';
    done(it.audioWorklet.addModule(URL.createObjectURL(new Blob(['(' + tapper + ')()'], { type: 'text/javascript' }))));
  }).then(() => it);
}
// Calls [give] with each 20 ms of [track], 16-bit samples of one channel, and how many there are a second, or [fail] once if it can't. Returns what
// ends that.
function tap(track, give, fail) {
  let isOver = false, stop = () => {};
  taps++;
  if (!hearing) openEars();
  ears.then((context) => {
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
    hearing.close().catch(() => {});
    hearing = ears = null;
  };
}
// iOS can stop it while the app isn't on screen
document.addEventListener('visibilitychange', () => { if (hearing && !document.hidden) hearing.resume().catch(() => {}); });
