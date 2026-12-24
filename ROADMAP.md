# Roadmap

What's missing for complete WebRTC, in the order it's best done. "Hidden" is the page nobody sees that tiny-webrtc runs today.

| | What | In a hidden web view? |
|---|---|---|
| 1 | **Renegotiation**: more offers and answers on an open connection, from either side; ICE restart needs it, and audio only if it wasn't in the first offer | Android and iOS: yes, it's only script |
| 2 | **ICE restart**: get a connection back after the network changed, instead of making a new one | Android and iOS: yes, while the app is on screen; in the background the system can pause the page |
| 3 | **Stats and settings**: `getStats`, `iceTransportPolicy` (TURN only) and the kind of route in use | Android and iOS: yes, it's only script |
| 4 | **Negotiated channels**: channels with an id both sides agreed on, for other WebRTC libraries that need them | Android and iOS: yes, it's only script |
| 5 | **Receiving audio** | Android: yes. iOS: yes in the simulator; not tried on an iPhone. See [below](#what-audio-takes) |
| 6 | **Sending audio** | Android: yes. iOS: yes in the simulator; not tried on an iPhone. See [below](#what-audio-takes) |
| 7 | **Showing video** | No: the app has to show the web view, so this needs a view for Compose, Android and UIKit |
| 8 | **Sending video**: the camera, then the screen | Android: the camera should work hidden, with `CAMERA`, but there's no `getDisplayMedia` in a WebView. iOS: WebKit may mute the camera of a page that isn't visible, so count on a visible one; screen capture isn't there either |

## What audio takes

Measured in December 2026 with the tests in `loopback/` (`AudioTest`, and `AudioTests` in `ios-test/`) and a few that weren't kept: on Android with
the web views of 2019 (Chrome 74, Android 10), 2024 (Chrome 124, Android 15) and today (Chrome 159, a phone with Android 16), and on iOS **only in
the simulator** (iOS 26.2).

| | Android | iOS |
|---|---|---|
| Playing without a tap | `mediaPlaybackRequiresUserGesture = false`; it's silent otherwise | `mediaTypesRequiringUserActionForPlayback = []`; it's silent otherwise. `allowsInlineMediaPlayback` doesn't matter |
| An address for the page, to send | An `https:` one in `loadDataWithBaseURL`; without it there's no `navigator.mediaDevices` | The same, in `loadHTMLString` |
| Permission of the app, to send | `RECORD_AUDIO`, which the user is asked for, and `MODIFY_AUDIO_SETTINGS`, which has to be in the manifest too | `NSMicrophoneUsageDescription`, without which there's no `navigator.mediaDevices`; iOS asks the user |
| Permission of the page, to send | `WebChromeClient.onPermissionRequest` | The media capture method of `WKUIDelegate`, from iOS 15 |

- **No renegotiation**, if the first offer has an audio line. Either side can start sending later with `replaceTrack`, without a new offer. Audio adds
  1 to 1.7 KB to an offer of 0.6 KB, which matters for a QR code.
- **An address takes little protection away.** The content security policy still blocks every load, and `https://tiny-webrtc.invalid` can't belong to
  anyone. But the page can then keep cookies, and on iOS local storage, so only a page that sends audio should get one.
- **In the background on Android**, playing went on for as long as it was tried, 75 seconds. The microphone goes silent, after 5 seconds on
  Android 15 and a minute on Android 10, and the page isn't told: its track stays `live` and not `muted`. It works again in the foreground.
- **Audio focus** is left to the app: today's web view never asks for it, and plays on when another app has it. The one of 2019 takes it.
- **An open microphone puts an Android phone in call mode**, which can change the volume and the speaker in use, unless echo cancellation is off.
- **On iOS, one page plays at a time**, unless both set `navigator.audioSession.type` to `ambient` or `transient`: otherwise iOS pauses one. It matters
  to an app with two connections. The app's own audio session made no difference, and its own sound wasn't interrupted.
- **On iOS, a page with the microphone open gives out the device's real address** in its candidates. Without it, that's hidden behind an mDNS name.
- **To be tried on an iPhone**: the background, the silent switch, calls and other apps' sound. In the simulator, playing went on in the background
  with gaps of seconds, but a test can keep an app awake that iOS would pause.

Calls that go on in the background need more than this library on both: a foreground service on Android, and on iOS the `audio` background mode; neither
has been tried.
