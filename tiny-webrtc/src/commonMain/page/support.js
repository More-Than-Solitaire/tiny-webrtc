// Goes after peer.js in a page that only says what the web view can do
// tells the names of the codecs it can send and show video with, and send sound with, and whether it can send a video in several sizes
function tellSupport() {
  const names = (type, kind) => {
    const all = type && type.getCapabilities && type.getCapabilities(kind);
    return all ? all.codecs.map((it) => it.mimeType.replace(/^.*\//, '').toUpperCase()).join(' ') : '';
  };
  tell('support', [names(window.RTCRtpSender, 'video'), names(window.RTCRtpReceiver, 'video'), names(window.RTCRtpSender, 'audio'), !chromium || chromium >= $LAYERS_FROM].join('\n'));
}
