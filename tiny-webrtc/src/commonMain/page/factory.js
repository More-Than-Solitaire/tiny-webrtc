// The engine's page, with all connections of a factory. FactoryPage puts it together: this one, tracks.js and cameras.js, and then `make`, which is channels.js, lines.js
// and connection.js in a function, so that each connection has its own of everything in them.
const connections = new Map();
const at = (number) => connections.get(number);
// The connections of which all that they send and play has to go through cryptors.js. The engine adds each before it begins, also if that script isn't there: then they stay silent. Those that are
// forgotten stay in here, as a number is never used again.
const sealed = new Set();
// Gives a sender of the connection [number] a track, or none if it's null. All of the app's go this way, so that cryptors.js can keep one that can't be encrypted yet. Without that script, a
// connection that needs it gets none at all, whatever the web view makes of its settings.
let gives = (sender, track, number) => sender.replaceTrack(sealed.has(number) ? null : track);
// What the web view gets to see of the other side's description, if it needs something else there (taller.js), also as its connection encrypts, and a part of that text as it was, by the same part of what the app gave
let fits = { to: (sdp) => sdp, back: (part) => part };
// Brings what the transceivers [all] send to an end, before they end themselves: a promise of whether nothing more comes, or null if it needn't be waited for. Only rule.js does, as WebKit sends the last frames as they are.
// If [isPatient], it goes on for as long as it takes.
let rests = (all, isPatient) => null;
// lets a transceiver send again that `rests` was for and that stays
let goesOn = (t) => {};
// Whether something of what [receiver] gets in a connection in `sealed` gets as far as the decoder, which only cryptors.js knows. What doesn't isn't heard for that, and not for want of an output.
let isReadable = () => false;
// makes a connection, which the app calls [number]
function begin(number, configuration, rollsBack) {
  const it = make(number);
  connections.set(number, it);
  it.start(configuration, rollsBack);
}
// drops a connection that's closed and that the app won't ask about any more
function forget(number) {
  connections.delete(number);
}
