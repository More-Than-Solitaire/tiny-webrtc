package org.morethansolitaire.tinywebrtc.loopback

/**
 * A page that tries out video, which tiny-webrtc doesn't have yet: what the web view allows is what an app could get. Pictures, cameras
 * and what arrives all have a name; what arrives is `remote0`, `remote1` and so on. Each of its functions can be called with `ask`.
 *
 * - `picture(name, turn, width, height, rate)`: a moving picture the page draws, whose corners are [CORNERS] moved on by `turn`
 * - `camera(name)`: opens the camera and says how it is, `state(name)` says that again, and `stop(name)` stops it
 * - `offer(names)`, `answer(sdp, names)`: the SDP, with its candidates in it, that sends the pictures `names`
 * - `offerLater()`, `answerLater(sdp)`, `start(name)`: the same with a video each way that's empty until `start`
 * - `accept(sdp)`: takes the other side's answer
 * - `say(number)`, `heard()`: sends a number in the data channel, and what came of those the other side sent
 * - `openView(view)`: opens a web view of its own for one video, which the app has to make
 * - `show(name, view)`: shows a picture in that view, or in this page if it's null
 * - `look(name)`: the colors of the corners of what a picture shows, and how far it got
 * - `frames()`: how many frames of video were sent and decoded
 * - `screenOf(name, width, height)`, `image(base64)`: a picture that's made of JPEGs the app gives it
 */
object VideoPage {
    /** An address for the page that nobody can own: `.invalid` is reserved, and never leads anywhere */
    const val ADDRESS = "https://tiny-webrtc.invalid/"

    /** Red, green, blue and white: the corners of a picture that isn't turned, from the top left to the bottom right */
    const val CORNERS = "rgbw"

