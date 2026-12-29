# Roadmap

What's missing for complete WebRTC, in the order it's best done. "Hidden" is the page nobody sees that tiny-webrtc runs today.

| | What | In a hidden web view? |
|---|---|---|
| 1 | **A try on a real iPhone**: sound, the microphone, the camera, H.265, the background, whether the app's own sound fits its pictures if they come from Android, and encrypting audio and video, which stays off on iOS until then | They work in the simulator, which has a made-up camera |
| 2 | **Cameras and an app's own pictures in the engine on iOS** (`RtcVideoSource`). WebKit runs the engine's scripts for both already, and a track that's turned off is black at the other side within some seconds. What's missing is the app's own pictures; and for cameras, the app has to hear when iOS pauses one, and that a second one ends the first. `TinyWebRtc` has both on iOS | Yes, as far as it was tried in the simulator |
| 3 | **What `tiny-webrtc-compat` could still have:** Stream's `ExternalAudioProcessingFactory.AudioProcessing`, which could get what the changed microphone gets, and `NetworkMonitor`, which is only Android's own | Yes, neither needs native code. Nobody has asked for them so far |
| | **Several cameras at once** | No: see [below](#what-video-takes) |

## What encrypting takes

The library can encrypt audio and video from device to device, in `cryptor.js` and `encryption.js`. This was found out in December 2026, with the web views below.

- **Two ways to get at the frames**: `RTCRtpScriptTransform` is the standard, and all that iOS has. Chrome 109 to 124 only have `createEncodedStreams`, Chrome 159 has both,
  and Chrome 69 and 74 have neither. Chrome 91 has it too, but loses the frames that come back from a worker, without a word, so older ones than 109 are refused. iOS needs a worker, which the page's rules allow with `worker-src blob:`.
- **`RTCRtpScriptTransform` lets frames out as they are for a while after it's set**, and again once it's taken away. In WebKit, setting it only starts a chain: the
  worker makes the transformer, the page hears of that and tells the worker to start, and only then do frames go through. That's normally milliseconds, longer if the
  worker is busy, and for ever if it's gone. So no offer or answer goes out before the worker said that it runs each line and then answered twice. Chrome sends
  and plays nothing meanwhile if the connection has `encodedInsertableStreams: true` too, also in the newest one. iOS ignores that, so there the library's own guard is
  all there is.
- **Left for iOS: an offer that doesn't start with a codec this can encrypt.** When iOS answers, `setCodecPreferences` limits what it says it takes, but it sends what
  the offer has first: H.264 to a side whose answer had only VP8, in 15 of 15 tries in the simulator. If that's so for sound too, which wasn't tried, an offer that
  starts with G.722 instead of Opus would end the call with a `failure`, and so would one that starts with AV1. Nothing would get out unencrypted. The offer's
  codecs would have to be put in order before the web view gets it.
- **A transform only gets the source a line's SDP names** (`a=ssrc`). A server could send plain sound or pictures from another one in the same line, and WebRTC played
  or decoded them, in all web views and with both ways. If a line has no source yet when it gets its transform, WebRTC keeps it for all that nobody named, and goes on doing that once
  one is named. So the offer goes to the web view without the sources of new lines first, and as it is once the worker has the lines. Taking them out for good would leave
  servers that don't write the line's `mid` into each packet with no way to tell several voices apart.
- **Whether that worked is read from WebRTC's own text**, `remoteDescription.sdp`, not from the server's. A script and WebRTC read some descriptions differently: of two
  `a=mid` in a line, WebRTC takes the last, and it doesn't end a line at a lone CR or at U+2028, as a regular expression does. With each of these, a server could make a
  new line look like one that's covered, and plain sound from it was played. So an offer is refused if a line that isn't covered still names a source in WebRTC's text, on
  the connection that descriptions are tried on first, so that the real one goes on as it was. The numbers of the codecs come from `getParameters()` for the same reason. Odd
  line breaks and several `a=mid` are refused at once too, but nothing relies on that. **Whoever changes this: never decide from the server's text what's safe to play.**
- **Dropping the first frames can stop a phone's video for good**: it sent 3 and no more, not even with another track. So a track waits for the first key.
- **Chrome reads a number from a key frame of H.264 before it's decrypted**, and drops the frame if that's wrong. It can be past the bytes that stay readable, so
  such a frame is encrypted again until it's right by chance, as LiveKit does it.
- **WebRTC repeats the last frame** when it has nothing to send and tries what the network takes. The same encrypted frame comes several times then.
- **The IV is random**, 12 bytes for each frame, which NIST SP 800-38D (8.3) allows for 2^32 frames with one key, on all devices together. LiveKit makes it from the
  line's number, the time and a counter; as it's sent with the frame, both understand each other.

## What audio takes

The library plays and sends audio. This is what was found out for that, and what's left to try. It was measured in December 2026, with tests that
weren't all kept: on Android with the web views of 2019 (Chrome 74, Android 10), 2024 (Chrome 124, Android 15) and today (Chrome 159, a phone
with Android 16), and on iOS **only in the simulator** (iOS 26.2).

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
- **Before Chrome 92, all web views of an app play their calls through one output**, which Chrome ties to the page that played first. Once that page is gone, nobody hears the
  others, for good: their sound arrives, but nothing plays it, and the `audioLevel` in the stats stays what it was last. With a page for each call, a call right after another was
  silent in 110 of 192 tries in Chrome 69 and 74, and one that went on while the first closed in all of 70. The tests had put that down to old web views. Chrome only makes
  another output once no page plays any more. So when a page ends, the library has all others stop and go on 0.2 seconds later: then it was none of 2,673 and none of 610. A page also lets
  go as soon as its own call closes, as a web view that isn't the library's can't be told to: with one that plays too, as in the tests, the next call stayed silent otherwise. An
  element's `currentTime` stands still when its output is gone, but also while the other side sends nothing, so that's no way to tell. When Android ends the process itself, the
  next page has an output of its own (2,264 tries).
