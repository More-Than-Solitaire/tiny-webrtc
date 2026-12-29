// What the web view can send or receive of a kind; before Chrome 69 or so it doesn't say.
const codecsOf = (type, kind) => (type.getCapabilities && type.getCapabilities(kind)) || { codecs: [], headerExtensions: [] };
// Tells what the web view can send and receive of each kind: whether a line can prefer codecs, and then a line for each codec and each extension of a packet's header, with what
// it's of first.
function tellCodecs() {
  const said = ['setCodecPreferences' in RTCRtpTransceiver.prototype];
  [['send', RTCRtpSender], ['receive', RTCRtpReceiver]].forEach(([way, type]) => ['audio', 'video'].forEach((kind) => {
    const all = codecsOf(type, kind), of = way + '-' + kind + ' ';
    all.codecs.forEach((it) => said.push(of + ['codec', it.clockRate, it.channels || 0, it.mimeType, it.sdpFmtpLine || ''].join(' ')));
    all.headerExtensions.forEach((it) => said.push(of + 'extension ' + it.uri));
  }));
  tellFactory('codecs', said.join('\n'));
}
// Pictures, for all connections of the page, after tracks.js: the app's cameras, what's shown in its views, and how many frames there are.
// The app's sources by its numbers: what each wants of a camera, or null while it's off, how often it was turned on or off, the camera's track while it's open, and the app's
// tracks of it. While the app isn't on screen, all are closed.
const sources = new Map();
let isAway = false;
function newSource(number) {
  const it = { number: number, wants: null, turns: 0, live: null, tracks: new Set(), isPaused: false, limits: {}, hint: '', isDropped: false, pen: null, picture: null, draws: 0, nextAt: 0, endLook: () => {} };
  sources.set(number, it);
  return it;
}
// The app gave a source up. An app can have one page for its whole life, so the source goes once its camera is off and it has no track.
function dropSource(number) {
  const it = sources.get(number);
  if (!it) return;
  it.isDropped = true;
  freeSource(it);
}
function freeSource(it) {
  if (it.isDropped && !it.wants && !it.pen && it.tracks.size === 0) sources.delete(it.number);
}
// a source that's used, also if it's gone, as its capturer and tracks can go on without the app's object
function sourceOf(number) {
  return sources.get(number) || Object.assign(newSource(number), { isDropped: true });
}
// a track of a source, which gets pictures of its own from the camera, as each can be turned off by itself
function newVideo(number, source, isOn) {
  const it = { number: number, isOn: isOn, users: new Set(), turns: 0, opening: false, live: null, source: sourceOf(source) };
  tracks.set(number, it);
  it.source.tracks.add(it);
  supply(it);
}
// gives a track what its source has now
function supply(it) {
  const before = it.live;
  it.live = it.source.live && it.source.live.clone();
  if (it.live) {
    it.live.contentHint = it.source.hint;
    adjust(it);
  }
  shadeVideo(it, false);
  it.users.forEach((give) => give(given(it)));
  setFeed('0/' + it.number, it.live);
  if (before) before.stop();
}
// ends a track of a source
function endVideo(it) {
  it.source.tracks.delete(it);
  it.users.forEach((give) => give(null));
  dropFeed('0/' + it.number);
  if (it.live) it.live.stop();
  it.live = null;
  shadeVideo(it, false);
  freeSource(it.source);
}
// Opens the camera for a source. What's told of it has the number that the app gave this [start], as the app may have gone on by then. If the app turns it off or wants another one meanwhile, that counts, and nothing goes on filming that it doesn't know of.
function startCamera(number, wants) {
  const it = sourceOf(number);
  stopDrawing(number);
  it.wants = wants;
  it.isPaused = false;
  openCamera(it);
}
function openCamera(it) {
  const turn = ++it.turns, wants = it.wants;
  // a phone may have only one open at a time
  closeCamera(it);
  if (isAway) return tellPaused(it, true);
  const ideal = (name, most) => ({ ideal: most ? Math.min(wants[name], most) : wants[name] });
  const video = { width: ideal('width', it.limits.width), height: ideal('height', it.limits.height), frameRate: ideal('frameRate', it.limits.frameRate) };
  // the last one that opened, which nothing else knows of if something fails after that
  let opened = null;
  const open = (which) => navigator.mediaDevices.getUserMedia({ video: Object.assign({}, video, which) }).then((stream) => opened = stream.getVideoTracks()[0]);
  // Android's number of a camera is in the name that Chrome has for it, and WebKit has iOS's own name. The page only sees them once it may use one.
  const isIt = (label) => !!wants.id && (label === wants.id || label.replace(/^camera2? /, '').startsWith(wants.id + ','));
  const find = () => navigator.mediaDevices.enumerateDevices().then((all) => all.find((one) => one.kind === 'videoinput' && isIt(one.label)));
  const checked = (live) => {
    if (turn === it.turns) return live;
    live.stop();
    throw null;
  };
  new Promise((done) => done(find())).then((one) => {
    if (turn !== it.turns) throw null;
    if (one) return open({ deviceId: { exact: one.deviceId } });
    return open({ facingMode: wants.facing }).then(checked).then((live) => {
      if (isIt(live.label)) return live;
      return find().then((other) => {
        // one without such a name is all there is
        if (!other || turn !== it.turns) return live;
        live.stop();
        return open({ deviceId: { exact: other.deviceId } });
      });
    });
  }).then(checked).then((live) => {
    it.live = live;
    // the system took it, which stop() doesn't tell
    const ended = live.onended = () => {
      if (it.live !== live) return;
      it.turns++;
      it.wants = null;
      closeCamera(it);
      tellFactory('cameraLost', wants.start, it.number);
      freeSource(it);
    };
    it.tracks.forEach(supply);
    tellFactory('cameraOpen', wants.start, it.number);
    // iOS ends it for a second one, also while this looked for its name
    if (live.readyState === 'ended') return ended();
    // iOS does that while the app isn't on screen
    live.onmute = live.onunmute = () => { if (it.live === live) tellPaused(it, live.muted); };
    tellPaused(it, !!live.muted);
    // the first picture, which only an element tells
    const element = play(document, new MediaStream([live]));
    it.endLook = () => {
      element.srcObject = null;
      element.remove();
    };
    element.onloadeddata = () => {
      it.endLook();
      if (it.live === live) tellFactory('cameraFrames', wants.start, it.number);
    };
  }).catch((e) => {
    // whatever failed, no camera stays on that the app was told is off
    if (opened) opened.stop();
    if (turn !== it.turns) return;
    it.wants = null;
    tellFactory('cameraRefused', wants.start + ' ' + e, it.number);
    closeCamera(it);
    freeSource(it);
  });
}
// tells the app that the system paused the camera it wants, or that it goes on
function tellPaused(it, isPaused) {
  if (!it.wants || it.isPaused === isPaused) return;
  it.isPaused = isPaused;
  tellFactory('cameraPaused', it.wants.start + ' ' + isPaused, it.number);
}
// lets go of the camera, which leaves what the app wants as it is
function closeCamera(it) {
  if (!it.live) return;
  it.endLook();
  it.live.onended = null;
  it.live.stop();
  it.live = null;
  it.tracks.forEach(supply);
}
function stopCamera(number, start) {
  const it = sourceOf(number);
  it.turns++;
  it.wants = null;
  closeCamera(it);
  tellFactory('cameraClosed', start, number);
  freeSource(it);
}
// Draws a frame of the app's own, a JPEG in base64, turned to the right by [rotation], and has the source's tracks send it. The app is told when there's room for the next, whatever
// became of this one.
function drawFrame(number, rotation, data) {
  const it = sourceOf(number), turn = it.draws, picture = new Image();
  // as an image it can't be a page or run a script, and web views go by what's in it, not by this type
  picture.src = 'data:image/jpeg;base64,' + data;
  picture.decode().then(() => {
    // the app stopped it meanwhile, so nothing may be seen of it
    if (turn !== it.draws) return;
    const isFirst = !it.pen, isTurned = rotation % 180 !== 0;
    const width = isTurned ? picture.naturalHeight : picture.naturalWidth, height = isTurned ? picture.naturalWidth : picture.naturalHeight;
    // iOS draws nothing on a larger canvas, without a word
    if (window.webkit && width * height > 16777216) throw 'It can have 16 megapixels at most, and it has ' + width + ' by ' + height;
    if (isFirst) it.pen = document.createElement('canvas').getContext('2d');
    const canvas = it.pen.canvas;
    if (canvas.width !== width) canvas.width = width;
    if (canvas.height !== height) canvas.height = height;
    it.picture = { image: picture, rotation: rotation };
    redraw(it);
    if (isFirst) {
      it.live = canvas.captureStream(30).getVideoTracks()[0];
      it.tracks.forEach(supply);
      // only what's drawn from here on is sent
      redraw(it);
    }
    keepDrawing(it, it.picture, 0);
  }).then(() => '', (e) => e).then((failed) => {
    // more than 30 a second don't go out
    const wait = Math.max(0, it.nextAt - performance.now());
    it.nextAt = performance.now() + wait + 33;
    setTimeout(() => tellFactory('drawn', failed, number), wait);
  });
}
function redraw(it) {
  const pen = it.pen, image = it.picture.image;
  pen.setTransform(1, 0, 0, 1, pen.canvas.width / 2, pen.canvas.height / 2);
  pen.rotate(it.picture.rotation * Math.PI / 180);
  pen.drawImage(image, -image.naturalWidth / 2, -image.naturalHeight / 2);
}
// Sends a frame again while there's no new one, which was done so many [times]. Otherwise whoever joins, or lost it, would see nothing of a screen that stands still.
function keepDrawing(it, picture, times) {
  setTimeout(() => {
    if (it.picture !== picture) return;
    redraw(it);
    keepDrawing(it, picture, times + 1);
  }, times < 10 ? 100 : 1000);
}
// Draws a frame that stands still again, first quickly: a track that's turned off is only black, or on again, with the next one, and an iPhone at the other side shows none before some 8
// more have come.
function drawAgain(it) {
  if (!it.picture) return;
  // which ends the slow drawing of the same one
  it.picture = Object.assign({}, it.picture);
  redraw(it);
  keepDrawing(it, it.picture, 0);
}
// ends the app's own frames, and nothing is left to be seen of them
function stopDrawing(number) {
  const it = sources.get(number);
  if (!it) return;
  it.draws++;
  if (!it.pen) return;
  it.pen = it.picture = null;
  closeCamera(it);
  freeSource(it);
}
// has a source give pictures of at most this size, and so many a second; 0 is no limit
function limitSource(number, width, height, frameRate) {
  const it = sources.get(number);
  if (!it) return;
  it.limits = { width: width, height: height, frameRate: frameRate };
  // the app's own frames have the right size already
  if (!it.live || it.pen) return;
  const most = {};
  Object.keys(it.limits).forEach((name) => { if (it.limits[name]) most[name] = { max: it.limits[name] }; });
  // WebKit keeps the smaller pictures when a limit ends, unless it's asked for what the camera was opened with
  const again = (name) => { if (window.webkit) most[name] = { ideal: it.wants[name] }; };
  // only one of the two sides would have it cut the pictures to another shape
  if (!width && !height) ['width', 'height'].forEach(again);
  if (!frameRate) again('frameRate');
  // each track has limits of its own, as it's a clone, and one that comes later gets those of the camera's
  const all = [it.live];
  it.tracks.forEach((track) => { if (track.live) all.push(track.live); });
  Promise.all(all.map((live) => live.applyConstraints(most))).catch((e) => tellFactory('limitRefused', e, number));
}
// whether a source's pictures are a screen's, which should stay sharp rather than smooth
function hintSource(number, isScreen) {
  const it = sources.get(number);
  if (!it) return;
  it.hint = isScreen ? 'detail' : '';
  it.tracks.forEach((track) => { if (track.live) track.live.contentHint = it.hint; });
}
// The library's page calls these two when the app leaves the screen, as Android takes the camera away then, and when it's back, also if it never left.
function pauseCamera() {
  isAway = true;
  sources.forEach((it) => {
    // the app's own frames go on, as those of the screen are of another app then
    if (it.pen) return;
    it.turns++;
    closeCamera(it);
    tellPaused(it, true);
  });
}
function resumeCamera() {
  if (!isAway) return;
  isAway = false;
  sources.forEach((it) => { if (it.wants && !it.live) openCamera(it); });
}
// What there is to see: the app's tracks as 0/ and their number, and the other side's as the number of the connection, / and that of the line. Each has a stream, or null while
// there's nothing.
const feeds = new Map();
function setFeed(name, track) {
  const stream = track && new MediaStream([track]);
  feeds.set(name, stream);
  // without anything new, what's shown keeps the last picture, as with Google's library
  if (!stream) return;
  views.forEach((it) => { if (it.name === name) fillView(it); });
  const counter = counters.get(name);
  if (counter) counter.look(stream);
}
function dropFeed(name) {
  // the last picture stays, as with Google's library, though its track is about to end, which would leave a black one
  views.forEach((it) => { if (it.name === name && it.element) it.element.pause(); });
  feeds.delete(name);
  stopCounting(name);
}
// shows a stream in the page [page]
function play(page, stream) {
  const it = page.createElement('video');
  it.muted = true;
  it.setAttribute('playsinline', '');
  it.srcObject = stream;
  page.body.appendChild(it);
  it.play().catch(() => {});
  return it;
}
// what counts the frames of a feed for sinks of the app's own, by the feed's name
const counters = new Map();
let isCounting = false;
function countFrames(name) {
  if (counters.has(name)) return;
  let element = null, before = 0, seen = 0;
  const it = {
    look: (stream) => {
      it.end();
      before = seen = 0;
      const mine = element = play(document, stream);
      // Safari's elements don't count those of a stream. This leaves out some while the page is busy, so it's only for those.
      if (mine.webkitDecodedFrameCount !== undefined || !mine.requestVideoFrameCallback) return;
      const next = () => {
        if (element !== mine) return;
        seen++;
        mine.requestVideoFrameCallback(next);
      };
      mine.requestVideoFrameCallback(next);
    },
    end: () => {
      if (!element) return;
      // one that's only taken out goes on playing until it's freed
      element.srcObject = null;
      element.remove();
      element = null;
    },
    tell: () => {
      const counted = element && element.webkitDecodedFrameCount, now = counted === undefined ? seen : counted;
      // also if there's no number at all
      if (!(now > before) || !element.videoWidth) return;
      tellFactory('frames', [name, now - before, element.videoWidth, element.videoHeight].join(' '));
      before = now;
    },
  };
  counters.set(name, it);
  if (feeds.get(name)) it.look(feeds.get(name));
  if (!isCounting) tellFrames();
}
// Tells all new frames, some at once, as each by itself would be a call to the app for each. This side's own come first: with timers of their own, the app could hear of what
// the other side sends back before it hears of the frame that it was.
function tellFrames() {
  isCounting = counters.size > 0;
  if (!isCounting) return;
  [true, false].forEach((isOwn) => counters.forEach((it, name) => { if (name.startsWith('0/') === isOwn) it.tell(); }));
  setTimeout(tellFrames, 100);
}
function stopCounting(name) {
  const it = counters.get(name);
  counters.delete(name);
  if (it) it.end();
}
// The app's views by its numbers: the page of its own that each is in, once it has a web view, or null if it only tells its size, the element there, the feed it shows, whether it goes on,
// and whether it's mirrored.
const views = new Map();
const opening = [];
let opened = 0;
// Opens a page for a view, for which the web view asks the app for another web view. That page is this one's, so it can be given a stream, which no other page can. Returns
// whether the web view lets it.
function newView(number, name, isOn, isMirrored, isWhole, rest) {
  views.set(number, { number: number, view: null, element: null, name: name, isOn: isOn, isMirrored: isMirrored, isWhole: isWhole, rest: rest });
}
// Opens the page of a view, which can be long after newView, as Android opens one after the other. One that's closed by now takes its turn all the same.
function openView(number) {
  const it = views.get(number) || {};
  it.view = window.open('', 'view' + opened++);
  opening.push(it);
  return !!it.view;
}
// goes on with the page opened first, once it has the web view the app gave it; the library's page calls this
function fill() {
  const it = opening.shift();
  const put = () => {
    const page = it.view && it.view.document;
    // that can take seconds when a slow device opens many
    if (!page || !page.body) return it.view && !it.view.closed && setTimeout(put, 20);
    if (views.get(it.number) !== it) return;
    const viewport = page.createElement('meta');
    viewport.name = 'viewport';
    viewport.content = 'width=device-width, initial-scale=1';
    page.head.appendChild(viewport);
    it.element = play(page, null);
    // it would play as soon as there's a stream
    if (!it.isOn) it.element.pause();
    // Google's renderer cuts off what doesn't fit, and has the picture's shape if it may choose. Chrome 91 would paint what's free white, and 95 doesn't.
    Object.assign(it.element.style, { position: 'fixed', left: 0, top: 0, width: '100%', height: '100%', background: it.rest || (/Chrome\/9[0-4]/.test(navigator.userAgent) ? 'black' : '') });
    tellSize(it);
    dressView(it.number, it.isMirrored);
    fitView(it.number, it.isWhole);
    fillView(it);
  };
  put();
}
// Tells how large the picture of a view is, once there's the first one and whenever that changes.
function tellSize(it) {
  const tell = () => { if (views.get(it.number) === it && it.element.videoWidth) tellFactory('shown', it.element.videoWidth + ' ' + it.element.videoHeight, it.number); };
  it.element.onloadeddata = it.element.onresize = tell;
}
// Only tells how large a feed's pictures are, as a view that nobody sees, until closeView.
function watchSize(number, name) {
  const it = { number: number, view: null, element: play(document, null), name: name, isOn: true, isMirrored: false };
  views.set(number, it);
  tellSize(it);
  fillView(it);
}
function fillView(it) {
  const stream = feeds.get(it.name);
  if (!it.element || !stream) return;
  it.element.srcObject = stream;
  if (it.isOn) it.element.play().catch(() => {});
}
// has a view show another feed, or go on with the one it has
function turnView(number, name) {
  const it = views.get(number);
  if (!it) return;
  const isOther = it.name !== name;
  it.name = name;
  if (isOther) fillView(it);
}
// has a view go on, or keep the picture it has
function playView(number, isOn) {
  const it = views.get(number);
  if (!it) return;
  it.isOn = isOn;
  if (!it.element) return;
  if (isOn) it.element.play().catch(() => {}); else it.element.pause();
}
function dressView(number, isMirrored) {
  const it = views.get(number);
  if (!it) return;
  it.isMirrored = isMirrored;
  if (it.element) it.element.style.transform = isMirrored ? 'scaleX(-1)' : '';
}
function fitView(number, isWhole) {
  const it = views.get(number);
  if (!it) return;
  it.isWhole = isWhole;
  if (it.element) it.element.style.objectFit = isWhole ? 'contain' : 'cover';
}
// takes the picture away until there's another one
function clearView(number) {
  const it = views.get(number);
  if (!it) return;
  it.name = '';
  if (it.element) it.element.srcObject = null;
}
function closeView(number) {
  const it = views.get(number);
  views.delete(number);
  if (!it || !it.element) return;
  it.element.srcObject = null;
  if (!it.view) it.element.remove();
}
