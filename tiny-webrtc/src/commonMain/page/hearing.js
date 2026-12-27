// Gives the app the sound of the engine's tracks as samples. An engine's page gets this once somebody listens, with outputs.js and taps.js after it, for which it has two things.
// a function, as voice.js can bring it too, and a page can't have two constants of a name
function later(ms) { return new Promise((done) => setTimeout(done, ms)); }
const post = (type, value) => tellFactory(type, value);
// who listens, by the name of the sound, which are those of the feeds, and 0/0 for whatever has the microphone open: how many blocks there were, and the track it's heard on now, with how
// to stop that
const heard = new Map();
// the track that has the sound [name] now, or null
function soundOf(name) {
  const all = name.split('/').map(Number), number = all[0], key = all[1];
  // the line and the connection can be gone already
  try { if (number) return at(number).receiverOf(key).track; } catch (e) { return null; }
  const own = key ? tracks.get(key) : Array.from(tracks.values()).find((it) => it.live && !it.source);
  return own ? own.live : null;
}
// Hears what has the sound [name] now. A microphone that's closed is heard once it's open.
function attend(it, name) {
  const track = soundOf(name);
  if (track === it.track) return;
  it.stop();
  it.track = track;
  // in pieces, as a function can't take all of a block's bytes at once in every web view
  const encode = (block) => btoa(Array.from(new Uint8Array(block), (byte) => String.fromCharCode(byte)).join(''));
  it.stop = !track ? () => {} : tap(track, (block, rate) => post('samples', [name, it.count++, rate, encode(block)].join(' ')), (e) => {
    unlisten(name);
    post('unheard', name + ' ' + e);
  });
}
function listen(name) {
  const it = { count: 0, track: null, stop: () => {} };
  heard.set(name, it);
  attend(it, name);
}
function unlisten(name) {
  const it = heard.get(name);
  heard.delete(name);
  if (it) it.stop();
}
soundChanged = () => heard.forEach(attend);