- **All web views of an app get some ten sound outputs together, and playing takes one**, for everything a page plays: one, three and four voices or calls in a page left the others as many. Before Chrome 92
  it's one for all pages, and a suspended `AudioContext` takes none. A page that finds none left is silent, though its elements say that they play, and in Chrome 69, 74, 109 and 124 it still was 40 seconds after
  outputs got free again. A new stream brings it back at once, before Chrome 92 only if all pages do that together. The page can tell by the stats: its packets come, and `totalSamplesReceived` stands still. That
  grows whenever something plays, also silence or something muted. `audioLevel` stays what it was, and `currentTime` stands still in Chrome 69 if two pages play. So the library looks every 2 seconds
  (`playing.js`) and starts again what's silent, never what's heard. What Android does to it during a phone call wasn't tried. If playing stands still then, the page only tries again, without a line in the log
  each time.
- **An open microphone puts an Android phone in call mode**, which can change the volume and the speaker in use, unless echo cancellation is off.
- **On iOS, a page can send the microphone and play the other side at once.** In the background, iOS ended the microphone's track within seconds in one
  run, even with the `audio` background mode, and left it `live` in two others. Then it has to be opened again.
- **On iOS, one page plays at a time**, unless both set `navigator.audioSession.type` to `ambient` or `transient`: otherwise iOS pauses one. It matters
  to an app with two connections: the one that played first is silent from then on, not only for a moment. With `ambient`, both played. The app's own
  audio session made no difference, and its own sound wasn't interrupted.
- **On iOS, a page with the microphone open gives out the device's real address** in its candidates. Without it, that's hidden behind an mDNS name.
- **A voice was silent for a minute once in iOS's simulator**, on a Mac so busy that WebKit's process for sound and pictures hung and was started again. It
  couldn't be repeated: with that process ended, hanging, or lost twice in a row right before somebody joined, everybody arrived and played (9 tries).
  The page doesn't call `play()` again by itself, as two connections could then keep taking the sound from each other on iOS.
- **On iOS, the volume of the page's audio is the user's.** What a script sets is forgotten a moment later, except for `muted`. Playing through Web Audio
  has a volume, but should follow the silent switch, which has to be tried on an iPhone first.
