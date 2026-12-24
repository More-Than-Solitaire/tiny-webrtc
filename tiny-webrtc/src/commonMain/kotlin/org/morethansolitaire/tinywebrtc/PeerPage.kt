package org.morethansolitaire.tinywebrtc

import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/** The page [PagePeerConnection] runs, and the scripts it takes */
internal object PeerPage {
    /** What the page's script calls the app: an object with `post` on Android, a message handler on iOS */
    const val BRIDGE_NAME = "TinyWebRtcBridge"

    /** What the page calls the main channel */
    const val MAIN = 0

    /** The script that sends what waits, closes the channels and then the connection, and posts `shut` */
    const val CLOSE = "shut()"

    /** The script that asks for new ICE candidates, and posts `needed` once an offer can get them */
    const val RESTART = "restartIce()"

    /**
     * The line in this library's offers that says the main channel has the lowest id that's left. Offers of others can't be relied on for that, and
     * WebRTC skips lines it doesn't know.
     */
    private const val MAIN_IS_FIRST = "a=tiny-webrtc-main-is-first"

    /**
     * What starts the line in this library's offers with the ids that both sides have to agree on, as [ids] writes them. Without it, one
     * side could send in a channel the other never opened, where WebRTC loses everything without a word.
     */
    private const val IDS = "a=tiny-webrtc-ids:"

    /** What starts the line in this library's answers that says which offer they're for, as an SDP can't */
    private const val ANSWERS = "a=tiny-webrtc-answers:"

    /**
     * How long the other side has to close a channel whose id was agreed on too, in s, before this side takes it that it never opened it;
     * longer than it takes to notice that the link is down
     */
    private const val GIVE_UP_S = 10

    /** [GIVE_UP_S] once the link was down meanwhile, counted from when it's back; old web views wait up to 60 s before they send something again */
    private const val GIVE_UP_LATE_S = 70

    /** How long after the link went down the side that made the first offer is asked for an ICE restart, in s; WebRTC may get it back before */
    private const val FIRST_ASKS_S = 2

    /** How long after the link went down the other side is asked, in s, in case the first one's offer can't get there */
    private const val OTHER_ASKS_S = 6

    /** How long until a side is asked again, in s, if its offer isn't answered or the link is still down */
    private const val REMIND_S = 15

    /**
     * Something the page posted: what happened, in which channel or step ([MAIN], which is also the first step, if it's about neither), and
     * what it's about
     */
    class Event(val type: String, val channel: Int, val value: String)

