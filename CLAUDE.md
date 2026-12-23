# CLAUDE.md

A Kotlin Multiplatform library (Android and iOS) that gives apps WebRTC data channels through the system's web view. `CONTRIBUTING.md` has the layout,
the commands and how to release.

- **Keep it tiny.** kotlinx-coroutines is the only dependency; a new one needs a very good reason. Never add a WebRTC library.
- **Every message counts.** Nothing may be dropped silently: queue it, refuse it (`send` returns false or throws) or close the connection with a
  `failure`.
- **What the other side or the app sends is never a script.** Anything put into one goes through `PeerPage.quote`.
- The page's script has to run in old WebViews: no syntax newer than ES2015.
- A change to the public API changes `tiny-webrtc/api/` (`updateKotlinAbi`), and needs a line in `CHANGELOG.md`.
- The unit tests play the part of the page, so test a change to its script in a real web view (`:loopback:connectedAndroidDeviceTest`).

## Comments

Every class, function, property and constant has a doc comment of about one line that says what it is or does, from the caller's side, including what
null, an empty result or an exception means, and units. Overrides and tests don't need one. Comments inside code say why it is the way it is, never
what it does. One or two lines each.
