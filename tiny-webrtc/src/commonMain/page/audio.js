// Goes after media.js and playing.js in the pages of connections with audio
players.audio = { start: playVoice, end: endVoice };
extras.answered.push(() => { if (microphone && !isReceived('audio')) stopMicrophone(); });
// the page stays for a moment after that, and mustn't keep the output from another one's call; see playAgain
extras.closing.push(stopMicrophone, () => voices.forEach(mute));
extras.stats.push(audioStats);
// what the other side's tracks play in, by the number of each: an element, how loud the app wants it, and the line; and how loud all are
const voices = new Map();
let volume = 1;
let isTold = false;
// Whether something of the track [key] gets as far as the decoder. What encryption.js can't decrypt doesn't, and isn't heard for that and not for want of an output.
let comesThrough = () => true;
const sounding = watchOutput(() => (ending ? [] : Array.from(voices.keys()).filter((key) => !voices.get(key).audio.paused && comesThrough(key)).map((key) => voices.get(key).line.receiver)), () => {
  if (!isTold) post('warn', 'playing\n' + NO_OUTPUT);
  isTold = true;
  post('silent');
}, ask);
function playVoice(track) {
  const it = { audio: new Audio(), volume: 1, isHushed: false, line: track.line };
  it.audio.srcObject = new MediaStream([track.line.receiver.track]);
  voices.set(track.key, it);
  adjust(it);
  resume();
}
function endVoice(track) {
  const it = voices.get(track.key);
  voices.delete(track.key);
  mute(it);
}
function mute(it) {
  it.audio.pause();
  it.audio.srcObject = null;
}
// plays what arrives, again if the system paused it; if it can't now, there's another try when the app is back on screen. On iOS, shares.js may have it wait.
function resume() {
  if (ending) return;
  voices.forEach((it) => { if (it.audio.paused && (!window.isMyTurn || isMyTurn(it.audio))) it.audio.play().catch(() => {}); });
  // a look finds nobody while they're paused, such as in the moment without a stream, and is the last one then
  sounding.begin();
}
document.addEventListener('visibilitychange', resume);
// Another page of the app is gone. Before Chrome 92, all of them play through one output, which goes with the page that played first, and the others would be silent for
// good. It's only given up, and a new one made, once none of them has anything to play, so each stops at the same time and goes on a moment later.
function playAgain() {
  if (chromium < 92) startAgain();
}
// One of the app's pages is silent, as it has no output, and the library's page calls this in all of them. One that's heard isn't touched.
function playSilent() {
  if (sounding.mayStart()) startAgain();
}
// gives each voice a new stream, which finds an output if there's one; how loud it is stays as it was
function startAgain() {
  if (ending) return;
  voices.forEach((it) => { it.audio.srcObject = null; });
  later(200).then(() => {
    if (ending) return;
    voices.forEach((it) => { it.audio.srcObject = it.audio.srcObject || new MediaStream([it.line.receiver.track]); });
    resume();
  });
}
function adjust(it) {
  playAt(it.audio, it.line.receiver.track, volume * it.volume, volume * it.volume === 0 || it.isHushed);
}
// has nobody hear [line] for now, see covers.js
function hushLine(line, isSilent) {
  voices.forEach((it) => {
    if (it.line !== line) return;
    it.isHushed = isSilent;
    adjust(it);
  });
}
// plays all of the other side's audio at [level], from 0 to 1
function setVolume(level) {
  volume = level;
  voices.forEach(adjust);
}
// plays the track [key] at [level] of that, from 0 to 1
function setVoice(key, level) {
  const it = voices.get(key);
  if (!it) return;
  it.volume = level;
  adjust(it);
}
// the microphone's track while it's sent, whether the system gives it silence, which the page isn't told, and how often it was turned
// on or off
let microphone = null, silenced = false, turns = 0;
// while the app's own sound is sent too, what makes one track of that and the microphone's
let mixing = null;
// sends the microphone's [track], or none if it's null; and which one that was last, unless the web view refused to mix it
let speaking = null;
// gives what's sent instead of nothing, or null
let filler = () => null;
const speak = (track) => {
  const all = mixing ? mixing(track) : track || filler();
  speaking = track;
  return transmit('audio', all);
};
// what samples.js does when the microphone's track may be another
let onMicrophone = () => {};
const tellMicrophone = () => {
  onMicrophone();
  post('microphone', !microphone ? 'OFF' : silenced || microphone.muted ? 'SILENCED' : 'ON');
};
function silence(is) {
  silenced = is;
  if (microphone) tellMicrophone();
}
// Sends the microphone, as the step [number]. If it's turned off or on again while the user is asked, that counts, and so does an answer
// that comes meanwhile.
function startMicrophone(number, echoCancellation) {
  const turn = ++turns;
  const check = () => {
    if (turn !== turns) throw 'It was turned off, or on again, meanwhile';
    if (!isReceived('audio')) throw 'The other side takes no audio';
  };
  let track = null;
  new Promise((done) => {
    check();
    done(navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: echoCancellation } }));
  }).then((stream) => {
    track = stream.getAudioTracks()[0];
    check();
    return speak(track).then(() => {
      check();
      if (microphone) microphone.stop();
      microphone = track;
      track.onmute = track.onunmute = tellMicrophone;
      // the system took it, which stop() doesn't tell
      track.onended = () => { if (microphone === track) stopMicrophone(); };
      tellMicrophone();
      post('accepted', '', number);
    });
  }).catch((e) => {
    // Nothing may be recorded or sent of one that didn't start, also not later in another line: the web view refuses it for one that just ended.
    if (track && track !== microphone) {
      track.stop();
      if (speaking === track) new Promise((done) => { done(speak(microphone)); }).catch(() => {});
    }
    post('rejected', e, number);
  });
}
function stopMicrophone() {
  turns++;
  speak(null).catch(() => {});
  if (!microphone) return;
  microphone.stop();
  microphone = null;
  tellMicrophone();
}
// how loud each of the other side's tracks is and whether it's playing, a line for each
function audioStats() {
  return Promise.all(Array.from(voices.keys(), (key) => {
    const it = voices.get(key);
    return ask(it.line.receiver).then((all) => {
      let level = '';
      all.forEach((s) => {
        // Chrome 74 has the level with the track
        const isTheirs = s.type === 'inbound-rtp' || (s.type === 'track' && s.remoteSource);
        if (isTheirs && typeof s.audioLevel === 'number') level = s.audioLevel;
      });
      // iOS says how loud it arrives, and others how loud it's played
      if (!window.$BRIDGE_NAME && (it.audio.paused || it.audio.muted)) level = 0;
      // the web view leaves the level as it was then
      if (sounding.isSilent) level = 0;
      return ['audio', key, level, !it.audio.paused && !sounding.isSilent].join(' ');
    });
  }));
}
