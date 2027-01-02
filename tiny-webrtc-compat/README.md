# tiny-webrtc-compat

The API of Google's WebRTC library for Android (`org.webrtc`, also known as `stream-webrtc-android`) on the WebRTC of the system's web view. An app that
only makes ordinary calls swaps the dependency and keeps its code.

```kotlin
// instead of io.getstream:stream-webrtc-android or Google's own build, never beside it
implementation("org.morethansolitaire:tiny-webrtc-compat:0.12.10")
```

An app that also uses `tiny-webrtc` itself needs both in the same version. Gradle raises an older `tiny-webrtc` to it, and fails with "Cannot find a version …
that satisfies the version constraints" if it's newer.

**It has offers and answers, ICE, data channels, stats, audio, video, the camera, the screen, an app's own frames, the choice of codecs, DTMF, and encryption from device to device with Stream's `FrameCryptor`,** and for apps that do more with them the
sound as samples, a changed microphone, `VideoProcessor`, the pixels of frames, and Google's renderers. What isn't there is missing, so that an app doesn't compile, or throws, if the app
would rely on it. What makes no such difference is ignored, and [the log says so once](#whats-different).

**Our tests never used a real phone's camera, microphone or screen,** only those of emulators, and made-up pictures and tones on a phone. So try these on yours before you rely on them:

- **The camera.** The web view opens the one that the app names, and its pictures are upright however the device is held. Real phones have more lenses and other sensors.
- **The camera with a `VideoProcessor` or a `CapturerObserver` of the app's own,** for which [the app films by itself](#what-takes-more-work). That was tried on Android 10 and 15, but never with a web view as old as
  Android 9's (Chrome 69), as that emulator ends when its camera is used.
- **Sharing the screen,** which was tried on Android 9, 10 and 15.
- **The microphone,** for which the tests on a phone have a tone.

**Nobody independent has reviewed [the encryption with a `FrameCryptor`](#encryption-with-framecryptor).** That it and Stream's library understand each other was tried on a phone.

## Moving an app over

1. **Swap the dependency,** and take out Google's library everywhere, also where another library brings it along: `./gradlew app:dependencies` shows that. The two can't be in one app.
   If your ProGuard rules have `-keep class org.webrtc.** { *; }`, take that out too: only Google's native code needs it, and here it keeps everything that your app doesn't use.
2. **Compile.** What doesn't exist here is named in [`api/missing.txt`](api/missing.txt), each with the reason. Most apps need nothing of it.
3. **Look for these in your code,** as they compile and then do something else or throw:

   | If your app | then |
   |---|---|
   | waits on the main thread for an observer | move the waiting elsewhere, as nothing would ever come |
   | calls `toI420()` on frames of the camera or the other side, to record, filter or analyze them | don't do it on the main thread, take null for an answer, and see [what it takes](#what-takes-more-work) |
   | has a `VideoProcessor` or a `CapturerObserver` of its own between the camera and WebRTC | see [what it takes](#what-takes-more-work), and film smaller if that's too much |
   | has a `VideoEncoderFactory` or `VideoDecoderFactory` of its own | leave it out, and choose among the web view's codecs with `setCodecPreferences` |
   | has a `FrameEncryptor` | keep Google's library: it's native code |
   | has a `FrameCryptor` | make its key provider before the first connection, and read [what's different](#encryption-with-framecryptor) |
   | uses `PLAN_B` or certificates of its own | move to `UNIFIED_PLAN`, and to certificates that WebRTC makes |
   | uses a library that was compiled with `stream-webrtc-android` | try what that does: `RtpTransceiver.setCodecPreferences` returns nothing there and an error in Google's and here, so a compiled call of it fails |
   | casts a `SurfaceViewRenderer` to `SurfaceView` | don't: here it's another kind of view |

4. **Ask for the same permissions** as before: `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `CAMERA`, and for the screen what
   [Android's guide](https://developer.android.com/media/grow/media-projection) says.
5. **Try it on the oldest Android you support.** The web view there may be from 2018, and the table below says what it can't do.
6. **Read the log once.** What's ignored is there, under `tiny-webrtc`, one line each.

The other side of a call doesn't have to change, and can go on with Google's library.

## How it works

Each `PeerConnectionFactory` has one web page that nobody sees, with all its connections. What an app reads, such as `signalingState()`, is what the page said
last; what it does goes to the page in order. All observers are called on one thread, which isn't the main one.

**Don't block the main thread until an observer is called,** such as with a `CountDownLatch`: a web view runs there, so nothing would ever come. With Google's
library, that works.

What tiny-webrtc's README has under [Good to know](../README.md#good-to-know) about web views on Android holds here too.

It adds some 109 KB to an app, also to one that only uses data channels: with Google's library, an app gets the other side's audio and video without ever asking for them, so what
plays them has to be in every app.

### What takes more work

These cost nothing, and aren't even in the app, unless it uses them. The log says each once, but for the last one. The figures for the processor and the delay are from one mid-range phone with Android 16.

| If the app | then | which takes | and adds |
|---|---|---|---|
| calls `toI420()` on a track's frames | the web view draws the track a second time, and from then on each frame has its own pixels, until nobody has read any for 5 seconds | 0.8 of a processor core for each track at 640 by 360, 0.5 at 1280 by 720; no pictures are lost by it, in Chrome 69 and 74 neither | 25 KB |
| has an `EglRenderer`, a `SurfaceEglRenderer` or a `VideoFileRenderer` | they read those pixels | the same, and what they do with them | 35 KB for an `EglRenderer` |
| calls `SurfaceViewRenderer.addFrameListener` | the same, until the listener has its picture | the same for that long | 41 KB |
| has a `VideoProcessor`, or a `CapturerObserver` of its own, for a camera | Google's own capturer films, in the app's process, and what the app sends of it goes into the web view as JPEG | so long for each picture that 30 a second are the most at 720 by 1280, and 12 at 1080 by 2400, so ask for a smaller one | 47 KB |
| has an `AudioRecordDataCallback` of Stream's version | the microphone's sound goes from the web view to the app and back | 110 ms of delay; by its design it's never below 60 or above 200 | 8 KB |
| has a [`FrameCryptor`](#encryption-with-framecryptor) | the web view encrypts and decrypts each frame in a thread of its own | some processor time, which wasn't measured, and 30 bytes more for each frame | 35 KB |
| has an `AudioTrackSink` or a `SamplesReadyCallback` | the web view hands out the sound | a tenth of a core for each, and one of the some ten sound outputs that all web views of an app have | 7 KB |

## What's different

| | |
|---|---|
| Candidates | A web view gives out the device's addresses in the network it uses, where Google's library gives those in all networks. They're the real ones, as with Google's library, and not names instead (mDNS) as in browsers. That was so in every web view tried, from Chrome 69 to 159, with the microphone open (up to 133) and without the permission for it |
| Closing | `close()` reports `CLOSED` at once, as Google's does, but what was sent before still goes out. The other side can hear of it some seconds later. Before Chrome 80, it now and then doesn't hear that the channels closed, and only its `onConnectionChange` tells. Nor do its own channels close when the other side ends the connection |
| If a channel closes right after sending | Between Chrome 146 or later on the side that closes and a WebRTC from before Chrome 144 on the other, such as Google's library 1.3.10, neither may ever hear that it's closed if a packet gets lost, though every message came. So if your app closes it, the page waits until nothing has gone out for 3 seconds. If the other side does, web views up to Chrome 143 sometimes never hear of it. It happened with a page in Chrome on the other side, and in none of 120 tries with Google's library there. Closing a second after `bufferedAmount` is 0 makes it rare (1 of 907 tries in Chrome 124), and closing once this side has answered the last message avoided it in all of 2,701 |
| If the web view goes | Android can end it, to update it or for want of memory, and a few devices have none. Every connection of the factory then reports `FAILED`, its channels `CLOSED`, and what hasn't arrived is lost. Close them and make new ones, also with the same factory |
| A channel that closes before this side is ready | It's `CLOSED`, and what the other side sent in it may be lost. Only the log says so, as Google's API has no word for it |
| The microphone | It opens once both sides agreed that a track of it is sent, and closes when none is. The app needs the permissions `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS`. If the microphone can't be opened, the `AudioRecordErrorCallback` hears it; `setEnabled(true)` on the track tries again |
| `SurfaceViewRenderer` | It's a `FrameLayout` with a web view in it, not a `SurfaceView`, but has the methods of one that apps call. `getHolder()` tells its callbacks when the renderer is there and how large it is; asking it for the surface throws, and so does `setSecure(true)` (`FLAG_SECURE` keeps a whole window out of screenshots) |
| `onFirstFrameRendered` | Comes when the renderer's own web view shows a picture, once for each `init`. `onFrameResolutionChanged` has the size as it's seen, so the rotation is always 0 |
| When a video ends | The last picture stays until `clearImage()`, `release()` or the renderer leaves its window, as with Google's library, also if the app only stops handing on the frames |
| Turning a video off | `setEnabled(false)` on the video track sends black. After `setTrack(null)`, `removeTrack` or once the capturer stopped, nothing more is sent, so the other side keeps the last picture until its app takes it away, as with Google's library |
| `VideoSink` | A renderer is best the sink of the track itself. A sink of the app's own hears of every frame with its size, but ten times a second and several at once. It can hand them on to a renderer, which then shows their track. Frames that the app sends itself come to the sinks of their track at once, and always have their pixels |
| The pixels of a frame, `toI420()` | The first call for a track waits for the web view to draw its next picture, 2 seconds at most, and gives null if there's none by then, such as in the background. On the main thread, the first ones give null at once, as the web view needs that thread to draw. After that, each frame comes by itself, with its own pixels. Below 720p, strong colors are a little different, as a display shows them: a pure green has some red in it. When the pictures change their size, there are none for some 0.2 seconds, and a few can be cut off. On the emulator of Android 15, 3 of some 400 were black then; there were none on a phone with Android 16 or the emulators of Android 9 and 10 |
| `EglRenderer`, `SurfaceEglRenderer`, `VideoFileRenderer` and views of the app's own with one | They work, with the pixels of each frame, so what's said of those holds for them. A `SurfaceViewRenderer` only shows what the web view has, which is far less work. A frame without pixels is left out, and the picture before it stays |
| `SurfaceViewRenderer.addFrameListener` | The web view draws the track a second time until the listener has its picture, so that isn't the one that was shown when it was added, but a moment later |
| Frames of the app's own | `onFrameCaptured` takes every buffer of Google's library, and what's drawn on the texture of a `SurfaceTextureHelper`. Each goes to the web view as a JPEG, 30 a second at most. A mid-range phone sent 30 a second at 720 by 1280, and 12 at 1080 by 2400; those in between are left out, never the last one. So a slide or a screen that stands still arrives, and is sent again for whoever comes later |
| The screen | `ScreenCapturerAndroid` is Google's own class. Its frames go the same way |
| One `VideoSource` | Has either a camera of this library or the app's own frames, and `onFrameCaptured` throws while a camera is on |
| Frames after `onCapturerStopped` | They aren't sent until `onCapturerStarted(true)`, as a late one would show a screen again; the log says so once. Google's library sends them. An app that never calls either can send at any time |
| Codecs | Which of Google's codec factories an app has makes no difference, as the web view chooses by itself; the log doesn't say so. `getRtpSenderCapabilities` and `getRtpReceiverCapabilities` ask the web view. On the main thread and in observers, which can't wait for it, they have only VP8, VP9 and Opus until it has answered, some moments after the app made its first source or connection. Payload types are 0 there. `setCodecPreferences` needs Chrome 76, and returns an error before |
| `DtmfSender` | `canInsertDtmf` is true once both sides agreed that this one sends. **Never in a connection that encrypts [with a `FrameCryptor`](#encryption-with-framecryptor)**, where `insertDtmf` returns false. A tone lasts as long as asked: beside Opus, Google's library cuts it to a sixth, so that 100 ms are some 17. While the track is turned off, tones go out here, and not with Google's library. **After `setTrack(null)`**, the first tones once there's a track again can be cut short or lost if it was a second or longer, as the web view sent no sound meanwhile; Google's library has that too, also after a track was turned off |
| The camera | The app needs the permission `CAMERA`. While the app isn't on the screen, the camera is closed, as Android would take it away, and it opens again after that; the app only hears another `onFirstFrameAvailable`. `startCapture` and `stopCapture` don't wait: the `CameraEventsHandler` hears when the camera is on or closed, and why it couldn't be opened. If the system takes it, that's `onCameraDisconnected`, also if the web view goes. The next `startCapture` then brings the picture back, in renderers and sinks of the app's own track too |
| The camera with a `VideoProcessor` or a `CapturerObserver` of the app's own | It behaves as with Google's library, as it's Google's capturer: `stopCapture` waits until a camera that's just being opened is open, `onCameraFreezed` comes if no pictures do, and when the app leaves the screen, it's Android that takes the camera away. `adaptOutputFormat` also cuts these pictures. If the processor is set while the web view films, that closes the camera first, and the app hears `onCameraClosed`, `onCameraOpening` and `onFirstFrameAvailable` once more; nothing is sent in between, and never a picture that the processor hasn't seen |
| Which camera | The web view finds the one that `Camera1Enumerator` or `Camera2Enumerator` gave the app by its number. If it doesn't have that one, it's one that faces the same way |
| The size of what's sent | As with Google's library, the first pictures can be smaller, until the network is known. For a camera, `adaptOutputFormat` is the most it gives, and cuts nothing off; the app's own frames are cut and scaled as with Google's library |
| `RtpSender.setParameters` | Returns true if the parameters fit the sender. If the web view refuses them later, that's in the log. `getParameters` has what the app set, and the codecs and header extensions of the last answer. `numTemporalLayers` counts from Chrome 111 on |
| Sound outputs | All web views of an app have some ten together. A `PeerConnectionFactory` whose connections play takes one, however many connections and voices those are; before Chrome 92, one does for all factories. `AudioTrackSink` and `SamplesReadyCallback` take another one for each factory, and `AudioRecordDataCallback` one while the microphone is open. If there's none left, nothing is heard of the other side, a sink gets nothing, and a microphone whose sound is changed isn't opened, each until one is free. Then they go on by themselves within some seconds, and the log says why they wait. So one factory for the whole app is best, as with Google's library |
| `AudioTrackSink`, `SamplesReadyCallback` | They get the sound with one channel, 20 ms at a time in two calls, on the factory's thread. A sink of the app's own track hears the microphone, and nothing with Google's library. `SamplesReadyCallback` hears it after echo and noise were taken out, not before. When it was recorded isn't known, so that's 0. `removeSink` doesn't wait for a call that has already begun, unless it's called on the factory's thread, so an app that closes a file after it needs a lock of its own around writing and closing. If there's no sound output left for them, they wait, and the log says so |
| `AudioRecordDataCallback` of Stream's version | It changes the microphone's sound before it's sent, such as to disguise a voice, and has to be there before the factory. The app gets it after echo and noise were taken out, and not before. **Only what the app gave back is ever sent.** If the callback throws, that's silence. If it's too slow for all of the sound, it gets less of it, so that some is in time, and the rest is silence; the log says so once. If the web view can't do it, the microphone isn't opened. All tracks share one microphone, with the constraints of the first |
| Ids of the other side's tracks | As with Google's library, `id()` is the one the other side gave its track only if the line is new to this side. If this side sends there already, it's another one, so find people by the ids of the streams |
| `RtpTransceiver.stop()` | Before Chrome 88, and up to Chrome 93 for the first of the lines, it's the same for the app, but the other side only sees the line as inactive. If that side puts a new track into it, the app gets it as a new transceiver. If the other side ends the first line, web views up to Chrome 93 refuse its offers from then on, unless the connection has `BundlePolicy.MAXBUNDLE`, which only takes offers whose lines are all bundled |
| `AudioTrack.setVolume` | More than 1 is 1, as a web view doesn't play louder |
| `DataChannel.send` | Returns false for a message that's too large, which is one over 64 KB if the other side has a web view before Chrome 100, for more than 16 MB that wait, for a text that isn't UTF-8, and before Chrome 100 for an empty message, which web views from around 2019 lose. Google's closes the channel for the first two |
| Video on a slow, busy device | In Chrome 74, and perhaps in others from around 2019, every call waits while the processor can't keep up with audio and video, also those of the app's other connections. It took up to 49 s in an emulator with a busy processor, in a plain web page too. A smaller size or fewer frames a second help |
| Many messages at once | They slow down all of the app's connections, also those of another factory, as all web views share a process. On a cheap phone, others answered after 1.1 s instead of 0.2 to 0.6 while one kept 1 MB waiting in messages of 16 KB, and after 5 s with 16 MB. Small messages are worse: some 400 a second is the most. So watch `bufferedAmount`, and join small messages |
| `setConfiguration`, `addIceCandidate` | Return true once the page has them to do. If the web view refuses them later, that's in the log, or goes to the `AddIceObserver` |
| Old `getStats(StatsObserver, …)` | Has the standard names as the new one does, and none that start with `goog` |
| `onRenegotiationNeeded` | In web views from around 2019, it can come once more than with Google's library if the app adds several tracks and makes its offer or answer right after that. It's never one too few, so an app only makes an offer that it didn't need |
| Rollback | Needs Chrome 80; before, `onSetFailure` is called. Never in a connection that encrypts [with a `FrameCryptor`](#encryption-with-framecryptor) |

### Encryption with `FrameCryptor`

`FrameCryptorFactory`, `FrameCryptorKeyProvider` and `FrameCryptor` of Stream's version encrypt audio and video from device to device, in LiveKit's format, so that a server in between can't
hear or see them. **Nobody independent has reviewed this,** nor how safe the format is. It takes a web view with Chrome 109: before, `createFrameCryptorKeyProvider` throws an `UnsupportedOperationException`. Messages in data channels aren't covered.

**Make the key provider first.** Every connection that any factory makes while there's one sends and plays only what goes through a `FrameCryptor`, for as long as that connection is there; for any other,
`createFrameCryptorForRtpSender` and `…ForRtpReceiver` throw. So a track that should go out as it is, or that arrives so, needs a `FrameCryptor` too, with `setEnabled(false)`.
**Call `dispose()` on each key provider after its calls:** once there's none left, new connections send everything as it is again. If your app forgets one, they stay silent without a `FrameCryptor`.

What goes out in each case; the middle column is what we measured with `stream-webrtc-android` 1.3.10 on a phone and on emulators, with a receiver that has no key (`FrameCryptorTest` in `compare/`):

| | `stream-webrtc-android` 1.3.10 | Here |
|---|---|---|
| The sender has no `FrameCryptor` | As it is | Nothing |
| It has one, and `setEnabled` wasn't called yet | Depends on the device, whatever `discardFrameWhenCryptorNotReady` says: as it is on a phone and with Android 15, nothing with Android 9 and 10 | Nothing |
| `setEnabled(true)` | Encrypted | Encrypted |
| It gets another track | Encrypted | Encrypted |
| There's no key with its index | Nothing, and `MISSINGKEY` | Nothing, and `MISSINGKEY` |
| After `setEnabled(false)` | Depends on the device too: the same | As it is, which the log says once; nothing with `discardFrameWhenCryptorNotReady` |
| After `dispose()` | Encrypted, as before | Encrypted, as before |

- **Switching on again after `setEnabled(false)` takes a moment:** pictures and sound that were already on their way still go out as they are, until the observer hears `OK`. What left before
  can still arrive just after it, as nobody can call it back. At the start of a call there's
  no such gap.
- **Somebody without the key can see noise** if they saw the picture before it was encrypted: web views up to Chrome 124 at least make something of frames that they can't read. There was nothing of the
  encrypted picture in it: in 154 such pictures, it was as like them as pictures that were never sent.
- **No dial tones:** they can't be encrypted, so a connection that was made while there was a key provider sends none, also with `setEnabled(false)`: `canInsertDtmf` and `insertDtmf` return false, and the log
  says why once. **From 0.11.0 to 0.12.2 they went out, readable for a call server in between.** What Stream's version does with them wasn't tried.
- **No rollback and no provisional answers:** a connection that was made while there was a key provider refuses both, and an offer while its own has no answer yet, also with `enableImplicitRollback`. The
  observer hears `onSetFailure` with the reason, and the connection goes on as it was. After one, it couldn't be sure in every web view that nothing is played without being decrypted. **If both
  sides offer at the same time, that can leave them stuck:** this side can't take its offer back, and if the other side ignores that offer, neither gets an answer. What was agreed before goes on, but
  nothing new can be agreed any more. So have only one side make offers, which the other can ask for one, or make a new connection once that happened.
- **Fewer codecs:** VP8, VP9 and H.264, and for sound Opus. Anything else, such as AV1 and H.265, isn't sent, and the observer hears `ENCRYPTIONFAILED`.
- **`uncryptedMagicBytes` and `setSifTrailer`** let whoever is in between play something of their own: what arrives with these bytes at its end is played as it is. They're for the silence of LiveKit's server.
  Give none if you don't need that.
- How large each frame is, when it came and whether it's a key frame stay readable, and so do its first bytes, as WebRTC needs them: 3 in VP8 and 10 in a key frame, with the size of the picture; the
  headers in H.264; 1 of sound.

**Ignored, and logged once:**

- **Connecting:** `GATHER_CONTINUALLY` (after a change of the network, the connection needs an ICE restart); `CandidateNetworkPolicy.LOW_COST` and
  `Options.networkIgnoreMask`, so it may use a network that costs money; `TcpCandidatePolicy.DISABLED`; port ranges, intervals, limits and preferences in
  `RTCConfiguration`; `removeIceCandidates`.
- **Encryption:** `Options.disableEncryption`, `CryptoOptions.Srtp` and `RtcpMuxPolicy.NEGOTIATE`; `TLS_CERT_POLICY_INSECURE_NO_CHECK`, as the web view always
  checks; `hostname`, `tlsAlpnProtocols` and `tlsEllipticCurves` of an `IceServer`.
- **Data channels:** `DataChannel.Init.id` without `negotiated`.
- **Audio:** everything a `JavaAudioDeviceModule.Builder` has about rates, formats, sources and attributes, its callbacks for playing, and `setPreferredInputDevice`, as the web view
  records and plays as it wants to; `MediaConstraints` of an `AudioSource`, except those for echo cancellation, noise suppression and gain control.
- **Video:** `minBitrateBps` of an `Encoding`; `setFpsReduction` of a renderer, except 0;
  `VideoTrack.setShouldReceive(false)`, as the web view goes on decoding.
- **The rest:** `MediaConstraints` other than `IceRestart`, `OfferToReceiveAudio` and `OfferToReceiveVideo`; `setBitrate`; field trials, traces, dumps and event logs.

`onIceConnectionReceivingChange`, `onIceCandidatesRemoved` and `onSelectedCandidatePairChanged` are never called, and `onCameraFreezed` only if the app films by itself.

**Throws an `UnsupportedOperationException`,** as the app would go on without something it relies on: `IceTransportsType.NONE` and `NOHOST`, which are there to
keep addresses secret; `PLAN_B`; certificates of the app's own and `SSLCertificateVerifier`; and everything that's a pointer to native code, which a web view can't
run. That includes a `FrameEncryptor`, and so `CryptoOptions.SFrame.requireFrameEncryption`, and an `AudioDeviceModule` of the app's own.

For video, that's a `VideoEncoderFactory` or `VideoDecoderFactory` of the app's own, and with a `SurfaceViewRenderer`, a `GlDrawer` and frames of the app's own that it hands on. A
`SurfaceEglRenderer` takes both.

### What stays impossible

A web view has no way to do these, so they won't come, whatever else does. An app that needs one keeps Google's library.

| | |
|---|---|
| **Native code of the app's own** | Everything with `native` in its name or a pointer to native code: `FrameEncryptor`, `FrameDecryptor`, `TurnCustomizer`, `NativePeerConnectionFactory`, an `AudioDeviceModule`, `NativeExternalAudioProcessingFactory`, `AudioFrameProcessor`, `NetEqFactoryFactory` and the factories for congestion control |
| **Codecs of the app's own** | A `VideoEncoder` or `VideoDecoder`, and Google's own to run by hand, such as `LibvpxVp8Encoder`, `LibaomAv1Encoder`, `Dav1dDecoder` and `VideoEncoderFallback`. The web view encodes and decodes by itself |
| **Another security** | Certificates of the app's own (`RtcCertificatePem`), `SSLCertificateVerifier`, TURN servers with certificates that nobody knows, `CryptoOptions`, and connections without encryption |
| **The network by hand** | `IceTransportsType.NONE` and `NOHOST`, a certain network or port, TCP or not, ICE's intervals, taking candidates back, and the least bitrate |
| **What Google's library is made of** | Field trials, traces, `Metrics`, event logs and echo dumps |
| **`PLAN_B`** | With `addStream`, `removeStream` and `createSender`; web views don't have it since 2021 |

**Left out on purpose:** `SurfaceViewRenderer` as a real `SurfaceView`. The web view could draw on the surface of one, but would draw every picture twice for that, which takes half a processor core for each view, and an app would only
gain `getHolder().getSurface()` and `setSecure(true)`.

`api/google.txt` has all public classes and methods of Google's own sources, `api/stream.txt` those of `stream-webrtc-android` 1.3.10, which still has some that
Google removed since, and `api/missing.txt` those that aren't here. CI fails if that's not so, as an app that was compiled with either has to find the same ones here.

## Google's own tests

They're in `src/androidTest`, from [a99b1de360ea](https://webrtc.googlesource.com/src/+/a99b1de360ea/sdk/android/instrumentationtests/src/org/webrtc), and run on
Android 9, 10, 12 and 15. What's changed in them:

| Test | Change | Why |
|---|---|---|
| `PeerConnectionFactoryTest` | None | |
| `PeerConnectionEndToEndTest` | A description may take 20 s instead of 1 | The first one waits for a web view to start, which takes an emulator some seconds |
| | `testRollback` is skipped in web views from before Chrome 80, those of Android 9 and 10 if they were never updated | They can't take an offer back |
| | One candidate of each side is enough, not two | A web view gives out one address |
| | `testSurfaceIceCandidatesWhenIceTransportTypeChanged` is left out | It needs `IceTransportsType.NONE`, which throws (`CompatTest`) |
| | Frames may be smaller than what's filmed, if they have the same shape | Chrome 124 starts at half the size on an emulator |
| | It leaves out the histograms of `Metrics` | They're native code |
| | `testTrackRemovalAndAddition`, `testRemoteStreamUpdatedWhenTracksAddedOrRemoved` use `UNIFIED_PLAN`, and the second one sets its first offer | `PLAN_B` throws. In `UNIFIED_PLAN`, lines only keep their names in the next offer if one was set |
| | The three of them that film and record are skipped on real phones, and on the emulator of Android 9 the page makes up the camera and the microphone | Nothing real may be recorded for a test, and that emulator ends itself when its camera is used. The others use their own |
| `PeerConnectionTest` | Those with an audio track are skipped on a real phone if the app may use its microphone, as after Gradle's own installation | It would stay closed there, but nothing may depend on that |
| | `testCreationWithCryptoOptions` doesn't require frame encryption | That throws (`CompatTest`), as a `FrameEncryptor` is native code |
| | `testCreationWithCertificate` is left out | It needs a certificate of the app's own, which throws (`CompatTest`) |
| | `testDisposeInCertificateVerifierCallback` is left out | It needs `SSLCertificateVerifier`, which throws (`CompatTest`) |
| `RtpSenderTest`, `RtpTransceiverTest`, `VideoTrackTest`, `RendererCommonTest` | None | |
| `Camera1CapturerUsingByteBufferTest`, `Camera1CapturerUsingTextureTest`, `Camera2CapturerTest` | They only run on the emulators of Android 10 and 15, and may take two minutes each | Nothing real may be filmed for a test, and the emulator of Android 9 ends itself when its camera is used |
| | `testCropCameraOutput` has a `VideoProcessor`, which changes nothing | Without one, the web view films, and that cuts nothing off |
| `EglRendererTest` | None | |
| `YuvHelperTest` | It loads no native library | There's none; the same is written in Java |
| `VideoFileRendererTest` | The same, and the file is in the app's own folder | Android has no folder any more that every app may write to |
| `SurfaceTextureHelperTest`, `GlRectDrawerTest` | Three are skipped on the emulators of Android 12 and 15 | They fail there with Google's own library too, as the emulator gives black instead of a texture |
| `RtpCapabilitiesTest` | It has Google's codec factories instead of its own, and looks for VP9 instead of H.264 | An app's own throw, and not every web view has H.264 |
| | `testSetCodecPreferences` is skipped before Chrome 76 | The web view chooses the codecs there |
| `VideoFrameBufferTest` | It loads no native library | There's none; what it asks of it is Java in `NativeStandIns` |
| `FileVideoCapturerTest` | It writes its file by itself | It read it from a folder that apps can't use any more |
| `SurfaceViewRendererOnMeasureTest` | It's told of a picture's size instead of getting a frame, and only of upright ones | The renderer only shows tracks, and the web view turns pictures by itself |

These aren't here:

| Test | Why |
|---|---|
| `HardwareVideoEncoderTest`, `AndroidVideoDecoderInstrumentationTest`, `SoftwareVideoEncoderFactoryTest`, `SoftwareVideoDecoderFactoryTest`, `DefaultVideoEncoderFactoryTest`, `BuiltinAudioCodecsFactoryFactoryTest` | They run codecs by hand, or put together what Google's own can do. The web view has the codecs |
| `RtcCertificatePemTest` | Certificates of the app's own throw |
| `NetworkMonitorTest`, `TimestampAlignerTest`, `WebRtcJniBootTest`, `LoggableTest` | They test classes that aren't here, how the native library starts, or what it logs |

**Google's library passes the same tests,** with the same changes: `compare/` in this repository runs those of `PeerConnectionTest`, `PeerConnectionEndToEndTest` and
`RtpTransceiverTest` with `stream-webrtc-android` 1.3.10 too, and the two with textures. The others need a newer version, or have nothing to do with it.

**Google's sample app** calls itself: `SampleTest` there has two of AppRTC's `PeerConnectionClient` in a call with audio, video and a data channel. That class and those it needs are
compiled as they are, without a change.

**Both understand each other,** on Android 9, 10 and 15 and on a phone. `BesideGoogleTest` there connects this artifact to that library, each in an app of its own, and each makes the
offer once: texts, messages of up to 256 KB (64 KB before Chrome 80), a second channel, channels with an agreed id, an ICE restart, 3 MB sent right before closing, and the end of a
connection.

## License

Apache 2.0, and for the files with the notice of the WebRTC project authors [theirs](src/main/resources/META-INF/tiny-webrtc-compat-license.txt).