- **The app's own sound** goes through Web Audio, which plays blocks of samples right after one another into the track that's sent. The app's blocks
  come in the script, as its pictures do. With 0.1 s in hand and 0.3 s under way, nothing broke off on a phone, in the background either, nor beside
  pictures; if the page was blocked for 150 ms again and again, one short break was usual. The `AudioContext` has to have the device's own rate:
  with one of 48,000 on a device of 44,100, Chrome 74 played a stream in it 9% too high, as it would the microphone.
- **The sound as samples** comes from an `AudioWorklet`, which has a thread of its own. It lost nothing in Chrome 69, 74, 124 and 159 and in iOS's simulator, with the
  page blocked for 300 ms of each second too. It needs a page with an address, and `blob:` among the scripts its content security policy allows, so only a connection
  that asks for samples has both. A `ScriptProcessorNode`, which older web views have as well, lost sound whenever the page was busy, so there's none for them.
- **WebRTC gives audio 30 kbit/s**, with which 60 tones at once arrived at 0.4 to 0.7 of their strength; with 128 it was 0.84 to 0.9 (measured, not listened to).
  But it doesn't adapt that to the network: over one of 100 kbit/s, a third of the sound got lost, and nothing with 30. So the page only takes more once
  the other side reports no loss, and goes back at 5%. Beside pictures of 720 by 1280, that worked from 600 kbit/s on; with 300, it stays at 30.
- **Sound and pictures of one moment** came 95 to 180 ms apart on a phone and 250 on an emulator of Android 15, the sound later. As one stream, which WebRTC
  keeps together, that was within 66 ms on the phone, but the pictures took some 0.3 s instead of 0.2. In iOS's simulator it made things worse, so
  it's only done on Android. The microphone and the camera without `sound` aren't one stream either.
- **An app gets 10 running `AudioContext`s, all its pages together**, in Chrome 69, 74, 109, 124 and 159 alike. The next one isn't refused: its clock stands still. Up to 124 its state says "running" all the same, and in 159 "suspended".
  Closing another one doesn't get it going, nor does `resume()`, not even every second; a new one runs. So `outputs.js` opens one after the other until one does.
- **Dial tones only go out along with sound.** Without a track, or with one that nothing plays into, a web view says that each tone was sent and over, and not a single packet leaves (Chrome 159). So the
  page sends silence beside them, from an oscillator with no volume. With Opus, a WebRTC that receives a tone at the very start of the sound didn't play it in 5 of 5 tries, and from 50 ms on it always did, so 0.3 seconds
  of silence go ahead, counted in packets, as those can start later than what makes the silence. Tones don't go through what encrypts, which is why there are none with encryption.
