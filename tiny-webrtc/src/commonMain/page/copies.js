// Only on iOS, which has no way to draw a video for the app: run in the page each time an app collects a video's pictures. The page copies them, and gives the next one once
// it's asked to. It's for the page of a connection with video as well as for the engine's, which only have `play` in common.
window.copies = window.copies || (() => {
  const later = (ms) => new Promise((done) => setTimeout(done, ms));
  // spreading all the bytes at once overflows the stack
  function encode(bytes) {
    let text = '';
    for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192));
    return btoa(text);
  }
  // the stream of the video [name] while there's something to see of it, or null; the engine calls them feeds
  const streamOf = (name) => {
    if (typeof feeds !== 'undefined') return feeds.get(name) || null;
    const video = videos.get(name);
    return video && video.isReady ? video.stream : null;
  };
  // who gets pictures, by the number the app gave: of which video, the stream they're from now, whether that was on, and how to ask for the next and to stop
  const all = new Map();
  // Runs in a worker, as Safari has this nowhere else, from 18 on. It says nothing at all if it can't, and only keeps the newest picture for when it's asked.
  function copier(encode) {
    let go = () => {};
    onmessage = (e) => {
      if (!e.data) return go();
      const reader = new MediaStreamTrackProcessor({ track: e.data }).readable.getReader();
      const read = () => reader.read().then((it) => {
        if (it.done) return;
        const picture = it.value, size = picture.visibleRect, colors = picture.colorSpace;
        if (picture.format !== 'NV12') throw picture.format;
        const bytes = new Uint8Array(picture.allocationSize()), asked = new Promise((done) => { go = done; });
        return picture.copyTo(bytes).then((planes) => {
          const about = [size.width, size.height, picture.rotation || 0, colors.fullRange ? 1 : 0, colors.matrix === 'bt709' ? 1 : 0];
          planes.forEach((plane) => about.push(plane.offset, plane.stride));
          picture.close();
          postMessage(about.join(' ') + '\n' + encode(bytes));
          return asked;
        }).then(read);
      });
      read().catch(() => postMessage(''));
    };
  }
  const give = (number, picture) => webkit.messageHandlers.copies.postMessage(number + ' ' + picture);
  // gives the pictures of the stream [it] has now
  function copy(number, it) {
    let isOver = false, element = null;
    // as a JPEG of what an element shows
    const draw = () => {
      if (isOver || element) return;
      worker.terminate();
      element = play(document, it.stream);
      const canvas = document.createElement('canvas'), pen = canvas.getContext('2d');
      let isAsked = true, last = 0;
      it.next = () => { isAsked = true; };
      const look = () => {
        if (isOver) return;
        if (isAsked && element.videoWidth && element.currentTime !== last) {
          last = element.currentTime;
          isAsked = false;
          canvas.width = element.videoWidth;
          canvas.height = element.videoHeight;
          pen.drawImage(element, 0, 0);
          give(number, '\n' + canvas.toDataURL('image/jpeg', 0.9).split(',')[1]);
        }
        later(15).then(look);
      };
      look();
    };
    const track = it.stream.getVideoTracks()[0].clone();
    const worker = new Worker(URL.createObjectURL(new Blob(['(' + copier + ')(' + encode + ')'], { type: 'text/javascript' })));
    // what was on its way when this ended isn't for the app any more
    worker.onmessage = (e) => { if (isOver) return; if (e.data) give(number, e.data); else draw(); };
    worker.onerror = draw;
    it.next = () => worker.postMessage(null);
    it.stop = () => {
      isOver = true;
      worker.terminate();
      track.stop();
      if (element) { element.srcObject = null; element.remove(); }
    };
    // before Safari 18, a worker can't have a track
    try { worker.postMessage(track, [track]); } catch (e) { draw(); }
  }
  // Gives a black picture, and again each second, while the track that [it] has is turned off: WebKit copies it as if it was on.
  function darken(number, it) {
    const size = it.stream.getVideoTracks()[0].getSettings(), canvas = document.createElement('canvas');
    canvas.width = size.width || 640;
    canvas.height = size.height || 480;
    canvas.getContext('2d').fillRect(0, 0, canvas.width, canvas.height);
    const black = '\n' + canvas.toDataURL('image/jpeg', 0.5).split(',')[1];
    let isOver = false, isAsked = true;
    it.next = () => { isAsked = true; };
    it.stop = () => { isOver = true; };
    const look = () => {
      if (isOver) return;
      if (isAsked) give(number, black);
      isAsked = false;
      later(1000).then(look);
    };
    look();
  }
  // looks what there is of the video of [it] now
  function look(number, it) {
    const stream = streamOf(it.name), isOn = !!stream && stream.getVideoTracks()[0].enabled !== false;
    if (stream !== it.stream || isOn !== it.isOn) {
      it.stop();
      it.stream = stream;
      it.isOn = isOn;
      it.stop = it.next = () => {};
      if (stream) (isOn ? copy : darken)(number, it);
    }
  }
  // follows the video of [it], which can get another stream, as that of a camera does, or be turned off and on
  function follow(number, it) {
    if (all.get(number) !== it) return;
    look(number, it);
    later(200).then(() => follow(number, it));
  }
  return {
    start: (number, name) => {
      const it = { name: name, stream: null, isOn: false, next: () => {}, stop: () => {} };
      all.set(number, it);
      follow(number, it);
    },
    // looks at once at the video [name], of which nothing may be copied any more if there's nothing to see now
    check: (name) => all.forEach((it, number) => { if (it.name === name) look(number, it); }),
    next: (number) => { if (all.has(number)) all.get(number).next(); },
    stop: (number) => { if (all.has(number)) all.get(number).stop(); all.delete(number); },
  };
})();
