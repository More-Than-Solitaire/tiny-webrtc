# Roadmap

What's missing for complete WebRTC, in the order it's best done. "Hidden" is the page nobody sees that tiny-webrtc runs today.

| | What | In a hidden web view? |
|---|---|---|
| 1 | **Trickle ICE**: hand over candidates as they're found, and take the other side's one by one, to connect sooner | Android and iOS: yes, it's only script |
| 2 | **Renegotiation**: more offers and answers on an open connection, from either side; everything below needs it | Android and iOS: yes, it's only script |
| 3 | **ICE restart**: get a connection back after the network changed, instead of making a new one | Android and iOS: yes, while the app is on screen; in the background the system can pause the page |
| 4 | **Stats and settings**: `getStats`, `iceTransportPolicy` (TURN only) and the kind of route in use | Android and iOS: yes, it's only script |
| 5 | **Negotiated channels**: channels with an id both sides agreed on, for other WebRTC libraries that need them | Android and iOS: yes, it's only script |
| 6 | **Receiving audio** | Android: should, with `mediaPlaybackRequiresUserGesture` off. iOS: should, with `mediaTypesRequiringUserActionForPlayback` empty, but the app's audio session has a say. To be tried on both |
| 7 | **Sending audio** | The page needs a secure address (`https:`), as `getUserMedia` isn't there without one. Android: should, with `RECORD_AUDIO` and `onPermissionRequest`. iOS: should, from iOS 15, with `NSMicrophoneUsageDescription` and the media capture delegate; to be tried |
| 8 | **Showing video** | The connection stays in the hidden page, and each video gets a web view of its own that the app puts on its screen. Android: yes. iOS: yes in the simulator; not tried on an iPhone. See [below](#what-video-takes) |
| 9 | **Sending video**: the camera, then the screen | The camera, hidden: Android: yes. iOS: yes in the simulator, with a made-up camera; not tried on an iPhone. The screen: no, neither web view can capture it. See [below](#what-video-takes) |

Calls that go on in the background need more than this library on both: a foreground service on Android, and on iOS an app that keeps playing audio.

## What video takes

Measured in December 2026 with the tests in `loopback/` (`VideoTest`, and `VideoTests` in `ios-test/`) and others that weren't kept: on Android with
the web views of 2019 (Chrome 74, Android 10) and 2024 (Chrome 124, Android 15) in emulators and today's (Chrome 159, Android 16) on a phone, and on
iOS **only in the simulator** (iOS 26.2).

| | Android | iOS |
|---|---|---|
| Playing without a tap | `mediaPlaybackRequiresUserGesture = false` | `mediaTypesRequiringUserActionForPlayback = []` and `allowsInlineMediaPlayback` |
| A web view for each video | `setSupportMultipleWindows(true)`, `javaScriptCanOpenWindowsAutomatically` and `WebChromeClient.onCreateWindow` | `javaScriptCanOpenWindowsAutomatically` and the `createWebViewWith` method of `WKUIDelegate` |
| An address for the page, to send the camera | An `https:` one in `loadDataWithBaseURL`; without it there's no `navigator.mediaDevices` | The same, in `loadHTMLString` |
| Permission of the app, to send the camera | `CAMERA`, which the user is asked for | `NSCameraUsageDescription`; iOS asks the user |
| Permission of the page, to send the camera | `WebChromeClient.onPermissionRequest` | The media capture method of `WKUIDelegate`, from iOS 15 |
| Codecs | 2019: VP8 and VP9. 2024: H.264 too, and it can show AV1 | H.264, H.265, VP8 and VP9 |

- **A web view for each video, fed by one hidden page.** The page opens another with `window.open`, the app gives that one a web view of its own,
  and the hidden page puts the track in its `<video>`. The connection never moves, so nothing that happens to the views on the screen can touch it,
  and one can be ended without the others noticing. The camera's own preview works the same way. On Android, two more views took under 20 MB
  together, as they share a process.
- **Showing the hidden page itself** works too, and no message was lost while it moved between screens, was covered, hidden or turned. Several
  videos then share one rectangle, in which the page has to place them; on the emulators one followed 0.1 to 0.3 seconds after the app moved it.
  Turning the screen was only tried on Android.
- **What isn't on the screen** is still received and decoded, so an app that hides a video for long should ask the other side to stop it.
- **Android's `CAMERA` permission has to be there before the page asks.** Otherwise the camera doesn't answer any page any more until the app is
  started again, not even once the permission is granted.
- **In the background**, Android ends the camera after about 10 seconds on Android 15 and a minute on Android 10, for good: it has to be opened
  again. The web view of 2019 can crash the app when that happens, so the camera should be closed before. iOS mutes it, and in the simulator it went
  on by itself once the app was back.
- **720p at 30 frames a second** arrived whole in the iOS simulator; the emulators, which do everything on the processor, sent 21 to 27.
- **No renegotiation** for one video each way that's in the first offer: either side can start sending later with `replaceTrack`. More videos need
  it.
- **The screen**: `getDisplayMedia` isn't there on Android 15 and iOS; the web view of 2019 has it, but finds nothing to capture. An app can draw
  its own pictures into the page as JPEGs and send that, of which 8 to 19 a second arrived at 720 by 1280. That's enough for slides, not for a game.
- **To be tried on an iPhone**: all of it, first the real camera and what happens in the background.