    /** What the scripts below call */
    private val SCRIPT =
        """
        function tell(type, value, key) {
          const text = type + ' ' + (key || $MAIN) + '\n' + (value === undefined ? '' : value);
          if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
        }
        let full = false;
        // Android throws when the app has no memory left for a message
        function post(type, value, key) {
          if (full) return;
          try { tell(type, value, key); } catch (e) { overflow(); }
        }
        // Fails the connection for a message the app has no room for. What comes after it, from any channel, mustn't arrive as if
        // nothing were missing, not even that a channel closed; and telling the app can take a few tries, as that needs memory too.
        function overflow() {
          full = true;
          try { tell('failed', 'The app has no memory left for a message'); full = false; } catch (e) { later(100).then(overflow); }
        }
        const fail = (e) => post('failed', e);
        // spreading all the bytes at once overflows the stack
        function encode(buffer) {
          const bytes = new Uint8Array(buffer);
          let text = '';
          for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192));
          return btoa(text);
        }
        const decode = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
        // the channels there are, by what the app calls them
        const channels = new Map();
        // what opens the app's channels that can't be made yet
        const held = new Map();
        let pc, theirs = '', offering = false, main = false, ending = false, arrived = 0, largest = 0;
        // the largest message in the other side's SDP, for web views that don't say or, like Chrome 74, don't follow it; WebRTC assumes 65536 when it isn't there, and 0 is no limit
        function described() {
          const size = /^a=max-message-size:(\d+)/m.exec(theirs);
          return size ? Number(size[1]) || Infinity : 65536;
        }
        // the event fires once the buffer falls to the threshold, so halving it each time follows a long send down to 0
        function report(it) {
          const waiting = it.c.bufferedAmount;
          it.c.bufferedAmountLowThreshold = Math.floor(waiting / 2);
          post('sent', Math.max(0, it.taken - waiting), it.key);
        }
        function use(c, key) {
          const it = { c: c, key: key, taken: 0, waiting: 0, recent: 0, count: 0, before: 0, used: false, closing: false, early: null };
          it.gone = new Promise((done) => {
            it.end = () => { if (channels.delete(key)) post('closed', '', key); done(); };
          });
          channels.set(key, it);
          c.binaryType = 'arraybuffer';
          // a web view that doesn't say how much it can send itself sends 256 KB at most, and breaks up what's longer
          c.onopen = () => {
            post('open', Math.min((pc.sctp && pc.sctp.maxMessageSize) || 262144, described()), key);
            if (key === $MAIN) release();
            // see closeChannel
            if (it.closing) finishClosing(it);
          };
          // closing the connection right after can drop the channel's close, and the other side would wait for a timeout
          c.onclose = () => { if (it.closing) later(300).then(it.end); else it.end(); };
          c.onbufferedamountlow = () => report(it);
          c.onmessage = (e) => {
            if (typeof e.data === 'string') return post('text', e.data, key);
            let text;
            try { text = encode(e.data); } catch (error) { return overflow(); }
            post('bytes', text, key);
          };
        }
        // the ids of the channels that aren't announced, and the line that tells the other side about them
        const agreed = [];
        let ids = '';
        // Opens the channels whose ids both sides agreed on, each a key, a label and options. That's before there's any description, as WebRTC
        // drops what comes for one that isn't open yet, without telling either side.
        function agree(all) {
          (all || []).forEach((it) => {
            if (it[0] === $MAIN) main = true;
            use(pc.createDataChannel(it[1], it[2]), it[0]);
            agreed.push(it[2].id);
          });
        }
        // the lowest id WebRTC has for a channel of the side that uses [id]: one has the even ones, and the other the odd ones
        function lowest(id) {
          let it = id % 2;
          while (agreed.indexOf(it) >= 0) it += 2;
          return it;
        }
        // Takes a channel the other side opened. Its main one comes first, unless the network lost it and was quicker with another; ids start
        // at the lowest there is and go up.
        function arrive(c) {
          const overtook = c.id > lowest(c.id) && theirs.indexOf('$MAIN_IS_FIRST') >= 0;
          const key = main || overtook ? --arrived : $MAIN;
          if (key === $MAIN) main = true;
          // Chrome 74 has another name for the lifetime, and 65535 for no limit
          const old = c.maxPacketLifeTime === undefined;
          const limit = (n) => (n === null || n === undefined || (old && n === 65535) ? '' : n);
          const options = [c.ordered, limit(c.maxRetransmits), limit(old ? c.maxRetransmitTime : c.maxPacketLifeTime), c.label.length];
          post('channel', options.join('\n') + '\n' + c.label + c.protocol, key);
          use(c, key);
          // Web views like Chrome 124 say that it's open a moment before WebRTC has opened it, and drop what's sent until then without an error
          const it = channels.get(key);
          it.early = [];
          const flush = () => {
            const early = it.early;
            it.early = null;
            early.forEach((message) => put(it, message.data, message.size));
          };
          reallyOpen(c.id, 50).then(flush, flush);
        }
        // Returns once WebRTC says that the channel [id] isn't connecting any more, or after [tries] if it says nothing about it. That can take a
        // few, as what it says can be 50 ms old.
        function reallyOpen(id, tries) {
          return pc.getStats().then((stats) => {
            let state;
            // the second name is Chrome 74's
            stats.forEach((s) => { if (s.type === 'data-channel' && (s.dataChannelIdentifier === id || s.datachannelid === id)) state = s.state; });
            if (state === 'connecting' || (!state && tries > 0)) return later(10).then(() => reallyOpen(id, tries - 1));
          });
        }
        // not `open`, which would replace the browser's own
        function openChannel(key, label, options) {
          const make = () => { try { use(pc.createDataChannel(label, options), key); } catch (e) { post('refused', e, key); } };
          const first = channels.get($MAIN);
          // a channel that's made between the offer and the connection can take the lowest id before the main one has its own
          if (offering && first && first.c.readyState === 'connecting') held.set(key, make); else make();
        }
        // makes the channels that waited for the main one
        function release() {
          const all = Array.from(held.values());
          held.clear();
          all.forEach((make) => make());
        }
        // the numbers the app gave to the steps that made this side's description, which want to know about it
        let current = [];
        const say = (type, value) => current.forEach((number) => post(type, value, number));
        // the username fragments whose candidates are all found; an offer that keeps them has nothing to look for
        const complete = [];
        // the id of an SDP's session, and its version, which goes up with each description a side makes
        const origin = (sdp) => (/^o=\S+ (\S+) (\S+)/m.exec(sdp) || []).slice(1);
        // tells the app this side's description, with the candidates found so far
        function describe() {
          const own = pc.localDescription;
          if (!own) return;
          const answers = own.type === 'answer' ? '$ANSWERS' + origin(theirs).join(' ') + '\r\n' : '';
          say('sdp', own.sdp + (offering ? '$MAIN_IS_FIRST\r\n' + ids : '') + answers);
          if (complete.indexOf(ufrags(own.sdp)[0]) >= 0) say('gathered');
        }
        // Takes note that the step [number] made this side's description, or that it's about the one [others] made. Steps that still look for
        // candidates of the description before it would wait forever.
        function made(number, others) {
          if (!others) say('undone');
          current = (others || []).concat(number);
          describe();
          say('described');
        }
        // Tells the app about a candidate of this side, or that there are no more if it's null. A web view may say that too with an empty
        // one, for each part of the SDP, and the app needs it once.
        function found(candidate) {
          // join leaves out what's null or undefined
          const say = (index, ufrag, mid, text) => post('candidate', [index, ufrag, mid, text].join('\n'));
          if (candidate && candidate.candidate) say(candidate.sdpMLineIndex, candidate.usernameFragment, candidate.sdpMid, candidate.candidate);
          if (candidate) return;
          // says whose candidates end, as a later description of this side has its own
          const line = (name) => (new RegExp('^a=' + name + ':(.*)$', 'm').exec(pc.localDescription.sdp) || [])[1];
          say(0, line('ice-ufrag'), line('mid'), '');
        }
        const ufrags = (sdp) => sdp.match(/^a=ice-ufrag:.*$/gm) || [];
        // those of the other side's earlier descriptions, and of offers of it that weren't taken
        const past = [];
        // the other side's candidates that came before the description they belong to, as functions that add them
        let early = [];
        // Adds a candidate of the other side, which the app calls [number], now or once there's a description it can belong to
        function addCandidate(number, candidate) {
          const added = (e) => post('added', number + '\n' + (e || ''));
          // Chrome 74 refuses the news that there are no more, and no web view needs it
          const refused = (e) => added(candidate.candidate ? e : '');
          const add = () => {
            if (!pc.remoteDescription) return early.push(add);
            const sdp = pc.remoteDescription.sdp;
            const has = (text, line) => text.split(/\r?\n/).indexOf(line) >= 0;
            // Chrome takes one of another description without a word, and never uses it. It's only in the text for a page that leaves it out.
            const ufrag = candidate.usernameFragment || (/ ufrag (\S+)/.exec(candidate.candidate) || [])[1];
            const line = 'a=ice-ufrag:' + ufrag;
            if (ufrag && !has(sdp, line)) {
              if (past.indexOf(line) < 0) return early.push(add);
              return refused('It belongs to an earlier description, or to one that was refused');
            }
            // the mid decides where it belongs, but Chrome 74 goes by the index, and by 0 if there's none
            const index = sdp.split(/^m=/m).slice(1).findIndex((part) => has(part, 'a=mid:' + candidate.sdpMid));
            if (index >= 0) candidate.sdpMLineIndex = index;
            new Promise((done) => done(pc.addIceCandidate(candidate))).then(() => added(), refused);
          };
          // one that doesn't say which description it belongs to means the one that's on its way in
          steps.then(add);
        }
        // adds the candidates that waited for the description there is now, and refuses those that wait for none
        function addEarly() {
          const all = early;
          early = [];
          all.forEach((add) => add());
        }
        function connect(configuration) {
          // web views from before 2019 only have a line for each kind of media if they're asked to, and newer ones don't know this
          if (Object.keys(wants).length > 0) configuration.sdpSemantics = 'unified-plan';
          pc = new RTCPeerConnection(configuration);
          pc.onicecandidate = (e) => { describe(); found(e.candidate); };
          pc.onicegatheringstatechange = () => {
            if (pc.iceGatheringState !== 'complete' || !pc.localDescription) return;
            complete.push(ufrags(pc.localDescription.sdp)[0]);
            describe();
          };
          onLink(linked);
          pc.ondatachannel = (e) => arrive(e.channel);
          pc.ontrack = (e) => {
            const play = players[e.track.kind];
            if (inUse(e.transceiver) && play) play(e.track);
          };
          return (description) => pc.setLocalDescription(description).then(() => made($MAIN));
        }
        function offer(configuration, label, options, line, others) {
          offering = main = true;
          ids = line || '';
          try {
            const describe = connect(configuration);
            agree(others);
            use(pc.createDataChannel(label, options), $MAIN);
            addMedia();
            pc.createOffer().then(describe).catch(fail);
          } catch (e) { fail(e); }
        }
        function answer(configuration, sdp, all) {
          theirs = sdp;
          try {
            const describe = connect(configuration);
            agree(all);
            pc.setRemoteDescription({ type: 'offer', sdp: sdp }).then(createAnswer).then(describe).catch(fail);
          } catch (e) { fail(e); }
        }
        // what this side does with each kind of media, as the direction of its line in the SDP; a kind it does nothing with isn't in here
        let wants = {};
        // the line in use for each kind, as a transceiver
        const media = {};
        // what takes the track that arrives in each of them
        const players = { audio: playAudio };
        // what each kind's line needs before it's offered or answered, if anything
        const setups = {};
        // adds a line for each kind that's wanted, always in this order, after the one of the channels
        function addMedia() {
          ['audio', 'video'].forEach((kind) => {
            if (!wants[kind]) return;
            media[kind] = pc.addTransceiver(kind, { direction: wants[kind] });
            if (setups[kind]) setups[kind](media[kind]);
          });
        }
        // Whether [line] is the one in use for its kind, which is the first there is, if that's wanted. One of an offer that was taken back is gone.
        function inUse(line) {
          const kind = line.receiver.track.kind;
          if (wants[kind] && pc.getTransceivers().indexOf(media[kind]) < 0) media[kind] = line;
          return media[kind] === line;
        }
        // answers the other side's offer, and turns down the media in it that this side doesn't want, which would arrive for nothing
        function createAnswer() {
          // web views from before 2018 have neither
          const lines = pc.getTransceivers ? pc.getTransceivers() : [];
          lines.forEach((line) => {
            if (line.stopped) return;
            const kind = line.receiver.track.kind;
            line.direction = inUse(line) ? wants[kind] : 'inactive';
            if (inUse(line) && setups[kind]) setups[kind](line);
          });
          return pc.createAnswer();
        }
        let audio, volume = 1;
        function playAudio(track) {
          audio = audio || new Audio();
          audio.srcObject = new MediaStream([track]);
          setVolume(volume);
          resume();
        }
        // plays what arrives, again if the system paused it; if it can't now, there's another try when the app is back on screen
        function resume() {
          if (audio && audio.paused) audio.play().catch(() => {});
        }
        document.addEventListener('visibilitychange', resume);
        // plays the other side's audio at [level], from 0 to 1; iOS leaves the volume to the user and forgets what it's set to, but can mute
        function setVolume(level) {
          volume = level;
          if (!audio) return;
          audio.volume = level;
          audio.muted = level === 0;
        }
        // the microphone's track while it's sent, whether the system gives it silence, which the page isn't told, and how often it was turned
        // on or off
        let microphone = null, silenced = false, turns = 0;
        const tellMicrophone = () => post('microphone', !microphone ? 'OFF' : silenced || microphone.muted ? 'SILENCED' : 'ON');
        function silence(is) {
          silenced = is;
          if (microphone) tellMicrophone();
        }
        // Whether the other side takes this side's audio or video, or may still, as it hasn't answered. The side that offers has a line for it
        // even if the other one turned that down.
        function isReceived(kind) {
          const agreed = media[kind] && media[kind].currentDirection;
          return !!media[kind] && (!agreed || agreed.indexOf('send') === 0);
        }
        // Sends the microphone, as the step [number]. If it's turned off or on again while the user is asked, that counts, and so does an answer
        // that comes meanwhile.
        function startMicrophone(number, echoCancellation) {
          const turn = ++turns;
          const line = media.audio;
          const check = () => {
            if (turn !== turns) throw 'It was turned off, or on again, meanwhile';
            if (!isReceived('audio')) throw 'The other side takes no audio';
          };
          const checked = (track) => { try { check(); } catch (e) { track.stop(); throw e; } };
          new Promise((done) => {
            check();
            done(navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: echoCancellation } }));
          }).then((stream) => {
            const track = stream.getAudioTracks()[0];
            checked(track);
            return line.sender.replaceTrack(track).then(() => {
              checked(track);
              if (microphone) microphone.stop();
              microphone = track;
              track.onmute = track.onunmute = tellMicrophone;
              // the system took it, which stop() doesn't tell
              track.onended = () => { if (microphone === track) stopMicrophone(); };
              tellMicrophone();
              post('accepted', '', number);
            });
          }).catch((e) => post('rejected', e, number));
        }
        function stopMicrophone() {
          turns++;
          if (media.audio) media.audio.sender.replaceTrack(null).catch(() => {});
          if (!microphone) return;
          microphone.stop();
          microphone = null;
          tellMicrophone();
        }
        // what's after the first offer and answer, one step after another
        let steps = Promise.resolve();
        // Runs a step, which the app calls [number]. One that fails leaves the connection as it was.
        function step(number, run) {
          steps = steps.then(run).catch((e) => post('rejected', e, number));
        }
        // whether the next offer has to restart ICE, and whether the one that waits for its answer does; null if none does
        let restart = false, asked = null;
        // this side's SDP from before the offer that waits for its answer, which web views only tell from Chrome 70 on
        let agreedOn = '';
        // Makes a new offer. One that waits for its answer goes out again as it is, as it may not have got there.
        function offerAgain(number) {
          step(number, () => {
            if (pc.signalingState === 'have-local-offer') return made(number, current);
            const restarts = restart;
            restart = false;
            agreedOn = pc.localDescription.sdp;
            return pc.createOffer({ iceRestart: restarts }).then((it) => pc.setLocalDescription(it)).then(() => {
              asked = { restarts: restarts };
              made(number);
              remind($REMIND_S);
            }, (e) => { restart = restart || restarts; throw e; });
          });
        }
        // Answers a new offer. When both sides made one, each has to know which counts without asking: that of the side that offered first.
        function answerAgain(number, sdp) {
          step(number, () => {
            const own = pc.signalingState === 'have-local-offer';
            const refusal = stale(sdp) || (own && offering && 'This side made an offer too, and that one counts');
            if (refusal) {
              forget(sdp, theirs);
              throw refusal;
            }
            const before = theirs;
            return (own ? undo(sdp) : Promise.resolve()).then(() => {
              theirs = sdp;
              return pc.setRemoteDescription({ type: 'offer', sdp: sdp });
            }).then(createAnswer).then((it) => pc.setLocalDescription(it)).then(() => {
              // new candidates are what this side wanted too
              if (ufrags(sdp)[0] !== ufrags(before)[0]) restart = false;
              made(number);
              taken(before);
            }, (e) => {
              theirs = before;
              const refuse = () => { settle(); throw e; };
              return pc.signalingState === 'have-remote-offer' ? pc.setRemoteDescription({ type: 'rollback' }).then(refuse, refuse) : refuse();
            });
          });
        }
        function accept(number, sdp) {
          step(number, () => {
            const before = theirs;
            const offered = (/^$ANSWERS(.*)$/m.exec(sdp) || [])[1];
            let refusal = stale(sdp);
            if (pc.signalingState !== 'have-local-offer') refusal = 'There is no offer it could answer';
            // it would leave the two sides with candidates that don't fit
            else if (offered && offered !== origin(pc.localDescription.sdp).join(' ')) refusal = 'It answers another offer';
            else if (asked && asked.restarts && ufrags(sdp)[0] === ufrags(before)[0]) refusal = 'It answers an earlier offer';
            if (refusal) throw refusal;
            theirs = sdp;
            return pc.setRemoteDescription({ type: 'answer', sdp: sdp }).then(() => {
              asked = null;
              post('accepted', '', number);
              taken(before);
            }, (e) => { theirs = before; throw e; });
          });
        }
        // Why [sdp] can't follow the other side's last description, or undefined if WebRTC may take it. WebRTC would take both, and lose the
        // connection.
        function stale(sdp) {
          const prints = (it) => it.match(/^a=fingerprint:.*$/gm) || [];
          const known = prints(theirs);
          const its = prints(sdp);
          if (known.length > 0 && its.length > 0 && !its.some((it) => known.indexOf(it) >= 0)) return 'It belongs to another connection';
          // some don't count their versions, so only one that went down says something
          const then = origin(theirs), now = origin(sdp);
          if (now[0] === then[0] && Number(now[1]) < Number(then[1])) return 'It was made before the last one';
        }
        // refuses the candidates of the other side's description [sdp], unless they belong to [kept] too
        function forget(sdp, kept) {
          ufrags(sdp).forEach((it) => { if (ufrags(kept).indexOf(it) < 0) past.push(it); });
          addEarly();
        }
        // goes on after the other side's description replaced [before]
        function taken(before) {
          forget(before, theirs);
          if (microphone && !isReceived('audio')) stopMicrophone();
          if (window.checkCamera) checkCamera();
          remind($REMIND_S);
          settle();
        }
        // Takes back this side's offer, as the other side's [sdp] counts. That one is tried on another connection first: once this
        // side's is gone, there's no way back from a bad one.
        function undo(sdp) {
          const trial = new RTCPeerConnection();
          return trial.setRemoteDescription({ type: 'offer', sdp: sdp }).then(() => trial.close(), (e) => { trial.close(); throw e; }).then(() => {
            if (asked.restarts) restart = true;
            asked = null;
            say('undone');
            current = [];
            return pc.setLocalDescription({ type: 'rollback' });
          }).catch((e) => {
            if (asked) throw e;
            // Web views from before 2020 can't take one back. The other side's last description answers it just as well, as nothing changes with it.
            const active = /^a=setup:active/m.test(agreedOn);
            const answer = theirs.replace(/^a=setup:actpass/gm, 'a=setup:' + (active ? 'passive' : 'active'));
            return pc.setRemoteDescription({ type: 'answer', sdp: answer });
          });
        }
        // asks the app for an offer if one is needed and can be made
        function settle() {
          if (restart && !ending && pc.signalingState === 'stable') post('needed');
        }
        function restartIce() {
          restart = true;
          settle();
        }
        // how long an ICE restart has to get a failed link back, how long it's been trying, and how long until the app is asked for an
        // offer, all in s
        let patience = 0, failed = 0, reminder = 0, watching = false;
        // The state of the link. Web views from before 2019, such as Chrome 69, only tell that of ICE, which has other names for two of them.
        function linkState() {
          return pc.connectionState || { checking: 'connecting', completed: 'connected' }[pc.iceConnectionState] || pc.iceConnectionState;
        }
        // has [follow] run whenever that changes, and nothing else
        function onLink(follow) {
          if (pc.connectionState) pc.onconnectionstatechange = follow; else pc.oniceconnectionstatechange = follow;
        }
        // follows the link
        function linked() {
          const state = linkState();
          if (state === 'connected') failed = 0;
          if (state === 'failed' && patience > 0) failed = failed || 1;
          post('link', failed && state === 'failed' ? 'disconnected' : state);
          // the side that offered first goes first, so that they needn't both
          if (lost() && !asked) remind(offering ? $FIRST_ASKS_S : $OTHER_ASKS_S);
        }
        const lost = () => linkState() === 'disconnected' || linkState() === 'failed';
        // Asks the app for an offer in [seconds], and again and again, for as long as the link is down or an offer isn't answered. Counts the
        // seconds the page runs, as the system may have paused it.
        function remind(seconds) {
          reminder = seconds;
          if (watching) return;
          watching = true;
          const tick = () => later(1000).then(() => {
            watching = !ending && (lost() || asked !== null || failed > 0);
            if (!watching) return;
            if (failed > 0 && failed++ >= patience) return post('link', 'failed');
            if ((lost() || asked) && --reminder <= 0) {
              reminder = $REMIND_S;
              if (!asked) restart = true;
              post('needed');
            }
            tick();
          });
          tick();
        }
        function send(key, data, size) {
          const it = channels.get(key);
          if (!it) return;
          it.used = true;
          if (it.early) it.early.push({ data: data, size: size }); else put(it, data, size);
        }
        function put(it, data, size) {
          if (it.c.readyState !== 'open') return;
          try { it.c.send(data); count(it, size); report(it); } catch (e) { post('refused', e, it.key); closeChannel(it.key); }
        }
        // counts a message, and those among the last 3 MB of its channel at least
        function count(it, size) {
          it.taken += size;
          it.recent += size;
          it.count++;
          if (it.recent > 3e6) { it.before = it.count; it.recent = it.count = 0; }
          largest = Math.max(largest, size);
        }
        const later = (ms) => new Promise((done) => setTimeout(done, ms));
        // how many bytes the connection has sent and received, but for media
        function traffic() {
          return pc.getStats().then((stats) => {
            const bytes = { sent: 0, received: 0 };
            stats.forEach((s) => {
              // media is never quiet, and says nothing about the channels
              const sign = { 'candidate-pair': 1, 'outbound-rtp': -1, 'inbound-rtp': -1 }[s.type] || 0;
              bytes.sent += sign * ((s.bytesSent || 0) + (s.headerBytesSent || 0));
              bytes.received += sign * ((s.bytesReceived || 0) + (s.headerBytesReceived || 0));
            });
            return bytes;
          });
        }
        // Waits until nothing more of a channel goes out. One that's closed before loses what was sent last, even with nothing buffered any
        // more: the last message in Chrome 159, and up to 2 MB before Chrome 125. [since] is what the connection had sent when the buffer
        // was empty. Says `sending` as long as something goes out, however slowly.
        function drained(it, since) {
          if (it.c.readyState !== 'open') return Promise.resolve();
          if (it.early) return later(10).then(() => drained(it));
          if (it.c.bufferedAmount > 0) {
            if (it.c.bufferedAmount !== it.waiting) post('sending');
            it.waiting = it.c.bufferedAmount;
            return later(50).then(() => drained(it));
          }
          return traffic().then((before) => later(250).then(traffic).then((after) => {
            const sent = after.sent - before.sent;
            const from = since === undefined ? before.sent : since;
            // Other channels may never be quiet, but they take turns, a message each. So what this one has left, a little over 2 MB at most, is out
            // once each of the others could have sent its largest message for every one of this. The rest is room for headers and resends.
            const others = channels.size - 1;
            const enough = others > 0 ? 3e6 * channels.size + (it.before + it.count) * largest * others : Infinity;
            // answering what the other side sends takes bytes too, but far fewer than it sends
            if (sent > 2000 + (after.received - before.received) / 5 && after.sent - from < enough) {
              post('sending');
              return drained(it, from);
            }
          }));
        }
        // closes a channel once what waits in it is out, and returns when it's gone
        function closeChannel(key) {
          if (held.delete(key)) return post('closed', '', key);
          const it = channels.get(key);
          if (!it || it.closing) return it && it.gone;
          it.closing = true;
          if (it.c.readyState !== 'connecting') {
            if (it.used) finishClosing(it); else closeOpen(it);
          } else if (!ending && (it.c.negotiated || (key === $MAIN && offering))) {
            // The other side would go on sending in a channel whose id both know, or take the next one for the main one. So this one still opens,
            // and closes then. The app needn't wait for it.
            post('closed', '', key);
          } else {
            drop(it);
          }
          return it.gone;
        }
        // closes a channel once what waits in it is out
        function finishClosing(it) {
          const done = () => closeOpen(it);
          drained(it).then(done, done);
        }
        // Closes a channel that's open. If its id was agreed on, the other side may never have opened it, and then WebRTC waits forever for
        // that side to close it too.
        function closeOpen(it) {
          it.c.close();
          if (it.c.negotiated) giveUp(it, $GIVE_UP_S);
        }
        // Ends a channel after [seconds] with a link. Without one, what was sent last may still be on its way, and old web views can take long
        // to try it again once the link is back.
        function giveUp(it, seconds) {
          later(1000).then(() => {
            if (channels.get(it.key) !== it) return;
            if (seconds > 1) giveUp(it, lost() ? $GIVE_UP_LATE_S : seconds - 1); else it.end();
          });
        }
        // closes a channel that hasn't opened, which some web views don't tell
        function drop(it) {
          it.c.close();
          it.c.onclose();
        }
        function shut() {
          const finish = () => { if (pc) pc.close(); post('shut'); };
          ending = true;
          // nobody expects to be heard or seen after closing, though what was sent before may take a while
          stopMicrophone();
          if (window.stopCamera) stopCamera();
          held.clear();
          channels.forEach((it) => { if (it.closing && it.c.readyState === 'connecting') drop(it); });
          // again, for channels that arrive meanwhile
          const next = () => (channels.size > 0 ? Promise.all(Array.from(channels.keys(), closeChannel)).then(next) : finish());
          if (pc) onLink(() => { if (linkState() === 'failed') finish(); });
          next();
        }
        // Posts how the connection is doing as the answer to [question]: both ends of the route, the round trip in seconds, bytes sent and
        // received, a line with those of each channel, and one with how loud the other side's audio is and whether it's playing; empty for what
        // isn't known. Goes past post, as running out of memory for this loses no message.
        function stats(question) {
          const known = (n) => (typeof n === 'number' ? n : '');
          pc.getStats().then((all) => {
            let transport = {}, level;
            const lines = [];
            all.forEach((s) => {
              // Chrome 74 has the level with the track
              if ((s.type === 'inbound-rtp' || (s.type === 'track' && s.remoteSource)) && s.kind === 'audio' && known(s.audioLevel) !== '') level = s.audioLevel;
              if (s.type === 'transport') transport = s;
              // one that's closed can have the id of another, and one that's open for the app can still be connecting here
              if (s.type !== 'data-channel' || s.state === 'closing' || s.state === 'closed') return;
              // Chrome 74 has another name for the id
              const id = s.dataChannelIdentifier === undefined ? s.datachannelid : s.dataChannelIdentifier;
              channels.forEach((it) => { if (it.c.id === id) lines.push([it.key, known(s.bytesSent), known(s.bytesReceived)].join(' ')); });
            });
            const pair = all.get(transport.selectedCandidatePairId) || {};
            const kind = (id) => (all.get(id) || {}).candidateType || '';
            const route = [kind(pair.localCandidateId), kind(pair.remoteCandidateId), known(pair.currentRoundTripTime)];
            // iOS says how loud it arrives, and others how loud it's played
            if (audio && !window.$BRIDGE_NAME) level = audio.paused || audio.muted ? 0 : level;
            if (audio) lines.push(['audio', known(level), !audio.paused].join(' '));
            return route.concat(known(transport.bytesSent), known(transport.bytesReceived), lines).join('\n');
          }).catch(() => '').then((text) => tell('stats', text, question));
        }
        """.trimIndent()

