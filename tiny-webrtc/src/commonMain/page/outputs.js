// Goes before the scripts that open a sound output, such as sound.js. It knows nothing of a connection, so any page can have it.
// Resolves to true once the AudioContext [it] runs, which its clock tells, or to false once [isOver] says that nobody waits for it any more. Chrome gives all pages of an
// app 10 together. A page that gets none isn't told, and it wouldn't start by itself either once another one is closed, so this asks for it again each second. Calls [stuck] once if
// it takes 5 seconds.
function begun(it, isOver, stuck) {
  const look = (tries) => {
    if (isOver()) return false;
    if (it.currentTime > 0) return true;
    // it usually takes some 50 ms, so this looks every 10 ms for the first second
    if (tries >= 100) it.resume().catch(() => {});
    if (tries === 104) stuck();
    return later(tries < 100 ? 10 : 1000).then(() => look(tries + 1));
  };
  return Promise.resolve(0).then(look);
}
