// Runs first in the engine's page on iOS, after sharp.js
// Has WebKit send H.264 with pictures of up to 9 megapixels, by the level in the other side's description, as levels.js does for `TinyWebRtc`, which says more about it. Here it's always
// 5.1, as an app can give a sender such pictures with replaceTrack, long after the last description.
// It doesn't get to see H.265 either, as WebKit sends with any codec in there, whatever this side's own description has; video.js does the same for `TinyWebRtc` and says why. A line that has
// nothing else stays as it is.
function withoutH265(part) {
  const head = /^(m=video \S+ \S+) ([\d ]+)/.exec(part), gone = [];
  if (!head) return part;
  part.replace(/^a=rtpmap:(\d+) h265\//gim, (line, number) => { gone.push(number); });
  // and what repeats its lost packets
  part.replace(/^a=fmtp:(\d+) apt=(\d+)/gm, (line, number, of) => { if (gone.indexOf(of) >= 0) gone.push(number); });
  const stays = (number) => gone.indexOf(number) < 0, left = head[2].trim().split(' ').filter(stays);
  if (!gone.length || !left.length) return part;
  return head[1] + ' ' + left.join(' ') + part.slice(head[0].length).replace(/^a=(?:rtpmap|fmtp|rtcp-fb):(\d+) .*\r?\n?/gm, (line, number) => (stays(number) ? line : ''));
}
fits = {
  to: (sdp) => sdp.split(/^(?=m=)/m).map(withoutH265).join('').replace(/(profile-level-id=[\da-f]{4})([\da-f]{2})/gi, (all, profile, hex) => {
    const level = parseInt(hex, 16);
    return level >= 31 && level < 51 ? profile + '33' : all;
  }),
  // the app looks for what it set
  back: (part, before) => {
    const levels = {}, line = /^(a=fmtp:(\d+) .*?profile-level-id=)([\da-f]{6})/gim;
    (before || '').replace(line, (all, head, number, level) => { levels[number] = level; });
    return part.replace(line, (all, head, number, level) => head + (levels[number] || level));
  },
};
