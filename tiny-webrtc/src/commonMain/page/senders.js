// What a sender of audio or video can be told. These only need WebRTC's own objects, and channels.js for later(), so that any script for a page can have them.
// What's being set right now. From Chrome 110 to 144, the web view can crash with all its connections if a line or its connection ends before WebRTC comes to it.
var setting = window.setting || new Set();
// waits for that, but not for long, as the app may end the page soon after the last channel
whenSet = (then, end = performance.now() + 400) => {
  const left = end - performance.now();
  return setting.size && left > 0 ? Promise.race([Promise.all(setting), later(left)]).then(() => whenSet(then, end)) : then();
};
// for each sender the last of what was asked of it, which is through once that's done or has failed for good
var queues = window.queues || new WeakMap();
// Has [change] change how [sender] sends, given WebRTC's parameters, once all that was asked of it before is through: while one is being set, WebRTC refuses the next and takes the one after that. The parameters
// only count until something else about the sender changed, and then this asks for them again, up to [tries] times, but not if something is wrong with the values themselves, which is a TypeError or a RangeError.
// [inTurn] calls what it's given once no description is on its way, as that can end the line.
function tune(sender, change, tries, inTurn) {
  const run = () => new Promise((done) => {
    const all = sender.getParameters();
    change(all);
    const it = sender.setParameters(all), end = it.catch(() => {}).then(() => setting.delete(end));
    setting.add(end);
    // the next ones can't wait for good
    done(Promise.race([it, later(5000).then(() => { throw new TypeError('No answer'); })]));
  }).catch((e) => {
    if (!tries-- || /^(Type|Range)Error$/.test(e.name)) throw e;
    return later(200).then(() => inTurn(run));
  });
  const it = Promise.resolve(queues.get(sender)).then(() => inTurn(run));
  queues.set(sender, it.catch(() => {}));
  return it;
}