    /** The page for a connection with this [config] that runs [start] as soon as it loads, which is [offer] or [answer] */
    fun html(config: PeerConfig, start: String): String =
        """
        |<!doctype html>
        |<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'">
        |<script>
        |$SCRIPT
        |${if (config.video == Media.NONE) "" else VideoScript.SCRIPT}
        |$start
        |</script>
        """.trimMargin()

    /** The script that makes the main channel, the [agreed] ones, and an offer */
    fun offer(config: PeerConfig, agreed: Map<Int, ChannelConfig>): String {
        val main = "${quote(config.channel.label)}, ${options(config.channel)}"
        return start(config) + "offer(${configuration(config)}, $main, ${quote("$IDS${ids(agreed)}\r\n")}, ${channels(agreed - MAIN)})"
    }

    /** The script that opens the [agreed] channels and answers the other side's offer [sdp] */
    fun answer(config: PeerConfig, sdp: String, agreed: Map<Int, ChannelConfig>): String =
        start(config) + "answer(${configuration(config)}, ${quote(sdp)}, ${channels(agreed)})"

    /** What the page's script takes for the channels [agreed], by what the app calls them */
    private fun channels(agreed: Map<Int, ChannelConfig>): String =
        agreed.entries.joinToString(prefix = "[", postfix = "]") { (key, channel) ->
            "[$key, ${quote(channel.label)}, ${options(channel)}]"
        }

