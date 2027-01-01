window.sealMore = 'it.echo = (line, left) => postMessage(["echo", line, left]); const take = onrtctransform, goes = it.run, came = new Map();'
  + 'it.run = (line, sends, all) => goes(line, sends, { writable: all.writable, readable: all.readable.pipeThrough(new TransformStream({'
  + 'transform: (frame, to) => { came.set(line, (came.get(line) || 0) + 1); to.enqueue(frame); } })) });'
  + 'it.count = (line) => postMessage(["came", line, came.get(line) || 0]);'
  + 'onrtctransform = (e) => { take(e); postMessage(["running", e.transformer.options[0]]); };';
