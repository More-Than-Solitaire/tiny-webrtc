package org.morethansolitaire.tinywebrtc.loopback

/**
 * A page that tries out audio, which tiny-webrtc doesn't have yet: what the web view allows is what an app could get. Each of its
 * functions returns a promise.
 *
 * - `offer(audio)`, `answer(sdp, audio)`: the SDP, with every candidate in it; `audio` is what this side does with it, such as [TONE]
 * - `mute()`: keeps what arrives from playing, if it's called before those two
 * - `accept(sdp)`: takes the other side's answer
 * - `say(text)`: sends a text in the data channel
 * - `startTone()`: puts the tone in the audio that was agreed on before
 * - `hear(ms)`: what comes out of the audio that arrives, for that long
 * - `microphone()`: opens the microphone, stops it at once, and says what it was or why it can't; nothing listens to it
 * - `blocks(url)`: the rules of the content security policy that keep the page from loading `url`
 */
object AudioPage {
    /** Plays what arrives, and sends a quiet tone the page makes, at 1% of full volume */
    const val TONE = "tone"

    /** Plays what arrives, and sends nothing until `startTone()` */
    const val LATER = "later"

    /** Only plays what arrives */
    const val LISTEN = "listen"

    /** An address for the page that nobody can own: `.invalid` is reserved, and never leads anywhere */
    const val ADDRESS = "https://tiny-webrtc.invalid/"

    /** The page's functions */
    private val SCRIPT =
        """
        let pc, channel, context, transceiver, audio;
        let playing = 'not asked', plays = true;
        const mute = () => Promise.resolve(plays = false);
        const later = (ms) => new Promise((done) => setTimeout(done, ms));
        // tries [check] until it returns something, for up to 20 s
        function until(what, check, tries) {
          const found = check();
          if (found) return Promise.resolve(found);
          if (tries === 0) return Promise.reject(new Error('Waited for ' + what));
          return later(100).then(() => until(what, check, (tries || 200) - 1));
        }
        function tone() {
          context = new (window.AudioContext || window.webkitAudioContext)();
          const oscillator = context.createOscillator();
          const quieter = context.createGain();
          const out = context.createMediaStreamDestination();
          quieter.gain.value = 0.01;
          oscillator.connect(quieter);
          quieter.connect(out);
          oscillator.start();
          return out.stream;
        }
        function connect() {
          pc = new RTCPeerConnection();
          pc.ondatachannel = (e) => { channel = e.channel; };
          pc.ontrack = (e) => {
            audio = new Audio();
            audio.srcObject = new MediaStream([e.track]);
            if (!plays) return;
            playing = 'waiting';
            audio.play().then(() => { playing = 'yes'; }, (error) => { playing = String(error); });
          };
        }
        function described() {
          return until('the candidates', () => pc.iceGatheringState === 'complete').then(() => pc.localDescription.sdp);
        }
        function addTone() {
          const stream = tone();
          pc.addTrack(stream.getAudioTracks()[0], stream);
        }
        function offer(what) {
          connect();
          channel = pc.createDataChannel('data');
          if (what === '$TONE') addTone();
          if (what === '$LATER') transceiver = pc.addTransceiver('audio', { direction: 'sendrecv' });
          if (what === '$LISTEN') transceiver = pc.addTransceiver('audio', { direction: 'recvonly' });
          return pc.createOffer().then((it) => pc.setLocalDescription(it)).then(described);
        }
        function answer(sdp, what) {
          connect();
          return pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => {
            if (what === '$TONE') addTone();
            if (what === '$LATER') { transceiver = pc.getTransceivers()[0]; transceiver.direction = 'sendrecv'; }
            return pc.createAnswer();
          }).then((it) => pc.setLocalDescription(it)).then(described);
        }
        const accept = (sdp) => pc.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => 'accepted');
        const opened = () => until('the channel', () => channel && channel.readyState === 'open').then(() => 'open');
        const say = (text) => opened().then(() => { channel.send(text); return 'sent'; });
        const startTone = () => transceiver.sender.replaceTrack(tone().getAudioTracks()[0]).then(() => context.state);
        // what has come out of the audio so far; Chrome 74 has it in the stats of the track
        function heard() {
          return pc.getStats().then((stats) => {
            const sum = { samples: 0, energy: 0, seconds: 0, concealed: 0, packets: 0 };
            stats.forEach((s) => {
              const sound = s.kind === 'audio' || s.mediaType === 'audio';
              if (s.type === 'inbound-rtp' && sound) sum.packets += s.packetsReceived || 0;
              if (!sound || !(s.type === 'inbound-rtp' || (s.type === 'track' && s.remoteSource))) return;
              sum.samples += s.totalSamplesReceived || 0;
              sum.energy += s.totalAudioEnergy || 0;
              sum.seconds += s.totalSamplesDuration || 0;
              sum.concealed += s.concealedSamples || 0;
            });
            return sum;
          });
        }
        function hear(ms) {
          const from = audio ? audio.currentTime : 0;
          return heard().then((a) => later(ms).then(heard).then((b) => {
            const seconds = b.seconds - a.seconds;
            return {
              playing: playing,
              paused: audio ? audio.paused : null,
              played: audio ? audio.currentTime - from : 0,
              packets: b.packets - a.packets,
              samples: b.samples - a.samples,
              concealed: b.concealed - a.concealed,
              // from 0 to 1, and 0.01 for the tone, as WebRTC counts the peaks; iOS counts what arrives, even if it doesn't play
              volume: seconds > 0 ? Math.sqrt(Math.max(0, b.energy - a.energy) / seconds) : 0,
              link: pc.connectionState,
              tone: context ? context.state : 'none',
              visible: document.visibilityState,
            };
          }));
        }
        function microphone() {
          if (!navigator.mediaDevices) return Promise.resolve('no mediaDevices');
          return navigator.mediaDevices.getUserMedia({ audio: true }).then((stream) => {
            const track = stream.getAudioTracks()[0];
            const was = track.readyState + (track.muted ? ', muted' : '');
            track.stop();
            return was + ', then ' + track.readyState;
          }, (e) => e.name + ': ' + e.message);
        }
        // the rules that kept the page from loading [url], by every way there is without its app's help
        function blocks(url) {
          const rules = [];
          document.addEventListener('securitypolicyviolation', (e) => rules.push(e.effectiveDirective || e.violatedDirective));
          fetch(url, { mode: 'no-cors' }).catch(() => {});
          ['img', 'script', 'iframe'].forEach((name) => {
            const element = document.createElement(name);
            element.src = url;
            document.head.appendChild(element);
          });
          return later(500).then(() => rules.sort());
        }
        """.trimIndent()

    /** The page, which has the content security policy of tiny-webrtc's own */
    fun html(): String =
        """
        |<!doctype html>
        |<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'">
        |<script>
        |$SCRIPT
        |</script>
        """.trimMargin()
}