    /** The ids of the channels [agreed]: that of the main one, or `-` if it's announced, and then the others in order */
    fun ids(agreed: Map<Int, ChannelConfig>): String =
        (listOf(agreed[MAIN]?.id ?: "-") + (agreed - MAIN).values.mapNotNull { it.id }.sorted()).joinToString(" ")

    /** The [ids] of the side that made [offer], or null if it doesn't say, as it's not from this library, or from its first versions */
    fun ids(offer: String): String? = offer.lineSequence().firstOrNull { it.startsWith(IDS) }?.removePrefix(IDS)?.trim()
        // version 0.2 has no channels with an id
        ?: if (MAIN_IS_FIRST in offer) ids(emptyMap()) else null

    /** The script that makes a new offer as step [number], which posts `sdp`, `described` and `gathered`, or `undone` or `rejected` */
    fun offerAgain(number: Int): String = "offerAgain($number)"

    /** The script that answers the other side's new offer [sdp] as step [number], which posts what [offerAgain] does */
    fun answerAgain(number: Int, sdp: String): String = "answerAgain($number, ${quote(sdp)})"

    /** The script that applies the other side's answer [sdp] as step [number], which posts `accepted` or `rejected` */
    fun accept(number: Int, sdp: String): String = "accept($number, ${quote(sdp)})"

