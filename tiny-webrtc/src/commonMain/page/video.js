// Goes after media.js in the pages of connections with video
// the videos there are, by name, which is the number of one that arrives: a stream, and whether it may be shown yet
const videos = new Map();
players.video = {
  start: (it, isReused) => follow(String(it.key), it.line.receiver.track, (element) => pictures(it.line, element), isReused),
  end: (it) => endVideo(String(it.key)),
};
extras.answered.push(checkCamera);
extras.closing.push(stopCamera);
// the codecs neither side gets to use
let without = /h265/i;
// Leaves out H.265, for both sides. An iOS web view that sends H.264 can change to it, and in the simulator it then never sent a whole
// picture, without which the others can't be shown. Web views that can't leave out a codec don't have this one.
setups.video = (line) => prefer(line, 'video', (type) => !without.test(type));
// That only changes this side's own description, but a web view sends with any codec in the other side's. So it doesn't get to see these in there either, unless there are no others.
const unfiltered = prepare;
prepare = (sdp) => unfiltered(sdp).split(/^(?=m=)/m).map((part) => {
  const head = /^(m=video \S+ \S+) ([\d ]+)/.exec(part), gone = [];
  if (!head) return part;
  part.replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)/gm, (line, number, codec) => { if (without.test(codec)) gone.push(number); });
  // and what repeats their lost packets
  part.replace(/^a=fmtp:(\d+) apt=(\d+)/gm, (line, number, of) => { if (gone.indexOf(of) >= 0) gone.push(number); });
  const stays = (number) => gone.indexOf(number) < 0, left = head[2].trim().split(' ').filter(stays);
  if (!left.length) return part;
  return head[1] + ' ' + left.join(' ') + part.slice(head[0].length).replace(/^a=(?:rtpmap|fmtp|rtcp-fb):(\d+) .*\r?\n?/gm, (line, number) => (stays(number) ? line : ''));
}).join('');
// How many pictures of the other side there were in a line, whose video is in [element], or null before it has one. Chrome's elements count them, which costs nothing,
// while the stats of nine videos keep an old device busy. Those of Chrome 74 have the same number twice.
function pictures(line, element) {
  const counted = element && element.webkitDecodedFrameCount;
  if (typeof counted === 'number') return Promise.resolve(counted);
  return ask(line.receiver).then((stats) => {
    let count = 0;
    stats.forEach((s) => { if (s.type === 'inbound-rtp') count += s.framesDecoded || 0; });
    return count;
  });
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
// has the pages that show a video go on with [stream], or go empty if it's null
function showIn(name, stream) {
  shown = shown.filter((it) => !it.view.closed);
  shown.forEach((it) => {
    if (it.name !== name) return;
    it.element.srcObject = stream;
    if (stream) it.element.play().catch(() => {});
  });
}
// ends a video of the other side
function endVideo(name) {
  videos.delete(name);
  showIn(name, null);
}
// Tells the app how large a video is as long as there are more pictures, which [count] says the number of. Only an element knows the size
// of one that has to be turned. A track that [isReused] may still have the last picture of who had it before, so it's put into an element
// once two of its own are there. An element that waited for them kept Chrome on Android from decoding any for 8 seconds.
function follow(name, track, count, isReused) {
  const video = { stream: new MediaStream([track]), isReady: false };
  let element = null, before = 0, misses = $MISSES, told, first;
  const begin = () => {
    video.isReady = true;
    element = play(document, video.stream);
    showIn(name, video.stream);
  };
  const end = () => {
    if (!element) return;
    // one that's only taken out goes on playing until it's freed
    element.srcObject = null;
    element.remove();
  };
  videos.set(name, video);
  if (!isReused) begin();
  const look = () => {
    if (videos.get(name) !== video) return end();
    count(element).then((now) => {
      if (videos.get(name) !== video) return end();
      if (first === undefined) first = now;
      if (!video.isReady && now > first + 1) begin();
      misses = now === before ? misses + 1 : 0;
      before = now;
      const size = video.isReady && misses < $MISSES && element.videoWidth ? element.videoWidth + ' ' + element.videoHeight : '';
      if (size !== told) post('video', name + '\n' + size);
      told = size;
      if (!ending) later($LOOK_MS).then(look);
    });
  };
  look();
}
// how many pages were opened, and what goes into those that have no web view yet
let opened = 0;
const opening = [];
// the elements that show a video, with the pages they're in
let shown = [];
// Shows a video in a web view of its own, which the app makes for the page this opens. That page is this one's, so it can be given the
// stream, which no other page can. What the video leaves free has the color [rest], if there's one, and is black where the web view would paint it white,
// whatever background it's given: Chrome 91 does, 95 doesn't. Returns whether the web view lets it.
function show(name, fit, rest) {
  const view = window.open('', 'video' + opened++);
  opening.push({ view: view, name: name, fit: fit, rest: rest || (chromium > 89 && chromium < 95 ? 'black' : '') });
  return !!view;
}
// goes on with the page opened first, once it has the web view the app gave it
function fill() {
  const it = opening.shift();
  const put = () => {
    const page = it.view && it.view.document;
    // that can take seconds when a slow device opens many
    if (!page || !page.body) return it.view && !it.view.closed && later(20).then(put);
    // without it, WebKit lays the page out as wide as a computer's screen
    const viewport = page.createElement('meta');
    viewport.name = 'viewport';
    viewport.content = 'width=device-width, initial-scale=1';
    page.head.appendChild(viewport);
    // the content security policy allows this, but no style in the text of a page
    const video = videos.get(it.name);
    const element = play(page, video && video.isReady ? video.stream : null);
    shown.push({ name: it.name, element: element, view: it.view });
    Object.assign(element.style, { position: 'fixed', left: 0, top: 0, width: '100%', height: '100%', objectFit: it.fit, background: it.rest });
  };
  put();
}
// The camera's track while it's open, how the app wants it while it's on, how often it was turned on or off, which of these times is still
// opening it, if any, and whether the app isn't on screen
let camera = null, wanted = null, takes = 0, busy = null, away = false;
// the track with the app's own pictures while they're sent instead (pictures.js), or null
let drawing = null;
// the black track while it's sent, or null
let shade = null;
// Sends black in place of what's sent, for some 10 seconds, and nothing after that. Without it, the other side keeps the last picture on its screen for good, whatever it is: a
// line that sends nothing more doesn't say so. It's as large as [like], or as the camera, as the larger ones of several sizes aren't sent of a small one.
function darken(like) {
  const before = sent.video;
  if (!before || before === shade) return Promise.resolve();
  if (!isReceived('video')) return transmit('video', null);
  const size = like || (before.getSettings ? before.getSettings() : {}), pen = document.createElement('canvas').getContext('2d');
  pen.canvas.width = size.width || 1280;
  pen.canvas.height = size.height || 720;
  const track = shade = pen.canvas.captureStream(30).getVideoTracks()[0], from = performance.now();
  // what was heard of the other side as of a second after the start, and until when to go on, once there's more, which says that the network works
  let heard, until = 60000;
  const end = () => {
    track.stop();
    if (shade === track) shade = null;
  };
  const draw = () => {
    // the camera or the app's pictures are sent again, or the connection is over
    if (sent.video !== track || pc.signalingState === 'closed') return end();
    const time = performance.now() - from;
    if (time > until || !isReceived('video')) {
      transmit('video', null).catch(() => {});
      return end();
    }
    pen.fillRect(0, 0, pen.canvas.width, pen.canvas.height);
    // quickly at first, as iOS shows a picture only once up to 8 more have come
    if (time < 1000) return void later(50).then(draw);
    ask(pc).then((stats) => {
      let now = '';
      // what grows with each report on what's sent, which old web views don't have, and the answers to the checks of the way, which are rarer
      stats.forEach((s) => { now += (s.type === 'remote-inbound-rtp' ? s.totalRoundTripTime || '' : s.responsesReceived || '') + ' '; });
      if (heard === undefined) heard = now;
      // Much longer than it should take: after an outage, the other side first asks for all it missed, and iOS leaves out many of the first ones after a picture that stood still.
      // What comes too late never comes, and then the last picture stays for good.
      if (now !== heard && until === 60000) until = time + 8000;
    }).catch(() => {})
      // quickly again once the network is back, for iOS at the other side
      .then(() => later(until < 60000 ? 100 : time < 10000 ? 200 : 1000)).then(draw);
  };
  const sending = transmit('video', track);
  draw();
  return sending;
}
const tellCamera = () => post('camera', !wanted ? 'OFF' : camera && !camera.muted ? 'ON' : 'PAUSED');
// lets go of the camera, which leaves what the app wants as it is
function closeCamera() {
  if (camera) camera.stop();
  camera = null;
  videos.delete('$LOCAL');
}
// Sends the camera. If it's turned off or on again while the user is asked or it opens, that counts, and so does an answer that comes
// meanwhile.
function openCamera(constraints) {
  const take = busy = ++takes;
  const check = () => {
    if (take !== takes) throw 'It was turned off, or on again, meanwhile';
    if (!isReceived('video')) throw 'The other side takes no video';
  };
  const checked = (track) => { try { check(); } catch (e) { track.stop(); throw e; } };
  return new Promise((done) => {
    check();
    // a phone may have only one open at a time
    closeCamera();
    done(navigator.mediaDevices.getUserMedia({ video: constraints }));
  }).then((stream) => {
    const track = stream.getVideoTracks()[0];
    checked(track);
    // it takes the place of the app's pictures
    drawing = null;
    // the web view refuses it for a line that just ended, and then nothing may go on filming
    return transmit('video', track).catch((e) => { track.stop(); throw e; }).then(() => {
      checked(track);
      busy = null;
      camera = track;
      wanted = constraints;
      // iOS does that while the app isn't on screen
      track.onmute = track.onunmute = () => {
        if (camera !== track) return;
        (track.muted ? darken() : transmit('video', track)).catch(() => {});
        tellCamera();
      };
      // the system took it, which stop() doesn't tell
      track.onended = () => {
        if (camera !== track) return;
        if (!away) return stopCamera();
        darken().catch(() => {});
        closeCamera();
        tellCamera();
      };
      tellCamera();
      let count = 0;
      follow('$LOCAL', track, () => Promise.resolve(track.muted ? count : ++count));
      if (away) pauseCamera();
    });
  }).catch((e) => {
    if (take === takes) stopCamera();
    throw e;
  });
}
function startCamera(number, constraints) {
  openCamera(constraints).then(() => post('accepted', '', number), (e) => post('rejected', e, number));
}
function stopCamera() {
  takes++;
  busy = wanted = null;
  // while a camera opens, the app's pictures are still sent, and go on if it can't
  (drawing ? transmit('video', drawing) : darken()).catch(() => {});
  closeCamera();
  tellCamera();
}
// stops a camera that nobody sees any more, after an answer
function checkCamera() {
  if (wanted && !isReceived('video')) stopCamera();
}
// Closes the camera until resumeCamera(). Android takes it from an app that isn't on screen, and web views of 2019 can crash then. One
// that's still opening closes as soon as it's there.
function pauseCamera() {
  away = true;
  if (!wanted || busy) return;
  darken().catch(() => {});
  closeCamera();
  post('video', '$LOCAL\n');
  tellCamera();
}
// Opens the camera again if it was on when the app left. Android says twice that the app is back, and also when it never left.
function resumeCamera() {
  if (!away) return;
  away = false;
  // one that can't be opened any more is off, which openCamera tells
  if (wanted && !camera && !busy) openCamera(wanted).catch(() => {});
}
