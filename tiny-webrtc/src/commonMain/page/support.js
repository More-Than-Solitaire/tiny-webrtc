// The only script of a page that says what the web view can do. It has none of the others, as an app would have those twice then.
// tells the names of the codecs it can send and show video with, and send sound with
function tellSupport() {
  const names = (type, kind) => {
    const all = type && type.getCapabilities && type.getCapabilities(kind);
    return all ? all.codecs.map((it) => it.mimeType.replace(/^.*\//, '').toUpperCase()).join(' ') : '';
  };
  const text = 'support $MAIN\n' + [names(window.RTCRtpSender, 'video'), names(window.RTCRtpReceiver, 'video'), names(window.RTCRtpSender, 'audio')].join('\n');
  if (window.$BRIDGE_NAME) $BRIDGE_NAME.post(text); else webkit.messageHandlers.$BRIDGE_NAME.postMessage(text);
}
