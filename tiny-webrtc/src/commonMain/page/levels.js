// Goes last in iOS's pages of connections that send video, after the line with [h264Level], ten times the level of H.264 that their largest pictures take
// WebKit goes by the level in the other side's description, which is 3.1 in all browsers and ends at 720 by 1280: of a larger picture, its encoder for H.264 gives nothing, without a word, also when
// a camera's picture only grows that large during a call. Browsers take larger ones, and Chrome sends them, whatever level the other side says. Only the web view gets to see the change. No higher
// than needed, as WebKit writes this level into the video, also into that of small pictures, and an old device's decoder may go by it.
// A side that says less than 3.1 isn't a browser and may mean it, such as a doorbell or a phone behind a gateway, so that stays.
const unleveled = prepare;
prepare = (sdp) => unleveled(sdp).replace(/(profile-level-id=[\da-f]{4})([\da-f]{2})/gi, (all, profile, hex) => {
  const level = parseInt(hex, 16);
  return level >= 31 && level < h264Level ? profile + h264Level.toString(16) : all;
});
