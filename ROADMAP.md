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
| 8 | **Showing video** | No: the app has to show the web view, so this needs a view for Compose, Android and UIKit |
| 9 | **Sending video**: the camera, then the screen | Android: the camera should work hidden, with `CAMERA`, but there's no `getDisplayMedia` in a WebView. iOS: WebKit may mute the camera of a page that isn't visible, so count on a visible one; screen capture isn't there either |

Calls that go on in the background need more than this library on both: a foreground service on Android, and on iOS an app that keeps playing audio.
