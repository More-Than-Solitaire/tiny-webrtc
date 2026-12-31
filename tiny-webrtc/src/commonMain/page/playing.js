// Goes before audio.js in the pages of connections with audio, and before tracks.js in the engine's.
// All web views of an app have some ten sound outputs together. A page that plays what the other side sends takes one, for all of it; before Chrome 92, one does for all pages. If there's none left, an element plays
// nothing, though it says that it plays, and it stays like that when there's one again. Only a new stream helps then, for all of the page's elements, and before Chrome 92 for those of all pages, at the same time.
// This looks every 2 seconds whether what comes is played, as long as [heard] gives any receivers that should be, and calls [silent] each time it isn't. It doesn't go by how loud it is, as the other side may say
// nothing, nor by the clock of an element, which stands still in Chrome 69 when two pages play. Gives `begin`, to be called whenever something is told to play, whether it was silent at the last look, and whether
// it may start again now. [ask] asks a receiver for its stats, and may refuse.
function watchOutput(heard, silent, ask) {
  const chrome = Number((/Chrome\/(\d+)/.exec(navigator.userAgent) || [])[1]);
  const it = { isSilent: false, begin: () => {}, mayStart: () => false };
  // iOS pauses all pages but one, and has no such limit
  if (!chrome) return it;
  let turn = 0, quiet = 0, last = null, isLooking = false, hasTried = false;
  // How many packets [receiver] got, and how much of it was played, or -1 if the web view doesn't say. One that never answers must not end the looking.
  const read = (receiver) => Promise.race([ask(receiver), new Promise((done, fail) => setTimeout(fail, 5000))]).then((stats) => {
    const now = { receiver: receiver, packets: 0, played: -1 };
    stats.forEach((s) => {
      if (s.type === 'inbound-rtp') now.packets += s.packetsReceived || 0;
      // Chrome 74 has it with the track. It grows while anything plays, also silence, and also if it's muted.
      if (typeof s.totalSamplesReceived === 'number') now.played = Math.max(now.played, s.totalSamplesReceived);
    });
    return now;
  });
  // Whether any of [all] is played right now. The page has one output for all of them, so then there is one, and a voice can be silent for another reason: it can't be decrypted or decoded. What was
  // read before says nothing, as the output can be gone since.
  const anyPlays = (all) => {
    const readAll = () => Promise.all(all.map((one) => read(one).then((now) => now.played, () => -1)));
    return readAll().then((before) => new Promise((done) => setTimeout(done, 500)).then(readAll).then((after) => after.some((played, i) => before[i] >= 0 && played > before[i])));
  };
  const look = () => {
    const all = heard(), receiver = all[turn % all.length];
    hasTried = false;
    if (!receiver) {
      last = null;
      isLooking = it.isSilent = false;
      return;
    }
    read(receiver).then((now) => {
      const before = last;
      last = now;
      if (!before || before.receiver !== receiver) return null;
      if (now.packets === before.packets) {
        // nothing comes of this one, so another one can tell more; and if nothing comes of any, nothing is missed
        turn++;
        if (++quiet >= all.length) it.isSilent = false;
        return null;
      }
      quiet = 0;
      // a web view that doesn't say is taken to play
      if (now.played < 0 || now.played !== before.played) {
        it.isSilent = false;
        return null;
      }
      return anyPlays(all).then((is) => {
        it.isSilent = !is;
        // another one tells more
        if (is) turn++; else silent();
      });
      // another one may answer
    }).catch(() => { turn++; }).then(() => setTimeout(look, 2000));
  };
  it.begin = () => {
    if (isLooking) return;
    isLooking = true;
    setTimeout(look, 2000);
  };
  // Another page's try may come before the next look here, when this one may be heard already, and would be a gap in that. Before Chrome 92, all have to start together, also if it's twice.
  it.mayStart = () => {
    const may = it.isSilent && (chrome < 92 || !hasTried);
    hasTried = hasTried || may;
    return may;
  };
  return it;
}
// Has [audio] play [track] at [volume], from 0 to 1, or not be heard. A track that's off isn't silent by itself in Chrome 133, so that has to be said here too. But while it's off, Chrome 159 doesn't pass on that something is
// silent, and it would be as loud as before once the track is on again. So the volume is too small for any sample then. covers.js also turns tracks off for a moment, and hides that. iOS leaves the volume to the user, but can mute.
function playAt(audio, track, volume, isSilent) {
  const isLost = isSilent && /Chrome\//.test(navigator.userAgent) && Reflect.get(Object.getPrototypeOf(track), 'enabled', track) === false;
  audio.volume = isLost ? 1e-6 : volume;
  if (!isLost) audio.muted = isSilent;
}
const NO_OUTPUT = 'The web view has no sound output left, so nothing is heard of what the other side says. All web views of an app have some 10 together. Each connection of TinyWebRtc that plays takes one, each '
  + 'RtcEngine or PeerConnectionFactory that does, and so do sendSound, dial tones and samples. It goes on by itself once there is one';
