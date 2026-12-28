// Goes last in iOS's pages of connections that can send the app's own pictures
// Has WebKit send H.264 with pictures of up to 9 megapixels. It goes by the level in the other side's description, which is 3.1 in all browsers and ends at 720 by 1280: of a larger picture, its
// encoder gives nothing, without a word. Those browsers take larger ones, and send them too, whatever level the other side says. Only the web view gets to see the change.
const unleveled = prepare;
prepare = (sdp) => unleveled(sdp).replace(/(profile-level-id=[\da-f]{4})([\da-f]{2})/gi, (all, profile, level) => (parseInt(level, 16) < 51 ? profile + '33' : all));
