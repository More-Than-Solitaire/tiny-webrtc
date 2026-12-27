// Only on iOS, which has no way to draw a video for the app: run in the page each time an app collects a video's pictures. The page copies them, and gives the next one once
// it's asked to.
window.copies = window.copies || (() => {
  // who gets pictures, by the number the app gave: of which video, the stream that are from now, and how to ask for the next and to stop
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
    worker.onmessage = (e) => (e.data ? give(number, e.data) : draw());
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
  // follows the video of [it], which can get another stream, as that of a camera does
  function follow(number, it) {
    if (all.get(number) !== it) return;
    const video = videos.get(it.name), stream = video && video.isReady ? video.stream : null;
    if (stream !== it.stream) {
      it.stop();
      it.stream = stream;
      it.stop = it.next = () => {};
      if (stream) copy(number, it);
    }
    later(200).then(() => follow(number, it));
  }
  return {
    start: (number, name) => {
      const it = { name: name, stream: null, next: () => {}, stop: () => {} };
      all.set(number, it);
      follow(number, it);
    },
    next: (number) => { if (all.has(number)) all.get(number).next(); },
    stop: (number) => { if (all.has(number)) all.get(number).stop(); all.delete(number); },
  };
})();
