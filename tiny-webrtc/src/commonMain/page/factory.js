// The engine's page, with all connections of a factory. FactoryPage puts it together: this one, tracks.js and cameras.js, and then `make`, which is channels.js, lines.js
// and connection.js in a function, so that each connection has its own of everything in them.
const connections = new Map();
const at = (number) => connections.get(number);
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
