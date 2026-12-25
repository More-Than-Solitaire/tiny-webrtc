// Goes after video.js in the pages of connections that can send the app's own pictures
extras.answered.push(() => { if (drawing && !isReceived('video')) stopPictures(series); });
extras.closing.push(() => stopPictures(series));
// what they're drawn with, the last one, when that was, when the app may give the next, and which series they're of, by the number of its
// first step
let pen = null, picture = null, drawnAt = 0, nextAt = 0, series = 0;
// Draws a picture of the series [its], [data] in base64, as the step [number], and says when there's room for the next. The first one of a
// series takes the place of the camera or of another series, which are over then.
function drawPicture(number, its, data) {
  const it = new Image();
  // as an image it can't be a page or run a script, and browsers go by what's in it, not by this type
  it.src = 'data:image/jpeg;base64,' + data;
  it.decode().then(() => {
    const isFirst = its > series;
    // one that's decoded only once the connection closes mustn't start anything
    if (ending || its < series || !(isFirst || drawing)) return post('undone', '', number);
    const width = it.naturalWidth, height = it.naturalHeight;
    // iOS draws nothing on a larger canvas, without a word
    if (width * height > 16777216) throw 'A picture can have 16 megapixels at most, and it has ' + width + ' by ' + height;
    if (isFirst) {
      if (!isReceived('video')) throw 'The other side takes no video';
      stopCamera();
      stopPictures(series);
      pen = document.createElement('canvas').getContext('2d');
    }
    // which empties it too, for a picture that's partly see-through
    pen.canvas.width = width;
    pen.canvas.height = height;
    picture = it;
    redraw();
    if (isFirst) {
      series = its;
      drawing = pen.canvas.captureStream(30).getVideoTracks()[0];
      // Keeps the pictures as large as they are, and rather sends fewer. Otherwise a phone made 720 by 1600 of 1080 by 2400, without sending more.
      drawing.contentHint = 'detail';
      transmit('video', drawing).then(() => keepSize(true)).catch(() => {});
    }
    keepShowing(it, 0);
    // more than 30 a second don't go out
    const wait = Math.max(0, nextAt - drawnAt);
    nextAt = drawnAt + wait + 33;
    return later(wait).then(() => post('accepted', '', number));
  }).catch((e) => post('rejected', e, number));
}
// Does the same on iOS, which doesn't follow the hint, or takes it back, as the camera is sent in the same line and should adapt to the
// network. On Android it would cost a third of the pictures.
function keepSize(isKept) {
  if (!window.webkit) return Promise.resolve();
  const sender = media.video.sender, all = sender.getParameters();
  all.degradationPreference = isKept ? 'maintain-resolution' : 'balanced';
  return sender.setParameters(all);
}
function redraw() {
  pen.drawImage(picture, 0, 0);
  drawnAt = performance.now();
}
// Sends the picture [it] again while there's no new one, which was done so many [times]: first quickly, as iOS's encoder keeps up to 8 pictures
// back until more come, and then each second. Otherwise whoever joins, or lost it, would see nothing of a picture that stays, and the other side
// would take it that there are none.
function keepShowing(it, times) {
  later(times < 10 ? 100 : 1000).then(() => {
    if (picture !== it) return;
    // the camera took over
    if (!drawing) return keepSize(false).catch(() => {});
    redraw();
    keepShowing(it, times + 1);
  });
}
// ends the series [its], if it's the one that's sent
function stopPictures(its) {
  if (its !== series || !drawing) return;
  drawing.stop();
  drawing = picture = null;
  transmit('video', null).then(() => keepSize(false)).catch(() => {});
}
