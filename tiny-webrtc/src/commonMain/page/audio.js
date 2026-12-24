// Goes after peer.js in the pages of connections with audio
players.audio = playAudio;
extras.answered.push(() => { if (microphone && !isReceived('audio')) stopMicrophone(); });
extras.closing.push(stopMicrophone);
extras.stats.push(audioStats);
let audio, volume = 1;
function playAudio(track) {
  audio = audio || new Audio();
  audio.srcObject = new MediaStream([track]);
  setVolume(volume);
  resume();
}
// plays what arrives, again if the system paused it; if it can't now, there's another try when the app is back on screen
function resume() {
  if (audio && audio.paused) audio.play().catch(() => {});
}
document.addEventListener('visibilitychange', resume);
// plays the other side's audio at [level], from 0 to 1; iOS leaves the volume to the user and forgets what it's set to, but can mute
function setVolume(level) {
  volume = level;
  if (!audio) return;
  audio.volume = level;
  audio.muted = level === 0;
}
// the microphone's track while it's sent, whether the system gives it silence, which the page isn't told, and how often it was turned
// on or off
let microphone = null, silenced = false, turns = 0;
const tellMicrophone = () => post('microphone', !microphone ? 'OFF' : silenced || microphone.muted ? 'SILENCED' : 'ON');
function silence(is) {
  silenced = is;
  if (microphone) tellMicrophone();
}
// Sends the microphone, as the step [number]. If it's turned off or on again while the user is asked, that counts, and so does an answer
// that comes meanwhile.
function startMicrophone(number, echoCancellation) {
  const turn = ++turns;
  const line = media.audio;
  const check = () => {
    if (turn !== turns) throw 'It was turned off, or on again, meanwhile';
    if (!isReceived('audio')) throw 'The other side takes no audio';
  };
  const checked = (track) => { try { check(); } catch (e) { track.stop(); throw e; } };
  new Promise((done) => {
    check();
    done(navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: echoCancellation } }));
  }).then((stream) => {
    const track = stream.getAudioTracks()[0];
    checked(track);
    return line.sender.replaceTrack(track).then(() => {
      checked(track);
      if (microphone) microphone.stop();
      microphone = track;
      track.onmute = track.onunmute = tellMicrophone;
      // the system took it, which stop() doesn't tell
      track.onended = () => { if (microphone === track) stopMicrophone(); };
      tellMicrophone();
      post('accepted', '', number);
    });
  }).catch((e) => post('rejected', e, number));
}
function stopMicrophone() {
  turns++;
  if (media.audio) media.audio.sender.replaceTrack(null).catch(() => {});
  if (!microphone) return;
  microphone.stop();
  microphone = null;
  tellMicrophone();
}
// how loud the other side's audio is and whether it's playing, from the stats [all]; nothing if there's none
function audioStats(all) {
  if (!audio) return;
  let level = '';
  all.forEach((s) => {
    // Chrome 74 has the level with the track
    const isTheirs = s.type === 'inbound-rtp' || (s.type === 'track' && s.remoteSource);
    if (isTheirs && s.kind === 'audio' && typeof s.audioLevel === 'number') level = s.audioLevel;
  });
  // iOS says how loud it arrives, and others how loud it's played
  if (!window.$BRIDGE_NAME && (audio.paused || audio.muted)) level = 0;
  return ['audio', level, !audio.paused].join(' ');
}
