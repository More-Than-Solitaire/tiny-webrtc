// Goes last in iOS's pages of connections that send video, after the line with [h264Level], ten times the level of H.264 that their largest pictures take
// WebKit goes by the level in the other side's description, which is 3.1 in all browsers and ends at 720 by 1280: of a larger picture, its encoder for H.264 gives nothing, without a word, also when
// a camera's picture only grows that large during a call. Browsers take larger ones, and Chrome sends them, whatever level the other side says. Only the web view gets to see the change. No higher
// than needed, as WebKit writes this level into the video, also into that of small pictures, and an old device's decoder may go by it.
const unleveled = prepare;
prepare = (sdp) => unleveled(sdp).replace(/(profile-level-id=[\da-f]{4})([\da-f]{2})/gi, (all, profile, level) => (parseInt(level, 16) < h264Level ? profile + h264Level.toString(16) : all));
