// Goes into every page that sends dial tones, before the scripts that use it. It needs nothing else, so any page can have it.
// Both sides offer dial tones by two clocks, 48000 and 8000, and Chrome sends those of 8000 also beside Opus, whose clock is 48000. They then last a sixth of what they should, as it
// counts the one by the other. This gives the other side's description [sdp] as the web view should get to see it: with only those that go by the clock of the codec it sends with,
// which is the first one it knows, or as it was if there are none. It counts for offers and answers; leaving them out of this side's own doesn't help.
function fitTones(sdp) {
  return sdp.split(/^(?=m=)/m).map((part) => {
    const head = /^(m=audio \S+ \S+ )([\d ]+)/.exec(part);
    if (!head) return part;
    const rates = {}, events = {}, known = {}, gone = {}, all = head[2].trim().split(' ');
    part.replace(/^a=rtpmap:(\d+) ([^\/\r\n]+)\/(\d+)/gm, (line, number, codec, rate) => {
      if (/^telephone-event$/i.test(codec)) events[number] = rate;
      // these only go along with another one
      else rates[number] = /^(red|cn)$/i.test(codec) ? 0 : rate;
    });
    // the oldest codecs needn't be described, and have this clock
    const clocks = all.filter((it) => !events[it] && rates[it] !== 0).map((it) => rates[it] || '8000');
    all.forEach((it) => { known[events[it]] = true; });
    const rate = clocks.filter((clock) => known[clock])[0];
    if (!rate) return part;
    all.forEach((it) => { gone[it] = events[it] && events[it] !== rate; });
    return head[1] + all.filter((it) => !gone[it]).join(' ') + part.slice(head[0].length).replace(/^a=(?:rtpmap|fmtp|rtcp-fb):(\d+) .*\r?\n/gm, (line, number) => (gone[number] ? '' : line));
  }).join('');
}
