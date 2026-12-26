# tiny-webrtc-compat

The API of Google's WebRTC library for Android (`org.webrtc`, also known as `stream-webrtc-android`) on the WebRTC of the system's web view. An app that
only makes ordinary calls swaps the dependency and keeps its code.

```kotlin
// instead of io.getstream:stream-webrtc-android or Google's own build, never beside it
implementation("org.morethansolitaire:tiny-webrtc-compat:0.9.0")
```

An app that also uses `tiny-webrtc` itself needs both in the same version. Gradle raises an older `tiny-webrtc` to it, and fails with "Cannot find a version …
that satisfies the version constraints" if it's newer.

**It has offers and answers, ICE, data channels, stats, audio, video and the camera.** Not there yet: sharing the screen, pictures that the app makes itself, the choice of
codecs, and DTMF. The classes and methods for those are missing or throw, so an app hears of it when it's compiled or at once.

**The camera hasn't been tried on a real phone yet,** only on emulators and with made-up pictures. There, the web view opens the camera that the app names, and pictures are upright
however the device is held. Real phones have more lenses and other sensors, so try yours before you rely on it.

**Pictures and sound stay in the web view.** An app can show them, send them and count them, but not read, draw or change them: that's what would take native code, which a web view
can't run.

## How it works

Each `PeerConnectionFactory` has one web page that nobody sees, with all its connections. What an app reads, such as `signalingState()`, is what the page said
last; what it does goes to the page in order. All observers are called on one thread, which isn't the main one.

**Don't block the main thread until an observer is called,** such as with a `CountDownLatch`: a web view runs there, so nothing would ever come. With Google's
library, that works.

What tiny-webrtc's README has under [Good to know](../README.md#good-to-know) about web views on Android holds here too.

It adds some 83 KB to an app, also to one that only uses data channels: with Google's library, an app gets the other side's audio and video without ever asking for them, so what
plays them has to be in every app.

## What's different

