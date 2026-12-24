# Roadmap

What's missing for complete WebRTC, in the order it's best done. "Hidden" is the page nobody sees that tiny-webrtc runs today.

| | What | In a hidden web view? |
|---|---|---|
| 1 | **Negotiated channels**: channels with an id both sides agreed on, for other WebRTC libraries that need them | Android and iOS: yes, it's only script |
| 2 | **Sending audio** | Android: yes. iOS: yes in the simulator; not tried on an iPhone. See [below](#what-audio-takes) |
| 3 | **Sending video**: the camera, then the screen | The camera, hidden: Android: yes. iOS: yes in the simulator, with a made-up camera; not tried on an iPhone. The screen: no, neither web view can capture it. See [below](#what-video-takes) |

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
- **On iOS, a page can send the microphone and play the other side at once.** In the background, iOS ended the microphone's track within seconds in one
  run, even with the `audio` background mode, and left it `live` in two others. Then it has to be opened again.
- **On iOS, one page plays at a time**, unless both set `navigator.audioSession.type` to `ambient` or `transient`: otherwise iOS pauses one. It matters
  to an app with two connections. The app's own audio session made no difference, and its own sound wasn't interrupted.
- **On iOS, a page with the microphone open gives out the device's real address** in its candidates. Without it, that's hidden behind an mDNS name.
- **On iOS, the volume of the page's audio is the user's.** What a script sets is forgotten a moment later, except for `muted`. Playing through Web Audio
  has a volume, but should follow the silent switch, which has to be tried on an iPhone first.
- **To be tried on an iPhone**: the background, the silent switch, calls and other apps' sound. In the simulator, playing went on in the background
  with gaps of seconds, but a test can keep an app awake that iOS would pause.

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
- **H.265 on iOS never worked.** With two videos in the simulator, the web view sometimes changed one from H.264 to H.265, in 3 of 25 tries. That
  encoder never made a key frame, however often the other side asked, so the video never showed, and restarting it didn't help. The library leaves
  H.265 out: in 40 more tries without it, both videos always showed, also when the web view changed to VP8 instead.
- **To be tried on an iPhone**: all of it, first the real camera, H.265 and what happens in the background.

Calls that go on in the background need more than this library on both: a foreground service on Android, and on iOS the `audio` background mode; neither
has been tried.
