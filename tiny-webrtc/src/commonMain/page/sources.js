// What encryption.js and covers.js both need, before either of them. If a line's sources are named when it starts to receive, WebRTC only has those go through the worker, and plays any other one
// a server sends in it as it is. If they aren't, it's all of them, also once some are named.
// the mid in the part [part] of a description, or undefined
const midIn = (part) => (/^a=mid:([^\r\n]*)/m.exec(part) || [])[1];
// the other side's description [sdp] without the sources of its lines, but those of whose mid [isKnown] says that every source goes through the worker
const withoutSources = (sdp, isKnown) => sdp.split(/^m=/m).map((part, i) => (i === 0 || isKnown(midIn(part))
  // some servers only say there what stream and track it is, and a track keeps the id that it starts with
  ? part : (/^a=msid:/m.test(part) ? part : part.replace(/^a=ssrc:\d+ msid:/m, 'a=msid:')).replace(/^a=ssrc(-group)?:.*\r?\n?/gm, ''))).join('m=');
// What the connection [to] made of the other side's description, for each line for sound or pictures in which that sends: its mid, and whether a source is named. This is WebRTC's own text: a server can write one that WebRTC reads in another way than a script. What the server chose is in there as
// it was, also what a script takes for the end of a line, so it's only taken apart where WebRTC does.
function readBack(to) {
  const parts = [];
  to.remoteDescription.sdp.split('\r\n').forEach((text) => {
    if (text.indexOf('m=') === 0) parts.push({ isMedia: /^m=(audio|video) /.test(text), mid: null, sends: true, isNamed: false, isOff: /^m=\S+ 0 /.test(text) });
    const part = parts[parts.length - 1];
    if (!part) return;
    if (text.indexOf('a=mid:') === 0) part.mid = text.slice(6);
    if (text === 'a=recvonly' || text === 'a=inactive') part.sends = false;
    if (text.indexOf('a=ssrc') === 0) part.isNamed = true;
    if (text === 'a=bundle-only') part.isOff = false;
  });
  // one that ended can still name them
  return parts.filter((part) => part.isMedia && part.sends && !part.isOff);
}
// why such a description is refused, or undefined: what no honest side writes, and what a script and WebRTC take apart in different ways
function oddityOf(sdp) {
  if (/\r(?!\n)|[\u2028\u2029]/.test(sdp)) return 'It has odd line breaks';
  if (sdp.split(/^m=/m).some((part) => (part.match(/^a=mid:/gm) || []).length > 1)) return 'One of its lines has several names';
}
// the refusal of what WebRTC took, if in the line [mid] only some sources would go through the worker
const uncoveredLine = (mid) => new Error("It names the sources of the line " + mid + " in a way that would let others be played without being decrypted");
