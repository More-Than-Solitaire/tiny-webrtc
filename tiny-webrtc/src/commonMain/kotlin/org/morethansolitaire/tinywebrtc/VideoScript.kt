package org.morethansolitaire.tinywebrtc

/** What [PeerPage]'s script needs for video, which only the pages of connections with video have */
internal object VideoScript {
    /** What the page calls the video the other side sends */
    const val REMOTE = "remote"

    /** How often the page looks whether pictures come, in ms */
    private const val LOOK_MS = 500

    /** How often it has to see none in a row to say so */
    private const val MISSES = 6

    /** Goes after [PeerPage]'s script */
    val SCRIPT =
        """
        // the videos there are, by name
        const videos = new Map();
        players.video = (track) => follow('$REMOTE', track);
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
        // Tells the app about a video, and how large it is as long as pictures come. Only an element knows the size of one that has to be turned.
        function follow(name, track) {
          const stream = new MediaStream([track]);
          const element = play(document, stream);
          videos.set(name, stream);
          let before = 0, misses = $MISSES, told;
          const look = () => {
            if (videos.get(name) !== stream) return element.remove();
            pictures().then((count) => {
              misses = count === before ? misses + 1 : 0;
              before = count;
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
            Object.assign(play(page, videos.get(it.name)).style, { position: 'fixed', left: 0, top: 0, width: '100%', height: '100%', objectFit: it.fit });
          };
          put(100);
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

    /** The size in the [value] of a `video` event, which is the video's name and its width and height if pictures come, or null */
    fun size(value: String): VideoSize? {
        val size = value.substringAfter('\n').split(' ').mapNotNull { it.toIntOrNull() }
        return if (size.size == 2) VideoSize(size[0], size[1]) else null
    }
}
