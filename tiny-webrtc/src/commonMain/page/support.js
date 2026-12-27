// The only script of a page that says what the web view can do. It has none of the others, as an app would have those twice then.
// tells the names of the codecs it can send and show video with, and send sound with, and whether it can send a video in several sizes
function tellSupport() {
  const names = (type, kind) => {
    const all = type && type.getCapabilities && type.getCapabilities(kind);
    return all ? all.codecs.map((it) => it.mimeType.replace(/^.*\//, '').toUpperCase()).join(' ') : '';
  };
  const chromium = Number((/Chrome\/(\d+)/.exec(navigator.userAgent) || [])[1]);
  const text = 'support $MAIN\n' + [names(window.RTCRtpSender, 'video'), names(window.RTCRtpReceiver, 'video'), names(window.RTCRtpSender, 'audio'), !chromium || chromium >= $LAYERS_FROM].join('\n');
  if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
}
