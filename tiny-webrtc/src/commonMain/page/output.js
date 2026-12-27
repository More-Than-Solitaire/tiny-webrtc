// Goes before the scripts that make an AudioContext. Without an output of the web view, one never starts, and there's no error: Chrome has some ten for all pages of an
// app, and what comes after that waits for ever.
function watchOutput(context) {
  later($OUTPUT_MS).then(() => {
    if (context.state === 'closed' || context.currentTime) return;
    post('warn', 'output\nThe web view has no sound output left for this connection, so samples and sendSound give nothing. Chrome has some ten for a whole app');
  });
}