    /** The script that adds the other side's [candidate], and calls it [number] when it posts `added` */
    fun add(number: Int, candidate: IceCandidate): String {
        val init =
            listOfNotNull(
                "candidate: ${quote(candidate.candidate)}",
                candidate.sdpMid?.let { "sdpMid: ${quote(it)}" },
                candidate.sdpMLineIndex?.let { "sdpMLineIndex: $it" },
                candidate.usernameFragment?.let { "usernameFragment: ${quote(it)}" },
            )
        return "addCandidate($number, ${init.joinToString(prefix = "{ ", postfix = " }")})"
    }

    /** The script that opens the channel [key] */
    fun open(key: Int, channel: ChannelConfig): String = "openChannel($key, ${quote(channel.label)}, ${options(channel)})"

    /** The script that sends [text], [size] bytes long, in the channel [key] */
    fun send(key: Int, text: String, size: Int): String = "send($key, ${quote(text)}, $size)"

    /** The script that sends [bytes] in the channel [key] */
    fun send(key: Int, bytes: ByteArray): String = "send($key, decode(${quote(Base64.encode(bytes))}), ${bytes.size})"

    /** The script that closes the channel [key] once what waits in it is out */
    fun close(key: Int): String = "closeChannel($key)"

    /** The script that plays the other side's audio at [volume], from 0 to 1 */
    fun volume(volume: Double): String = "setVolume($volume)"

