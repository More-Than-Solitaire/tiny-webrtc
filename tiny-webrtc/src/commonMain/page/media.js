// Goes after peer.js and senders.js, and before audio.js and video.js, in the pages of connections with either
extras.connecting.push((configuration) => {
  // web views from before 2019 only have a line for each kind of media if they're asked to, and newer ones don't know this
  configuration.sdpSemantics = 'unified-plan';
});
extras.offering.push(addMedia);
extras.checking.push(checkIds);
extras.answering.push(takeMedia);
extras.answered.push(updateTracks);
extras.answered.push(watchEnd);
extras.answered.push(keepLimits);
extras.stats.push(sentCodecs);
extras.refused.push(keepLines);
// What this side does with each kind of media: how many lines it receives in at most, whether it can send, the codecs it likes best if any, and the most bits a
// second it sends if there's a limit. A kind it does nothing with isn't in here.
let wants = {};
// for each kind the line this side sends in, as a transceiver, and those it receives in; servers often have others for each direction
const media = {}, incoming = {};
// the track of each kind that's sent, or null
const sent = {};
// what the other side sends, for each kind: a number for the app, the line, and the id of the stream, which says whose it is
const tracks = {};
let numbered = 0;
// the lines that had a track before
const reused = new Set();
// for each kind, functions that start and end one of these tracks here
const players = {};
// what each kind's line needs before it's offered or answered, if anything
const setups = {};
// Has the line for [kind] only use the codecs that [fits], in the order the app likes them. Web views from before 2020 can't be told.
let inFavor = (kind, codecs) => codecs;
function prefer(line, kind, fits) {
  const all = window.RTCRtpReceiver && RTCRtpReceiver.getCapabilities && RTCRtpReceiver.getCapabilities(kind);
  if (all && line.setCodecPreferences) line.setCodecPreferences(inFavor(kind, all.codecs.filter((codec) => fits(codec.mimeType))));
}
// what a line of each kind is made with besides, as a function, if anything; and what changes all of a video's encodings, if it's sent in several sizes
const starts = {};
let shape = null;
// adds a line for each kind that's wanted, always in this order, after the one of the channels
function addMedia() {
  ['audio', 'video'].forEach((kind) => {
    if (!wants[kind]) return;
    media[kind] = pc.addTransceiver(kind, Object.assign({ direction: wants[kind].sends ? 'sendrecv' : 'recvonly' }, starts[kind] && starts[kind]()));
    incoming[kind] = [media[kind]];
    if (setups[kind]) setups[kind](media[kind]);
  });
}
// the lines in use before the other side's description that's being taken
let linesBefore = [];
// refuses an SDP with ids no real one has, as the app gets them
function checkIds(sdp) {
  linesBefore = [Object.assign({}, media), Object.assign({}, incoming)];
  if (/^a=(mid:|(ssrc:\d+ )?msid:)[^\r\n]{257}/m.test(sdp)) return 'The id of one of its lines or streams is too long';
}
// What the other side says about a line in its last description: what it does there, and the id of the stream it sends, or an empty one.
// WebRTC doesn't tell the first before there's an answer, nor when a line goes on with another stream.
function readLines() {
  const all = new Map();
  theirs.split(/^m=/m).slice(1).forEach((text) => {
    const get = (pattern) => (pattern.exec(text) || [])[1];
    const stream = get(/^a=(?:ssrc:\d+ )?msid:([^ \r\n]+)/m);
    all.set(get(/^a=mid:([^\r\n]*)/m), {
      does: isOff(text) ? 'inactive' : get(/^a=(sendrecv|sendonly|recvonly|inactive)/m) || 'sendrecv',
      stream: stream && stream !== '-' ? stream : '',
    });
  });
  return (line) => all.get(line.mid) || { does: 'sendrecv', stream: '' };
}
// Decides which lines are in use: for each kind those there were for as long as the other side goes on with them, and then the first ones
// that do the same. Those of an offer that was taken back are gone.
function pickLines() {
  const about = readLines();
  Object.keys(wants).forEach((kind) => {
    const lines = pc.getTransceivers().filter((it) => !it.stopped && it.receiver.track.kind === kind);
    const those = (used, what) => used.filter((it) => lines.indexOf(it) >= 0).concat(lines.filter((it) => used.indexOf(it) < 0))
      .filter((it) => about(it).does.indexOf(what) >= 0);
    const own = lines.indexOf(media[kind]) >= 0 ? media[kind] : lines[0];
    media[kind] = those([media[kind]], 'recv')[0] || own;
    incoming[kind] = those(incoming[kind] || [], 'send').slice(0, wants[kind].most);
    // the other side may want to send in it later
    if (incoming[kind].length === 0 && media[kind]) incoming[kind] = [media[kind]];
  });
}
// takes the media that's wanted in an answer, among all the [lines]
function takeMedia(lines) {
  pickLines();
  lines.forEach((line) => {
    const kind = line.receiver.track.kind;
    if (line.stopped || !wants[kind]) return;
    const receives = incoming[kind].indexOf(line) >= 0, sends = line === media[kind] && wants[kind].sends;
    if (receives || sends) line.direction = !sends ? 'recvonly' : receives ? 'sendrecv' : 'sendonly';
    if ((receives || sends) && setups[kind]) setups[kind](line);
  });
}
// goes back to the lines there were, as those of an offer that was refused after all were never agreed on
function keepLines() {
  [media, incoming].forEach((it, i) => Object.assign(it, linesBefore[i]));
  pickLines();
  moveTracks();
}
// Follows what the other side sends, once for each description. A track that goes on in a line with another stream is somebody else's by
// then, so for the app it's a new one.
function updateTracks() {
  moveTracks();
  const about = readLines();
  Object.keys(wants).forEach((kind) => {
    const before = tracks[kind] || [];
    const now = tracks[kind] = (incoming[kind] || []).filter((it) => !it.stopped && about(it).does.indexOf('send') === 0).map((line) => {
      const stream = about(line).stream;
      return before.find((it) => it.line === line && it.stream === stream) || { key: ++numbered, line: line, stream: stream };
    });
    const ended = before.filter((it) => now.indexOf(it) < 0), added = now.filter((it) => before.indexOf(it) < 0);
    if (ended.length + added.length === 0) return;
    // before anything about one of them
    post('tracks', [kind].concat(...now.map((it) => [it.key, it.line.mid, it.stream])).join('\n'));
    ended.forEach((it) => players[kind].end(it));
    added.forEach((it) => {
      players[kind].start(it, reused.has(it.line));
      reused.add(it.line);
    });
  });
}
// Tells the app when the other side closes the connection, which it learns from its channels if there are any. WebRTC only counts the link as
// failed some 16 seconds later. If the line ends that all share their way with, that one closes too, but by the end of the step the others have
// another. With the only line, all that could tell is gone. Old web views, such as Chrome 74, don't have this.
function watchEnd() {
  const ways = () => (pc.getTransceivers ? pc.getTransceivers() : []).filter((it) => !it.stopped).map((it) => it.receiver.transport)
    .concat(pc.sctp && pc.sctp.transport).filter((it) => it && it.state !== 'closed');
  ways().forEach((way) => {
    way.onstatechange = () => { if (way.state === 'closed') steps.then(() => { if (ways().length === 0 && !ending) post('link', 'closed'); }); };
  });
}
// sends [track] from now on, or nothing if it's null
function transmit(kind, track) {
  sent[kind] = track;
  return media[kind] ? media[kind].sender.replaceTrack(track) : Promise.resolve();
}
// how many bits a second audio gets at most if the app has no lower limit
let audioBits = $VOICE_KBITS * 1000;
// Has the line that sends [kind] keep to the app's limit. Without one it's the usual rate, which has to be named on iOS, as that takes no notice of one that's
// only left out.
function keepLimit(kind) {
  const line = media[kind], wanted = wants[kind].limit;
  const most = kind === 'audio' ? Math.min(wanted || audioBits, audioBits) : wanted || (window.webkit ? $VIDEO_KBITS * 1000 : 0);
  if (!line || line.stopped) return Promise.resolve();
  return tune(line.sender, (all) => {
    // web views before Chrome 110 have none until there's an answer, after which this is done again
    if (shape && kind === 'video') shape(all.encodings || [], wanted);
    else (all.encodings || []).forEach((it) => { if (most) it.maxBitrate = most; else delete it.maxBitrate; });
  }, 3);
}
// has all lines keep to the limits there are, as another line may have taken the place of one
function keepLimits() {
  Object.keys(wants).forEach((kind) => {
    if (wants[kind].limit || (shape && kind === 'video')) keepLimit(kind).catch((e) => post('warn', 'limit\nThe limit for ' + kind + ' does not count: ' + e));
  });
}
// lets [kind] have at most [most] bits a second from now on, or as many as there's room for if it's null, as the step [number], or 0 for none
function limit(number, kind, most) {
  const before = wants[kind].limit;
  wants[kind].limit = most;
  // without a step it's from before the first description, and the answer has it done again
  keepLimit(kind).then(() => number && post('accepted', '', number), (e) => {
    if (!number) return;
    if (wants[kind].limit === most) wants[kind].limit = before;
    post('rejected', e, number);
  });
}
// what this side sends each kind with, for the app's stats: `codec`, the kind and the name
function sentCodecs() {
  return ask(pc).then((all) => {
    const lines = [];
    all.forEach((s) => {
      const type = s.type === 'outbound-rtp' && !s.isRemote && s.bytesSent > 0 && (all.get(s.codecId) || {}).mimeType;
      if (type) lines.push('codec ' + type.replace('/', ' ').toUpperCase());
    });
    return lines;
  });
}
// goes on sending in the lines that are in use now
function moveTracks() {
  Object.keys(sent).forEach((kind) => pc.getTransceivers().forEach((it) => {
    if (it.receiver.track.kind !== kind || it.stopped) return;
    it.sender.replaceTrack(it === media[kind] ? sent[kind] : null).catch(() => {});
  }));
}
// Whether the other side takes this side's audio or video, or may still, as it hasn't answered. The side that offers has a line for it
// even if the other one turned that down; if it ended it, that line has no direction in web views from 2019.
function isReceived(kind) {
  const line = media[kind], agreed = line && line.currentDirection;
  return !!line && !line.stopped && (!agreed || agreed.indexOf('send') === 0);
}
