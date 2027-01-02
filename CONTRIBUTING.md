# Contributing

Issues and pull requests are welcome. For a new feature, please open an issue first.

[ROADMAP.md](ROADMAP.md) has what's still missing.

## Layout

- `tiny-webrtc/`: the library. `commonMain` has the API, the connection (`PagePeerConnection`), its channels (`PageDataChannel`) and what runs its script (`PeerPage`); `androidMain` and
  `iosMain` only show how to run a page nobody sees (`ScriptPage`).
- `tiny-webrtc/src/commonMain/page/`: the page's scripts: `channels.js` and `peer.js` are in every page, `media.js` in those with audio or video, and `audio.js` and `video.js` in those with either. `senders.js` and `limits.js` are in those with a limit, `sound.js` or `layers.js`, and run in others once the app sets one. `codecs.js` is in those that like some codecs better, `outputs.js` and `sound.js` in those that can send the app's own sound, `clocks.js` and `tones.js` in those that can send dial tones, `layers.js` in those that send their video in several sizes, and `support.js` is alone in the one that only tells what the web view can do. `servers.js` only runs once an app changes the servers. `encryption.js` is in those that encrypt, after `covers.js`, and has
  `cryptor.js` run in a worker. `$NAME` in them is a constant of `PeerPage` or `VideoScript`. The build leaves out their comments and
  indentation (`buildSrc/`), so explain as much as you like, but on lines of their own.
- The engine, `engine/` in the library's Kotlin code: one page for many connections, whose descriptions, lines and tracks the app handles itself, as with WebRTC. Its API is public behind `@EngineApi`, and
  `tiny-webrtc-compat` runs on it, with some of what's internal too: `@JvmName` marks that. `cryptors.js` is there once an app encrypts, and has `cryptor.js` run in a worker; `covers.js` comes before it, which sees to it that the web view plays nothing by itself. On iOS, where WebKit has no rule of its own for that, `pulse.js` comes before them, and `rule.js` right below `covers.js`. `factory.js`, `tracks.js` and `cameras.js` are there once in its page, and `channels.js`, `senders.js`, `lines.js` and `connection.js` once for each
  connection. Its Kotlin code is called from Java too, so what that uses has no `suspend` or `Flow`, and default arguments only for Kotlin. Kotlin's functions for texts, such as `split` and `substringBefore`, bring some 1.5 KB
  into an app that has none of them yet, and an enum's `entries` 3.5 KB: use `indexOf`, `substring` and `values()` there, and look at `size/`. The order in which its locks may be taken is at
  `RtcEngine`.
- `tiny-webrtc-compose/`: `Video`, which shows a video in Compose; an artifact of its own, so that apps without Compose don't get it.
- `tiny-webrtc-compat/`: the API of Google's WebRTC library on this library's page, an artifact of its own for Android, in Java. It runs on the library's
  engine and uses what's internal in `tiny-webrtc`, so both always have the same version. `checkSignatures` compares it
  with Google's library, and its README has a table of what's changed in Google's tests; keep both up to date.
- `compare/`: an app that's either tiny-webrtc-compat or Google's own library, `stream-webrtc-android`. It runs the same tests of Google's with both, and connects one to
  the other, as two apps on one device. Not published, and the only place that may have a WebRTC library: it's never part of an artifact.
- `servers/`: what lets `CallServerTest` in `loopback/` use real call servers, Janus and LiveKit, next to an emulator. Chrome plays the others in the call.
  `await-calm.sh` waits until an emulator has done what takes its processor after the start, which old web views can't bear.
  `say-tests.sh` prints each test's name as it starts, so that CI's log says where a run got stuck.
  Some have LiveKit's own client, whose folder is in `LIVEKIT_CLIENT`.
  `pages.mjs` there gives `OtherVersionTest` a side in today's Chrome on this computer, as all other tests have the same web view on both sides.
  `ci.yml` shows how to run both.
