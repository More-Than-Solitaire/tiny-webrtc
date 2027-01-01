window.copies = window.copies || (() => {
  const later = (ms) => new Promise((done) => setTimeout(done, ms));
  function encode(bytes) {
    let text = '';
    for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192));
    return btoa(text);
  }
  const streamOf = (name) => {
    if (typeof feeds !== 'undefined') return feeds.get(name) || null;
    const video = videos.get(name);
    return video && video.isReady ? video.stream : null;
  };
  const all = new Map();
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
  function copy(number, it) {
    let isOver = false, element = null;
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
    worker.onmessage = (e) => { if (isOver) return; if (e.data) give(number, e.data); else draw(); };
    worker.onerror = draw;
    it.next = () => worker.postMessage(null);
    it.stop = () => {
      isOver = true;
      worker.terminate();
      track.stop();
      if (element) { element.srcObject = null; element.remove(); }
    };
    try { worker.postMessage(track, [track]); } catch (e) { draw(); }
  }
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
    check: (name) => all.forEach((it, number) => { if (it.name === name) look(number, it); }),
    next: (number) => { if (all.has(number)) all.get(number).next(); },
    stop: (number) => { if (all.has(number)) all.get(number).stop(); all.delete(number); },
  };
})();
