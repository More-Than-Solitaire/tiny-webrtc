const connections = new Map();
const at = (number) => connections.get(number);
const sealed = new Set();
let gives = (sender, track, number) => sender.replaceTrack(sealed.has(number) ? null : track);
let fits = { to: (sdp) => sdp, back: (part) => part };
let rests = (all, isPatient) => null;
let goesOn = (t) => {};
let isReadable = () => false;
function begin(number, configuration, rollsBack) {
  const it = make(number);
  connections.set(number, it);
  it.start(configuration, rollsBack);
}
function forget(number) {
  connections.delete(number);
}