- `docs/`: what's too long for the README. The examples in `sharing-the-screen.md` are also in `ShareScreen.kt` in `loopback/`, which tries them; change both.
- `loopback/`: checks with two connections in one app, for the tests in a real web view. Not published. On iOS, Swift calls them without a dispatcher, so what a
  check `launch`es runs on several threads at once: have it write into a `StateFlow`, not a list. `UpstreamTests` has the ones that come
  from [web-platform-tests](https://github.com/web-platform-tests/wpt/tree/master/webrtc), which browsers run, and from WebRTC itself. When you
  add a feature, look there for its tests; keep the name of the original, and its license is in `loopback/licenses/`. `UpstreamChannelTests` has
  those of several channels, `UpstreamNegotiatedTests` those of channels with an agreed id, `UpstreamTrickleTests` those of ICE candidates,
  `UpstreamStatsTests` those of stats and settings, `UpstreamMediaTests` those of audio and video, all of which are listed in
  `loopback/upstream/media.md`, and
  `UpstreamRenegotiationTests` those of new offers and ICE restarts. For a test that loses the network, use `Network`, which every packet goes
  through. `TurnServer` is a small TURN server for the Android tests.
- `ios-test/`: the app those tests run in on iOS.
- `published/`: a release app that gets `tiny-webrtc-compat` from Maven local, as any other app gets it from Maven Central; a build of its own. Run `publishToMavenLocal` for both
  artifacts first, then `./gradlew -p published assembleRelease`. The app logs `published: hello` if it works.
- `size/`: an app without the library, one that uses data channels only, one with audio and video, one with what few calls need too, one that encrypts, one with the engine and two with `tiny-webrtc-compat`, with and without audio and video, to measure what the library adds. Not
  published. CI fails if that's 2 KB more than `sizes.properties` says, or if one has code of a script in it that it can't use. If
  a change is worth its size, run `updateSize`, commit the file, and say in the pull request what it's for.

## Build and test

You need JDK 21 or later and the Android SDK, and Node.js 20 or later for the tests of the page's script. Everything but the iOS
tests works on Windows, Linux and macOS.

```
./gradlew spotlessApply                          # format
./gradlew :tiny-webrtc:testAndroidHostTest       # tests that don't need a web view
node --test tiny-webrtc/src/pageTest/*.test.mjs # tests of the page's script on a fake slow network
./gradlew :loopback:connectedAndroidDeviceTest   # tests in the web view of an Android emulator; for a real phone, see below
./gradlew :tiny-webrtc:compileKotlinIosArm64     # compile for iOS
./gradlew :tiny-webrtc:checkKotlinAbi            # fails if the public API changed; updateKotlinAbi accepts the change
./gradlew :tiny-webrtc:lint                      # Android lint
./gradlew :tiny-webrtc-compat:checkSignatures     # fails if a class or method of Google's is missing without a reason
./gradlew :tiny-webrtc-compat:connectedDebugAndroidTest # Google's tests and others, in an emulator
./gradlew :compare:installGoogleDebug && ./gradlew :compare:connectedCompatDebugAndroidTest # tiny-webrtc-compat connected to Google's library
./gradlew :size:checkSize                        # fails if the library got larger; updateSize accepts it
```

**On a real phone, never test with Gradle.** It gives an app all its permissions when it installs it, and a phone's camera, microphone and screen are somebody's, so no test may open or share them there, not even for a moment. Gradle's
tasks fail if a real device is connected, unless `ANDROID_SERIAL` names an emulator. For a phone, build the test apps with `-PforPhone`: they don't declare the permissions for these, so nobody can give them to them. On a real
device, `GuardedRunner` in `device-tests/`, which runs the tests of all modules, refuses every other app. A test that needs one of them gets it from `allow` or `allowTheScreen`, after `assumeEmulator()`:

```
./gradlew :loopback:assembleAndroidDeviceTest -PforPhone
adb install -t loopback/build/outputs/apk/androidTest/loopback-androidTest.apk
adb shell am instrument -w -e class org.morethansolitaire.tinywebrtc.loopback.LoopbackTest org.morethansolitaire.tinywebrtc.loopback.test/org.morethansolitaire.tinywebrtc.devices.GuardedRunner
adb uninstall org.morethansolitaire.tinywebrtc.loopback.test
```

If a job of CI fails and its report says `INSTRUMENTATION_ABORTED: System has crashed`, the emulator's Android went down, as it does on Android 10 now and
then when it runs out of memory. It isn't the fault of any test: repeat the job. With `Process crashed`, it was the app itself. `errors.log`, which is kept
with the reports, says why. If Android's log says `Killing … depends on provider com.google.android.gms/.fonts.provider.FontsProvider in dying proc`, that's no crash either:
Google Play services starts anew once, some minutes after the emulator, and Android ends every app that used its fonts, as web views do. Repeat the job.

A job on devices also fails if fewer tests passed than `.github/tests.properties` says, as Gradle calls it a success if the app ends before its first test. If tests are gone, or have a reason to be skipped there,
lower the number with them. If there are new ones, the job's log says what it could be.

On macOS, with [XcodeGen](https://github.com/yonaskolb/XcodeGen):

```
./gradlew :loopback:linkDebugFrameworkIosSimulatorArm64
cd ios-test && xcodegen generate
xcodebuild test -project LoopbackTest.xcodeproj -scheme LoopbackTests -destination "platform=iOS Simulator,name=iPhone 17" ARCHS=arm64
```

## Release

1. Set `VERSION_NAME` in `tiny-webrtc/gradle.properties`, and the version and date in `CHANGELOG.md` and `README.md`.
2. Push a tag `v<version>`. `release.yml` signs the library and uploads it to Maven Central, where it waits.
3. Check it on [central.sonatype.com](https://central.sonatype.com/publishing/deployments) and press **Publish**, or run `publish.yml` with the
   deployment id from the end of the release's log. It can also discard an upload that turns out to be wrong. A published version can never be changed or removed.

The workflows need these repository secrets: `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` (a user token from central.sonatype.com, not
your login), `SIGNING_KEY` (an ASCII-armored GPG secret key) and `SIGNING_KEY_PASSWORD`.
