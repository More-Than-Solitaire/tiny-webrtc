// Runs before all others in the pages that play, on iOS only: it lets one page of an app be heard at a time, and pauses the others for good. The library hears from each what it does,
// and has the one that was heard before go on once the last one is through (SoundTurns.kt). Others' names mustn't be taken here.
(() => {
  // the elements that have something to play, as far as anybody asked for them; and the outputs that the system stopped
  const heard = new Set(), stopped = new Set();
  let said = '$PLAYS_NOTHING';
  const tell = (what) => window.webkit.messageHandlers.$SHARES_NAME.postMessage(what);
  // tells what the page does now, if that's something else than before
  const look = () => {
    heard.forEach((it) => { if (!it.srcObject) heard.delete(it); });
    // one whose stream is over is paused as well
    const all = Array.from(heard).filter((it) => !it.ended);
    const now = !all.length ? '$PLAYS_NOTHING' : all.some((it) => !it.paused) ? '$PLAYS' : all.some((it) => !it.muted) ? '$WAITS' : '$WAITS_MUTED';
    if (now !== said) tell(said = now);
  };
  // Whether [element] may play now. If the system paused this page, it would take the sound from another one, so it only plays once that's through.
  window.isMyTurn = (element) => {
    look();
    const waits = said === '$WAITS' || said === '$WAITS_MUTED';
    if (!heard.has(element)) {
      heard.add(element);
      // the one before the last is for a stream that's taken away, which a paused one says nothing else of
      ['play', 'playing', 'pause', 'emptied', 'volumechange'].forEach((type) => element.addEventListener(type, look));
    }
    if (waits) tell('$WANTS_BACK');
    return !waits;
  };
  // The library calls this once nobody else is heard. The outputs come after the elements, as the system stops them once more when it lets the page play.
  window.goOn = () => {
    look();
    const plays = Array.from(heard, (it) => it.play().catch(look));
    Promise.all(plays).then(() => stopped.forEach((it) => it.resume().catch(() => {})));
  };
  const Output = window.AudioContext;
  if (Output) {
    window.AudioContext = class extends Output {
      constructor(options) {
        super(options);
        this.addEventListener('statechange', () => {
          if (this.state === 'interrupted') stopped.add(this);
          if (this.state === 'running' || this.state === 'closed') stopped.delete(this);
        });
      }
    };
  }
})();
