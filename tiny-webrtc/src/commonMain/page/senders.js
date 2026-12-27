// What a sender of audio or video can be told. These only need WebRTC's own objects, and channels.js for later(), so that any script for a page can have them.
// Has [change] change how [sender] sends, given WebRTC's parameters. They only count until something else about the sender changed, and then this asks for them
// again, up to [tries] times.
function tune(sender, change, tries) {
  return new Promise((done) => {
    const all = sender.getParameters();
    change(all);
    done(sender.setParameters(all));
  }).catch((e) => {
    if (!tries) throw e;
    return later(200).then(() => tune(sender, change, tries - 1));
  });
}
