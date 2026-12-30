// Goes after senders.js and media.js, and before sound.js, in the pages that need it from the start. It also runs in others once the app wants a limit, and may run again
// then, so there's nothing in it but functions and `var`.
if (!window.hasLimits) {
  window.hasLimits = true;
  extras.answered.push(() => keepLimits());
}
// how many bits a second audio gets at most if the app has no lower limit
var audioBits = window.audioBits || $VOICE_KBITS * 1000;
// what changes all encodings of a video that's sent in several sizes, as layers.js has it, or nothing
var shape = window.shape;
// calls [then] once no description is on its way
var inTurn = (then) => steps.then(then);
// Has the line that sends [kind] keep to the app's limit. Without one it's the usual rate, which has to be named on iOS, as that takes no notice of one that's
// only left out.
function keepLimit(kind) {
  const line = media[kind];
  if (!line || line.stopped) return Promise.resolve();
  return tune(line.sender, (all) => {
    // it may have waited, and may not start while the connection ends
    if (ending) throw new TypeError('It is closing');
    const wanted = wants[kind].limit, most = kind === 'audio' ? Math.min(wanted || audioBits, audioBits) : wanted || (window.webkit ? $VIDEO_KBITS * 1000 : 0);
    // web views before Chrome 110 have none until there's an answer, after which this is done again
    if (shape && kind === 'video') shape(all.encodings || [], wanted);
    else (all.encodings || []).forEach((it) => { if (most) it.maxBitrate = most; else delete it.maxBitrate; });
  }, 3, inTurn);
}
// has all lines keep to the limits there are, as another line may have taken the place of one
function keepLimits() {
  Object.keys(wants).forEach((kind) => {
    if (wants[kind].limit || (shape && kind === 'video')) keepLimit(kind).catch((e) => ending || post('warn', 'limit\nThe limit for ' + kind + ' does not count: ' + e));
  });
}
// lets [kind] have at most [most] bits a second from now on, or as many as there's room for if it's null, as the step [number], or 0 for none
function limit(number, kind, most) {
  const it = wants[kind];
  // what counts again if this one is refused: the last one that wasn't, or without a step this one, which is from before the first description, and the answer has it done again
  if (!number) it.kept = most;
  else if (it.kept === undefined) it.kept = it.limit || null;
  it.limit = most;
  it.asked = number;
  inTurn(() => keepLimit(kind)).then(() => {
    if (!number) return;
    it.kept = most;
    post('accepted', '', number);
  }, (e) => {
    if (!number) return;
    if (it.asked === number) it.limit = it.kept;
    post('rejected', e, number);
  });
}
