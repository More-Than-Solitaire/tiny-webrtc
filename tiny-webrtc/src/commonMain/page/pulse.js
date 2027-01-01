// Runs on iOS only, before cryptors.js: what the worker there does besides, for rule.js. It says when a line starts to go through it, and answers, so that it's known to be there.
// For lines that are about to end, it also says how many frames came in them so far.
window.sealMore = 'it.echo = (line, left) => postMessage(["echo", line, left]); const take = onrtctransform, goes = it.run, came = new Map();'
  + 'it.run = (line, sends, all) => goes(line, sends, { writable: all.writable, readable: all.readable.pipeThrough(new TransformStream({'
  + 'transform: (frame, to) => { came.set(line, (came.get(line) || 0) + 1); to.enqueue(frame); } })) });'
  + 'it.count = (line) => postMessage(["came", line, came.get(line) || 0]);'
  + 'onrtctransform = (e) => { take(e); postMessage(["running", e.transformer.options[0]]); };';
