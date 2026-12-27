// The engine's page, with all connections of a factory. FactoryPage puts it together: this one, tracks.js and cameras.js, and then `make`, which is channels.js, lines.js
// and connection.js in a function, so that each connection has its own of everything in them.
const connections = new Map();
const at = (number) => connections.get(number);
// Whether what new connections send and play has to go through cryptors.js, so that nothing goes out or is played before it does. The engine sets it before that script is there: if
// that never comes, they stay silent.
let seals = false;
// the connections made since then, also those that are forgotten, as a number is never used again
const sealed = new Set();
// Gives a sender of the connection [number] a track, or none if it's null. All of the app's go this way, so that cryptors.js can keep one that can't be encrypted yet. Without that script, a
// connection that needs it gets none at all, whatever the web view makes of its settings.
let gives = (sender, track, number) => sender.replaceTrack(sealed.has(number) ? null : track);
// makes a connection, which the app calls [number]
function begin(number, configuration, rollsBack) {
  const it = make(number);
  connections.set(number, it);
  if (seals) sealed.add(number);
  it.start(configuration, rollsBack);
}
// drops a connection that's closed and that the app won't ask about any more
function forget(number) {
  connections.delete(number);
}
