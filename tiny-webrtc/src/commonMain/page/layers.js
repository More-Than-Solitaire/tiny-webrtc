// Goes after limits.js and video.js in the pages of connections that send their video in several sizes, the largest first
// Before Chrome $LAYERS_FROM, web views leave the others out of an offer or, such as Chrome 74, make one with which they then send nothing at all.
const hasLayers = !chromium || chromium >= $LAYERS_FROM;
starts.video = () => {
  if (hasLayers) return { sendEncodings: wants.video.layers.map((it) => Object.assign({ rid: it.rid, scaleResolutionDownBy: it.scale }, it.limit && { maxBitrate: it.limit })) };
  post('warn', 'layers\nThe web view has Chrome ' + chromium + ', and sending video in several sizes takes $LAYERS_FROM, so only the first is sent');
  return {};
};
// Gives each of a line's [encodings] what the app wants for its size, with at most [most] bits a second together if there's a limit. The smallest get theirs first, as
// they're for those with a slow network, and those for which nothing is left aren't sent.
shape = (encodings, most) => {
  const layers = wants.video.layers;
  // the other side takes only one, or its offer names others, of which the first is the largest
  const wanted = encodings.map((it) => layers.find((layer) => layer.rid === it.rid) || (encodings.length === 1 ? layers[0] : null));
  if (encodings.length && !wanted.some((it) => it)) {
    wanted[0] = layers[0];
    post('warn', 'names\nThe other side knows the sizes of the video by other names, so only the first is sent');
  }
  let left = most || Infinity, isFirst = true;
  encodings.map((it, i) => i).filter((i) => wanted[i]).sort((a, b) => wanted[b].scale - wanted[a].scale).forEach((i) => {
    const it = encodings[i], layer = wanted[i], own = layer.limit || (most ? $VIDEO_KBITS * 1000 / layer.scale / layer.scale : Infinity), rate = Math.min(own, left);
    // WebRTC makes nothing of use with less, but the smallest has to do with what there is
    it.active = isFirst || rate >= $LAYER_KBITS * 1000;
    isFirst = false;
    if (layer.scale > 1 || it.scaleResolutionDownBy) it.scaleResolutionDownBy = layer.scale;
    if (!it.active) return;
    if (rate < Infinity) it.maxBitrate = Math.round(rate); else delete it.maxBitrate;
    if (left < Infinity) left -= rate;
  });
  encodings.forEach((it, i) => { if (!wanted[i]) it.active = false; });
};