- **Beside Opus, web views send dial tones that last a sixth of what they should.** Both sides offer them by two clocks, 48000 and 8000, and Chrome takes 8000, though Opus goes by 48000. In a plain page
  (Chrome 159), one of 500 ms was heard for some 120, and for 500 once the other side only had 48000. Through this library, one of 100 ms was heard for 36 to 61 in Chrome 69 to 159 and on iOS, and
  for 111 to 139 since `clocks.js` takes those by the other clock out of what the web view gets to see. With PCMU it was right before. WebRTC's tracker has it as
  [42225680](https://issues.webrtc.org/issues/42225680), where taking them out of the answer alone didn't help the side that answers. A side that has only 8000 beside Opus still gets them short.
- **A dial tone that has begun can't be taken back**, and it's only counted down while sound goes out. Without any, its rest came before the next ones: "08" after a "5" that was cut was heard as "50".
- **After a pause in the sound, a WebRTC that receives dial tones cuts them.** The sender's clock stands still while nothing goes out, and the receiver's goes on. After 1 to 1.5 seconds without sound, 51 of 62
  pairs of tones had the wrong length, even with 4 seconds of silence right before them; after 2 seconds or more it starts afresh, and all 51 were right (a plain page, Chrome 159; through this library, 74 and
  124 lost some too). So a connection that can send dial tones sends silence whenever there's nothing else, from its first sound on. That's an `AudioContext` more, and some 14 kbit/s.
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

- **Which codec is sent.** Every web view sends with the first codec of the *other side's* description that it can, from Chrome 69 to 159 and in iOS's simulator. So a page puts that
  description in the order its app likes before the web view gets it, and neither side needs to know of the other's list. `setCodecPreferences` only changes what this side asks for, and
  Chrome 69 and 74 don't have it, so there this side's own description is put in order.
- **An encoder can take every picture and give none, without an error**: H.264 on Android 13's emulator (Chrome 109) with 320 by 240 in 49 of 49 tries, and with 640 by 480 in 6 of 38; VP8 gave some in all of 51. All that
  shows it is that `framesEncoded` stands still while the source's `frames` go up. Taking the other side's description again, in another order and with an offer that never leaves the page, changes the codec. On
  Android 14 and 15 (Chrome 113 and 124) WebRTC finds that encoder broken and goes on with VP8 by itself. A real phone (Chrome 159) sent H.264 in both sizes.
- **One video in several sizes** (simulcast) works with Janus and LiveKit from Chrome 91 on. Chrome 69 leaves the sizes out of its offer, and 74 names them wrongly and then sends nothing; those between weren't
  tried. If the other side takes only one, WebRTC sends the first in the list, so that has to be the largest. Janus 1.1 can stay with the old size for good after it was asked for another, in 4 of 36 tries: this side sent all of
  them, and no request for a whole picture came. Asking Janus again helps: with that, 48 of 48 tries worked, 5 of them only at the second request.
- **Left: several sizes with encryption.** It has to be checked in every web view first that each size goes through what encrypts, as one that doesn't would go out readable. `PeerConfig` refuses both together until then.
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
- **Several people on one connection**, tried with nine videos in nine views and 16 voices, on Android 9, 10 and 15 and in the iOS simulator: all of
  them came, and each voice can be muted alone, on iOS too. The emulators of Android 9 and 10 fall behind with nine voices on slow machines, where the
  page stands still for seconds. The page on the other side ran on the same processor, and it hasn't been tried on a phone that old.
- **Several views at once** have to be opened one by one on Android: its web view drops a page that's opened while another waits for its web view.
- **A line that goes to the next person** keeps its track and its `mid`, and only the stream's id is new. Chrome 69 doesn't even fire `ontrack` for
  that, so the library reads it from the offer. A `<video>` that had the track shows the next person, and in Chrome 124 a new one starts with the last
  picture of the person before.
- **Real servers** offer much what was expected. Janus 1.1.2 and LiveKit 1.14.1 both have a line for sound and one for the picture of each person, take
  the stream off it when that person leaves, and give it to the next one with the same `mid` and another stream. An empty line is `a=inactive` with
  Janus and `a=recvonly` with LiveKit, which writes `a=sendrecv` on the others though it only sends. Janus has no line for channels unless somebody
  sends data, and then opens none until something comes. Neither ended a line with port 0, or used one again with a new `mid`.
- **An element that waits on such a line** kept Chrome 159 on a phone from decoding more than one picture of the next person for 8 seconds. So they
  get an element only once two of their pictures are there, which takes a second in all.
- **iOS's encoder for H.264** keeps pictures back: when a line gets another source with `replaceTrack`, up to 8 pictures of the one before are sent
  first. That matters to whoever forwards such a line to somebody else; in the simulator it happened in about half the tries, and not to VP8.
- **Lines that are turned down cost time too**: 100 took a computer 0.4 s, and 400 took 3.6 s.
- **Several cameras or lines of one's own** aren't worth it. On iOS, the web view ends the first camera's track when a second one opens
  ([WebKit bug 238492](https://bugs.webkit.org/show_bug.cgi?id=238492)), and on Android, two at once are [up to who makes the
  phone](https://source.android.com/docs/core/camera/concurrent-streaming): one of 2026 from Samsung can't. A screen beside the camera can go over a
  second connection.
- **The pictures of a video for the app** come from a display that nobody sees: a `VirtualDisplay` that draws on the app's surface, with a web view on it as `VideoView` has one. On a phone, that gave
  all 30 a second, also at 1080p, 90 to 200 ms after they were drawn on the other side of a call in the same page. It cost 43 % of a core at 2 GHz at 640x480, 55 % at 720p and 63 % at 1080p,
  and a view on the screen 41 to 47 %. All pixels as JPEG or as they are, through the page's bridge, were 10 to 27 a second at 720p and cost more. The display only gives
  a picture when there's a new one, so a slower one saves nothing, and with `setRequestedRefreshRate(30)` on Android 16 none came at all.
- **Android stops telling an `ImageReader` of the display's pictures once it missed one**: the next takes the place of the one that waits, without a word. So the listener has to be there before the
  display. With one that came right after, no picture ever arrived in 17 of 187 cases on Android 9, 10 and 12.
- **That display is never resized.** On Android 9 and 10, `Presentation` closes itself when its display changes, 207 times in 6 seconds on a display that had. So another size gets a new
  display, and the one before goes on until that has its first picture. The web view draws a video black before that, so a mark in the middle tells when the display counts.
- **Chrome 91 shows a page in white where it should be transparent**, if the page was opened by another. So beside a video of another shape, a `VideoView` is white there. The display's page paints that
  black itself.
- **On iOS, the page copies the pictures for the app**, as iOS has no display of the app's own, and `takeSnapshot` gave nothing readable of a video. A worker reads them with
  `MediaStreamTrackProcessor`, which Safari only has there, from 18 on, and posts them in base64: 29 a second at 1280x720 in the simulator of iOS 26, where one took 7 ms in the worker and 8 in
  the app. Before Safari 18, a canvas makes JPEGs of them, 15 a second at that size. That was tried on iOS 26, as no older simulator is at hand.
- **The screen**: `getDisplayMedia` isn't there on Android 15 and iOS; the web view of 2019 has it, but finds nothing to capture. So the app captures it
  and hands over pictures, as JPEGs in the script's text that an `<img>` decodes. That was faster than decoding them in the script, or fetching them from
  the app, for which the page would have to be allowed to load something. Raw frames through a `MediaStreamTrackGenerator` were faster still, but only
  Chrome has that. With `contentHint` set to `detail`, WebRTC keeps the size, at the same rate; without it, a phone sent 1080 by 2400 as 720 by 1600. iOS
  doesn't follow that, but `degradationPreference`.
- **If WebKit's process for graphics hangs while a connection starts on iOS, its video never works**, and nothing says so: WebKit ends that process after
  a few seconds and starts another, but the page's WebRTC stays without pictures. With the process stopped on purpose in the simulator, that was so in
  15 of 16 connections of a plain page, with H.264 and VP8 alike, and in 10 of 12 of this library, where `sendPictures` went on taking pictures without
  an error. Nothing helped within the page: another track, new offers, VP8, or even another connection. A page that's opened later works, so an app
  that sees nothing arrive can connect anew. By itself it came up once, in CI, on a very busy Mac. Whether an iPhone ever does it isn't known.
- **While that process hangs, a canvas exports nothing**, just `data:,`, mostly for 1 to 5 seconds. An empty picture is refused with "Loading error.",
  which is what failed a test in CI whose page draws its own. Pictures that aren't empty are never refused for it: none of 26,450 was in a plain page,
  nor any of 4,479 that this library was given, with that process hanging or a busy processor either.
- **After a rollback, the other side's video stands still** in Chrome 159 for as long as the connection lasts, though pictures arrive and are decoded: in
  all of 30 connections that sent video both ways, and in none that sent it one way. Chrome 156 on a desktop does it too, and 69, 74, 124 and iOS don't.
  So when both sides offer at once, the page answers its own offer with the other side's last description instead.
- **Sometimes H.264 makes no picture at all in the iOS simulator**, and then never does: in 3 of 60 connections of a plain page, and in 1 of 35 of this
  library that could use nothing else. It was in none of 35 that could choose, for which iOS lists H.264 first, in none of 20 with VP8, and in none of 95
  with H.264 on an Android phone. The pictures get as far as the encoder. Waiting and another source didn't help, nor did `sendPictures` once more, so
  the other side sees nothing for as long as the connection lasts. Another offer helped in 2 of 3, and turning the line off and on in new offers in the
  third. Whether a real iPhone does it isn't known.
- **H.265 on iOS never worked.** With two videos in the simulator, the web view sometimes changed one from H.264 to H.265, in 3 of 25 tries. That
  encoder never made a key frame, however often the other side asked, so the video never showed, and restarting it didn't help. The library leaves
  H.265 out: in 40 more tries without it, both videos always showed, also when the web view changed to VP8 instead.
  Until 0.11.3, that was only so in its own descriptions, so it could still happen if a page that has H.265 made the offer.
- **To be tried on an iPhone**: all of it, first the real camera, H.265 and what happens in the background.

**Chromium can lose what's in a channel that closes early**, today's Chrome 159 too, and a plain web page as well. If a packet gets lost, the other side
can hear of the channel, its message and the close at once, or before it's connected itself, and then it throws the message away. So the page closes
a channel with something in it 1.5 seconds after it opened at the earliest, and says so where this side wasn't connected yet. What's left, with every
tenth packet lost on purpose, is 9 of 8,615 channels, 2 of them without a word; with 2% lost it was none of 10,800.

**A channel that closes loses what WebRTC hasn't sent yet**, and before Chrome 125 up to 2 MB of that aren't in the buffered amount. So the page waits
until nothing has gone out for 3 seconds, as WebRTC can be silent that long when packets get lost. Closing right after sending 5 MB on a congested line
lost some of it in 97 of 171 tries in Chrome 124, and now in none of 127. After an outage, WebRTC takes that for the time an answer takes, and can be
silent for longer, so the page waits 3 times as long as the outage was. That kept everything after 8 seconds (160 tries), but **an outage of about 4
seconds is too short for the web view to tell**, and 10 of 272 closings then still lost something without a word. It was 132 of 215 before. Waiting for
that would make every closing some 18 seconds late. Chrome 69 and 74 have an older SCTP, which lost nothing, not after an outage either (108 tries), so
the page doesn't wait there. It does on iOS, whose web view doesn't say which WebRTC it has. Whether it loses anything there hasn't been measured, nor
whether the wait helps.

**Chrome 146 and later can't close a channel towards an older WebRTC if a packet gets lost**, in a plain web page either. If the last messages are still on
their way, the other side answers the question to reset the channel with "in progress", and has to be asked again. Until Chrome 145, WebRTC asked again under a
new number. Since 146, it asks under the same one, as the standard wants it, and WebRTC before Chrome 144 answers that from memory: "in progress", twice a second, for good.
Neither side ever hears that the channel closed, though every message arrives. Seen in the packets, with a web view of Chrome 159 and Google's library 1.3.10. The other way
round it works. So the page waits for the 3 seconds there too, which it didn't from Chrome 125 on, as nothing is lost any more by closing early.

Chrome 159 closing a channel, with the packets of the last messages lost for 0.3 to 3 seconds, or a single message on a line that loses each tenth packet:

| Never heard by the other side | End lost, by 143 | One message, by 143 | Either, by 159 |
|---|---|---|---|
| Plain page, once `bufferedAmount` is 0 | 66 of 80 | 9 of 80 | 0 of 160 |
| This library until 0.9.0, after 0.25 s of silence | 87 of 100 | 12 of 100 | 0 of 200 |
| After 1.25 s | 48 of 100 | 0 of 100 | 0 of 200 |
| After 2.25 s | 21 of 100 | 0 of 100 | 0 of 200 |
| After 3.25 s, as it is now | 0 of 300 | 0 of 300 | 0 of 600 |

By 124 and 131, it was none of 1,200 with it either, also after 5 and 8 seconds. Between two phones with a current web view, the wait isn't needed, but a page
can't tell what the other side has. Nor can one that listens do anything if a plain page closes too early.
Reported as https://issues.webrtc.org/issues/600653062.

**Before Chrome 80, a channel with an agreed id can lose what was sent last**, without a word, if the line lets nothing through for 9 seconds or longer while
it closes. After 10 seconds, the page takes it that the other side never opened the channel. Newer web views wait 25 seconds, with which messages arrived
after 9 and 12 seconds in Chrome 69 and 74 too. But with all of 0.4.1's waits, 7 of 12 full test runs on Android 9 failed or didn't end, with only this
one 3 of 12, and with 0.4.0 2 of 18. An app that can't connect any more is the greater harm, so closing is as it was in 0.4.0 there. The lock-up below
may have been the reason, so now that the page avoids it, the longer wait could be tried again.

**Closing can get stuck in Chrome 69 and 74** when packets get lost: no channel ever hears that it closed. All messages arrive, but the other side only
notices after some 47 seconds, with the `failure` "The other side can't be reached". With 5 MB sent right before closing, that was 13 of 2,722 closings
in Chrome 69 and 2 of 951 in Chrome 74, but none of 1,226 in Chrome 124. Closing the connection anyway doesn't help, as those two don't notice that
either (42 of 42 tries). So `deliversEveryChannelOnClose` accepts it before Chrome 80, and prints "closing got stuck".

**Chrome 124's data channels can stall**, in Android 15's emulator: when a side sends as fast as it can and packets are lost, now and then only one
message gets through every 8 seconds or so, for a minute or more, though the link is fine. A plain web page did the same without this library, in 2 of
254 tries of 20 seconds. Everything still arrives in the end. Android 10's wasn't tried, and Android 9's never did it, in 233 tries.

**Once, messages between Chrome 74 and 159 didn't all arrive within a minute,** in Android 10's emulator, with both sides connected and all offers answered: in `bothSidesOfferAtOnce`, where both
sides offer and restart ICE at the same time while they talk, once in 1,730 meetings. Nobody knows whether they were late, lost or never left, or whether it's Chrome's fault, as with 124
above. It isn't just the ICE restarts: one connection that talked all the time lost and stalled nothing in 20,949 rounds of them, nor did a plain web page in 19,947. The test says how many left and
came if it happens again.

**Chrome 69 can end the app when a web view's process ends**, if its web views are destroyed right in `onRenderProcessGone`: its `Chrome_IOThread` still
needs what goes with the last one ("pthread_mutex_lock called on a destroyed mutex"). It takes neither WebRTC nor this library: with two empty web views, the
app ended in 125 of 686 cases, and with this library in 51 of 485 when the process crashed and in 73 of 518 when it was killed. Chrome 74 and 124 had none of
4,371. Waiting helps, but not just for a moment: with a busy processor, it was still 17 of 516 after 20 ms and 2 of 963 after 100, and none of 1,249 after
300 or more. So `destroyAfterItsProcess` waits a second, with every version; with that, the library had none of 5,134. Don't make it immediate again.

**Chrome 69's WebRTC can lock up for good**, in Android 9's emulator: no connection of the app gets an offer or answer any more, until its last web view
is gone and Android starts a new process for them. If only Android 9 fails in CI, with "no offer or answer within 62 seconds" or "Waited 1m for the offer"
in many tests in a row, it's this. **One trigger is known: a connection that ends while its page asks for stats** (`getStats`). A plain web page does the same:

| While a page asks for stats | Tries | |
|---|---|---|
| its web view is destroyed | 235 | locked up in 6 of 6 runs, within 38 seconds |
| it closes its connection | 856 | in 3 of 6 runs, a page ran no script for a minute |
| it closes its channels first, then the connection | 578 | nothing |
| the other side closes channels or the connection | 1,880 | nothing |

The page asked every 10 ms for each channel that arrived, until WebRTC had really opened it. Closing right after opening some channels locked it up 11
times in 3,865 tries. Chrome 69 and 74 don't need the asking: without it, they lost none of 8,800 messages sent the moment a channel arrived, where Chrome
124 lost 600 of 650. So the page doesn't ask there, and closes only once other questions, such as those of `stats()`, are answered.
That made it none in 9,365 tries. Chrome 74 and 124 didn't lock up in some 2,300 tries each.

**The page gave up waiting for the answer after 400 ms until 0.11.4, and that was the lock-up left in CI,** in `linesCanComeLittleByLittle`, which plays four voices and four videos at once. Its web view then took seconds to
answer. All 9 lock-ups in 48 runs were in the library's own `pc.close()`, 447 ms or more after the last question, and none of 220 closings less than 390 ms after one. In 24 runs with two plain pages there was none.
WebRTC's source says why: in Chrome 69, `RTCStatsCollector::WaitForPendingRequest` sleeps a millisecond at a time on the signaling thread until the answer is there, but the other half of the answer has to come through that
same thread, and Chrome's `JingleThreadWrapper` can't handle a message in between. The thread did just that each time: it slept, woke and slept again. The source is the same up to Chrome 73; 74 waits for an event and takes the answer itself.
So the page now waits as long as it takes and asks nothing more meanwhile. With that it was none in 32 runs, and 5 in 32 without. It waited 19 times, for 3.5 s at most.

**Ending the web view doesn't help:** if it's destroyed while asking, the others lock up too, in 3 of 3 runs with plain pages after 8 to 17 times. Answers took up to 20 s on a slow emulator, and the app ends a closed page
after 30 s, so the page asks for more time every 10 s for as long as it runs. If it's stuck, so are all others already. What's asked of another connection in the same page does nothing, in 120 tries with
plain pages and 120 with the engine. Its `cut()`, which didn't wait at all, locked up in 2 of 3 runs, and in none of 3 since it waits.

**After a failure, the app ended the page after 500 ms, asked or not,** counted from when it told the page. But a busy page runs nothing for a while: with four voices and four videos on Android 9, a script took up to 4.7 s until the app
heard its answer, and a minute on an emulator that was too slow for the test altogether. So the page now counts the 500 ms itself, in all web views, and the app ends it once it says that it's done, or after 30 s.

**Pages that wait can pile up,** but only if the answers are slow. An app that connected and closed 20 times in a row, with sound and pictures on both sides, never had more than 4 pages, as without the waiting, and was as fast.
With each answer 25 s late, it had 22 pages at most, which took some 170 MB more, and connecting took 45 ms longer. All of them were gone 25 s after the last one closed. On a slower emulator, with each answer 45 s late, up to 14 pages were there and the first six connections took
0.5 to 1.3 s, but the later ones 1.7 to 14 s, as pages that wait still have their connection. All 60 worked. Without such made-up delays, the longest wait was 3.5 s.
In 20 full test runs each, 0.5.0 locked up twice, both times in a test that closes with a lot sent or with many channels, and the change never. That's too
few to say that there's no other trigger. Apart from that, one or two video tests failed in a run now and then, in 1 of 18 to 20 with each version: then
a page or its pictures hang for a minute, and all goes on after that. The next paragraph may be why.

**Chrome 74 makes every call wait if the processor can't keep up with audio and video.** Seen in Android 10's emulator, with 640x480 both ways and a busy
processor: WebRTC's worker thread runs all the time, its signaling thread waits for that one in the middle of a call, and the page for the signaling thread, and
with it all pages of the app. So nothing is locked up, but a call can take longer than the 20 to 60 seconds that a test waits. A plain web page without this
library has it too: a session that takes 1 second took up to 49. In the tests of `tiny-webrtc-compat`, two connections that sent to each other all the time made
it far worse. They were left over from tests that only played that Android ended a page. On slow machines, with 4 or 8 busy loops:

| Whole runs up to the sessions with video | 4 loops | 8 loops |
|---|---|---|
| with those left over | stuck in 4 of 29 | 17 of 19 |
| with each page closed | 0 of 28 | 0 of 22 |

An app doesn't leave them over, as the page's connections go with its process. So tests have to end what they start, also a page that they play as lost
(`LostPage`). If tests with video get stuck again on Android 9 or 10, count the threads called `PacerThread` in the web view's process: each live connection with
audio or video has one.

It's the same with Chrome 69, Android 9's, and with sound: under load its pages stand still for 10 to 17 seconds at a time, and Android's log has "UDP send of 107 bytes failed with error 11"
thousands of times a minute, once for nearly every packet of a voice, instead of some dozens. That's how to tell it from a fault. With 6 or 10 busy loops, 10 of 24 calls with four people
stopped like that, and 10 of 24 in a plain page without this library. It's what failed `takesAWholeCall` in CI: its tests come early, and after its start an emulator's processor is
taken by Android and Google's apps. Later the same call passed 1,676 times. So CI waits until that's over (`servers/await-calm.sh`): then none of 6 runs had such errors, and 5 of 6 without waiting.

**iOS often doesn't say goodbye without a data channel.** The one packet that tells the other side that a connection was closed was never sent in the
simulator in 20 of 68 closings, and with eight at once it didn't arrive in 244 of 286. The other side then notices after 16 seconds. It made no difference whether the page that
closed stayed for a while. Chrome 124 sent it 767 of 767 times. With a data channel, the page closes that first, which always arrives,
unless one of its lines had ended before: then nothing came in 2 of 6 closings.

Calls that go on in the background need more than this library on both: a foreground service on Android, and on iOS the `audio` background mode; neither
has been tried.
