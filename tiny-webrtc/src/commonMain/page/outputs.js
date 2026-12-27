// Goes before the scripts that open a sound output, such as sound.js. It knows nothing of a connection, so any page can have it.
// Gives an AudioContext that runs, or null once [isOver] says that nobody waits for it any more. Chrome gives all pages of an app 10 together. A page that gets none isn't told:
// before Chrome 125 it even says "running", and only the clock stands still. It stays like that when another one is closed, also if it's asked to go on, but a new one runs then.
// So this opens one after the other, each with a little more time, as a slow device can need some. Calls [stuck] once if it takes more than 6 seconds. Fails if the web view opens none at all.
function openOutput(isOver, stuck) {
  const open = (number) => {
    const it = new (window.AudioContext || window.webkitAudioContext)();
    it.resume().catch(() => {});
    const look = (left) => (isOver() ? null : it.currentTime > 0 ? it : left ? later(10).then(() => look(left - 1)) : null);
    return Promise.resolve(Math.min(number, 5) * 100).then(look).then((found) => {
      if (found) return found;
      it.close().catch(() => {});
      if (isOver()) return null;
      if (number === 3) stuck();
      return open(number + 1);
    });
  };
  return open(1);
}
