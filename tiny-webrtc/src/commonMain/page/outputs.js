// Goes before the scripts that open a sound output, such as sound.js. It knows nothing of a connection, so any page can have it.
// Gives an AudioContext that runs, or null once [isOver] says that nobody waits for it any more. Chrome gives all pages of an app 10 together. A page that gets none isn't told:
// before Chrome 125 it even says "running", and only the clock stands still. It stays like that when another one is closed, also if it's asked to go on, but a new one runs then.
// So this opens one after the other, each with a little more time, as a slow device can need some, and later on every 2 seconds. Calls [stuck] once if it takes more than 6 seconds. Fails if the web view opens none at all.
// [load] is for what it needs before it runs, such as a module: it gets each one and gives a promise, and this fails if that does. Loading it later could end the output, see below.
function openOutput(isOver, stuck, load) {
  const open = (number) => {
    if (isOver()) return null;
    const it = new (window.AudioContext || window.webkitAudioContext)();
    // Chrome stops an output and starts it again when it gets a module. If Android was still about to start it, it refuses that: the clock goes on for one more step and then stands still for good,
    // while Chrome says that it runs. So nothing runs meanwhile. A web view that doesn't say when it has stopped isn't waited for.
    const loaded = load ? Promise.race([it.suspend().catch(() => {}), later(500)]).then(() => load(it)) : Promise.resolve();
    return loaded.then(() => {
      const start = it.currentTime;
      const look = (left) => (isOver() ? null : it.currentTime > start ? it : left ? later(10).then(() => look(left - 1)) : null);
      it.resume().catch(() => {});
      return look(Math.min(number, 5) * 100);
    }).catch((e) => {
      it.close().catch(() => {});
      throw e;
    }).then((found) => {
      if (found) return found;
      it.close().catch(() => {});
      if (number === 3 && !isOver()) stuck();
      // it may take as long as the app is off the screen, or the call
      return later(number < 3 ? 0 : 2000).then(() => open(number + 1));
    });
  };
  return Promise.resolve(1).then(open);
}
