// Runs first in the engine's page on iOS, after shades.js
// Has pictures that should stay sharp, such as those of a screen, keep their size on a slow network, and rather sends fewer. That's what a track's hint says, but WebKit doesn't follow it.
// What each sender should do, by that, and those that this told to, as another choice is the app's
const sharp = new WeakMap(), kept = new WeakSet();
function keepSize(sender, tries) {
  const isSharp = sharp.get(sender);
  if (isSharp === kept.has(sender)) return;
  new Promise((done) => {
    const all = sender.getParameters(), now = all.degradationPreference;
    if (now && now !== (isSharp ? 'balanced' : 'maintain-resolution')) return;
    all.degradationPreference = isSharp ? 'maintain-resolution' : 'balanced';
    done(sender.setParameters(all));
  }).then(() => {
    if (isSharp) kept.add(sender); else kept.delete(sender);
    // the hint can be another one by now
    keepSize(sender, tries);
  }).catch(() => {
    // it refuses them while a description changes
    if (tries) setTimeout(() => keepSize(sender, tries - 1), 200);
  });
}
const givesAny = gives;
gives = (sender, track, number) => givesAny(sender, track, number).then(() => {
  sharp.set(sender, !!track && track.contentHint === 'detail');
  keepSize(sender, 25);
});
const hintAny = hintSource;
hintSource = (number, isScreen) => {
  hintAny(number, isScreen);
  const it = sources.get(number);
  // which looks at the hint again
  if (it) it.tracks.forEach((track) => track.users.forEach((give) => give(given(track))));
};
