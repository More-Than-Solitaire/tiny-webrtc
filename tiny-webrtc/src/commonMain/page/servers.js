// Only runs in a page once the app wants other servers, so that apps that never do don't have it
// uses [changes] to the servers and the ways from the next ICE restart on, as the step [number]
function setServers(number, changes) {
  try {
    const next = Object.assign({}, settings, changes);
    pc.setConfiguration(next);
    settings = next;
  } catch (e) { return post('rejected', e, number); }
  post('accepted', '', number);
}