    /** The script that sends the microphone as step [number], which posts `accepted` or `rejected`, and `microphone` whenever its state changes */
    fun startMicrophone(number: Int, echoCancellation: Boolean): String = "startMicrophone($number, $echoCancellation)"

    /** The script that stops sending the microphone and lets go of it */
    const val STOP_MICROPHONE = "stopMicrophone()"

    /** The script that says whether the system gives the page silence instead of the microphone */
    fun silence(isSilenced: Boolean): String = "silence($isSilenced)"

    /** The script that posts a `stats` event as the answer to [question], a number from 1 */
    fun stats(question: Int): String = "stats($question)"

    /** The event in [text], as the page's `post` wrote it */
    fun decode(text: String): Event {
        val head = text.substringBefore('\n')
        return Event(head.substringBefore(' '), head.substringAfter(' ').toInt(), text.substringAfter('\n'))
    }

    /**
     * What the other side's channel is like, from the [value] of a `channel` event: ordered, both limits, the label's length, and
     * then the label and the protocol, which can have any character in them.
     * @throws IllegalArgumentException if there can't be such a channel
     */
    fun channel(value: String): ChannelConfig {
        val (ordered, retransmits, lifeTime, length, texts) = value.split('\n', limit = 5)
        return ChannelConfig(
            label = texts.take(length.toInt()),
            ordered = ordered.toBoolean(),
            maxRetransmits = retransmits.toIntOrNull(),
            maxPacketLifeTimeMs = lifeTime.toIntOrNull(),
            protocol = texts.drop(length.toInt()),
        )
    }

