// What a sender of audio or video can be told. These only need WebRTC's own objects, and channels.js for later(), so that any script for a page can have them.
// What's being set right now. From Chrome 110 to 144, the web view can crash with all its connections if a line or its connection ends before WebRTC comes to it.
var setting = window.setting || new Set();
// waits for that, but not for long, as the app may end the page soon after the last channel
whenSet = (then, end = performance.now() + 400) => {
  const left = end - performance.now();
  return setting.size && left > 0 ? Promise.race([Promise.all(setting), later(left)]).then(() => whenSet(then, end)) : then();
};
// Has [change] change how [sender] sends, given WebRTC's parameters. They only count until something else about the sender changed, and then this asks for them
// again, up to [tries] times, unless [isOld] says by then that something newer counts. [inTurn] calls what it's given once no description is on its way, as that can end the line.
function tune(sender, change, tries, inTurn, isOld = () => false) {
  return new Promise((done) => {
    const all = sender.getParameters();
    change(all);
    const it = sender.setParameters(all), end = it.catch(() => {}).then(() => setting.delete(end));
    setting.add(end);
    done(it);
  }).catch((e) => {
    if (!tries) throw e;
    return later(200).then(() => inTurn(() => {
      if (isOld()) throw e;
      return tune(sender, change, tries - 1, inTurn, isOld);
    }));
  });
}
