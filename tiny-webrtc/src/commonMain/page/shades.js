// Runs first in the engine's page on iOS, after what the page has everywhere
// Has the senders of a track that's turned off send a black canvas. What WebKit sends of such a track by itself is black too, but once a second, and another iPhone shows a picture only
// once some 8 more have come: whoever turned their camera off was still seen for 8 seconds.
shadeVideo = (it, tells) => {
  const isDark = !!it.live && !it.isOn, before = it.shade;
  if (isDark === !!before) return;
  it.shade = null;
  if (isDark) {
    // as large as the pictures are, as the larger ones of several sizes aren't sent of a small one
    const size = it.live.getSettings(), pen = document.createElement('canvas').getContext('2d');
    pen.canvas.width = size.width || 1280;
    pen.canvas.height = size.height || 720;
    const shade = it.shade = pen.canvas.captureStream(30).getVideoTracks()[0];
    // quickly for some seconds, as WebKit leaves out many of the first ones after a picture that stood still, and then often enough to be seen soon after an outage, or by whoever comes later
    const draw = (times) => {
      if (it.shade !== shade) return;
      pen.fillRect(0, 0, pen.canvas.width, pen.canvas.height);
      setTimeout(() => draw(times + 1), times < 80 ? 50 : 250);
    };
    draw(0);
  }
  if (tells) it.users.forEach((give) => give(given(it)));
  if (before) before.stop();
};