    /**
     * This side's candidate in the [value] of a `candidate` event: the index, username fragment and mid, each empty if it has none, and
     * then the candidate.
     */
    fun candidate(value: String): IceCandidate {
        val (index, ufrag, mid, candidate) = value.split('\n', limit = 4)
        return IceCandidate(candidate, mid.ifEmpty { null }, index.toIntOrNull(), ufrag.ifEmpty { null })
    }

    /** The start of a script that makes a connection, which gives a failed link the time [config] has for it, and says what media it wants */
    private fun start(config: PeerConfig): String {
        val seconds = config.restartTimeout.toDouble(DurationUnit.SECONDS)
        val patience = if (seconds > 0) "patience = ${ceil(seconds).toLong().coerceAtMost(Int.MAX_VALUE.toLong())}; " else ""
        val wants =
            listOf("audio" to config.audio, "video" to config.video).mapNotNull { (kind, media) ->
                when (media) {
                    Media.NONE -> null
                    Media.RECEIVE -> "$kind: 'recvonly'"
                    Media.SEND_AND_RECEIVE -> "$kind: 'sendrecv'"
                }
            }
        return if (wants.isEmpty()) patience else patience + wants.joinToString(prefix = "wants = { ", postfix = " }; ")
    }

    /** How the connection is doing, from the [value] of a `stats` event, with [channels] by what the page calls them */
    fun stats(value: String, channels: Map<Int, DataChannel>): ConnectionStats {
        val lines = value.split('\n')
        return ConnectionStats(
            route = route(lines[0], lines.getOrElse(1) { "" }),
            roundTripTime = lines.getOrNull(2)?.toDoubleOrNull()?.seconds,
            bytesSent = lines.getOrNull(3)?.toLongOrNull(),
            bytesReceived = lines.getOrNull(4)?.toLongOrNull(),
            channels =
            lines.drop(5).mapNotNull { line ->
                val (key, sent, received) = line.split(' ').map { it.toLongOrNull() }
                val channel = channels[key?.toInt()]
                if (channel == null || sent == null || received == null) null else channel to ChannelStats(sent, received)
            }.toMap(),
            audio =
            lines.firstOrNull { it.startsWith("audio ") }?.split(' ')?.let { (_, level, isPlaying) ->
                AudioStats(level.toDoubleOrNull() ?: 0.0, isPlaying.toBoolean())
            },
        )
    }

