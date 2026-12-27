// Goes after audio.js, and codecs.js if there, in the pages of connections that can send dial tones
extras.closing.push(() => { endTones(dialing); endQuiet(); });
// Both sides have tones by two clocks, 48000 and 8000, and Chrome sends those of 8000 also beside Opus, whose clock is 48000. They then last a sixth of what they should, as
// it counts the one by the other. So the web view gets to see only those that go with the codec it sends with, if there are any.
const untuned = prepare;
prepare = (sdp) => untuned(sdp).split(/^(?=m=)/m).map((part) => {
  const head = /^(m=audio \S+ \S+ )([\d ]+)/.exec(part);
  if (!head) return part;
  const rates = {}, events = {}, all = head[2].trim().split(' ');
  part.replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)\/(\d+)/gm, (line, number, codec, rate) => {
    if (/^telephone-event$/i.test(codec)) events[number] = rate;
    // these only go along with another one
    else rates[number] = /^(red|cn)$/i.test(codec) ? 0 : rate;
  });
  const codec = all.filter((it) => !events[it] && rates[it] !== 0)[0];
  // the oldest codecs needn't be described, and have this clock
  const rate = rates[codec] || '8000';
  const others = all.filter((it) => events[it] && events[it] !== rate);
  if (!all.some((it) => events[it] === rate)) return part;
  return others.reduce((text, it) => text.replace(new RegExp('^a=(rtpmap|fmtp|rtcp-fb):' + it + ' .*\\r?\\n', 'gm'), ''),
    head[1] + all.filter((it) => others.indexOf(it) < 0).join(' ') + part.slice(head[0].length));
}).join('');
// the step whose tones are sent, or 0; what sends them, which Chrome 69 would throw away in the middle with its listener if nobody held it; and until when the last tone
// goes, in ms, with some more for a slow device: WebRTC can't take back one that has begun, and its rest would be taken for one more digit of the next ones
let dialing = 0, dialer = null, soundsUntil = 0;
// Silence, which goes out whenever nothing else does, from the first sound on until the connection closes. Tones only go out along with sound: without any, a web view says that
// it sent them, and nothing arrives. And after a pause of a second or so, a WebRTC that receives them is out of step, and plays only parts of them or none.
let quiet = null;
filler = () => {
  if (!quiet && !ending && (dialing || sent.audio)) {
    const context = new (window.AudioContext || window.webkitAudioContext)();
    context.resume().catch(() => {});
    // something has to make it
    const source = context.createOscillator(), muted = context.createGain(), end = context.createMediaStreamDestination();
    muted.gain.value = 0;
    source.connect(muted);
    muted.connect(end);
    source.start();
    quiet = { track: end.stream.getAudioTracks()[0], close: () => { context.close().catch(() => {}); } };
  }
  return quiet && quiet.track;
};
// ends the silence, as it doesn't go out, or shouldn't any more
function endQuiet() {
  if (!quiet) return;
  const it = quiet;
  quiet = null;
  if (sent.audio === it.track) transmit('audio', null).then(it.close, it.close); else it.close();
}
// Sends [tones], each for [duration] ms with [gap] ms between them, as the step [number], which is over when they are. It waits for the connection first.
function sendTones(number, tones, duration, gap) {
  dialing = number;
  const check = () => {
    if (dialing !== number) throw 'The tones were stopped';
    if (!isReceived('audio')) throw 'The other side takes no audio';
  };
  // A tone right at the start of the sound isn't heard by a WebRTC that receives it, so some 0.3 seconds of it go out first. Only the packets tell: on a slow device they
  // start long after what makes the silence does, and without an output they never do.
  const sounding = (tries, before) => ask(pc).then((all) => {
    check();
    let packets = 0;
    all.forEach((s) => { if (s.type === 'outbound-rtp' && !s.isRemote && (s.kind || s.mediaType) === 'audio') packets += s.packetsSent; });
    if (packets >= before + 15) return;
    if (!tries) {
      // another one may have an output next time
      endQuiet();
      throw 'The web view makes no sound now';
    }
    return later(50).then(() => sounding(tries - 1, before === undefined ? packets : before));
  });
  // the web view may take a moment more than the link
  const ready = (tries) => later(tries < 50 ? 100 : 0).then(() => {
    check();
    dialer = media.audio.sender.dtmf;
    if (dialer && dialer.canInsertDTMF && linkState() === 'connected') return;
    if (!tries) throw 'The other side takes no dial tones';
    return ready(linkState() === 'connected' ? tries - 1 : 50);
  });
  later(Math.max(0, soundsUntil - performance.now())).then(check).then(() => ready(50)).then(() => sent.audio || speak(null)).then(() => sounding(200)).then(() => new Promise((done, refuse) => {
    check();
    dialer.ontonechange = (e) => {
      if (!e.tone) done();
      else if (e.tone !== ',') soundsUntil = performance.now() + duration + 300;
    };
    dialer.insertDTMF(tones, duration, gap);
    const time = Array.from(tones).reduce((sum, tone) => sum + (tone === ',' ? 2000 : duration + gap), 0);
    later(time + 10000).then(() => refuse('The web view stopped in the middle of the tones'));
  })).then(() => { endTones(number); post('accepted', '', number); }, (e) => { endTones(number); post('rejected', e, number); });
}
// ends the tones of the step [number], if they're still sent, but for the one that has begun
function endTones(number) {
  if (dialing !== number) return;
  dialing = 0;
  if (!dialer) return;
  dialer.ontonechange = null;
  try { dialer.insertDTMF(''); } catch (e) { /* the line is over, and so are its tones */ }
  dialer = null;
}