| | |
|---|---|
| Candidates | A web view gives out the device's addresses in the network it uses, where Google's library gives those in all networks. They're the real ones, as with Google's library, and not names instead (mDNS) as in browsers. That was so in every web view tried, from Chrome 69 to 159, with the microphone open (up to 133) and without the permission for it |
| Closing | `close()` reports `CLOSED` at once, as Google's does, but what was sent before still goes out. The other side can hear of it some seconds later. Before Chrome 80, it now and then doesn't hear that the channels closed, and only its `onConnectionChange` tells. Nor do its own channels close when the other side ends the connection |
| If the other side closes a channel right after sending | Web views up to Chrome 143 sometimes never hear that it closed, though every message came. It happened with a page in Chrome on the other side, and in none of 120 tries with Google's library there. Closing a second after `bufferedAmount` is 0 makes it rare (1 of 907 tries in Chrome 124), and closing once this side has answered the last message avoided it in all of 2,701 |
| If the web view goes | Android can end it, to update it or for want of memory, and a few devices have none. Every connection of the factory then reports `FAILED`, its channels `CLOSED`, and what hasn't arrived is lost. Close them and make new ones, also with the same factory |
| A channel that closes before this side is ready | It's `CLOSED`, and what the other side sent in it may be lost. Only the log says so, as Google's API has no word for it |
| The microphone | It opens once both sides agreed that a track of it is sent, and closes when none is. The app needs the permissions `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS`. If the microphone can't be opened, the `AudioRecordErrorCallback` hears it; `setEnabled(true)` on the track tries again |
| `SurfaceViewRenderer` | It's a `FrameLayout` with a web view in it, not a `SurfaceView`, but has the methods of one that apps call. `getHolder()` tells its callbacks when the renderer is there and how large it is; asking it for the surface throws, and so does `setSecure(true)` (`FLAG_SECURE` keeps a whole window out of screenshots) |
| `onFirstFrameRendered` | Comes when the renderer's own web view shows a picture, once for each `init`. `onFrameResolutionChanged` has the size as it's seen, so the rotation is always 0 |
| When a video ends | The last picture stays until `clearImage()`, `release()` or the renderer leaves its window, as with Google's library, also if the app only stops handing on the frames |
| `VideoSink` | A renderer is best the sink of the track itself. A sink of the app's own hears of every frame with its size, but ten times a second and several at once, and there are no pixels in them: `toI420()` throws. It can hand them on to a renderer, which then shows their track |
| The camera | The app needs the permission `CAMERA`. While the app isn't on the screen, the camera is closed, as Android would take it away, and it opens again after that; the app only hears another `onFirstFrameAvailable`. `startCapture` and `stopCapture` don't wait: the `CameraEventsHandler` hears when the camera is on or closed, and why it couldn't be opened. If the system takes it, that's `onCameraDisconnected`, also if the web view goes. The next `startCapture` then brings the picture back, in renderers and sinks of the app's own track too |
| Which camera | The web view finds the one that `Camera1Enumerator` or `Camera2Enumerator` gave the app by its number. If it doesn't have that one, it's one that faces the same way |
| The size of what's sent | As with Google's library, the first pictures can be smaller, until the network is known. `adaptOutputFormat` is the most the camera gives, and cuts nothing off |
| `RtpSender.setParameters` | Returns true if the parameters fit the sender. If the web view refuses them later, that's in the log. `getParameters` has what the app set, but no codecs or header extensions |
| Ids of the other side's tracks | As with Google's library, `id()` is the one the other side gave its track only if the line is new to this side. If this side sends there already, it's another one, so find people by the ids of the streams |
| `RtpTransceiver.stop()` | Before Chrome 88, nothing goes through the line any more, but it stays there for the other side, and isn't used again |
| `AudioTrack.setVolume` | More than 1 is 1, as a web view doesn't play louder |
| `DataChannel.send` | Returns false for a message that's too large, for more than 16 MB that wait, for a text that isn't UTF-8, and before Chrome 100 for an empty message, which web views from around 2019 lose. Google's closes the channel for the first two |
| Video on a slow, busy device | In Chrome 74, and perhaps in others from around 2019, every call waits while the processor can't keep up with audio and video, also those of the app's other connections. It took up to 49 s in an emulator with a busy processor, in a plain web page too. A smaller size or fewer frames a second help |
| Many messages at once | They slow down all of the app's connections, also those of another factory, as all web views share a process. On a cheap phone, others answered after 1.1 s instead of 0.2 to 0.6 while one kept 1 MB waiting in messages of 16 KB, and after 5 s with 16 MB. Small messages are worse: some 400 a second is the most. So watch `bufferedAmount`, and join small messages |
| `setConfiguration`, `addIceCandidate` | Return true once the page has them to do. If the web view refuses them later, that's in the log, or goes to the `AddIceObserver` |
| Old `getStats(StatsObserver, …)` | Has the standard names as the new one does, and none that start with `goog` |
| Rollback | Needs Chrome 80; before, `onSetFailure` is called |

**Ignored, and logged once:**

- **Connecting:** `GATHER_CONTINUALLY` (after a change of the network, the connection needs an ICE restart); `CandidateNetworkPolicy.LOW_COST` and
  `Options.networkIgnoreMask`, so it may use a network that costs money; `TcpCandidatePolicy.DISABLED`; port ranges, intervals, limits and preferences in
  `RTCConfiguration`; `removeIceCandidates`.
- **Encryption:** `Options.disableEncryption`, `CryptoOptions.Srtp` and `RtcpMuxPolicy.NEGOTIATE`; `TLS_CERT_POLICY_INSECURE_NO_CHECK`, as the web view always
  checks; `hostname`, `tlsAlpnProtocols` and `tlsEllipticCurves` of an `IceServer`.
- **Data channels:** `DataChannel.Init.id` without `negotiated`.
- **Audio:** everything a `JavaAudioDeviceModule.Builder` has about rates, formats, sources and attributes, its callbacks for playing, and `setPreferredInputDevice`, as the web view
  records and plays as it wants to; `MediaConstraints` of an `AudioSource`, except those for echo cancellation, noise suppression and gain control.
- **Video:** which of Google's codec factories it is, as the web view chooses by itself; `minBitrateBps` and `numTemporalLayers` of an `Encoding`; `setFpsReduction` of a renderer,
  except 0.
- **The rest:** `MediaConstraints` other than `IceRestart`, `OfferToReceiveAudio` and `OfferToReceiveVideo`; `setBitrate`; field trials, traces, dumps and event logs.

`onIceConnectionReceivingChange`, `onIceCandidatesRemoved`, `onSelectedCandidatePairChanged` and `onCameraFreezed` are never called.

