// Goes after audio.js and outputs.js in the pages of connections that can send the app's own sound
extras.offering.push(keepTogether);
extras.answering.push(keepTogether);
extras.answered.push(() => { if (!isReceived('audio')) stopSound(sounds); });
extras.closing.push(() => stopSound(sounds));
// what it's played in, straight into a track and never aloud; what the microphone goes through there, and its track; which series the sound is
// of, by the number of its first step; how many of its samples were played or left out; and when the player's clock runs
let player = null, out = null, voice = null, spoken = null, sounds = 0, played = 0, ready;
// Sends the sound and the pictures as one stream, which the other side's WebRTC keeps together. Otherwise the sound came up to a quarter of a
// second later. In iOS's simulator it did so with one stream, and old web views can't say it.
const stream = new MediaStream();
function keepTogether() {
  if (window.webkit || !wants.video || !wants.video.sends) return;
  ['audio', 'video'].forEach((kind) => { if (media[kind] && media[kind].sender.setStreams) media[kind].sender.setStreams(stream); });
}
// Plays [data], 16-bit samples in base64, [rate] a second, right after those before, as the step [number], and says when there's room for more.
// The first of the series [its] takes the place of another series, which is over then.
function playSound(number, its, rate, data) {
  Promise.resolve().then(() => {
    if (its > sounds && !ending) {
      if (!isReceived('audio')) throw 'The other side takes no audio';
      stopSound(sounds);
      sounds = its;
      openPlayer();
    }
    const isOver = () => its !== sounds || !player;
    // until the player gets there, whose clock stands still while the system interrupts it
    const wait = (at) => {
      const left = isOver() ? 0 : at - player.currentTime;
      return left > 0 && later(Math.max(5, left * 1000)).then(() => wait(at));
    };
    return ready.then(() => {
      if (isOver()) return;
      const samples = new Int16Array(decode(data).buffer);
      // an app that has nothing could ask again at once, for ever
      if (!samples.length) return later(10);
      const block = player.createBuffer(1, samples.length, rate), room = block.getChannelData(0);
      samples.forEach((it, i) => { room[i] = it / 32768; });
      // too late, so it starts anew with a little in hand
      if (played < player.currentTime * rate) played = Math.ceil((player.currentTime + $AHEAD_MS / 1000) * rate);
      const source = player.createBufferSource();
      source.buffer = block;
      source.connect(out);
      source.start(played / rate);
      played += samples.length;
      return wait(played / rate - $AHEAD_MS / 1000);
    }).then(() => post(isOver() ? 'undone' : 'accepted', '', number));
  }).catch((e) => post('rejected', e, number));
}
// what waits for an output, or null
let awaited = null;
function openPlayer() {
  const its = awaited = {};
  // With a rate of its own, Chrome 74 would play the microphone at another pitch. This one has the device's, and converts the app's.
  ready = openOutput(() => awaited !== its, () => post('warn', 'sound\nThe web view gives this connection no sound output yet, so sendSound waits. All web views of an app '
    + 'have some 10 together: each sendSound takes one, and so does an AudioContext in a page of the app. The system may also keep sound for itself. It goes on by itself once there is one')).then((it) => {
    // until here, the microphone goes on by itself
    if (!it) return;
    if (awaited !== its) return void it.close().catch(() => {});
    out = it.createMediaStreamDestination();
    player = it;
    played = 0;
    mixing = mixVoice;
    speak(speaking).catch(() => {});
    // the network's rate has to be found first
    adapt(it, 10, 30);
  });
}
// Gives the sound of the player [it] more bits than WebRTC gives a voice, as music needs them, once the other side says that nothing gets lost.
// WebRTC doesn't adapt them to the network, and one that's too slow would lose the voice too. So if much gets lost, that's over for [rest]
// seconds, twice as long each time; [paused] are those left. If there's video too, WebRTC says what the network can take, and it has to be 3 times
// as much, or the pictures and the sound would both lose. Old web views don't say, and it stays as it is there.
function adapt(it, paused, rest) {
  later(2000).then(() => (it === player ? ask(pc) : null)).then((all) => {
    if (!all) return;
    let lost = 1, isTight = false;
    all.forEach((s) => {
      if (s.type === 'remote-inbound-rtp' && s.kind === 'audio' && s.fractionLost >= 0) lost = s.fractionLost;
      if (sent.video && s.availableOutgoingBitrate < $SOUND_KBITS * 3000) isTight = true;
    });
    const isWorse = isRich && lost > 0.05;
    if (isWorse || (!isRich && !isTight && lost < 0.02 && paused <= 0)) enrich(!isRich);
    adapt(it, isWorse ? rest : paused - 2, isWorse ? rest * 2 : rest);
  }).catch(() => {});
}
// whether it has them now
let isRich = false;
function enrich(is) {
  isRich = is;
  audioBits = (is ? $SOUND_KBITS : $VOICE_KBITS) * 1000;
  // nothing depends on it, so a web view that can't do it goes on without
  inTurn(() => keepLimit('audio')).catch(() => {});
}
// has the microphone's [track] sent with the sound, or none if it's null, and gives the track that has both
function mixVoice(track) {
  // the one before stays if this fails
  const next = track && player.createMediaStreamSource(new MediaStream([track]));
  if (voice) voice.disconnect();
  if (next) next.connect(out);
  voice = next;
  spoken = track;
  return out.stream.getAudioTracks()[0];
}
// ends the series [its], if it's the one that's played, and sends the microphone by itself again if it's on
function stopSound(its) {
  if (its !== sounds) return;
  awaited = null;
  if (!player) return;
  const old = player;
  mixing = player = voice = null;
  if (isRich) enrich(false);
  const close = () => { old.close().catch(() => {}); };
  speak(spoken).then(close, close);
}
