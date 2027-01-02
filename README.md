# tiny-webrtc

WebRTC data channels, audio and video for Android and iOS in Kotlin, with the WebRTC that's already on the device.

Every Android and iOS device has a full, regularly updated WebRTC implementation in its web view. tiny-webrtc runs a web page nobody sees and
gives you its connections as a small coroutine API, so your app doesn't have to include a WebRTC library of its own.

| | Added to an Android release app¹ | Encryption and protocols from | Needs |
|---|---|---|---|
| **tiny-webrtc** 0.12.10 | **0.1 MB** | the system's web view | a web view, Android 6+ |
| [DitchOoM/webrtc](https://github.com/DitchOoM/webrtc) 0.35.6 | 1 MB | its own Kotlin code | Android 9+ |
| [stream-webrtc-android](https://github.com/GetStream/webrtc-android) 1.3.10 | 44 MB (7 to 13 MB for one kind of processor) | Google's WebRTC, built in | |

¹ The APK of an app that only opens a data channel, less the same app without one; shrunk by R8, minSdk 28, December 2026. Audio, video, the
microphone and the camera add 0.04 MB, and only to apps that use them.

**It hasn't been tried on a real iPhone yet**, only in the simulator. That matters most for audio and video: calls, the silent switch, the background
and the real camera may behave differently there. On Android, it's tested on a phone too, but for its camera and microphone. [Everything that's still untried](#not-tried-yet)
is in one place.

**Some things are impossible with a web view**, such as connections that surely go on in the background, codecs or certificates of your own, and platforms
without a web view, such as tvOS. [Here's the whole list](#what-it-cant-do). DitchOoM/webrtc is a good choice for data channels there.

## Three ways to use it

| | It's for you if | Where | Adds² |
|---|---|---|---|
| **`TinyWebRtc`**, [described here](#use). Most apps want this one | you want a connection without learning WebRTC: it makes the offers and answers, and your app only carries them to the other side | Android, iOS | 117 KB, 158 KB with audio and video |
| [**`RtcEngine`**](#webrtc-as-the-web-has-it), the engine | you know WebRTC, and your app speaks a server's protocol, has several lines of audio and video, or sends one track in several connections | Android, iOS | 108 KB with the microphone and a view |
| [**`tiny-webrtc-compat`**](tiny-webrtc-compat/README.md) | your app uses Google's library (`org.webrtc`) already and should keep its code | Android | 109 KB, 136 KB with audio, video and the camera |

The first two are in the same artifact, and an app only gets the code of what it uses.

² To an Android release app, measured as above.

**Contents**

- [Install](#install), [Use](#use)
- Connecting: [Trickle ICE](#trickle-ice), [When the network changes](#when-the-network-changes), [Other servers during a call](#other-servers-during-a-call), [Only TURN servers](#only-turn-servers), [Stats](#stats)
- Messages: [More channels](#more-channels), [Channels with an agreed id](#channels-with-an-agreed-id)
- Sound: [Audio](#audio), [The app's own sound](#the-apps-own-sound), [Dial tones](#dial-tones), [Sound as samples](#sound-as-samples)
- Pictures: [Video](#video), [A video's pictures](#a-videos-pictures), [The app's own pictures](#the-apps-own-pictures), [Sharing the screen](docs/sharing-the-screen.md)
- Calls: [Codecs and limits](#codecs-and-limits), [One video in several sizes](#one-video-in-several-sizes), [Group calls](#group-calls), [Encrypted from device to device](#encrypted-from-device-to-device)
- The engine: [WebRTC as the web has it](#webrtc-as-the-web-has-it)
- Limits: [What it can't do](#what-it-cant-do), [Not tried yet](#not-tried-yet), [Good to know](#good-to-know)

## Install

```kotlin
dependencies {
    implementation("org.morethansolitaire:tiny-webrtc:0.12.10")
}
```

In a multiplatform project, add it to `commonMain` if you only build for Android, `iosArm64` and `iosSimulatorArm64`. Its only
dependency is kotlinx-coroutines. Android apps need Kotlin 2.2 or later, and iOS apps the Kotlin version it's built with
([gradle/libs.versions.toml](gradle/libs.versions.toml)) or later.

## Use

One side makes an offer, the other answers it, and your app carries the two texts between them however it likes: a server, a QR code, a
Bluetooth message. In the examples, `sendToOtherSide` and `receiveFromOtherSide` are your app's own functions for that.

```kotlin
val webRtc = TinyWebRtc(context) // on Android
val webRtc = TinyWebRtc()        // on iOS

val config = PeerConfig(iceServers = listOf(IceServer("stun:stun.example.com:3478")))
```

```kotlin
// the side that starts
val peer = webRtc.connect(config)
sendToOtherSide(peer.createOffer())
peer.acceptAnswer(receiveFromOtherSide())
```

```kotlin
// the other side
val peer = webRtc.connect(config)
sendToOtherSide(peer.acceptOffer(receiveFromOtherSide()))
```

```kotlin
// then, on both
peer.state.first { it != PeerConnectionState.CONNECTING } // OPEN, or CLOSED with the reason in peer.failure
peer.send("hello")
peer.send(byteArrayOf(1, 2, 3))
peer.incoming.collect { message ->
    when (message) {
        is Message.Text -> println(message.text)
        is Message.Binary -> println(message.bytes.size)
    }
}
peer.close()
```

- **Always `close()` a connection**, even one that never opened: it holds a web view until then, or until it closes by itself.
- The other side can be anything with WebRTC, such as a web page: `createOffer()` and `acceptOffer()` return a normal SDP with the ICE candidates in
  it. If the other side sends its candidates separately, give them to `addCandidate`; see [Trickle ICE](#trickle-ice).
- **There's no STUN or TURN server by default.** Without one, only devices that reach each other directly can connect, so usually ones on the same
  network.
- `send` never waits. When sending a lot, wait for `peer.bufferedAmount` to fall before sending more; with 16 MB waiting, `send` returns false.
  `bufferedAmount.first { it < 500_000 }` returns at once while that's so, so call `yield()` in such a loop too, or nothing else gets the thread.
- `close()` lets what you sent go out first, so you can send a last message and close at once. That goes on for as long as about 1 KB a second or more
  gets through, but for 10 minutes at most if it's less than 8 KB a second. **If a message matters, wait for an answer before you close**: on a slower
  line, it can be given up, as it is after a minute or two without anything getting through. Chrome before 100 and iOS before 16.4 can go
  on for up to those 10 minutes if only small packets get through, and the other side's connection stays open until then. Right after connecting, WebRTC can lose it if a packet of the connection's start got lost.
  The other side then has a `failure`, but this one only a line in its log.
  On iOS and Android, except with Chrome 125 to 145, the other side hears that you closed 3 seconds after the last message is out, and up to a
  minute later than that if packets got lost or the link was just down.
- **An app that ends without `close()`** leaves the other side with a `failure`, as what it sent last may be lost. The other side can only tell with
  Chrome 81 or later, or iOS 15.4.
- **In web views from around 2021, channels take turns** if much waits in several of them, as the web view could stop sending for good otherwise.
  That's so in Chrome 78 to 99 and iOS before 16.4, and takes nothing from your app but some speed: a small message can wait for some ten round
  trips, and until 400 KB of the other channels are out. If the line fails for some seconds meanwhile, it can still stop. The other side may have a
  newer web view; only the one that sends counts.
- `incoming` keeps messages in memory until you collect them, so none are lost, and gives each to one collector. Collect them as they come: if
  your app runs out of memory for them, the connection closes with a `failure`.
- The channel is ordered and reliable. `ChannelConfig` changes that, and its name.

### Trickle ICE

`createOffer()` and `acceptOffer()` look for ICE candidates, the ways to reach this side, for up to 2 seconds. To connect sooner, set `trickle`:
they return at once, and the candidates follow one by one.

```kotlin
val peer = webRtc.connect(PeerConfig(iceServers = servers, trickle = true))
sendToOtherSide(peer.createOffer())
launch { peer.candidates.collect { sendToOtherSide(it) } } // the last has an empty `candidate`
```

```kotlin
// for each candidate from the other side, before or after its offer or answer
val added = peer.addCandidate(IceCandidate(candidate, sdpMid, sdpMLineIndex, usernameFragment))
launch {
    try {
        added.await()
    } catch (ex: PeerConnectionException) {
        println("Not a usable candidate: ${ex.message}") // the connection goes on without it
    }
}
```

- An `IceCandidate` has the four fields of a browser's `RTCIceCandidateInit`, so a web page can give it to `pc.addIceCandidate`, and send what
  `JSON.stringify(event.candidate)` makes of its own. When that's `null`, there are no more: that's `IceCandidate("")` here.
- `addCandidate` keeps what comes before the other side's offer or answer until that's there. A web page doesn't, so collect `candidates` after
  sending the offer or answer, as above; they wait until then.
- Either side can trickle without the other: `addCandidate` always works.

### When the network changes

A phone that leaves its Wi-Fi loses the connection. An ICE restart gets it back on the new network, with everything that waits in the channels:
one side makes a new offer, and the other answers it. The library knows when, so your app only has to go on carrying offers and answers, on
both sides.

```kotlin
val peer = webRtc.connect(PeerConfig(iceServers = servers, restartTimeout = 60.seconds))
```

```kotlin
// on both sides, for as long as the connection is there
launch { peer.offers.collect { send(Offer(it)) } }
for (message in receivedFromOtherSide) {
    try {
        when (message) {
            is Offer -> send(Answer(peer.acceptOffer(message.sdp)))
            is Answer -> peer.acceptAnswer(message.sdp)
        }
    } catch (ex: PeerConnectionException) {
        println("Not used: ${ex.message}") // there's nothing to send; the connection goes on as it was
    }
}
```

- `state` is `INTERRUPTED` until the link is back, and `send` returns false. `offers` has an offer some seconds after the link went down, and
  again if that didn't help. If your app sees the network change before WebRTC does, call `peer.restartIce()` to have one at once.
- WebRTC gives up a link after 15 to 30 seconds. An ICE restart can still get it back within the `restartTimeout`, and then the
  connection closes with a `failure`. It's 0 by default, for apps that don't restart ICE. Set it on both sides.
- **Both sides can make an offer at once.** The one from the side that made the connection's first offer counts. That side refuses the other's,
  and the other takes its own back and makes a new one if it still needs to. Your app does nothing for it but catch the exception. A web page
  on the other side has to do the same: with "perfect negotiation", it's the polite one unless it made the first offer.
- Send offers and answers in the order you get them, and with `trickle`, candidates after their offer or answer. What gets there late or twice
  is refused. An offer that isn't answered comes again after 15 seconds.
- `createOffer()` makes a new offer too, whenever you like. It waits its turn behind the messages you gave to `send`, so keep
  `bufferedAmount` low if it has to be quick.

### More channels

A connection starts with one channel, which is what `peer.send` and `peer.incoming` use. Either side can open more at any time, before or after
connecting, each with its own name, reliability and messages. A large file in one doesn't hold up the messages in another.

```kotlin
// one side
val files = peer.openChannel(ChannelConfig(label = "files", protocol = "v1"))
files.state.first { it != PeerConnectionState.CONNECTING } // OPEN, or CLOSED
files.send(bytes)
files.close()
```

```kotlin
// the other
peer.incomingChannels.collect { channel ->
    launch {
        println("${channel.config.label} ${channel.config.protocol}")
        channel.incoming.collect { message -> /* ... */ } // ends when the channel closes
    }
}
```

- A `DataChannel` has the `state`, `incoming`, `bufferedAmount`, `send` and `close` that a connection has. `peer.channel` is the first one.
- Closing a channel sends what waits in it first, and leaves the others open. **The connection closes with its last channel**, so with the first
  one if there are no others.
- `incomingChannels` keeps channels, and what's sent in them, until you collect them. `close()` those you don't want.

### Channels with an agreed id

Some WebRTC libraries don't announce their channels, and need both sides to open them with the same id ("negotiated" channels). Give
`ChannelConfig` that id, and open the channel on both sides:

```kotlin
val peer = webRtc.connect(PeerConfig(channel = ChannelConfig(id = 0))) // the main channel, if the other side doesn't announce that either
val control = peer.openChannel(ChannelConfig(label = "control", id = 1))
sendToOtherSide(peer.createOffer()) // or acceptOffer
```

- **Open them before the first `createOffer()` or `acceptOffer()`**, on both sides: WebRTC drops what comes for an id that isn't open yet, and tells
  neither side. After that, `openChannel` throws. Another library on the other side has to have them open before it connects, too.
- An app with version 0.2.1 or older of this library can't be on the other side: it doesn't have such channels.
- If this library is on both sides, `acceptOffer()` throws when the other side has other ids. Open the missing ones and call it again.
- They aren't in `incomingChannels`. The name, order and reliability aren't sent either, so give both sides the same.
- An id can be up to 65,534, but old web views only take up to 1,023.
- **Before Chrome 80**, closing such a channel loses what was sent last if the line lets nothing through for 9 seconds or longer, and nobody is told.
  If a message matters, wait for an answer before you close.

### Audio

Data channels are all there is by default. For audio too, say so before connecting:

```kotlin
val peer = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true))) // or AudioConfig(), only to listen
peer.volume = 0.5 // of what the other side sends, at any time, from 0 to 1
```

```kotlin
// once there's an offer or answer, and the user has let the app use the microphone
try {
    peer.startMicrophone() // returns once it's sent
} catch (ex: PeerConnectionException) {
    println("Not heard: ${ex.message}") // the connection goes on without it
}
peer.microphone.collect { println(it) } // ON, SILENCED by the system, or OFF
peer.stopMicrophone()
```

- **Both sides need audio in the first offer and answer.** With this library on the other side, that side has to ask for it as well. Audio you don't
  ask for is turned down, so it isn't sent for nothing. The offer grows by 1 to 2 KB.
- **The microphone starts and stops at any time**, without a new offer. If the other side takes no audio, `startMicrophone()` throws, or the
  microphone stops when that side answers.
- **Permissions are up to your app**, and only the microphone needs any. On Android, add `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS` to the manifest, and
  ask the user for the first before `startMicrophone()`. On iOS, add `NSMicrophoneUsageDescription` to the `Info.plist`; iOS asks the user itself.
- **It's for apps on screen.** In the background, Android gives silence instead of the microphone after some seconds, and `microphone` is `SILENCED`
  until your app is back (from Android 10 on). iOS can end it: then it's `OFF`, and your app has to start it again.
- **Other apps' sound is up to your app.** On Android, ask for [audio focus](https://developer.android.com/media/optimize/audio-focus) if music
  should pause meanwhile, and set `volume` to 0 when another app gets it: the web view does neither.
- An open microphone puts an Android phone in call mode, which can change its volume and speaker. `startMicrophone(echoCancellation = false)` doesn't,
  but the other side may hear itself.
- **On iOS, an open microphone gives away the device's address**: offers made meanwhile, such as for an ICE restart, have its real one, which is hidden
  otherwise. [Only TURN servers](#only-turn-servers) keeps it from the other side.
- **On iOS, only one connection is heard at a time**: iOS pauses the others for as long as another one plays, and `peer.stats().audio.isPlaying` is false meanwhile. Once that one closes or has nothing
  more to play, the one that was heard before it goes on by itself. [Samples](#sound-as-samples) stop too meanwhile, and so does what you send
  with `sendSound`, except in a connection that plays nothing and has its microphone off. The app's own web pages count as well if they play
  a clip with its sound on, but not with a muted one or only an `AudioContext`. The library doesn't hear when such a page is through, so the connection stays silent until your app comes back on the screen,
  somebody joins the call or another connection ends. A page of yours that sets `navigator.audioSession.type = 'ambient'` before it plays pauses nothing; iOS then mutes it with the silent switch.
  To hear several at once, use [the engine](#webrtc-as-the-web-has-it), which plays all of its connections in one page.
- **On Android, about ten connections can be heard at once**, as all web views of an app have some ten sound outputs together. A connection that plays takes one, for all the voices in it, and
  [sending sound](#the-apps-own-sound), dial tones and [samples](#sound-as-samples) take others. The one that finds none is silent until one is free, and then goes on by itself within some seconds;
  `peer.stats().audio.isPlaying` is false meanwhile, and the log says why. So use a call server for more people, or [the engine](#webrtc-as-the-web-has-it), which takes one output for all of its connections. Before
  Chrome 92, one does for all that play.
- **On iOS, `volume` can only mute**: 0 does, and anything above plays in full, as iOS leaves the rest to the user.
- `peer.stats().audio` tells how loud the other side is, and whether it's playing.
- On Android with a web view before Chrome 92, a call has a gap of some 0.2 seconds when another call of your app ends, and it can go silent for good if your app also
  plays calls in web views of its own and closes one of those. Phones update their web view, but an old emulator or a device without Google Play may not.

### The app's own sound

An app can also send sound of its own, such as that of a video it shares, a synthesizer or a computer's voice. It takes no permission:

```kotlin
val peer = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true, sound = true))) // or without the microphone
// once there's an offer or answer
launch { peer.sendSound { nextSamples() } } // 16-bit ones of one channel, 48,000 a second; cancel it to stop
```

- **The other side hears it beside the microphone**, if that's on; each starts and stops by itself. On this device nothing is played, so an app that wants to
  hear it too has to play it.
- **Your function is asked for each block of samples**, a little before it's needed, and there's silence while it has none. Blocks can be of any length: with 100
  ms, a test took a quarter less processor time than with 20, but live sound is that much later.
- On an Android phone, live sound took some 0.3 seconds to the other side. If the connection sends video too, the pictures wait for it there, so that both
  fit: they came 0.1 seconds later, and it takes up to 15 seconds to settle. On iOS nothing waits.
- **It gets up to 128 kbit/s**, some seconds after it starts, as music sounds thin with the 30 that WebRTC gives a voice. If too much gets lost, or there's too
  little room beside the video, it's 30 again. Old web views, such as Chrome 74, stay at 30.
- **A held note can fade away on Android** after some seconds if the other side asks for DTX, which saves data during silence: WebRTC takes the note for noise.
  LiveKit asks for it unless your app sets `disableDtx` when it adds the track. A tone that changed ten times a second stayed as it was.
- `sendSound` throws if the other side takes no audio. When the connection closes, it returns.
- **An app has about ten sound outputs**, all its web views together. Each `sendSound` takes one until it ends, a connection that plays the other side one, one with dial tones another until it closes, one that
  gives samples one while your app collects them, and so does any page of the app that makes sound of its own (`AudioContext`).
  Beyond that, `sendSound` waits until one is free, and the device's log says so.
- On Android, it goes on in the background.

### Dial tones

For a telephone menu behind a gateway, a connection can send dial tones (DTMF):

```kotlin
val config = PeerConfig(audio = AudioConfig(microphone = true, tones = true))
…
peer.sendTones("1,4321#") // returns once they're over; a comma waits for 2 seconds
```

The other side hears nothing else of this one meanwhile. If that's a web view too, it can miss a tone now and then: in iOS's simulator 3 of 1,800, though their packets arrived.
Nobody has tried yet whether telephone gateways miss any. They need no microphone, and `sendTones` throws if the other side takes none. **They can't be encrypted**, so a connection
with [encryption](#encrypted-from-device-to-device) refuses them.

**Only set `tones = true` in an app that dials.** Once such a connection has sent any sound, it sends silence whenever there's nothing else, until it closes, as a receiver may cut dial
tones after a pause. That costs battery, some 14 kbit/s and one of the app's ten or so sound outputs.

If the other side is a gateway that offers Opus but tones only as `telephone-event/8000`, web views send them a sixth as long as asked. Then prefer the codec of telephones, with
`AudioConfig(codecs = listOf(AudioCodec.PCMU), tones = true)`.

### Sound as samples

An app can have what's heard as samples, such as to record it, show how loud it is, or turn it into text:

```kotlin
val peer = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true, samples = true)))
launch {
    peer.remoteAudios.value.first().samples.collect { block ->
        // block.samples: 20 ms of one channel, 16 bits each; block.sampleRate: mostly 48,000 a second; block.number: 0, 1, 2 …
    }
}
launch { peer.microphoneSamples.collect { … } } // while the microphone is on, as the other side gets it
```

- **Nothing is left out silently.** If your app is more than 5 seconds behind, the oldest blocks go, and the next `number` tells how many. The page collects them on
  a thread of its own, so a busy page loses none.
- **It costs little**: on a phone with Android 16, a tenth of one processor core for one voice and a third to a half for nine, and nothing while nobody collects.
- `volume` changes nothing about them, so an app can mute a voice and still record it. While nothing arrives, there's silence, and the blocks go on.
- **On iOS, none may come while another connection is heard**, as iOS stops the sound of all others. The log says so, and they go on once that one is through. What was said meanwhile is missing, and `number`
  doesn't tell.
- **It takes Chrome 66 or iOS 14.5.** In an older web view, collecting throws a `PeerConnectionException` that says so, and the call goes on. The oldest it was tried in is
  Chrome 69, which Android 9 came with.
- **It takes one of the app's ten or so sound outputs** while anybody collects, however many voices the connection has; [sending sound](#the-apps-own-sound) and dial tones take others. With twelve pairs
  of connections on a phone, three had sound. If there's none left, nothing comes until another one ends, and then it goes on by itself; after 6 seconds, the log says so.
- Tell people before you record them. The law asks for it in many places.

### Stats

`peer.stats()` tells how the connection is doing at that moment:

```kotlin
val stats = peer.stats()
stats.route                          // DIRECT, THROUGH_NAT or RELAYED (through a TURN server)
stats.roundTripTime                  // such as 25.milliseconds
stats.bytesSent                      // with everything WebRTC adds, and bytesReceived
stats.channels[files]?.bytesSent     // of the messages in one channel, and bytesReceived
stats.audio?.level                   // how loud the other side's audio is played, from 0 to 1; audioTracks has each if there are several
```

- **`null` means not known**: there's no connection yet or any more, or the web view doesn't say. A channel that isn't open isn't in `channels`.
- It never throws because of the connection, and never waits longer than 10 seconds, so you can ask at any time.
- `RELAYED` and `THROUGH_NAT` are certain. `DIRECT` means there's no sign of NAT, so it's mostly the same network; but with IPv6 it can be
  across the internet, and web views, above all on iOS, don't always notice NAT.

### Other servers during a call

A TURN password often runs out after some hours. Give the connection the new one, and restart ICE to use it at once:

```kotlin
peer.setIceServers(listOf(IceServer("turn:turn.example.com", user, newPassword)))
peer.restartIce() // takes a new offer, see "When the network changes"; without it, the next restart uses them
```

### Only TURN servers

The other side normally sees your device's address. To keep that from it, let the connection use nothing but TURN servers:

```kotlin
val config = PeerConfig(iceServers = listOf(turnServer), iceTransportPolicy = IceTransportPolicy.RELAY)
```

If none of the servers works, `createOffer()` or `acceptOffer()` throws once WebRTC has given up on them, and the connection closes with that
`failure`. With `trickle`, you have the offer or answer by then, so watch the `state`.

### Video

A connection can take one video from the other side, which can be a web page or another WebRTC app. Say so before connecting:

```kotlin
val peer = webRtc.connect(PeerConfig(video = VideoConfig()))
```

`peer.remoteVideo` has the video once the other side has said that it sends one. `VideoView` shows it, on Android and in UIKit:

```kotlin
val view = VideoView(context) // on iOS: VideoView()
peer.remoteVideo.collect { view.track = it } // on the main thread
```

In Compose, on both, `Video` shows it. That's in `org.morethansolitaire:tiny-webrtc-compose:0.12.10`, which needs Compose 1.12 or later:

```kotlin
val track by peer.remoteVideo.collectAsState()
Video(track, Modifier.aspectRatio(16f / 9))
```

In SwiftUI, put it in a view of your own. `TinyVideo` is only a name:

```swift
struct TinyVideo: UIViewRepresentable {
    let track: VideoTrack?
    func makeUIView(context: Context) -> VideoView { VideoView() }
    func updateUIView(_ view: VideoView, context: Context) { view.track = track }
}
```

- **Views come and go freely.** Moving, hiding or removing one does nothing to the connection, and several can show the same video.
- **Show something else while `track.size` is null**, such as the person's name. It's the size of the picture, and null before the first one and once none came for some 3 seconds. The view itself keeps
  the last picture then, as it can't know why: a browser that takes its camera away, or an app with a version of this library before 0.11.2, can leave the person on the screen, but a shared screen where
  nothing moves may come without new pictures as well, and so does a video in a short outage.

  ```kotlin
  val size by track.size.collectAsState()
  if (size != null) Video(track) else Text("The camera is off")
  ```
- **When the connection closes**, `remoteVideo` is null and its views are empty. While the `state` is `INTERRUPTED`, they keep the last picture.
- `view.scale` is `VideoScale.FIT` for the whole picture or `FILL` for no room around it. That room shows the view's own background, but is black in Chrome 90 to 94.
- The video is still received while no view shows it.

To send the camera too, say so in the `VideoConfig`, on both sides if both send:

```kotlin
val peer = webRtc.connect(PeerConfig(video = VideoConfig(camera = true)))
// once there's an offer or answer, and the user has let the app use the camera
peer.startCamera(CameraConfig(facing = CameraFacing.BACK)) // returns once it's sent
peer.localVideo.collect { ownView.track = it } // the camera itself, to show in a small view
peer.stopCamera()
```

- The camera can start and stop at any time without a new offer, and `startCamera` again changes to another one.
- **Once it's off, the other side sees black**, in any app or browser. The camera closes at once, and a black picture is sent for some 10 seconds, and longer if the network was away, up to a minute.
  Then nothing is sent any more, and an app with this library has null as `track.size` some 12 to 15 seconds after the end: it shows black until then. The same happens when `sendPictures` ends, and
  when your app leaves the screen, which took up to 1.3 seconds in the tests, also in iOS's simulator. If the network is gone for good, nobody can change what the other side shows: its app has to take
  the view away.
- **After `close()`, a browser at the other side can keep the last picture**, on an iPhone above all, so its script has to take the video away once the connection is over. With this library, it's gone.
- **Permissions are up to your app.** On Android, add `CAMERA` to the manifest and ask the user for it before `startCamera()`. On iOS, add
  `NSCameraUsageDescription` to the `Info.plist`; iOS asks the user itself.
- **It's for apps on screen.** The camera closes when your app leaves it, and opens again when it's back; `camera` is `PAUSED` meanwhile.
- `ownView.scaleX = -1f` on Android shows people themselves as in a mirror.
- **`CameraConfig` asks for 1280 by 720** unless you say otherwise. Stay with that on iOS if your app has a version before 0.11.3, where a larger camera stops for good some 15 seconds into a call.
  Now, one of up to 1920 by 1080 usually goes out with H.264, and a larger one may go on with VP8, some 15 seconds after its picture grew too large for that.

### A video's pictures

An app can have the pictures of a video too, such as to record it, run a filter over it or look for a face:

```kotlin
peer.remoteVideo.value?.frames?.collect { image ->
    // Android: an android.media.Image with RGBA pixels, only until this block is over; iOS: a CIImage
}
```

On Android, it can also have them drawn on a surface of its own, such as that of a `MediaCodec` or a `SurfaceTexture`, without having any pixels in memory:

```kotlin
launch { track.drawOn(encoder.createInputSurface(), 1280, 720) } // cancel it to stop
```

- **On Android, it costs as much as showing the video once more**: about half a processor core for 30 pictures a second on a phone, for 640x480 a little less and for 1920x1080 a little more. The log says so
  once. To only show a video, a `VideoView` is enough, and nothing runs while nobody asks for pictures.
- **Nothing waits.** If your app is slower than the video, it gets the newest picture and never those between.
- **Each picture is as large as the video is then.** After another size, the first one took up to 0.3 seconds on a phone; until then they come in the size before. `drawOn` keeps the size you
  give it, and fits the video into that.
- The colors are those a `VideoView` shows. `localVideo` has pictures as well.
- **On iOS, `frames` gives a `CIImage` for each picture**, the right way up, and there's no `drawOn`. From iOS 18 on, its `pixelBuffer` has the pixels as they were decoded, unless the picture
  had to be turned; before that, each is a JPEG, and there are fewer of them. A picture can be kept. Each is copied out of the web view, which takes more than showing the video:
  more than half a processor core for 1280x720. It has only been tried in the simulator of iOS 26.
- Both end when the video does. No activity is needed, and the screen can go off; [in the background](#good-to-know), it takes a foreground service.

### The app's own pictures

Instead of the camera, an app can send pictures of its own, such as a drawing, the camera with a filter, or the screen. It takes no permission:

```kotlin
val peer = webRtc.connect(PeerConfig(video = VideoConfig(pictures = true)))
// once there's an offer or answer
launch { peer.sendPictures { nextPictureAsJpegOrPng() } } // cancel it to stop
```

- **Your function is asked for each picture**, up to 30 times a second, and can take as long as it likes: the last one stays meanwhile. A mid-range phone sent 28
  a second at 720 by 1280, and 13 at 1080 by 2400.
- They can change their size at any time, as when a phone is turned. They arrive as large as they are, up to 16 megapixels, and rather fewer of them. On iOS, one of more than 9 megapixels takes some
  seconds more to get there at first, as it needs another codec.
- **Of the camera and the pictures, what starts last is sent**, and the other ends. `localVideo` only has the camera.
- **One that stays, such as a slide**, is sent again by itself. In the iOS simulator it took up to 4 seconds to arrive, as the encoder there waits for more; on
  an Android phone 0.2.
- `sendPictures` throws if something isn't a picture. When the connection closes, it returns.

**To share the screen on Android**, the app asks the user, runs a foreground service, and gives what it gets to `sendPictures`, and its sound to `sendSound`.
[Sharing the screen](docs/sharing-the-screen.md) has the code for both.

On iOS an app can only send its own screen and sound, as the system stops the web view while another app is in front. To send the screen and the camera at once, use a
connection for each.

### Codecs and limits

A connection can like some codecs better than others, and send no more than so many bits a second:

```kotlin
val config = PeerConfig(
    audio = AudioConfig(microphone = true),
    video = VideoConfig(camera = true, codecs = listOf(VideoCodec.VP9, VideoCodec.VP8), maxBitrate = 1_000_000),
)
…
peer.limitVideo(300_000) // such as while the phone pays for its network; null for no limit
```

- **Most apps should leave `codecs` alone.** Without it, a web view sends Opus, and VP8 on Android or H.264 on iOS, which every other one can play. Ask for another only with a reason:
  - `H264` if calls are long and heat or battery matter, as most phones have a chip for it, or if the other side needs it.
  - `VP9` if the network is slow and the phones are fast: it needs fewer bits for the same picture, and more work.
  - `AV1` needs the fewest bits and by far the most work, and few web views can send it.
  - For sound, `PCMU` or `PCMA` only for a telephone gateway that has no Opus. All but Opus sound worse and take more.
- **It's a preference, and doesn't rule a codec out.** Each side sends with the first codec in its own list that the other side takes, or, without a list, by the other side's. All others come
  after those, so a call never fails for it. `peer.stats().videoCodec` and `audioCodec` say what this side really sends with.
- **On Android, an app that doesn't name a codec or set a limit has no code for them**, so they cost it nothing. The same goes for dial tones and a video in several sizes.
- `webRtc.mediaSupport()` tells which codecs the device's web view has. Every one has `VP8`, `VP9` and all of `AudioCodec`.
- **If no picture comes out of the device's encoder**, this side goes on with the next codec after some seconds, and says so in the log; on Android only if the app names a codec. That was so for `H264` with small pictures on
  Android 13's emulator.
- A limit can change at any time and takes no new offer. The video gets there within some 2 seconds, and takes longer to go up again.

### One video in several sizes

A call server can hand each person the size that fits their screen and network, if it gets the video in several (simulcast):

```kotlin
VideoConfig(
    camera = true,
    layers = listOf(VideoLayer("f"), VideoLayer("h", scaleDownBy = 2.0), VideoLayer("q", scaleDownBy = 4.0)), // the names your server has for them
)
```

- Up to three, the largest first. A side that takes only one, such as another app with this library, gets the first.
- A limit is for all of them together. The small ones get their bits first, and the large ones aren't sent when there are too few.
- **It takes a web view with Chrome 91 or later**, which phones have, as they update theirs. Older ones send the first size only, and the log says so; `mediaSupport().layers` tells.
- It can't be combined with [encryption](#encrypted-from-device-to-device) yet.
- WebRTC leaves out the large sizes of a small picture by itself: three need some 960 by 540.

### Group calls

In a call of several people, a server usually sends you everybody's video and sound on one connection. Say how many you want at most, up to 32 each:

```kotlin
val peer = webRtc.connect(
    PeerConfig(audio = AudioConfig(microphone = true, maxIncoming = 16), video = VideoConfig(camera = true, maxIncoming = 9)),
)
peer.remoteVideos.collect { tracks -> /* a VideoView for each */ }
peer.remoteAudios.value.find { it.streamId == anna }?.volume = 0.3 // they all play by themselves
peer.stats().audioTracks // how loud each one is
```

- **Whose is it?** Servers differ: some say in their own messages which `track.mid` is whose, as Janus and Cloudflare do, and others make the
  `track.streamId` from it, as LiveKit does.
- It's tested with [Janus](https://github.com/meetecho/janus-gateway) 1.1.2 and [LiveKit](https://github.com/livekit/livekit) 1.14.1, on an Android emulator only. LiveKit takes what you send on
  another connection than the one it sends the others on, and so does the video room of Janus.
- **People come and go with new offers of the server**, for `acceptOffer`. Once that returns, both lists are up to date.
- **A track is never somebody else's later.** If a server gives the line of someone who left to the next one, that's a new track, and the views of the
  old one go empty. The server has to stop sending the one before it offers the line to the next: pictures that still come after that would be shown
  under the new name.
- **Who gets a place is up to the server.** If it offers more than you take, the first ones get one, and nothing arrives for the others until one is
  free. To choose, ask your server to only send those you want.
- **Many servers offer no data channel.** `peer.state` is `OPEN` once you're connected then, though `send` returns false. Some, such as Janus,
  offer one that only opens when somebody sends in it. If you don't need any, `PeerConfig(channel = null, …)` never waits for one.
- **When the server closes the connection**, `peer.state` is `CLOSED` at once if there's a data channel, and usually at once without one. Only a single
  packet tells it then, and if that gets lost, this side notices once the link is lost, some 16 seconds later, and with a `failure`. So do old web views,
  such as Chrome 74, every time, and all of them if the server is just gone. A `restartTimeout` comes on top of that.
- **When your app closes a connection without a data channel on iOS**, its web view often doesn't send that packet at all. If the other side has to know
  at once, tell it the way you send your offers.
- `remoteVideo` is the first of all, and `volume` is for all voices together.
- **Two apps with this library send each other one video and one voice each**, as only a server offers several. You also only send one camera.
- An offer with over 100 lines is refused, whatever is in it, as it would keep the device busy for seconds.

### Encrypted from device to device

WebRTC always encrypts what goes over the network, but a server that passes a call on, as in most [group calls](#group-calls), can hear and see all of
it. With a secret that only the people in the call have, it can't:

```kotlin
@OptIn(UnreviewedEncryption::class)
val encryption = EncryptionConfig(EncryptionKey(secret)) // at least 16 random bytes, which everybody has
val peer = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true), video = VideoConfig(camera = true), encryption = encryption))
peer.remoteVideos.value.first().isDecrypted!!.collect { println(it) } // false: not encrypted, or with another secret, and not shown
```

It encrypts audio and video so that a server in between can't hear or see them. It's only as good as the way the app hands out its keys. The key has to
be random, not a password someone made up, and has to change when somebody leaves. **Nobody independent has reviewed this**, which is why it takes an
`@OptIn` in Kotlin; Java shows no such warning.

What it doesn't do:

- **It doesn't say who somebody is.** Without the key, a server can still leave frames out or repeat them, pass one person's off as another's, send you your
  own, and play those of an earlier call that had the same secret, and `isDecrypted` is true for all of them. Everyone with the key can decrypt all of it, and
  could pass as someone else in the call. So take a new secret for each call. If everybody also sends with a secret of their own (see below),
  `track.keyIndex` tells whose it was, as far as you trust those who have the secrets.
- **It doesn't hide the call**: who is in it, when, for how long, and how much is sent. How large the packets of a voice are can hint at what's said.
- **Some of it stays readable**, as WebRTC and servers need it: the codec, the size of the pictures, which of them are whole ones, which way up they are,
  whether it's a screen or a camera, and the first bytes of most frames; in H.264 everything before the picture itself, such as its settings. So does how
  loud a voice is, which WebRTC writes next to it 50 times a second, as servers use that to tell who's speaking.
- **Messages in data channels aren't covered**: a server they go through can read them, unless the app encrypts them itself.

How it works:

- **Nothing goes out or is played as it is**, whatever goes wrong: without a key nothing is sent, and if the encryption fails, the connection closes with a
  `failure`, half a minute later if the web view lost what encrypts without a word. In web views that can't encrypt, which are those before Chrome 109,
  `createOffer()` and `acceptOffer()` throw.
- **On iOS, only the engine, from 26.0**: a `TinyWebRtc` connection with an `EncryptionConfig` still closes with a `failure` there. The engine's `connect(encrypts = true)` encrypts from iOS 26.0, tried only in the simulators of 26.0, 26.1, 26.2, 26.4 and 26.5, not a real iPhone; below 26.0 it throws.
- **To change the key during a call**, give everyone the next one with `peer.setEncryptionKey(EncryptionKey(next, index = 1), isUsed = false)`, which only
  decrypts with it. Once everybody has it, call it again without `isUsed`, and then `peer.removeEncryptionKey(0)`. Each returns once it's true: when
  `setEncryptionKey` does, nothing is encrypted with the old key any more.
- There can be 16 keys at once, so everybody can also send with one of their own. Each `index` needs its own secret: with the same one under two, a server
  could change which it was, and nobody would notice.
- With `EncryptionConfig()`, the key can come later; what the app starts to send waits for it. An `EncryptionKey` keeps its secret in memory for as long as your
  app holds it, or the `PeerConfig` it's in; what encrypts overwrites its own copy once the key is made, but the web view can keep the text it came in until it cleans
  up.
- **One secret is good for some 4 billion frames** in all, on all devices together. That's a month of 16 people talking and filming through a server, but only two
  and a half days if they all connect to each other, as each frame is encrypted for every one of them. A connection fails once it encrypted a sixteenth of
  that with one.
- An encrypted frame is 30 bytes longer, which is 12 kbit/s for a voice. On a phone, a video of 1280 x 720 each way took 8% more processor time, and no longer
  to arrive.
- **It has the format of [LiveKit](https://livekit.io)**, so people in a call with LiveKit's own apps understand each other, if those have the same secret as a text and
  the server is told that the tracks are encrypted (`encryption: GCM`). CI tries that with LiveKit's client for browsers. These are different here:
  - A secret needs 16 bytes. LiveKit takes shorter ones.
  - The key is made with PBKDF2, as LiveKit does it with a text. The HKDF its JavaScript client uses for binary secrets isn't there.
  - Keys only change when the app says so. LiveKit's can also be derived from the one before ("ratcheting"), which this doesn't follow.
  - AV1 and H.265 aren't used, as LiveKit's client for browsers can't encrypt the first either. For sound it's only Opus, as one byte of any other would be heard.
  - Frames that LiveKit's server adds unencrypted, which are silent or black, are left out. LiveKit's clients play them.

### WebRTC as the web has it

`TinyWebRtc` does the negotiating for you, with one line for audio and one for video. If your app has to do that itself, because it speaks a server's protocol, has several lines of audio
and video, or sends one track in several connections, there's the engine that `tiny-webrtc-compat` runs on: `RtcEngine`, with connections, transceivers, senders and tracks much like the
web's.

```kotlin
@OptIn(EngineApi::class)
suspend fun offer(context: Context, sendToOtherSide: (RtcDescription) -> Unit): RtcConnection {
    val engine = RtcEngine(context, object : RtcEngine.Events {}) // RtcEngine(events) on iOS
    val connection = engine.connect()
    connection.start(RtcConfig(listOf(RtcServer(listOf("stun:stun.example.com:3478")))), rollsBack = false, object : RtcConnection.Events {
        override fun onCandidate(candidate: RtcCandidate) { /* to the other side as well */ }
        override fun onState(state: String) { /* connected, failed and so on */ }
    })
    connection.addTrack(engine.microphone("my-voice"), streams = listOf("me"))
    val offer = connection.createOffer()
    connection.setLocalDescription(offer)
    sendToOtherSide(offer)
    return connection // connection.setRemoteDescription(answer) once that's here, and in the end connection.release() and engine.close()
}
```

`RtcVideoView` shows a track, on iOS too, much like `VideoView`; in Compose it's `RtcVideo`:

```kotlin
override fun onTransceivers(added: List<RtcTransceiver>, removed: List<RtcTransceiver>) { // in RtcConnection.Events
    added.firstOrNull { !it.isAudio }?.let { view.track = it.remoteTrack } // on the main thread
}
```

`track.frames` gives an app the pictures of any track, and on Android so does `track.drawOn(surface, width, height)`, as [those of a `VideoTrack`](#a-videos-pictures) do. On Android, there's none for some
0.2 seconds after another size.

A source gives tracks their pictures, such as a drawing, a filtered camera or the screen. On iOS, any `CIImage` can be one, and with it a `CVPixelBuffer`; on Android, your app makes the JPEGs itself, with an
`OwnPicture` of its own:

```kotlin
val source = engine.source()
source.hint(isScreen = true) // stays as large as it is on a slow network, with rather fewer pictures
connection.addTrack(engine.video("my-drawing", source), streams = listOf("me"))
val painter = EngineWorker() // one for all pictures; painter.end() in the end
source.draw(OwnPicture(image), painter) // for each new one; of those that come too quickly, only the last is sent
```

One that stands still is sent again by itself. iOS stops the web view a while after your app left the screen, and then nothing new is sent.

On iOS, all H.264 that the engine sends says that it's of level 5.1, also a small picture's, as WebKit sends nothing larger than 720 by 1280 otherwise, and `setTrack` can bring a screen at any time. Nobody
has tried that with the decoders of old phones. A side that asks for less than 3.1 gets what it asked for. Pictures of more than 9 megapixels, up to the 16 there can be, don't go out with H.264: leave it
out with `prefer` for those, as the engine doesn't change the codec by itself.

A source can have a camera instead, with the same permissions as [that of `TinyWebRtc`](#video):

```kotlin
val camera = engine.source()
connection.addTrack(engine.video("my-camera", camera), streams = listOf("me"))
camera.start(id = "", isFront = true, width = 1280, height = 720, frameRate = 30, listener) // listener hears when it's open, paused, refused, lost or closed
camera.stop()
```

The `id` is for a certain camera: Android's own, or on iOS the `localizedName` of an `AVCaptureDevice`. Off the screen, the camera is paused, `onPaused` says so, and it goes on by itself. On iOS, only one
source can film at a time: when a second one starts, the first hears `onLost`.

**Up to Chrome 93, the first of the lines can't really end**, as the web view would refuse all later offers. `RtcTransceiver.stop` then lets it rest: for your app that's the same, but the other side
only sees it as inactive, and can put a new track into it, which your app gets as a new line. If the other side ends the first line, such a web view refuses its offers, unless this side's
`RtcConfig` has `max-bundle` as its `bundlePolicy`. It then takes only offers whose lines are all bundled.

**To hide a video, turn its track off** with `track.enable(false)`, which sends black for as long as it's off. From one iOS web view to another, in the simulator, the other side usually saw it after 0.4 to
0.8 seconds, but after up to 3.6 now and then, and mostly after 2 to 3 if the picture had stood still, such as a shared screen. Until then, it shows the last picture.

After `sender.setTrack(null)`, or once a source's camera stops, nothing more is sent, and the other side keeps the last picture until its app takes it away. That's so with the web's `replaceTrack(null)`
and Google's library too, and `TinyWebRtc` does it for you.

`track.addSampleListener` gives the sound of any track as samples, and `engine.addMicrophoneListener` what the microphone hears. With `engine.changeMicrophone`, called before the first
track and connection, an app changes what the microphone sends, such as to take out noise in its own way. Whatever it doesn't give back in time is sent as silence, never as it was, and the
log says so once if it's too slow for all of it. The sound is some 0.1 seconds later then: 110 ms on the one phone where that was measured.

On Android, a connection of `engine.connect(encrypts = true)` encrypts audio and video from device to device: it sends and plays only what goes through `RtcSender.encrypt` and
`RtcTransceiver.decrypt`. That takes a web view with Chrome 109. Dial tones can't be encrypted, so such a connection sends none, also while a cryptor is switched off: `takesTones` is
false, and so is what `sendTones` returns. **From 0.11.0 to 0.12.2 it sent them, readable for a call server in between.** It takes no rollback, no provisional
answer, and no offer while its own has no answer: those are refused, and it goes on as it was. **If both sides offer at the same time, that can leave them stuck:** this side can't take its offer back,
and if the other side ignores that offer, as an impolite side in the web's "perfect negotiation" does, neither gets an answer. What was agreed before goes on, but nothing new can be agreed any more. So
have only one side make offers, which the other can ask for one, or make a new connection once that happened. **Nobody independent has reviewed it**; [what such encryption doesn't do](#encrypted-from-device-to-device) goes for this one too.

**It's marked with `@EngineApi`, as any version can change it,** and there's far more to get wrong. What happens is told on the main thread, or on an `EngineThread` of your own.

| | Android | iOS |
|---|---|---|
| Data channels, audio, codecs, dial tones, stats | yes | yes, in the simulator |
| Showing a track, its sound as samples, changing the microphone's | yes | yes, in the simulator. H.265 is always left out, also if your app asks for it with `prefer`, until somebody has seen it work on an iPhone, as its pictures never came in the simulator |
| Counting frames | yes | yes, but some can be left out while the device is busy |
| Encrypting from device to device | yes, with Chrome 109 | yes from iOS 26.0, in the simulator; below that `connect(encrypts = true)` throws an `UnsupportedOperationException` |
| Pictures of your own | yes | yes, in the simulator |
| Cameras | yes | yes, one at a time, in the simulator |
| The pictures of a track as data, `frames` | yes, also `drawOn` a surface | yes, in the simulator |

## What it can't do

**Never, as the WebRTC in the web view belongs to the system:**

- **Choose the WebRTC**: its version, a fix or an experiment in it, or a codec of your own. Each device has what its web view has, so two devices can behave
  differently.
- **Choose the encryption**: a certificate or key you bring yourself, which ciphers are used, or a check of your own for a TURN server's certificate.
- **Choose the network**: which of the device's networks or ports it uses, or sending the packets some other way. You can only limit it to
  [TURN servers](#only-turn-servers).
- **Take back a candidate** that the other side already has, or set how often it checks the link. No browser can do that.
- **Go on for sure in the background.** The system may pause or end the web view. On iOS that also rules out app extensions, and so sharing more of the
  screen than your own app.
- **Run without a web view**: tvOS, watchOS, a server, and the few Android devices that have none.
- **Use several cameras at once on iOS**: it ends the first when a second one opens. Android hasn't been tried; there it may be up to who made the phone.

**Not built into `TinyWebRtc`, though a browser could do it:**

- Changing the settings of a connection there already is, other than its servers and limits. Make a new one instead.
- Moving a connection to another server or device, as when a call server hands a call over to the next. The new one's offers and
  answers are refused, as it knows nothing of the channels that are open. Make a new connection there instead.
- Provisional answers (`pranswer`), and taking back an offer. When both sides make one, it's sorted out by itself. [The engine](#webrtc-as-the-web-has-it) has both, as it leaves all that to
  your app, but not in a connection that encrypts.

If you need one of the first list, use a WebRTC library that brings its own. For the second, open an issue.

## Not tried yet

Tests can't tell how these go, so try them yourself before you rely on them, and please [say how it went](https://github.com/More-Than-Solitaire/tiny-webrtc/issues):

- **A real iPhone**, with anything. Everything about iOS here comes from the simulator, whose camera and microphone are made up. What it can't show: calls, the silent switch, the background, a second
  camera, and how much a phone has to work.
- **A call with a real Android phone's camera and microphone.** The tests use those of emulators, as nothing real may be recorded for a test. On a phone, they were only opened and closed again. That goes
  for `TinyWebRtc`, the engine and `tiny-webrtc-compat`, and most of all for phones with several lenses.
- **Google's own camera capturers in `tiny-webrtc-compat`**, which film when an app has a `VideoProcessor` or a `CapturerObserver` of its own: only with the cameras that emulators make up. So nobody knows
  yet whether a real camera's pictures are upright then, or how fast they come.
- **Sharing a real phone's screen**, with any of them.
- **A phone that changes between Wi-Fi and mobile data.** The tests only simulate that.
- **A phone call while your app plays or records** on Android: whether its sound comes back by itself afterwards.
- **Two cameras at once** on Android.

Messages, sound and pictures that an app makes itself, showing a video, reading its pictures, and encryption are tested on a phone with Android 16 as well.

## Good to know

- **In the background**, the system may pause or end the web view as it does any other. The connection then drops, or closes with a `failure`. On emulators of Android 9, 10, 12
  and 13, an app that was left went on with its messages, sound and pictures for the 5 minutes it was watched, with the screen off too. Android 15 froze it 10 seconds after
  another app took its place, and when it was back after 4 minutes, its connections had closed. With a
  [foreground service](https://developer.android.com/develop/background-work/services/fgs), it went on there as well. Makers of phones can be stricter.
- **On iOS**, the web view has to be in a window, or iOS pauses its script. tiny-webrtc puts it, one point in size, behind everything in your app's
  window, the first one if there are several, so make connections while your app is on screen. It doesn't work in app extensions.
- **On Android**, `WebView.pauseTimers()` anywhere in your app also pauses this page. A few devices have no web view: check `isSupported`.
- **Android's log** can have a line of a description that the web view can't parse, such as one with an ICE password. The web view's own process writes that,
  so an app can't stop it. This library logs no description, password or message.
- **A message can have 64 KB or 256 KB**, depending on the web view that gets it, and `send` throws if it's larger. `maxMessageSize` has the limit as soon as the connection is open. It's 65,536 bytes
  for Chrome before 100 and iOS before 16.4: those from Chrome 76 on take more, but can tear it if another message comes right after, and nobody is told. That was measured with Chrome 91, and is from
  the source code for the others. If such a web view makes the offer, it can't send more than that either, as browsers then answer with the same limit. If the other side has a version of this library
  before 0.12.1, or is a web page in such a browser, it doesn't say so: then stay below 64 KB yourself.
- **Empty messages** are lost in web views from around 2019. Phones update theirs, but an old emulator or a device without Google Play may not.
- **If the other side doesn't use this library** and closes a channel right after sending, web views up to Chrome 143 often never hear that it closed: `state` stays `OPEN` and
  `incoming` doesn't end, though every message came. That was so in up to half of the tries, and nothing tells the page. Have that side say which message is the last, or
  close once your app has answered it: in Chrome 124, that was heard in all of 2,701 tries. A second after its `bufferedAmount` is 0 isn't quite enough, as 1 of
  907 wasn't. This library waits by itself when your app closes a channel. It happens if a packet gets lost and that side has Chrome 146 or later, whose WebRTC doesn't get along with older ones there ([reported](https://issues.webrtc.org/issues/600653062)).
- **A web page that makes the offer**, and sends and closes the moment its channel opens, often loses that message: Chrome 159 receives it but doesn't
  hand it over, in some 6 of 10 tries ([reported](https://issues.chromium.org/issues/600429838)). Have the page wait for an answer before it closes, or for a second. This library waits by itself.
- **Web views from 2018** never say so if the other side isn't the one that its offer or answer was for: the connection stays `CONNECTING`, so set
  yourself a time limit. Nothing gets through to a stranger, and later web views close it with a `failure`.
- **Web views from 2018**, such as the Chrome 69 that Android 9 came with, still receive audio or video you didn't ask for, though it isn't played or
  shown.
- **Up to Chrome 93, a call with something other than this library can get stuck once its first line ends**, such as with `stop()` in a browser. `TinyWebRtc` only takes such an offer there if it was the
  other side that made the first one, with all lines bundled, as browsers do; otherwise it refuses that offer and all later ones. Ending any other line, or no longer sending in it, is fine everywhere.
  By the source of its WebRTC, iOS before 15.4 gets stuck in the same way, whoever made the first offer, and also if your app ends the first line with the engine. That was never tried, and nothing is done about it.
- **A page that ends the first line of a call has to pass on the candidates it finds then.** Browsers get a new address for the other lines, but `iceGatheringState` still says `complete` for a moment after
  `setLocalDescription`, and the offer has the old address. Without the new one, the call only goes on if the page can reach this device directly, which it can't behind a NAT. That's so in today's Chrome too.
- **Up to Chrome 94, an offer that says `a=setup:active` is refused**, though the standard allows it. Browsers and Google's library say `actpass`, and so should the other side.
- **Android 11 or later with an old web view** can't connect if your app targets SDK 30 or higher: Android refuses what the web view needs to find
  the device's addresses. That's so with Chrome 83, which Android 11 emulators have, and not with Chrome 91. `createOffer()` and `acceptOffer()` then
  throw after about a minute. Phones update their web view, but a device without Google Play may not.
- **Devices on the same network** may not find each other without a STUN or TURN server. As in a browser, the web view can hide the device's
  address behind an mDNS name, which some networks don't pass on.
- **Android 17**: apps that target it need the `ACCESS_LOCAL_NETWORK` permission to talk to devices on the local network.
- Android's WebView sends Google anonymous usage statistics. To turn that off for your app, add this to the `<application>` of your manifest:
  `<meta-data android:name="android.webkit.WebView.MetricsOptOut" android:value="true" />`

The page has no address (one that encrypts, gives samples, or can use the microphone or the camera has `https://tiny-webrtc.invalid`, which leads nowhere), a content security policy that blocks everything but its own script, and can't load or go to anything else. What you send,
and what the other side sends, is never run as a script. All of this holds for the engine and `tiny-webrtc-compat` too.

## Tested on

CI runs the tests on emulators of Android 9, 10, 12 and 15 and on an iPhone simulator, in their real web views, and names those that an old web view leaves out. Android is also tested on a phone.
[What nobody has tried yet](#not-tried-yet) has a list of its own.

It was made for [Tabs Lite](https://github.com/More-Than-Solitaire/Tabs-Lite), to show guitar tabs in a TV's web browser.

## License

[Apache 2.0](LICENSE)