**Throws an `UnsupportedOperationException`,** as the app would go on without something it relies on: `IceTransportsType.NONE` and `NOHOST`, which are there to
keep addresses secret; `PLAN_B`; certificates of the app's own and `SSLCertificateVerifier`; and everything that's a pointer to native code, which a web view can't
run. That includes a `FrameEncryptor`, and so `CryptoOptions.SFrame.requireFrameEncryption`, and an `AudioDeviceModule` of the app's own. A `SamplesReadyCallback` throws too, as
the sound stays in the web view, and an app would record nothing.

For video, that's what has to do with pixels: a `VideoProcessor`, a `CapturerObserver`, `GlDrawer`, `VideoEncoderFactory` or `VideoDecoderFactory` of the app's own, a
`FrameListener`, an `EglRenderer`, and frames that the app hands to `onFrameCaptured` or to a renderer. `EglBase` works, as apps make one for the renderers, but nothing needs it.

`api/google.txt` has all public classes and methods of Google's own sources, `api/stream.txt` those of `stream-webrtc-android` 1.3.10, which still has some that
Google removed since, and `api/missing.txt` those that aren't here. CI fails if that's not so, as an app that was compiled with either has to find the same ones here.

## Google's own tests

They're in `src/androidTest`, from [a99b1de360ea](https://webrtc.googlesource.com/src/+/a99b1de360ea/sdk/android/instrumentationtests/src/org/webrtc), and run on
Android 9, 10 and 15. What's changed in them:

| Test | Change | Why |
|---|---|---|
| `PeerConnectionFactoryTest` | None | |
| `PeerConnectionEndToEndTest` | A description may take 20 s instead of 1 | The first one waits for a web view to start, which takes an emulator some seconds |
| | `testRollback` is skipped in web views from before Chrome 80, those of Android 9 and 10 if they were never updated | They can't take an offer back |
| | One candidate of each side is enough, not two | A web view gives out one address |
| | `testSurfaceIceCandidatesWhenIceTransportTypeChanged` is left out | It needs `IceTransportsType.NONE`, which throws (`CompatTest`) |
| | Frames may be smaller than what's filmed, if they have the same shape | Chrome 124 starts at half the size on an emulator |
| | It leaves out DTMF and the histograms of `Metrics` | DTMF isn't there yet; histograms are native code |
| | `testTrackRemovalAndAddition`, `testRemoteStreamUpdatedWhenTracksAddedOrRemoved` use `UNIFIED_PLAN`, and the second one sets its first offer | `PLAN_B` throws. In `UNIFIED_PLAN`, lines only keep their names in the next offer if one was set |
| | On a phone, and on the emulator of Android 9, the page makes up the camera and the microphone | Nothing real should be recorded for a test, and that emulator ends itself when its camera is used. The others use their own |
| `PeerConnectionTest` | `testCreationWithCryptoOptions` doesn't require frame encryption | That throws (`CompatTest`), as a `FrameEncryptor` is native code |
| | `testCreationWithCertificate` is left out | It needs a certificate of the app's own, which throws (`CompatTest`) |
| | `testDisposeInCertificateVerifierCallback` is left out | It needs `SSLCertificateVerifier`, which throws (`CompatTest`) |
| `RtpSenderTest`, `RtpTransceiverTest` | None | |

**Google's library passes the same tests,** with the same changes: `compare/` in this repository runs those of `PeerConnectionTest`, `PeerConnectionEndToEndTest` and
`RtpTransceiverTest` with `stream-webrtc-android` 1.3.10 too. The other two need a newer version.

**Google's sample app** calls itself: `SampleTest` there has two of AppRTC's `PeerConnectionClient` in a call with audio, video and a data channel. That class and those it needs are
compiled as they are, without a change.

**Both understand each other,** on Android 9, 10 and 15 and on a phone. `BesideGoogleTest` there connects this artifact to that library, each in an app of its own, and each makes the
offer once: texts, messages of up to 256 KB (64 KB before Chrome 80), a second channel, channels with an agreed id, an ICE restart, 3 MB sent right before closing, and the end of a
connection.

## License

Apache 2.0, and for the files with the notice of the WebRTC project authors [theirs](src/main/resources/META-INF/tiny-webrtc-compat-license.txt).
