// Goes after audio.js in the pages of connections that can send dial tones
extras.closing.push(() => endTones(dialing));
// the step whose tones are sent, or 0; what sends them, which Chrome 69 would throw away in the middle with its listener if nobody held it; and what makes silence
let dialing = 0, dialer = null, quiet = null;
// Sends [tones], each for [duration] ms with [gap] ms between them, as the step [number], which is over when they are. It waits for the connection first.
function sendTones(number, tones, duration, gap) {
  dialing = number;
  const check = () => {
    if (dialing !== number) throw 'The tones were stopped';
    if (!isReceived('audio')) throw 'The other side takes no audio';
  };
  // A tone right at the start of the sound isn't heard by a WebRTC that receives it. The silence's own clock tells how long it has been going, and stands still at first.
  const sounding = (tries) => {
    check();
    if (quiet.currentTime > 0.3) return;
    if (!tries) throw 'The web view makes no sound now';
    return later(50).then(() => sounding(tries - 1));
  };
  // the web view may take a moment more than the link
  const ready = (tries) => later(tries < 50 ? 100 : 0).then(() => {
    check();
    dialer = media.audio.sender.dtmf;
    if (dialer && dialer.canInsertDTMF && linkState() === 'connected') return;
    if (!tries) throw 'The other side takes no dial tones';
    return ready(linkState() === 'connected' ? tries - 1 : 50);
  });
  Promise.resolve().then(check).then(() => ready(50)).then(() => {
    // Tones only go out along with sound. Without any, a web view says that it sent them, and nothing arrives. Silence is enough, but something has to make it.
    quiet = new (window.AudioContext || window.webkitAudioContext)();
    quiet.resume().catch(() => {});
    const source = quiet.createOscillator(), muted = quiet.createGain(), end = quiet.createMediaStreamDestination();
    muted.gain.value = 0;
    source.connect(muted);
    muted.connect(end);
    source.start();
    filler = end.stream.getAudioTracks()[0];
    return sent.audio || speak(null);
  }).then(() => sounding(200)).then(() => new Promise((done, refuse) => {
    check();
    dialer.ontonechange = (e) => { if (!e.tone) done(); };
    dialer.insertDTMF(tones, duration, gap);
    const time = Array.from(tones).reduce((sum, tone) => sum + (tone === ',' ? 2000 : duration + gap), 0);
    later(time + 10000).then(() => refuse('The web view stopped in the middle of the tones'));
  })).then(() => { endTones(number); post('accepted', '', number); }, (e) => { endTones(number); post('rejected', e, number); });
}
// ends the tones of the step [number], if they're still sent, and the silence beside them
function endTones(number) {
  if (dialing !== number) return;
  dialing = 0;
  if (dialer) {
    dialer.ontonechange = null;
    try { dialer.insertDTMF(''); } catch (e) { /* the line is over, and so are its tones */ }
    dialer = null;
  }
  if (!quiet) return;
  const track = filler, close = () => { it.close().catch(() => {}); }, it = quiet;
  filler = quiet = null;
  if (sent.audio === track) speak(null).then(close, close); else close();
}
