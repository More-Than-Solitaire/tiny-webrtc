// Has the app change the microphone's sound before it's sent. An engine's page gets this after tracks.js and before any microphone is opened, with outputs.js. What's sent hangs on a node that gives
// nothing but what came back from the app. The microphone leads into that node, and nowhere else. So whatever is late, missing or went wrong is silence, and never the sound as it was.
// Runs in an AudioWorklet, on a thread of its own. It hands out 20 ms at a time by their numbers, and gives each back some time after it came, always the same time, so that nothing
// is faster or slower. If one comes too late for that, it waits longer from then on, up to 200 ms. If all come early for 2 seconds, as the app was only slow to start, it leaves out
// blocks that are quiet, until it waits no longer than it has to. If they come too late even so, more wait for the app than it can do in time, and all would be silence for good, also if it's
// only a little too slow. Then it hands out fewer, so that those are in time, and the others are silence.
function changer() {
  const size = Math.round(sampleRate / 50);
  registerProcessor('change', class extends AudioWorkletProcessor {
    constructor() {
      super();
      this.block = new Int16Array(size);
      // how many samples came in, and how far behind them is what goes out, up to which one that has come
      this.now = 0;
      this.behind = 3 * size;
      this.last = -1;
      // how many blocks came back in time since one didn't, how early the latest of them was, and how many it could leave out
      this.early = 0;
      this.spare = Infinity;
      this.extra = 0;
      // what came back, by its number, and how many blocks the app still has
      this.back = new Map();
      this.waiting = 0;
      // how many it may have at a time, how many came back in time since that was changed, and from which one on it counts, as those before were handed out earlier
      this.most = 25;
      this.good = 0;
      this.from = 0;
      this.port.onmessage = (e) => {
        if (!e.data) {
          this.isOver = true;
          return;
        }
        const had = this.waiting--, sound = e.data.sound, due = e.data.number * size, late = this.now - due - this.behind;
        if (late > 0 && this.behind === 10 * size) {
          this.good = 0;
          if (e.data.number >= this.from) {
            this.most = Math.max(1, Math.floor(had / 2));
            this.from = this.now / size;
            if (!this.isTold) this.port.postMessage(null);
            this.isTold = true;
          }
        } else if (++this.good % 10 === 0 && this.most < 25) {
          // soon, as an app that only pauses now and then can do more at once
          this.most++;
        }
        if (sound.length !== size) return;
        if (late > 0) {
          this.behind = Math.min(10 * size, this.behind + late + size / 2);
          this.early = this.extra = 0;
          this.spare = Infinity;
        } else {
          this.spare = Math.min(this.spare, -late);
          if (++this.early % 100 === 0) {
            this.extra = Math.floor((this.spare - size / 2) / size);
            this.spare = Infinity;
          }
        }
        // else its time is over altogether
        if (due + size + this.behind > this.now) this.back.set(e.data.number, sound);
      };
    }
    process(inputs, outputs) {
      const sound = inputs[0][0], out = outputs[0][0];
      for (let i = 0; i < out.length; i++, this.now++) {
        const filled = this.now % size;
        this.block[filled] = sound ? Math.max(-32768, Math.min(32767, Math.round(sound[i] * 32768))) : 0;
        // an app that's too slow for all of it doesn't get what it couldn't give back in time anyway
        if (filled === size - 1 && this.waiting < this.most) {
          this.waiting++;
          this.port.postMessage({ number: (this.now - filled) / size, sound: this.block.buffer }, [this.block.buffer]);
          this.block = new Int16Array(size);
        }
        let at = this.now - this.behind, number = Math.floor(at / size), block = this.back.get(number);
        while (this.extra > 0 && block && at === number * size && this.back.has(number + 1) && block.every((one) => Math.abs(one) < 300)) {
          this.extra--;
          this.behind -= size;
          this.back.delete(number);
          at += size;
          block = this.back.get(++number);
        }
        // not again what was there before it had to wait longer
        out[i] = block && at > this.last ? block[at - number * size] / 32768 : 0;
        this.last = Math.max(this.last, at);
        if (block && at - number * size === size - 1) this.back.delete(number);
      }
      return !this.isOver;
    }
  });
}
function later(ms) { return new Promise((done) => setTimeout(done, ms)); }
// what the next microphone goes through, once it can: a sound output with the worklet. It's there before the microphone is opened, so nothing records that can't be sent. And how many
// are being opened, each of which may need it.
let output = null, coming = 0;
beforeMicrophone = (isOver) => {
  coming++;
  if (voice || output) return null;
  if (!window.AudioWorkletNode) throw 'Its sound can\'t be changed by the app: that takes Chrome 66 or iOS 14.5';
  return openOutput(isOver, () => tellFactory('voiceless', 'The web view gives no sound output yet to change the microphone\'s sound with, so silence is sent. All web views of an app have '
    + 'some 10 together, and the system may also keep sound for itself. It goes on by itself once there is one')).then((context) => context
    && context.audioWorklet.addModule(URL.createObjectURL(new Blob(['(' + changer + ')()'], { type: 'text/javascript' }))).then(() => {
      // another track was faster
      if (voice || output) return context.close();
      output = context;
    }, (e) => {
      context.close().catch(() => {});
      throw e;
    }));
};
afterMicrophone = () => {
  // web views have few of them
  if (--coming || !output) return;
  output.close().catch(() => {});
  output = null;
};
// The microphone that's open, or null: what it goes through, the tracks that are sent of it, each with where it comes from, and its number. There's one for all tracks, as Google's
// library has one, and an app's filter would be confused by two.
let voice = null, voices = 0;
function openVoice(microphone) {
  const context = output, node = new AudioWorkletNode(context, 'change', { channelCount: 1, channelCountMode: 'explicit', outputChannelCount: [1] });
  const it = voice = { number: ++voices, context: context, node: node, sent: new Map() };
  output = null;
  // in pieces, as a function can't take all of a block's bytes at once in every web view
  const encode = (block) => btoa(Array.from(new Uint8Array(block), (byte) => String.fromCharCode(byte)).join(''));
  node.port.onmessage = (e) => {
    if (!e.data) {
      return tellFactory('voiceless', 'The microphone\'s sound takes more than 200 ms to the app and back, as the app or the device is too slow to change all of it. What comes too late is sent as silence');
    }
    // the app hears silence, too, while all tracks are off
    const isOn = Array.from(it.sent.keys()).some((track) => track.enabled);
    tellFactory('voice', [it.number, e.data.number, context.sampleRate, isOn ? encode(e.data.sound) : ''].join(' '));
  };
  context.createMediaStreamSource(new MediaStream([microphone])).connect(node);
  // the system took it
  microphone.onended = () => it.sent.forEach((to, track) => { if (track.onended) track.onended(); });
  it.close = () => {
    voice = null;
    microphone.stop();
    node.port.postMessage(null);
    // the next one was told that this one does for it too
    if (coming) output = context; else context.close().catch(() => {});
  };
}
sentOf = (microphone) => {
  // the one that's open does for this track too
  if (voice) microphone.stop(); else openVoice(microphone);
  const it = voice, to = it.context.createMediaStreamDestination(), track = to.stream.getAudioTracks()[0], stop = track.stop;
  it.sent.set(track, to);
  it.node.connect(to);
  track.stop = () => {
    stop.call(track);
    if (!it.sent.delete(track)) return;
    it.node.disconnect(to);
    if (!it.sent.size) it.close();
  };
  return track;
};
// The app gives back the block [number] of the microphone [its], 16-bit samples in base64, or nothing for silence.
function giveVoice(its, number, data) {
  if (!voice || voice.number !== its) return;
  const bytes = Uint8Array.from(atob(data), (it) => it.charCodeAt(0));
  voice.node.port.postMessage({ number: number, sound: new Int16Array(bytes.buffer) });
}
// iOS can stop it while the app isn't on screen
document.addEventListener('visibilitychange', () => { if (voice && !document.hidden) voice.context.resume().catch(() => {}); });