    /** The route between a [local] and a [remote] ICE candidate of these types, or null if there's none */
    private fun route(local: String, remote: String): Route? = when {
        local.isEmpty() || remote.isEmpty() -> null

        local == "relay" || remote == "relay" -> Route.RELAYED

        // an address that a STUN server saw, and that the device doesn't have itself
        local == "srflx" || remote == "srflx" -> Route.THROUGH_NAT

        // `prflx`, an address neither side told, is no sign of NAT: iOS has it even in a connection within one device
        else -> Route.DIRECT
    }

    /** The `RTCConfiguration` of [config] */
    private fun configuration(config: PeerConfig): String {
        val policy = if (config.iceTransportPolicy == IceTransportPolicy.RELAY) ", iceTransportPolicy: \"relay\"" else ""
        return config.iceServers.joinToString(prefix = "{ iceServers: [", postfix = "]$policy }") { server ->
            listOfNotNull(
                "urls: [${server.urls.joinToString { quote(it) }}]",
                server.username?.let { "username: ${quote(it)}" },
                server.credential?.let { "credential: ${quote(it)}" },
            ).joinToString(prefix = "{ ", postfix = " }")
        }
    }

    /** The `RTCDataChannelInit` of [channel] */
    private fun options(channel: ChannelConfig): String = listOfNotNull(
        "ordered: ${channel.ordered}",
        channel.maxRetransmits?.let { "maxRetransmits: $it" },
        channel.maxPacketLifeTimeMs?.let { "maxPacketLifeTime: $it" },
        "protocol: ${quote(channel.protocol)}",
        channel.id?.let { "negotiated: true, id: $it" },
    ).joinToString(prefix = "{ ", postfix = " }")

    /** [text] as a JavaScript string that can't end itself, its line or, with `<`, the page's script element */
    private fun quote(text: String): String = buildString(text.length + 2) {
        append('"')
        for (char in text) {
            when {
                char == '"' || char == '\\' -> append('\\').append(char)

                char < ' ' || char == '<' || char == '\u2028' || char == '\u2029' || char.isSurrogate() ->
                    append("\\u").append(char.code.toString(radix = 16).padStart(4, '0'))

                else -> append(char)
            }
        }
        append('"')
    }
}