    /** The page's functions */
    private val SCRIPT =
        """
        let pc, channel, arrived = 0;
        const streams = new Map(), videos = new Map(), views = new Map(), links = [];
        const later = (ms) => new Promise((done) => setTimeout(done, ms));
        // tries [check] until it returns something, for up to 20 s
        function until(what, check, tries) {
          const found = check();
          if (found) return Promise.resolve(found);
          if (tries === 0) return Promise.reject(new Error('Waited for ' + what));
          return later(100).then(() => until(what, check, (tries === undefined ? 200 : tries) - 1));
        }
        function canvas(width, height) {
          const it = document.createElement('canvas');
          it.width = width;
          it.height = height;
          return it;
        }
        function picture(name, turn, width, height, rate) {
          const it = canvas(width, height), draw = it.getContext('2d'), colors = ['#f00', '#0f0', '#00f', '#fff'];
          let frame = 0;
          const paint = () => {
            for (let i = 0; i < 4; i++) {
              draw.fillStyle = colors[(i + turn) % 4];
              draw.fillRect(i % 2 * width / 2, Math.floor(i / 2) * height / 2, width / 2, height / 2);
            }
            // what moves, in the middle, where no corner is looked at
            draw.fillStyle = '#000';
            draw.fillRect(width * 0.45, frame * 4 % height, width * 0.1, height * 0.1);
            frame++;
          };
          paint();
          streams.set(name, it.captureStream(rate));
          setInterval(paint, 1000 / rate);
          return 'painting';
        }
        function camera(name, constraints) {
          if (!navigator.mediaDevices) return Promise.resolve('no mediaDevices');
          return navigator.mediaDevices.getUserMedia({ video: constraints || true }).then((stream) => {
            streams.set(name, stream);
            return state(name);
          }, (e) => e.name);
        }
        const state = (name) => { const it = streams.get(name).getVideoTracks()[0]; return it.readyState + (it.muted ? ', muted' : ''); };
        const stop = (name) => { streams.get(name).getTracks().forEach((it) => it.stop()); return state(name); };
        function use(c) {
          channel = c;
          c.onmessage = (e) => {
            const now = performance.now();
            heardAll.gap = Math.max(heardAll.gap, now - heardAll.at);
            heardAll.at = now;
            if (Number(e.data) !== heardAll.count++) heardAll.missing++;
          };
        }
        const heardAll = { count: 0, missing: 0, gap: 0, at: Infinity };
        const heard = () => Object.assign({ links: links.join(), channel: channel.readyState }, heardAll);
        const say = (number) => { channel.send(String(number)); return number; };
        function connect() {
          // web views from 2018 have transceivers only if they're asked to
          pc = new RTCPeerConnection({ sdpSemantics: 'unified-plan' });
          pc.ondatachannel = (e) => use(e.channel);
          pc.onconnectionstatechange = () => links.push(pc.connectionState);
          pc.ontrack = (e) => streams.set('remote' + arrived++, new MediaStream([e.track]));
        }
        const add = (names) => names.forEach((name) => pc.addTrack(streams.get(name).getVideoTracks()[0], streams.get(name)));
        // agrees on a video each way, which either side can start to send later
        function offerLater() {
          connect();
          use(pc.createDataChannel('data'));
          pc.addTransceiver('video', { direction: 'sendrecv' });
          preferVp8();
          return pc.createOffer().then((it) => pc.setLocalDescription(it)).then(described);
        }
        function answerLater(sdp) {
          connect();
          return pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => {
            pc.getTransceivers()[0].direction = 'sendrecv';
            preferVp8();
            return pc.createAnswer();
          }).then((it) => pc.setLocalDescription(it)).then(described);
        }
        const start = (name) => pc.getTransceivers()[0].sender.replaceTrack(streams.get(name).getVideoTracks()[0]).then(() => 'started');
        // finding every candidate can take an emulator more than 20 s, and the first ones do
        function described() {
          const found = () => /a=candidate/.test(pc.localDescription.sdp);
          return until('all candidates', () => pc.iceGatheringState === 'complete', 30).catch(() => until('a candidate', found))
            .then(() => pc.localDescription.sdp);
        }
        // Makes VP8 the first choice, as the iOS simulator sometimes changes from H.264 to H.265, and then never sends a whole picture
        function preferVp8() {
          const all = window.RTCRtpReceiver && RTCRtpReceiver.getCapabilities && RTCRtpReceiver.getCapabilities('video');
          if (!all) return;
          const isVp8 = (codec) => codec.mimeType === 'video/VP8';
          const codecs = all.codecs.filter(isVp8).concat(all.codecs.filter((codec) => !isVp8(codec)));
          pc.getTransceivers().forEach((it) => { if (it.setCodecPreferences) it.setCodecPreferences(codecs); });
        }
        function offer(names) {
          connect();
          use(pc.createDataChannel('data'));
          add(names);
          preferVp8();
          return pc.createOffer().then((it) => pc.setLocalDescription(it)).then(described);
        }
        function answer(sdp, names) {
          connect();
          return pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => { add(names); preferVp8(); return pc.createAnswer(); })
            .then((it) => pc.setLocalDescription(it)).then(described);
        }
        const accept = (sdp) => pc.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => 'accepted');
        const opened = () => until('the channel', () => channel && channel.readyState === 'open').then(() => 'open');
        function openView(view) {
          const it = window.open('', view);
          if (!it) return 'refused';
          views.set(view, it);
          return until('the view', () => it.document && it.document.body).then(() => it.document.URL);
        }
        function show(name, view) {
          const page = view ? views.get(view).document : document;
          // without it, WebKit lays the page out as wide as a computer's screen
          const viewport = page.createElement('meta');
          viewport.name = 'viewport';
          viewport.content = 'width=device-width, initial-scale=1';
          page.head.appendChild(viewport);
          const it = page.createElement('video');
          it.muted = true;
          it.setAttribute('playsinline', '');
          // set one by one, which content security policies allow, unlike a style in the page's text
          Object.assign(it.style, { position: 'fixed', left: 0, top: 0, width: '100%', height: '100%', objectFit: 'fill' });
          page.body.appendChild(it);
          it.srcObject = streams.get(name);
          videos.set(name, it);
          return Promise.race([it.play().then(() => 'playing', String), later(5000).then(() => 'nothing in 5 s')]);
        }
        function look(name) {
          const it = videos.get(name), small = canvas(40, 40), draw = small.getContext('2d');
          draw.drawImage(it, 0, 0, 40, 40);
          const color = (x, y) => {
            const p = draw.getImageData(x, y, 1, 1).data, r = p[0] > 150, g = p[1] > 150, b = p[2] > 150;
            return r && g && b ? 'w' : r && !g && !b ? 'r' : g && !r && !b ? 'g' : b && !r && !g ? 'b' : r || g || b ? '?' : '-';
          };
          return {
            corners: color(8, 10) + color(32, 10) + color(8, 30) + color(32, 30),
            size: it.videoWidth + 'x' + it.videoHeight,
            time: it.currentTime,
            paused: it.paused,
            visible: it.ownerDocument.visibilityState,
          };
        }
        // how many frames have been sent or decoded; Chrome 74 also counts those of the track, which are the same ones
        function frames() {
          return pc.getStats().then((stats) => {
            const all = { sent: 0, decoded: 0 };
            stats.forEach((s) => {
              if ((s.kind || s.mediaType) !== 'video') return;
              if (s.type === 'outbound-rtp') all.sent += s.framesEncoded || 0;
              if (s.type === 'inbound-rtp') all.decoded += s.framesDecoded || 0;
            });
            return all;
          });
        }
        // A screen the app captures itself, as images one by one
        let screen;
        function screenOf(name, width, height) {
          screen = canvas(width, height);
          screen.pen = screen.getContext('2d');
          streams.set(name, screen.captureStream(30));
          return 'ready';
        }
        function image(base64) {
          const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
          return createImageBitmap(new Blob([bytes], { type: 'image/jpeg' })).then((it) => {
            screen.pen.drawImage(it, 0, 0, screen.width, screen.height);
            it.close();
            return 'drawn';
          });
        }
        """.trimIndent()

    /** The page, which has the content security policy of tiny-webrtc's own */
    fun html(): String =
        """
        |<!doctype html>
        |<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'">
        |<body>
        |<script>
        |$SCRIPT
        |</script>
        """.trimMargin()
}
