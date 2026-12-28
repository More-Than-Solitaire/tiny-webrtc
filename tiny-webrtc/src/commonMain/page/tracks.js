// The app's own tracks, after factory.js, as each can be sent in any of the page's connections. For those of the microphone, that's only open while one is sent; those of a camera
// have a source, and cameras.js has what's different for them.
// Each by the app's number: what it asks of the microphone, whether it's on, what gives it to each sender that sends it now, how often it was opened
// or closed, whether it's being opened, and the microphone's track, or null. What's in here is seen by the connections too, whose scripts have other names.
const tracks = new Map();
let mutes = false, noOutput = false, recording = false, context = null;
// the microphone was opened or closed, which hearing.js wants to know once somebody listens
let soundChanged = () => {};
// what's sent of a microphone's track, which is another one if the app changes its sound; see voice.js
let sentOf = (microphone) => microphone;
// gets ready what that takes, before the microphone is opened, unless the function it gets says that nobody waits any more
let beforeMicrophone = () => {};
// one that was to be opened is, or never will be
let afterMicrophone = () => {};
const tellFactory = (type, value, number) => bridge.post('0 ' + type + ' ' + (number || 0) + '\n' + (value === undefined ? '' : value));
function newTrack(number, asks, isOn) {
  tracks.set(number, { number: number, asks: asks, isOn: isOn, users: new Set(), turns: 0, opening: false, live: null });
}
// What a sender has while the microphone or the camera isn't open, as a line needs a track for its ids. It makes no sound, and the context plays none; or it has no picture.
function placeholder(kind) {
  if (kind === 'video') return document.createElement('canvas').captureStream(0).getVideoTracks()[0];
  if (!context) {
    context = new AudioContext();
    context.suspend().catch(() => {});
  }
  return context.createMediaStreamDestination().stream.getAudioTracks()[0];
}
// opens or closes the microphone for [it], whichever its senders need
function settle(it) {
  if (it.source) return;
  if (it.users.size === 0) return closeMicrophone(it);
  if (it.live || it.opening) return;
  const turn = ++it.turns;
  it.opening = true;
  let microphone = null;
  const isOver = () => turn !== it.turns;
  new Promise((done) => done(beforeMicrophone(isOver))).then(() => {
    if (isOver()) throw null;
    return navigator.mediaDevices.getUserMedia({ audio: it.asks });
  }).then((stream) => {
    microphone = stream.getAudioTracks()[0];
    // whatever the app did meanwhile, nothing may go on recording that it doesn't know of
    if (isOver()) return microphone.stop();
    const live = sentOf(microphone);
    it.opening = false;
    it.live = live;
    adjust(it);
    // the system took it, which stop() doesn't tell
    live.onended = () => {
      if (it.live !== live) return;
      closeMicrophone(it);
      tellFactory('lost', 'The system ended it', it.number);
    };
    it.users.forEach((give) => give(live));
    soundChanged();
    tellRecording();
  }).catch((e) => {
    // it's open, but its sound can't be sent
    if (microphone && !it.live) microphone.stop();
    if (isOver()) return;
    it.opening = false;
    tellFactory('refused', e, it.number);
  }).then(() => afterMicrophone());
}
function closeMicrophone(it) {
  it.turns++;
  it.opening = false;
  if (!it.live) return;
  it.live.stop();
  it.live = null;
  it.users.forEach((give) => give(null));
  soundChanged();
  tellRecording();
}
function tellRecording() {
  const now = Array.from(tracks.values()).some((it) => it.live && !it.source);
  if (now !== recording) tellFactory('recording', recording = now);
}
// has a video's senders get something else while it's off, where the web view needs that (shades.js), and gives it to them if it's told to
let shadeVideo = () => {};
// what a track's senders get, if there's anything
const given = (it) => it.shade || it.live;
const adjust = (it) => { if (it.live) it.live.enabled = it.isOn && (!mutes || !!it.source); };
// turns the app's track on or off; turning it on is also another try if the microphone couldn't be opened
function turnTrack(number, isOn) {
  const it = tracks.get(number);
  it.isOn = isOn;
  adjust(it);
  if (it.source) {
    shadeVideo(it, true);
    drawAgain(it.source);
  }
  if (isOn) settle(it);
}
// ends the app's track, which nothing sends any more
function endTrack(number) {
  const it = tracks.get(number);
  tracks.delete(number);
  if (it.source) return endVideo(it);
  it.users.clear();
  closeMicrophone(it);
}
function muteMicrophone(is) {
  mutes = is;
  tracks.forEach(adjust);
}
// mutes what all connections play
function mutePlaying(is) {
  noOutput = is;
  connections.forEach((it) => it.hearLines());
}
// Another page of the app is gone, such as another factory's; the library's page calls this
function playAgain() {
  if (/Chrome\/([1-8]?\d|9[01])\./.test(navigator.userAgent)) connections.forEach((it) => it.startAgain());
}
// what all connections play goes through one output
const sounding = watchOutput(() => [].concat(...Array.from(connections.values(), (it) => it.playedNow())), () => tellFactory('unplayed', NO_OUTPUT), (receiver) => {
  const its = Array.from(connections.values()).filter((it) => it.playedNow().indexOf(receiver) >= 0)[0];
  return its ? its.ask(receiver) : Promise.reject(new Error('It plays no more'));
});
// One of the app's pages is silent, as it has no output; the library's page calls this in all of them. One that's heard isn't touched.
function playSilent() {
  if (sounding.mayStart()) connections.forEach((it) => it.startAgain());
}
// Android silences the microphone, for example in the background, or doesn't any more; the library's page calls this
function silence(is) {
  if (is) tellFactory('silenced');
}
