// Goes after audio.js and taps.js in the pages whose app can have the sound as samples
// who listens, by the number the app gave: to which of voices, or to the microphone if that's null; how many blocks there were; and the track
// it's heard on now, with how to stop that
const listeners = new Map();
extras.closing.push(() => { listeners.forEach((it) => it.stop()); listeners.clear(); });
// Gives the app the sound of the track [key], or of the microphone if that's null, for the one who listens as [number]
function listen(number, key) {
  const it = { key: key, count: 0, track: null, stop: () => {} };
  listeners.set(number, it);
  attend(number, it);
}
// Hears what [it] listens to now. A microphone that's off is heard once it's on.
function attend(number, it) {
  const voice = voices.get(it.key), track = it.key === null ? microphone : voice && voice.line.receiver.track;
  if (it.key !== null && !track) return leave(number, '');
  if (track === it.track) return;
  it.stop();
  it.track = track;
  it.stop = !track ? () => {} : tap(track, (block, rate) => post('heard', it.count++ + ' ' + rate + ' ' + encode(block), number), (e) => leave(number, e));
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
}
const endTrack = players.audio.end;
players.audio.end = (track) => {
  endTrack(track);
  listeners.forEach((it, number) => { if (it.key === track.key) leave(number, ''); });
};
onMicrophone = () => listeners.forEach((it, number) => { if (it.key === null) attend(number, it); });
