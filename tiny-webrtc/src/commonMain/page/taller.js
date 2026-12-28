// Runs first in the engine's page on iOS, after sharp.js
// Has WebKit send H.264 with pictures of up to 9 megapixels, by the level in the other side's description, as levels.js does for `TinyWebRtc`, which says more about it. Here it's always
// 5.1, as an app can give a sender such pictures with replaceTrack, long after the last description.
fits = {
  to: (sdp) => sdp.replace(/(profile-level-id=[\da-f]{4})([\da-f]{2})/gi, (all, profile, hex) => {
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
