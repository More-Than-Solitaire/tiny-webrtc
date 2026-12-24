package org.morethansolitaire.tinywebrtc

/** What [PeerPage]'s script needs for video, which only the pages of connections with video have */
internal object VideoScript {
    /** What the page calls the video the other side sends */
    const val REMOTE = "remote"

    /** What the page calls the video this side sends */
    const val LOCAL = "local"

    /** How often the page looks whether pictures come, in ms */
    private const val LOOK_MS = 500

    /** How often it has to see none in a row to say so */
    private const val MISSES = 6

    /** Goes after [PeerPage]'s script */
    val SCRIPT =
        """
        // the videos there are, by name
        const videos = new Map();
        players.video = (track) => follow('$REMOTE', track, pictures);
        // Leaves out H.265, for both sides. An iOS web view that sends H.264 can change to it, and in the simulator it then never sent a whole
        // picture, without which the others can't be shown. Web views from before 2020 can't leave out a codec, and don't have this one.
        setups.video = (line) => {
          const all = window.RTCRtpReceiver && RTCRtpReceiver.getCapabilities && RTCRtpReceiver.getCapabilities('video');
          if (all && line.setCodecPreferences) line.setCodecPreferences(all.codecs.filter((codec) => !/h265/i.test(codec.mimeType)));
        };
        // how many pictures of the other side there were; Chrome 74 has the same number twice
        function pictures() {
          return pc.getStats().then((stats) => {
            let count = 0;
            stats.forEach((s) => { if (s.type === 'inbound-rtp' && (s.kind || s.mediaType) === 'video') count += s.framesDecoded || 0; });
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
        // Tells the app about a video, and how large it is as long as there are more pictures, which [count] says the number of. Only an element
        // knows the size of one that has to be turned.
        function follow(name, track, count) {
          const stream = new MediaStream([track]);
          const element = play(document, stream);
          videos.set(name, stream);
          // the pages that show it go on with the new one
          shown = shown.filter((it) => !it.view.closed);
          shown.forEach((it) => { if (it.name === name) { it.element.srcObject = stream; it.element.play().catch(() => {}); } });
          let before = 0, misses = $MISSES, told;
          const look = () => {
            if (videos.get(name) !== stream) return element.remove();
            count().then((now) => {
              if (videos.get(name) !== stream) return element.remove();
              misses = now === before ? misses + 1 : 0;
              before = now;
              const size = misses < $MISSES && element.videoWidth ? element.videoWidth + ' ' + element.videoHeight : '';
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
        // stream, which no other page can.
        function show(name, fit) {
          opening.push({ view: window.open('', 'video' + opened++), name: name, fit: fit });
        }
        // goes on with the page opened first, once it has the web view the app gave it
        function fill() {
          const it = opening.shift();
          const put = (tries) => {
            const page = it.view && it.view.document;
            if (!page || !page.body) return tries > 0 && later(20).then(() => put(tries - 1));
            // without it, WebKit lays the page out as wide as a computer's screen
            const viewport = page.createElement('meta');
            viewport.name = 'viewport';
            viewport.content = 'width=device-width, initial-scale=1';
            page.head.appendChild(viewport);
            // the content security policy allows this, but no style in the text of a page
            const element = play(page, videos.get(it.name) || null);
            shown.push({ name: it.name, element: element, view: it.view });
            Object.assign(element.style, { position: 'fixed', left: 0, top: 0, width: '100%', height: '100%', objectFit: it.fit });
          };
          put(100);
        }
        // The camera's track while it's open, how the app wants it while it's on, how often it was turned on or off, which of these times is still
        // opening it, if any, and whether the app isn't on screen
        let camera = null, wanted = null, takes = 0, busy = null, away = false;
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
          const line = media.video;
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
            return line.sender.replaceTrack(track).then(() => {
              checked(track);
              busy = null;
              camera = track;
              wanted = constraints;
              // iOS does that while the app isn't on screen
              track.onmute = track.onunmute = tellCamera;
              // the system took it, which stop() doesn't tell
              track.onended = () => {
                if (camera !== track) return;
                if (!away) return stopCamera();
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
          if (media.video) media.video.sender.replaceTrack(null).catch(() => {});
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
        """.trimIndent()

    /** The script to run once a page that [show] opened has its web view, in the order they were opened */
    const val FILL = "fill()"

    /** The script that opens a page for the video [name], for which the web view asks the app for another web view; [FILL] shows it there */
    fun show(name: String, scale: VideoScale): String {
        val fit =
            when (scale) {
                VideoScale.FIT -> "contain"
                VideoScale.FILL -> "cover"
            }
        return "show('$name', '$fit')"
    }

    /**
     * The script that sends the camera [config] asks for as step [number], which posts `accepted` or `rejected`, and `camera` whenever its
     * state changes
     */
    fun startCamera(number: Int, config: CameraConfig): String {
        val facing =
            when (config.facing) {
                CameraFacing.FRONT -> "user"
                CameraFacing.BACK -> "environment"
            }
        val sizes = "width: { ideal: ${config.width} }, height: { ideal: ${config.height} }, frameRate: { ideal: ${config.frameRate} }"
        return "startCamera($number, { facingMode: '$facing', $sizes })"
    }

    /** The script that stops sending the camera and lets go of it */
    const val STOP_CAMERA = "stopCamera()"

    /** The script that closes the camera, if it's on, until [RESUME_CAMERA] */
    const val PAUSE_CAMERA = "pauseCamera()"

    /** The script that opens the camera again if it was on */
    const val RESUME_CAMERA = "resumeCamera()"

    /** The size in the [value] of a `video` event, which is the video's name and its width and height if pictures come, or null */
    fun size(value: String): VideoSize? {
        val size = value.substringAfter('\n').split(' ').mapNotNull { it.toIntOrNull() }
        return if (size.size == 2) VideoSize(size[0], size[1]) else null
    }
}
