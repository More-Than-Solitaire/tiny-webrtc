// Goes before audio.js in the pages of connections with audio, and before tracks.js in the engine's.
// All web views of an app have some ten sound outputs together. A page that plays what the other side sends takes one, for all of it; before Chrome 92, one does for all pages. If there's none left, an element plays
// nothing, though it says that it plays, and it stays like that when there's one again. Only a new stream helps then, for all of the page's elements, and before Chrome 92 for those of all pages, at the same time.
// This looks every 2 seconds whether what comes is played, as long as [heard] gives any receivers that should be, and calls [silent] each time it isn't. It doesn't go by how loud it is, as the other side may say
// nothing, nor by the clock of an element, which stands still in Chrome 69 when two pages play. Gives `begin`, to be called whenever something is told to play, whether it was silent at the last look, and whether
// it may start again now.
function watchOutput(heard, silent) {
  const chrome = Number((/Chrome\/(\d+)/.exec(navigator.userAgent) || [])[1]);
  const it = { isSilent: false, begin: () => {}, mayStart: () => false };
  // iOS pauses all pages but one, and has no such limit
  if (!chrome) return it;
  let turn = 0, quiet = 0, last = null, isLooking = false, hasTried = false;
  const look = () => {
    const all = heard(), receiver = all[turn % all.length];
    hasTried = false;
    if (!receiver) {
      last = null;
      isLooking = it.isSilent = false;
      return;
    }
    // one that never answers must not end this
    Promise.race([receiver.getStats(), new Promise((done, fail) => setTimeout(fail, 5000))]).then((stats) => {
      let packets = 0, played = -1;
      stats.forEach((s) => {
        if (s.type === 'inbound-rtp') packets += s.packetsReceived || 0;
        // Chrome 74 has it with the track. It grows while anything plays, also silence, and also if it's muted.
        if (typeof s.totalSamplesReceived === 'number') played = Math.max(played, s.totalSamplesReceived);
      });
      const before = last;
      last = { receiver: receiver, packets: packets, played: played };
      if (!before || before.receiver !== receiver) return;
      if (packets === before.packets) {
        // nothing comes of this one, so another one can tell more; and if nothing comes of any, nothing is missed
        turn++;
        if (++quiet >= all.length) it.isSilent = false;
        return;
      }
      quiet = 0;
      // a web view that doesn't say is taken to play
      it.isSilent = played >= 0 && played === before.played;
      if (it.isSilent) silent();
    }).catch(() => {}).then(() => setTimeout(look, 2000));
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
const NO_OUTPUT = 'The web view has no sound output left, so nothing is heard of what the other side says. All web views of an app have some 10 together. Each connection of TinyWebRtc that plays takes one, each '
  + 'RtcEngine or PeerConnectionFactory that does, and so do sendSound, dial tones and samples. It goes on by itself once there is one';
