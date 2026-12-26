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
// Puts the codecs [names] first in the lines for [kind] of the SDP [sdp], in that order, each with what repeats its lost packets. WebRTC sends with the first one
// in the other side's description that it can.
function inOrder(sdp, kind, names) {
  return sdp.split(/^(?=m=)/m).map((part) => {
    const head = part.indexOf('m=' + kind + ' ') === 0 && /^(m=\S+ \S+ \S+ )([\d ]+)/.exec(part);
    if (!head) return part;
    const all = head[2].trim().split(' '), first = [];
    const add = (number) => { if (all.indexOf(number) >= 0 && first.indexOf(number) < 0) first.push(number); };
    names.forEach((name) => part.replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)/gm, (line, number, codec) => {
      if (codec.toLowerCase() !== name.toLowerCase()) return;
      add(number);
      part.replace(new RegExp('^a=fmtp:(\\d+) apt=' + number + '(?!\\d)', 'gm'), (text, repeats) => add(repeats));
    }));
    return head[1] + first.concat(all.filter((it) => first.indexOf(it) < 0)).join(' ') + part.slice(head[0].length);
  }).join('');
}
