// Goes after all scripts for media in the pages of connections that like some codecs better than others, and on iOS in those of all that send video
// Each side sends with the first codec of the other side's description that it can. So this side decides what it sends by the order in which its web view gets
// to see them, which works in every web view, and the other side needn't know.
const prepared = prepare, instead = {};
prepare = (sdp) => Object.keys(wants).reduce((text, kind) => inOrder(text, kind, instead[kind] || wants[kind].codecs || []), prepared(sdp));
// asks the other side to send with the same, by the order in this side's own descriptions
inFavor = (kind, codecs) => {
  const names = (wants[kind].codecs || []).map((name) => (kind + '/' + name).toLowerCase()), type = (codec) => codec.mimeType.toLowerCase();
  return [].concat(...names.map((name) => codecs.filter((it) => type(it) === name)), codecs.filter((it) => names.indexOf(type(it)) < 0));
};
if (players.audio && !setups.audio) setups.audio = (line) => { if (wants.audio.codecs) prefer(line, 'audio', () => true); };
extras.offering.push(askFor);
extras.answering.push(askFor);
extras.answered.push(watchPictures);
// Chrome 69 and 74 can't be told, but take a description of their own in another order
let isAsking = false;
function askFor() {
  if (isAsking || (window.RTCRtpTransceiver && RTCRtpTransceiver.prototype.setCodecPreferences)) return;
  isAsking = true;
  ['createOffer', 'createAnswer'].forEach((name) => {
    const make = pc[name];
    pc[name] = (options) => make.call(pc, options).then((it) => (
      { type: it.type, sdp: Object.keys(wants).reduce((text, kind) => inOrder(text, kind, wants[kind].codecs || []), it.sdp) }
    ));
  });
}
// Goes on with the next codec if none of the pictures come out of the encoder. That of some devices takes them all and never says so, such as H.264 with small
// pictures on an emulator with Chrome 109. What fails with an error is WebRTC's to replace, and it does.
let isWatching = false;
function watchPictures() {
  // on iOS always, as WebKit's encoder for H.264, which it sends by itself, gives nothing of some pictures
  if (isWatching || !wants.video || !(wants.video.codecs || window.webkit) || !wants.video.sends) return;
  isWatching = true;
  // the codec, and how many pictures there were and came out, when one last did, and how many looks ago that was
  let last = {};
  let isOver = false;
  // less often once some came out, as it rarely ends after that
  const look = () => later(last.encoded ? 5000 : 1000).then(() => (ending || !sent.video || !isReceived('video') || linkState() !== 'connected' ? null : ask(pc))).then((all) => {
    if (ending) return;
    const now = { codec: '', taken: 0, encoded: 0, looks: 0 };
    if (all) all.forEach((s) => {
      // web views before Chrome 80 have no source, so nothing is ever missing there, and their encoders are all WebRTC's own
      if (s.type === 'media-source' && s.kind === 'video') now.taken += s.frames || 0;
      if (s.type !== 'outbound-rtp' || s.isRemote || (s.kind || s.mediaType) !== 'video') return;
      now.encoded += s.framesEncoded || 0;
      now.codec = ((all.get(s.codecId) || {}).mimeType || '').replace(/^.*\//, '').toUpperCase();
      // with no room for any picture, WebRTC makes none; WebKit says the same of an encoder that has room and gives nothing
      now.isPaused = s.qualityLimitationReason === 'bandwidth' && s.framesEncoded > 0 && !(window.webkit && s.targetBitrate > 0);
    });
    const isStuck = now.codec && now.codec === last.codec && now.encoded === last.encoded && !now.isPaused;
    if (!isStuck) last = now;
    else if (++last.looks >= 3 && now.taken - last.taken >= 10) {
      last = {};
      // one comes round again once all the others were tried
      isOver = skipped.indexOf(now.codec) >= 0;
      if (isOver) post('warn', 'pictures\nNo picture comes out of any of the encoders'); else skip(now.codec);
    }
  }).catch(() => {}).then(() => { if (!ending && !isOver) look(); });
  look();
}
const skipped = [];
// sends video with another codec than [codec], which the other side needn't know of, as it takes all that both agreed on
function skip(codec) {
  skipped.push(codec);
  instead.video = (wants.video.codecs || []).concat('VP8', 'VP9', 'H264', 'AV1').filter((it) => skipped.indexOf(it) < 0 && !without.test(it));
  post('warn', codec + '\nNo picture comes out of the encoder for ' + codec + ', so the next codec is used');
  const again = () => {
    steps = steps.then(() => {
      // otherwise the description that's on its way brings it
      if (ending || pc.signalingState !== 'stable') return;
      // the app would take the candidates that are still found for those of an offer
      if (pc.iceGatheringState !== 'complete') return void later(1000).then(again);
      remember();
      return pc.createOffer().then((it) => pc.setLocalDescription(it)).then(() => take(pc, 'answer', asAnswer(theirs, pc.localDescription.sdp)))
        .catch(() => pc.signalingState === 'have-local-offer' && pc.setLocalDescription({ type: 'rollback' })).catch(() => {});
    });
  };
  again();
}
// Puts the codecs [names] first in the lines for [kind] of the SDP [sdp], in that order, each with what repeats its lost packets. WebRTC sends with the first one
// in the other side's description that it can.
function inOrder(sdp, kind, names) {
  return sdp.split(/^(?=m=)/m).map((part) => {
    const head = part.indexOf('m=' + kind + ' ') === 0 && /^(m=\S+ \S+ \S+ )([\d ]+)/.exec(part);
    if (!head) return part;
    const all = head[2].trim().split(' '), others = new Set(all), first = [], repeats = {};
    const add = (number) => { if (others.delete(number)) first.push(number); };
    part.replace(/^a=fmtp:(\d+) apt=(\d+)/gm, (line, number, of) => { (repeats[of] = repeats[of] || []).push(number); });
    names.forEach((name) => part.replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)/gm, (line, number, codec) => {
      if (codec.toLowerCase() !== name.toLowerCase()) return;
      add(number);
      (repeats[number] || []).forEach(add);
      delete repeats[number];
    }));
    return head[1] + first.concat(all.filter((it) => others.has(it))).join(' ') + part.slice(head[0].length);
  }).join('');
}
