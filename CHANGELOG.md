# Changelog

## 0.13.0 (2027-01-02)

**On iOS, the engine now encrypts audio and video from device to device, as on Android,** from iOS 26.0 on. This was only tried in the simulators of
iOS 26.0, 26.1, 26.2, 26.4 and 26.5, and never on a real iPhone.

- **On iOS 26.0 and later, the engine's `connect(encrypts = true)` encrypts:** the same encryption as on Android, LiveKit's format, when an app asks for it.
  Below iOS 26.0 it throws an `UnsupportedOperationException`, as before.
- **`TinyWebRtc` still doesn't encrypt on iOS:** a connection with an `EncryptionConfig` closes with a `failure` there.

## 0.12.10 (2027-01-02)

### Fixed: video could stop for good on a phone

- **A sender that got a new cryptor again and again could stop sending video for good,** and the other side's picture froze. On a phone with Android 16, that took 6 to 28 cryptors. A call that keeps its cryptor went on.
  - **Who:** apps that give the same sender one cryptor after another, with the engine's `RtcSender.encrypt` or with `FrameCryptor` in `tiny-webrtc-compat`, both since 0.11.0. Switching one off and on again and again,
    or to a key it doesn't have, could do the same; we didn't try that. Changing the key of the cryptor that's there with `setKey` is the better way to change keys anyway. `TinyWebRtc` has no cryptors to change, and we
    haven't seen it there.
  - **Why:** the encoder in a phone has only a few buffers. Pictures that the library held back while it changed cryptors kept theirs for too long, until none was left. Now they give them back at once.
  - **Nothing went out that wasn't encrypted,** and nothing more is sent now either: in 10 seconds of pictures that were held back, in Chrome 159 on a phone, no packet went out, before and after this.

## 0.12.9 (2027-01-01)

### Security: please update if your app encrypts

This is only on Android and only in connections that encrypt: those of `TinyWebRtc` with an `EncryptionConfig`, of the engine with `connect(encrypts = true)`, and of `tiny-webrtc-compat` with a `FrameCryptor`. On iOS,
the library doesn't encrypt yet. We found it ourselves, and don't know of anybody who used it.

- **A call server could have a line go on without encryption,** in all versions up to 0.12.8: with offers made for that, it could get the sound or pictures that your app sends in that line as they are, and have your app play some that aren't
  encrypted.
  - **How:** web views up to Chrome 146 take the lines of an offer one by one. If they refuse one of them, what they did for the lines before it stays done. A line that was turned down there could come back later without what encrypts.
  - **When:** what your app sends in that line goes out plain only once it changed what it sends there, such as the microphone or the camera; until then nothing went out, and muting and unmuting alone sent only silence, as far as we saw. What the other side sends in the line could be played without being decrypted straight away.
  - **How we know:** we saw it in web views with Chrome 133 and 144: what the app sent in that line arrived unencrypted at the other side, and plain sound and pictures from the other side were decoded. By WebRTC's source, it's the same
    in all eight versions between Chrome 104 and 146 that we read. In Chrome 159 everything stayed encrypted. We didn't look at Chrome 147 to 149.
  - **Who:** whoever carries both the offers and answers and the sound and pictures, which is mostly a call server. Nobody else on the way, as WebRTC encrypts everything up to that server. `TinyWebRtc` tries each offer and answer on a
    connection of its own first, which stops many bad ones, but not this: a fresh connection takes it, as it has none of the lines it would clash with.
  - **Now** a connection that encrypts ends if the web view refuses an offer or answer that turns down a line in use, and takes no other one after that.
- **Your app's own offer could lose the encryption the same way,** if it turned a line in use down and took it up again without stopping the line. Web views up to Chrome 146 then make the line anew without what encrypts, and the other side's
  sound or pictures in it could be played as they are. An honest app has no reason to do this — to drop a line it stops it — but the library now makes sure: a connection that encrypts refuses an offer of your own that turns a line in use down
  (`an offer that turns a line in use down`) before the web view gets it. Stopping a line, and turning one down in an answer, are left as they were. Seen in Chrome 133 and 144; Chrome 159 refuses such an offer itself.

Nothing changes in your app's code. Before, `setRemoteDescription` or `accept` only failed for a server's offer or answer like that, and the call went on. Now the call ends too, and the reason says
`A refused offer or answer turned a line down`; `setLocalDescription` refuses one of your own that turns a line in use down, without ending the call. Refused offers and answers that turn down nothing in use still leave the call as it was.

## 0.12.8 (2027-01-01)

### Security: please update if your app encrypts

This is only on Android and only in connections that encrypt: those of `TinyWebRtc` with an `EncryptionConfig`, of the engine with `connect(encrypts = true)`, and of `tiny-webrtc-compat` with a `FrameCryptor`. On iOS,
the library doesn't encrypt yet. We found it ourselves, and don't know of anybody who used it. Nothing that isn't encrypted was heard or seen: this is about sound from somebody who has your app's key.

- **A call server could make mute do nothing,** in 0.12.7. In 0.12.6 and before, sound that was muted could be heard without such a trick, see 0.12.7.
  - **How:** the library reads the offers and answers, and so does WebRTC. If a server wrote a line in an odd way, WebRTC could understand it differently, so the library didn't notice that the line had another source. If your app
    then muted it, turned it off or stopped it, it was still heard. What your app had muted before that stayed silent.
  - **And** in a line for sound in which your app only sends, the server could have its sound played as well.
  - **Who:** whoever carries both the offers and answers and the sound, which is mostly a call server. Nobody else on the way.
  - **What it couldn't:** hear or see anything your app sent, or have anything played that wasn't encrypted with your app's key.
  - **Now** the library refuses an offer or answer in which one of the lines that it goes by isn't written as the standards say. We held what it understands against what Chrome 159 does in 11,600 texts: in 0.12.7, 166 of them were taken
    and understood in two ways, and now none.
- If one of a line's candidates had the port 0, the library took the line for one that was turned down, and left out its last look at whether everything in it is kept back. We know of no way in which a server could have used that.

Nothing changes in your app's code. `setRemoteDescription` and `accept` now fail for such an offer or answer, with `One of its lines is written in an odd way` and that line, and the call goes on as it was. Only a
`PeerConnection` that answers ends with it, if it's the first offer. We held what 11 other projects write or test with against this, among them Firefox, Janus and LiveKit: nothing is refused that WebRTC takes. If yours is, please tell us.

### Other fixes

- **In connections that encrypt, an offer or answer whose lines end with a line feed only** ended the connection with `could be played without being decrypted`. The standard allows that, and now it's taken.
- **A very long offer or answer could keep the page busy for seconds,** and what your app did meanwhile, such as muting, only took effect after that. A call server or the other side could have done that on purpose, also in connections that
  don't encrypt, and in 0.12.7 too. In Chrome 159 on a computer, our scripts took 3 s for one of 100 KB, and with other texts 7 s or more in Node, which we didn't see in a web view. Now they take less than 0.2 s for such texts.
- **On iOS, a connection could say "connecting" for good though the call was up,** if your app stopped one of its lines after its offer was set and before the answer was. The same could happen with "disconnected" or ICE's "checking". iOS's web
  view goes on counting the transport that the line would have used. Now the state is that of what's in use. This is with the engine and `tiny-webrtc-compat`; `TinyWebRtc` wasn't affected.

## 0.12.7 (2026-12-31)

- **Encrypted sound could stay silent for good once the other side sent it from another source in the same line,** as some call servers do for another person: mostly if the old one still sent for a moment after the offer or answer
  that named the new one. On Android, with `TinyWebRtc`, the engine and `tiny-webrtc-compat`. Pictures and connections that don't encrypt weren't affected.
  - Now it goes on. `remoteDescription` still says the sources as the other side named them.
  - `setRemoteDescription` can take 0.2 s longer when a source changes, or 0.3 s on a busy device, and the line whose source changes can be silent for up to 0.2 s meanwhile. If the old source only sends again after that, the line can
    still be silent until the next offer or answer.
  - An offer or answer that changes a source and that the web view refuses for its sources, such as the same one in two lines, now ends the connection, and your app is told why. Before, it was only refused, and the call mostly went on.
  - This adds some 3.5 KB to apps that encrypt, and with what follows 0.3 KB to those with audio.
- **Sound that your app had muted could be heard again.** On Android, in three cases; in all of them, everything that was heard had been decrypted if the connection encrypts.
  - With the engine and `tiny-webrtc-compat`, if your app turned a track off, set its volume to 0 and turned it on again: it was as loud as before.
  - Also with these two, in 0.12.6 and before: a track of the other side's sound that your app had turned off could still be heard. In web views of Chrome 133 and of 134 before its last fixes, turning it off did nothing. In newer
    ones, up to today's, it was heard again once the page played it anew: when the line received again after a pause, or when the library looked for a free sound output because one of the app's connections had none. We
    measured in Chrome 159 on a computer that such a track is heard when it's played anew, and found in the library's code when it did that.
  - With all three APIs, in connections that encrypt: if the other side first offered a line without a source and only named it later, and then sent from another one that it didn't name. That one was heard, although the line had
    the volume 0.

## 0.12.6 (2026-12-31)

- **On iOS, a call stayed silent after another one had ended.** iOS lets one web page of an app be heard at a time, so a second connection pauses the first, and that one only went on when the app came back on the
  screen. Now it goes on by itself as soon as the other one closes or has nothing more to play, and so do its samples and what you send with `sendSound`. That's also so in a connection that plays nothing: iOS
  stops what it sends if its microphone is open. It's since 0.3.0 with `TinyWebRtc`, and also with the engine and `tiny-webrtc-compat` in apps
  that have several factories.
- **On iOS, a paused call took the sound from the one that was heard** when the app came back on the screen, or when somebody joined it. Now it waits until that one is through.
- On iOS, the log says when samples stop because another connection is heard.

## 0.12.5 (2026-12-31)

### Security: please update if your app encrypts

This is only on Android and only in connections that encrypt: those of `TinyWebRtc` with an `EncryptionConfig`, of the engine with `connect(encrypts = true)`, and of `tiny-webrtc-compat` with a `FrameCryptor`. On iOS,
the library doesn't encrypt yet. We found it ourselves, and don't know of anybody who used it.

- **A call server could still play sound of its own in an encrypted call,** in 0.12.4 and before. For 0.12.3 we wrote that nothing that isn't encrypted is decoded. That wasn't true in these cases:
  - **In lines that your app offered,** when the server answered, in the first answer or a later one, also if the app only sent in them or didn't use them yet. That's in web views of Chrome 133, 134 before its last
    fixes, and 138 to 144, with all three APIs.
  - **In a line that your app stopped** after `createOffer` and before `setLocalDescription`, while another line played. That's with the engine and `tiny-webrtc-compat`, in the same web views and also in newer ones,
    up to today's.
  - **Who:** whoever carries both the offers and answers and the sound, which is mostly a call server. Nobody else on the way, as WebRTC encrypts everything up to that server.
  - **What it could do:** have people in the call hear something that nobody with the key had said, also before your app had set a key.
  - **What it couldn't:** hear or see anything your app sent. That stayed encrypted. We saw no pictures shown this way.
  - **Now** the web view is told to keep all of it back before it plays anything of a new line, in a way that works in all these versions. We measured that in Chrome 133, 139, 142, 144 and 159 on a computer, and in web
    view 159 on a phone. Nobody tried it in Android's web views 133 to 144 yet.
- **What's left:**
  - WebRTC takes an answer in two steps, right after each other, and up to Chrome 144 it plays what a server sends before its answer from the first to the second, up to 60 ms on a busy computer. So a new line is now off until all of
    its answer is there, and neither the user nor your app hears that.
  - In Chrome 133, 134 before its last fixes, and 138 to 144, the web view still decodes what comes in a line that your app stopped between `setLocalDescription` and the answer. It has the volume 0 then: nobody hears it,
    and your app doesn't get it.

Nothing changes in your app's code. Two things you may see:

- While a line for sound is new, WebRTC's own logs and `chrome://webrtc-internals` say that your side receives in it, even if you only send. `localDescription` and what you give the other side say it as you chose.
- If your app only sends sound in a new line and the other side's answer doesn't receive it, you're asked for one more offer than before: `onNeeded` of the engine and
  `onRenegotiationNeeded` of `tiny-webrtc-compat` are called once more, and `offers` of a `PeerConnection` gives one more.

### Other fixes

- **A `FrameCryptor` could say `OK` while it was off,** if the app switched it off while a picture or some sound was still being encrypted. An app that had switched it on again by then could take that for the new
  start. Nothing went out for it that shouldn't have.
- **The streams of a track weren't named in lines that the other side had offered,** with the engine and `tiny-webrtc-compat`, if the app gave them with `setStreams` and not with `addTrack`: the other side then
  saw the track in no stream. It's since 0.9.0 in `tiny-webrtc-compat`, and since 0.11.0 in the engine. Now they're in the answer and in later offers.

## 0.12.4 (2026-12-30)

- **All connections of an app could fail at once with "The WebView crashed",** if one of them was closed, or one of its lines ended, right after something about its sound or video was set. That's a fault of
  WebRTC, which has it in Chrome 110 to 144 by its source. We saw the crash in 124 and 144, and pages that never answered again in 113, 119 and 124. It's gone from 145 on, and older ones and iOS don't
  have it. The busier the device, the likelier it was.
  - With the engine and `tiny-webrtc-compat`, it's since 0.11.0, after `setParameters`. With `TinyWebRtc`, it's since 0.11.0 after `limitAudio` and `limitVideo`, and since 0.6.0 in apps that send their own sound, as
    that sets the rate by itself. Apps that only use data channels never had it.
  - Now the page waits until it's set before it closes the connection, stops a line or takes the next description. That usually takes a moment, and 0.4 s at most: if WebRTC never says that it's set, it goes on all the same.
  - Nothing is sent, heard or recorded any longer because of that: the microphone, the camera and what's played are off at once, as before.
  - This and the next two add 1.1 to 2.3 KB to apps that use the engine, `tiny-webrtc-compat` or limits, and 0.1 KB at most to others.
- **A new track could stay unsent without a word,** with the engine and `tiny-webrtc-compat`, if the app had just stopped a line that it only received in: Chrome 159 refuses to add one then. Now it gets another line.
- **The last of several quick changes to how something is sent didn't always count.** After `setParameters` three times in a row, the second one stayed, such as an older bitrate. It's since 0.11.0, with the engine and
  `tiny-webrtc-compat`, and with `limitAudio` and `limitVideo` of `TinyWebRtc`. We saw it in Chrome 159. Those before 110 set it at once, by their source, so they don't have it.
  If several limits in a row are refused, the last one that was accepted counts again now, and not one that was refused.

## 0.12.3 (2026-12-30)

### Security: please update if your app encrypts

Both faults are only on Android and only in connections that encrypt: those of `TinyWebRtc` with an `EncryptionConfig`, of the engine with `connect(encrypts = true)`, and of `tiny-webrtc-compat` with a
`FrameCryptor`. On iOS, the library doesn't encrypt yet. We found both ourselves, and don't know of anybody who used them.

- **A call server could play sound and show pictures of its own in an encrypted call.** In 0.7.0 to 0.12.2 with `TinyWebRtc`, and in 0.11.0 to 0.12.2 with the engine and `tiny-webrtc-compat`.
  - **Who:** whoever carries both the offers and answers and the sound and video, which is mostly a call server. Nobody else on the way, as WebRTC encrypts everything up to that server.
  - **What it could do:** write its offers and answers so that the web view played what the server sent as it was, though nothing had encrypted it, and also before your app had set a key. People in the call
    could hear something that nobody with the key had said. In some cases, pictures could be shown too.
  - **What it couldn't:** hear or see anything your app sent. That stayed encrypted.
  - **Now** nothing that isn't encrypted is decoded in such a connection, whatever the offers and answers say, unless your app switches a cryptor off. If the web view can't be made to keep something back, the
    connection fails, and nothing is played before that.
  - **What changes for your app** with the engine and `tiny-webrtc-compat`: such a connection takes no `rollback`, no provisional answer, and no offer while its own is open. It refuses them with the reason and goes
    on as it was. If both sides offer at the same time, neither may get an answer, and nothing new can be agreed any more. So have only one side make offers, or make a new
    connection once that happened. `TinyWebRtc` sorts it out by itself, as before.
  - We measured the fault with the code of 0.12.2, not with each version before.
- **Dial tones went out readable,** in 0.11.0 to 0.12.2, with the engine and `tiny-webrtc-compat`. `TinyWebRtc` never sent any with encryption.
  - **Who:** a call server in between, and nobody else on the way.
  - **What it could do:** read which keys were pressed, if your app sent tones in such a call. If those were a PIN or a card's number, see them as known to whoever runs that server.
  - **What it couldn't:** hear or see anything else. Sound and video stayed encrypted.
  - **Now** such a connection sends no tones, also while a cryptor is switched off, as they go past what encrypts. `takesTones`, `sendTones`, `canInsertDtmf` and `insertDtmf` return false, and the log says why once. If your app
    needs tones, send them in a connection without encryption, or tell the other side the digits in another way that the server can't read.

This adds 6.5 KB to apps that encrypt with the engine or a `FrameCryptor`, 4.2 KB to those that encrypt with `TinyWebRtc`, and 0.1 KB at most to others.

### Also fixed

- **With the engine and `tiny-webrtc-compat`, the first candidate could come before the state `gathering`** on a busy device, as the web view tells of them in that order now and then, also today's. Now `gathering` always comes
  first, also after an ICE restart.

## 0.12.2 (2026-12-29)

Most of this is about old web views, such as the Chrome 91 that Android 12 has if it was never updated.

- **Sending could stop for good, without an error, if several channels had much to send at once.** Closing the connection then lost what waited. Now such channels take turns, so that the web view never has
  too much of several at a time. It's the web view that sends that counts, so the side that has an old one needs this version.
  - That's measured with Chrome 91: with four busy channels, most tries stopped, and none with the turns. Chrome 83 to 99 are known to stop, and 74 to 81 didn't. Chrome 78 to 82 and iOS before 16.4
    take turns as well, as their source has the same fault, but nobody has seen it there. All others send as before.
  - It costs some speed if several channels are busy, and nothing with a single one. A small message beside a large file takes a little longer on a fast line and arrives much sooner on a slow or far one.
  - `bufferedAmount` counts what waits for its turn, and `close()` still sends it.
  - It can still happen if the line fails for some seconds while several channels are busy.
  - This adds 3 KB to every app.
- **Up to Chrome 93, a call could get stuck once its first line had ended:** the web view refused every offer after that.
  - With the engine and `tiny-webrtc-compat`, ending the first line now lets it rest there instead. For your app it's as if it had ended; the other side sees it as inactive.
  - `TinyWebRtc` now takes an offer whose first line has ended, if the other side made the first offer too and bundles all its lines, as browsers do.
- **In Chrome 86 to 94, a line that the other side turned down looked as if it still sent something:** `remoteAudio` or `remoteVideo` had a track that never gave anything, and `startMicrophone` and
  the camera started for nobody.
- **On iOS, `transceivers` still had a line that ended**, with the engine, after both sides had agreed on that. Now it's gone, as on Android.
- **Before Chrome 88, a new track of the other side was lost if it used a line that this side had ended** with the engine or `tiny-webrtc-compat`. Now it's a new line.
- **In Chrome 91, a view for video was white before its first picture, and beside one that doesn't fill it.** Now that's black in Chrome 90 to 94, though a single white frame can still come first. In all others, it still shows the view's background.

## 0.12.1 (2026-12-29)

**If your app sends messages of more than 64 KB, please look at `maxMessageSize` before you do: it's now 65,536 if the other side has a web view that tears larger ones.** Those are Chrome 76 to 99 and iOS
before 16.4, where it was 262,144. `TinyWebRtc`'s `send` throws an `IllegalArgumentException` for a larger message, and the engine's and `tiny-webrtc-compat`'s return false.

- **Large messages could arrive in pieces, without a word.** If another message was sent right after one of more than 64 KB, on any channel, those web views could mix them up: the small one arrived with the
  start of the large one, and the rest as a message of its own. With two channels, the start was lost and the rest arrived as if it were a whole message. In Chrome 91, that was so for 10 of 61 messages
  of 200,000 bytes, and for up to 25 of 60 on a line that loses 5% of its packets, ordered or not. All versions have this.

  Those web views now say in their offers and answers that they take 64 KB at most, which other libraries and browsers keep to as well. If such a web view makes the offer, it can't send more either,
  as WebRTC answers with the smaller of both limits. Of 1,800 messages of that size, none was torn. That's measured with Chrome 91. For Chrome 76 to 99 and iOS before 16.4, it's from the source code
  of their WebRTC.
- **The side that has such a web view needs this version,** as only it can say so. An update at the side that sends isn't enough.
- **The error for a message that's too large says that it's the other side's limit,** and where to find it.

## 0.12.0 (2026-12-28)

**On iOS, the engine now films and sends pictures of the app's own, as on Android,** with one camera at a time. Still missing there is encrypting from device to device. All of this was only tried in
the simulator, which has a made-up camera, and never on a real iPhone.

- **On iOS, the engine sends pictures of the app's own:** `RtcEngine.source()` works there now, `OwnPicture(image)` makes one of a `CIImage`, and `EngineWorker()` a queue on which they're made ready.
- **On iOS, the engine sends pictures larger than 720 by 1280 with H.264 too,** where WebKit gave none of them, as 0.11.3 does for `TinyWebRtc`. Its video says that it's of level 5.1 for that, whatever
  its size.
- **On iOS, the engine always leaves out H.265 now,** also if the other side offers it, as 0.11.4 does for `TinyWebRtc`, since no picture arrives then. Asking for it with `prefer` changes nothing there any
  more, for what's sent and what's received, until somebody has seen it work on an iPhone.
- **On iOS, the engine opens cameras too:** `RtcVideoSource.start` works there now, with one camera at a time, as iOS ends the first when a second one opens. Its `id` can be the `localizedName` of an
  `AVCaptureDevice`.
- **The engine says when the system pauses a camera,** such as while the app isn't on screen, and that it goes on: `CameraListener.onPaused`, on Android too.

## 0.11.5 (2026-12-28)

**If your app closes a connection right after it sent something, please update: on a bad line, the last messages could be lost without a word.** The same goes if it has calls and may run on old devices, such as with Android 9: closing one could
stop all web views of the app.

- **If a closed connection is given up, the other side now has a `failure`.** `close()` lets what you sent go out first, but gives up on a line that lets nothing through. Until now, the other side then
  closed as if it had everything: that was so in 37 of 57 tries on an Android 12 emulator, on a line that let only small packets through. The failure says that what was sent last _may_ be lost, as nobody can tell for sure. Both the
  connection and its channels have it. It takes this library at both sides, in any version since 0.2.0 at the one that closes, and Chrome 81 or iOS 15.4 or later at the other. This side's log now has a line too.
- **An app that ends without `close()`, such as one that crashes or that the system stops, can now give the other side a `failure` too.** Until now, that often looked like a proper end. If your app shows an
  error for each `failure`, it may show one more often now. Browsers and other libraries that just end a connection still give none.
- **A closed connection has as long as it needs on a slow line,** if about 1 KB a second or more gets through. If it's less than 8 KB a second, it has 10 minutes at most. Web views that send the rest by
  themselves, which are Chrome before 80 and from 125 on, were ended after 30 seconds, even though much was still going out.
- **After several lost packets in a row, closing waits longer,** as WebRTC then waits up to a minute until it sends again. Closing could take that for the end, and what was left was lost. The same went for the time in which the
  system had stopped the app.
- **In web views before Chrome 74, closing a connection could stop all web views of the app for good,** as on Android 9 if its web view was never updated. None of them ran any script then, so no connection worked and
  none could be made, until the last web view was gone or the app started again. Those web views do that if a connection ends before they have answered a question for stats, which the library asks too. All versions since 0.1.1
  have this. Since 0.5.1, the page waited for the answer, but only for 0.4 seconds, and with much video the answer can take longer: a test with four voices and four videos stopped in 9 of 48 runs. Now the page waits for as long as it takes.
- **`tiny-webrtc-compat`: the first frame whose pixels an app read could be a blank one,** mostly black, from before the video had a picture. That was so if the web view took more than a second to show the
  first one, as on a slow device. An `EglRenderer` could draw it, and a frame that's sent on in another track went out like that. Now the app gets the first real one, or none if it takes more than 2 seconds.
- **On iOS, the engine gives an app the pictures of a track too:** `RtcTrack.frames`, as `VideoTrack.frames` does.

## 0.11.4 (2026-12-28)

- **Video from iOS sometimes never arrived at a web page that made the offer,** and nobody got an error: the connection stayed open, and the page got parts of pictures but never a whole one. All versions with
  video have this, which is 0.3.0 and later, if the page's offer has H.265, as Safari's does. In the simulator, one picture that stood still in 99 never showed, and in another run 2 in 5. One that moved never showed either.

  iOS's web view now and then gives up H.264, and goes on with the next codec that the other side's description has. With H.265, it never makes the whole picture that a video has to start with. The library
  left H.265 out of its own description only. Now the web view doesn't get to see it in the other side's either, and goes on with VP8. That was seen with pictures of the app's own, and the camera is sent the
  same way. Nobody has tried it on a real iPhone.
- **If you can't update,** let the app make the offer: then it never happened, in 96 tries, as the page only answers with what the library offers. Between two apps with this library, it can't happen.
- **With encryption, a connection closed at its first picture if the other side's offer had AV1 first,** with the `failure` "The codec av1 can't be encrypted". Nothing went out that wasn't encrypted. All
  versions with encryption have this, which is 0.7.0 and later. Now the side that answers leaves out what it can't encrypt, and goes by the app's `codecs`, as the side that offers did already.

## 0.11.3 (2026-12-28)

**If your app asks for a camera larger than 1280 by 720, or sends pictures of its own, please update: both could stop on iOS.**

- **A camera of more than 1280 by 720 stopped for good on iOS,** some 15 seconds into a call with a good network, and the other side kept its last picture. Nobody got an error. A camera's picture begins
  small and grows with the network, until it was too large. That was seen with 1920 by 1080. All versions with a camera have this, which is 0.3.0 and later, but only if the app asks for more than the
  1280 by 720 that `CameraConfig` has by itself.
- **Pictures of the app's own larger than 720 by 1280 often never arrived from iOS,** and nobody got an error either: `sendPictures` went on, and the other side saw nothing. That was so for 1080 by 1920,
  1080 by 2400 and 1920 by 1080, whether they moved or stood still, with the usual codecs. Sometimes, the web view went over to VP8 by itself, and they did arrive. All versions with `sendPictures` have
  this, which is 0.5.0 and later.
- Both were only seen in the simulator, as nobody has tried it on a real iPhone. Android sent these sizes on its emulators, with VP8.

  iOS's encoder for H.264 goes by what the other side's description says it takes, which in all browsers ends at 720 by 1280, and gives nothing of a larger picture. Now it's told that larger ones are
  fine, as browsers take them. Only your own device's web view sees that change of the description, but the video itself now says that it's of level 4.0, or 5.1 with `VideoConfig(pictures = true)`,
  instead of 3.1. WebKit and Chrome on a Mac play it. Nobody has tried it with the decoders of old phones.
- **If you can't update,** ask for a camera of 1280 by 720, and make your own pictures no larger than that, or 720 by 1280. If they have to be larger, send VP8 on iOS, with
  `codecs = listOf(VideoCodec.VP8)` in the `VideoConfig`.
- **If no picture comes out of the encoder on iOS,** the connection goes on with the next codec after some seconds, and says so in the log. Until now, that took `VideoConfig.codecs`, as it still does on Android.
- **On Android 12 and later, samples could never come, and a changed microphone could be silent for the whole call,** without a word: about once in 260 times if several sound outputs were opened at the same
  moment. Android then refuses to start one that was stopped too early, as Chrome does when it gets the script that takes the samples. Now it gets that before it runs. All versions with `track.samples`,
  `peer.microphoneSamples` or, in `tiny-webrtc-compat`, a `JavaAudioDeviceModule` whose samples the app takes or changes have this.
- **A picture that stands still, such as a shared screen, goes black sooner once its track is turned off,** in the engine and `tiny-webrtc-compat`. That took up to a second, and longer if the other side is
  an iPhone, which shows a picture only once some 8 more have come. The camera wasn't affected.

## 0.11.2 (2026-12-27)

**If your app sends pictures of its own, such as slides, please update.**

- **With an iPhone at the other side, 0.11.1 could still leave the last picture there** once a video ended, above all one that had stood still, such as a slide. That was never seen, but it came close: iOS
  shows a picture only once some 8 more have come, and in one of 20 tries in its simulator, only 9 black ones arrived before the video was taken away. Now black is sent for some 10 seconds instead of 2 to 6.
- So an app with this library hears later that no more pictures come: `track.size` is null some 12 to 15 seconds after the other side's video ended, and it shows black until then.
- **`tiny-webrtc-compat`:** an `EglRenderer` could end the app if its surface was gone while a frame still waited to be shown, with a `RenderSynchronizer`, or at `clearImage()`. Now that's left out, and
  the log says so. 0.11.0 and 0.11.1 have this, and so does Google's own.

## 0.11.1 (2026-12-27)

**If your app sends video, please update.**

- **Whoever turned their camera off stayed on the other side's screen,** as a still picture, for good. That was so after `stopCamera()`, once `sendPictures` ended, and while the app wasn't on screen. The
  camera itself was off, and nothing new was sent, but nothing took the last picture away either. All versions since 0.3.0 have this, on Android and iOS.

  Now the other side sees black instead, usually within a second, whatever app or browser it has; after the app left the screen, it took up to 1.3 seconds in the tests. The black is encrypted if the video was. If the network is away just then, it comes some seconds after it's
  back; if it stays away for more than a minute, only the other side's app can take the picture away.
- **If you can't update,** send a black picture of your own for as long as the video is off, which takes the camera's place: `sendPictures { blackJpeg }`, with `VideoConfig(pictures = true)`, from 0.5.0
  on. Before that, only closing the connection helps, and only if the other side's app takes its view away then.
- **If your app shows others,** hide the view while `track.size` is null. That protects them from older versions, and from browsers that take their camera away. [The README](README.md#video) shows how.
- On Android, the camera closes as soon as the app leaves the screen, and not 0.7 seconds later. It still goes on while the screen is turned. That goes for `tiny-webrtc-compat` and the engine too.
- In all else, those two behave as before, and as Google's library does: `setEnabled(false)`, which is `enable(false)` in the engine, sends black, while `setTrack(null)` leaves the last picture on the other
  side's screen. Both READMEs say so now.

## 0.11.0 (2026-12-27)

- **`sendSound` could wait for good and silence the microphone**, if the app had some ten sound outputs open already, such as in other connections that send sound or in web pages of its own. Web views give
  an app no more, and don't say so. Now it goes on by itself once one is free, the microphone is heard meanwhile, and the device's log says why it waits. All versions with `sendSound` so far have this.
- **On Android, a call could stay silent for good** if the app's web views had all of their ten or so sound outputs in use when it began: with ten other connections that play, or fewer that also send sound,
  dial or have pages with sound of their own. Nothing said so, and it stayed like that when outputs got free. Now such a call goes on by itself some seconds after there's one again, the log says why it's
  silent, and `AudioStats.isPlaying` is false meanwhile. All versions since 0.3.0 have this, and `tiny-webrtc-compat` since 0.9.0, where each `PeerConnectionFactory` that plays takes one.
- **An app can have the sound of a connection as samples**, such as to record or analyze it: `track.samples` of each remote audio, and `peer.microphoneSamples`, with
  `AudioConfig(samples = true)`. They come in numbered blocks of 20 ms, so an app that was too slow can tell that it missed one. It takes Chrome 66 or iOS 14.5.
- **An app can have the pictures of a video**, such as to record or filter it: `track.frames`, or on Android drawn on a surface of its own with `track.drawOn(surface, width, height)`. On Android it
  costs as much as another `VideoView`, and more on iOS, which the log says once.
- **On Android with a web view before Chrome 92**, a call could stay silent though its sound arrived: often if your app had closed another call right before, and always once
  another call was closed that had begun to play earlier. All versions so far have this, `tiny-webrtc-compat` with more than one `PeerConnectionFactory`. Now every call
  goes on playing, with a gap of some 0.2 seconds when another one ends.
- **Choose codecs**: `VideoConfig(codecs = listOf(VideoCodec.VP9, VideoCodec.VP8))` and the same for `AudioConfig`, the best first. It's a preference and doesn't rule any out.
  `ConnectionStats.videoCodec` and `audioCodec` say what's really sent, and `TinyWebRtc.mediaSupport()` what the device's web view has. If no picture comes out of the device's encoder
  for one, which some never say, the connection goes on with the next.
- **Send one video in several sizes** (simulcast), for call servers that hand each person the one that fits: `VideoConfig(layers = listOf(VideoLayer("f"), VideoLayer("h", scaleDownBy = 2.0)))`.
  It takes a web view with Chrome 91 or later; older ones send the first only. It can't be combined with encryption yet.
- **Limit the bits** that this side's audio and video take, from the start with `maxBitrate`, and at any time with `PeerConnection.limitVideo` and `limitAudio`.
- **Send dial tones** (DTMF), with `AudioConfig(tones = true)` and `PeerConnection.sendTones("1,4321#")`. They can't be encrypted, so they aren't there with encryption.
- **Give a connection other STUN and TURN servers**, such as with a new password: `PeerConnection.setIceServers`. They count from the next ICE restart on.
- **WebRTC as the web has it**, for apps that negotiate by themselves: `RtcEngine`, with connections, transceivers, senders and tracks. It's what `tiny-webrtc-compat` runs on, now also in
  Kotlin and on iOS, where it has no cameras yet. `RtcVideoView` shows a track, and `RtcVideo` in Compose; on Android, `frames` and `drawOn` give its pictures. It needs `@OptIn(EngineApi::class)`, as it can still change; [the README](README.md#webrtc-as-the-web-has-it) says what's there.
- **The engine gives the sound as samples and lets an app change the microphone's,** also on iOS: `RtcTrack.addSampleListener`, `RtcEngine.addMicrophoneListener` and `RtcEngine.changeMicrophone`. `RtcTransceiver.parameters()`
  has what both sides agreed on.
- **The engine encrypts audio and video from device to device,** on Android with Chrome 109 or later, for connections of `RtcEngine.connect(encrypts = true)`: `RtcSender.encrypt` and `RtcTransceiver.decrypt`. **Nobody
  independent has reviewed it.**
- What a connection does otherwise than asked is in the device's log, once for each thing.
- **If your app has classes of its own that implement `TinyWebRtc` or `PeerConnection`**, such as for tests, they need the new `mediaSupport`, `limitVideo`,
  `limitAudio`, `sendTones`, `setIceServers` and `microphoneSamples`.

### tiny-webrtc-compat

What an app that moves from 0.10.0 will notice. It has to change nothing.

**New; it was missing or threw.** An app that doesn't use it has no code for it. [What each takes](tiny-webrtc-compat/README.md#what-takes-more-work) is in the README, and the log says it once.

- **`FrameCryptor` of Stream's version encrypts audio and video from device to device,** in LiveKit's format. It takes a web view with Chrome 109, and **nobody independent has reviewed it.** While there's a key provider,
  nothing of a new connection goes out as it is that the app didn't switch off itself; [that differs from Stream's](tiny-webrtc-compat/README.md#encryption-with-framecryptor).
- `toI420()` gives the pixels of what arrives and of the camera, not on the main thread at first, for 0.5 to 0.8 of a processor core on a mid-range phone.
- `EglRenderer`, `SurfaceEglRenderer`, `VideoFileRenderer`, `YuvHelper` and `SurfaceViewRenderer.addFrameListener` work.
- A camera can have a `VideoProcessor` or a `CapturerObserver` of the app's own. **That has only filmed with the made-up cameras of emulators so far.**
- `AudioTrack.addSink` and `SamplesReadyCallback` give the sound as samples.
- The `AudioRecordDataCallback` of Stream's version changes the microphone's sound, which arrives 110 ms later then on a mid-range phone. If it's too slow for all of it, the rest is silence.
- Frames of one track can be sent on in a source of the app's own.
- `RtpReceiver.getParameters()`, `numTemporalLayers` and `ContextUtils` are there, and `RtpSender.getParameters()` has the codecs and header extensions.
- Google's and Stream's factories for codecs are taken, and stand for the web view's own.

**Different:**

- `adaptOutputFormat` counts for a camera that's already on. Until now, only what was set before had any effect, so a picture can get smaller now.
- `VideoSource.state()` is `INITIALIZING` until something films and `ENDED` after that, and its tracks follow, as with Google's library. Both were always `LIVE`.
- Dial tones last as long as asked. They were cut to a sixth, as Google's library does it.
- `createDataChannel` returns null for a label and a protocol of over 65,524 bytes together, which an old web view on the other side never heard of.
- `setFrameEncryptor(null)` and `setFrameDecryptor(null)` do nothing. They threw.
- The log names each setting of a `JavaAudioDeviceModule` that does nothing, once, and not only the first.
- It's 7 KB larger, also for an app with only data channels: 95 KB.

**Fixed:**

- Several renderers that came on the screen together could miss `setMirror`, `pauseVideo` or another track. 0.9.0 and 0.10.0 have this.
- An app could get stuck if its own frame's release callback waited for the thread that was sending the next one.
- The thread of a `PeerConnectionFactory` stayed for good if the system ended its page right after `dispose()`.
- `FileVideoCapturer` could end the app if it was disposed of while it read a frame. Google's own does that too.

## 0.10.0 (2026-12-26)

- **With a web view from Chrome 146 on**, a channel that your app closed right after sending could stay `CLOSING` for good, and the other side never heard of it, though every message
  came. It happened if a packet got lost and the other side has a WebRTC from before Chrome 144, such as Google's library for Android 1.3.10 or an older web view. All versions
  so far have this. Now a channel that was busy a moment ago closes only once nothing has gone out for 3 seconds, as it does already in Chrome 80 to 124.
- `tiny-webrtc-compat` can share the screen, send an app's own frames, choose codecs and send DTMF tones, with Google's own classes for them, such as `ScreenCapturerAndroid`,
  `SurfaceTextureHelper` and `JavaI420Buffer`. Its [README](tiny-webrtc-compat/README.md#moving-an-app-over) says how to move an app over from Google's library.
  **The screen has only been shared on emulators so far, not on a real phone.**

## 0.9.0 (2026-12-26)

- `tiny-webrtc-compat` has audio and video: senders, receivers and transceivers, the microphone, the camera, `SurfaceViewRenderer`, and what the other side sends. An app needs the
  permissions for the microphone and the camera, as with Google's library. Its [README](tiny-webrtc-compat/README.md) says what's different, above all that an app can show and send
  pictures but not read or change them. **The camera has only been tried on emulators and with made-up pictures, not on a real phone.**
- If an app gave up on its first `acceptOffer`, such as with a timeout, and went on with another offer at once, the web view could get both at the same time. With
  encryption, that could end the connection with "It names the sources of the line …". Now one waits for the other.

## 0.8.0 (2026-12-25)

- **On Android 9 without updates of its web view** (Chrome 69), the whole app could end when Android ended the web view's process while a connection was
  there, as it may do when memory runs short. In tests, that happened in one of seven to ten cases. Now the connection closes with a `failure`, as it
  does elsewhere. All versions so far have this.
- In web views from 2019, the first message of a channel could come before the channel was `OPEN`, so an app couldn't answer it at once.
- New artifact `tiny-webrtc-compat`, for Android: the API of Google's WebRTC library (`org.webrtc`) on the system's web view, so that an app can swap the
  dependency and keep its code. So far it has offers and answers, ICE, data channels and stats, and no audio or video; its
  [README](tiny-webrtc-compat/README.md) says what's different. Nothing changes for apps that use `tiny-webrtc` alone.

## 0.7.0 (2026-12-25)

An app can encrypt the audio and video of a call from device to device, so that a server in between can't hear or see them. Everybody in the call has the same
secret, and what can't be decrypted with it isn't played. It's LiveKit's format, so people with LiveKit's own client can be in the same call.

It's **off by default**, and **nobody independent of this project has reviewed it**, so an app that uses it says `@OptIn(UnreviewedEncryption::class)`. Connections
with it are refused **on iOS**, until it was tried on a real iPhone, and in **web views before Chrome 109**: they close with a `failure`, and nothing is sent unencrypted.

- `PeerConfig(encryption = EncryptionConfig(EncryptionKey(secret)))` switches it on. `PeerConnection.setEncryptionKey` and `removeEncryptionKey` change keys during a
  call. `isDecrypted` of `AudioTrack` and `VideoTrack` tells whether this side has the right key, and `keyIndex` which one that was. Data channels aren't covered;
  the README says what else isn't.
- **For code that implements the interfaces itself**, such as a fake in tests: `PeerConnection` has two new functions without a default, `setEncryptionKey` and
  `removeEncryptionKey`, which need the `@OptIn` too. One that doesn't encrypt can throw in both.
- Code that makes a `PeerConfig` has to be compiled again, but not changed.

Fixes besides:

- On iOS, a connection could stop without a word, still `OPEN`, if it was made while a window was in front that the app only had for a while, such as that
  of a video on the whole screen: the library's page was in it, and iOS suspends a page that's in no window. It's in the app's first window now, and moves
  to another if that one goes. If there's none, also when you connect before your app shows its first, it waits for one.
- The last messages of a channel could be lost if the other side didn't use this library and closed the channel right after sending them. Web views up
  to Chrome 143 can hand those over after they say that the channel closed. There, `incoming` now ends 0.3 s after the last message; `state` changes as early
  as before.
- On Android, a connection that began right after the app's last one ended could fail at once with "The system ended the WebView": Android may end the
  process of the last web view when the new one already uses it. Now its page loads again, once, if it hadn't started
  to work yet. Nothing the app asked for meanwhile is lost.
- An offer or answer that changes which side starts the encryption that every connection has, as only a broken server sends it, had a connection refuse every later one too. Now it's
  refused before WebRTC sees it, and the next good one is taken.

## 0.6.2 (2026-12-25)

**If your app uses the microphone or the camera, please update**, for the first of these. The last two were found with WebRTC's own tests of connections and
data channels; `loopback/upstream/channels.md` lists all of those, and which ones this library runs.

- **A microphone could be on though the app was told that it didn't start**: if the other side's offer ended the line for sound just as `startMicrophone` ran, that threw,
  but the microphone went on recording, and the other side heard it in the next line. The same way, a camera stayed open, though it wasn't sent. Now both stop.
- A connection or channel that the other side closed could end with the `failure` "The other side closed it before this side was ready", though it had
  been open for long and nothing was lost. Some web views never say that this side is connected too, so the library now looks itself.
- The same `failure` was missing when the other side sent something and closed the whole connection before this side was connected, though what it sent was
  lost.
- An offer or answer that WebRTC finds bad only once it uses it, such as one damaged on its way, had a connection refuse every later one too. Now the
  next good one is taken. Candidates of an offer that was refused are refused as well, and don't wait forever.
- On Android, a connection that the app keeps no reference to could stop without a word, though it was open. Now it goes on until it's closed. An app that
  forgets to `close()` a connection keeps its web view with it.

## 0.6.1 (2026-12-25)

Fixes found with WebRTC's own tests of audio and video.

- A connection stopped without a word, still `OPEN`, when the other side ended the first of its lines in a new offer, as `transceiver.stop()` in a browser
  can do, and this side answered without `trickle`. One that needs no channel (`PeerConfig.channel = null`) closed instead.
- When both sides made an offer at the same moment, such as for an ICE restart, the other side's video stood still from then on in today's Chrome.
  In web views from before 2020, a candidate that got there before the answer was lost.
- A device whose web view is older than Chrome 71, such as Android 9 without updates, couldn't answer an offer of a browser of today.
- `remoteVideo`, `remoteVideos` and `remoteAudios` are empty by the time `state` is `CLOSED`, not a moment later.
- In web views from 2019 and before, `startMicrophone`, `startCamera`, `sendSound` and `sendPictures` waited, or sent for nothing, if the other side had
  ended the line. Now they throw.

## 0.6.0 (2026-12-24)

An app can send its own sound, so a shared Android screen can have its sound too. Like all audio and video, that **hasn't been tried on a real iPhone**,
only in the simulator.

Code that uses `AudioConfig` has to be compiled again, and what implements `PeerConnection` itself has to change.

- `PeerConnection.sendSound` sends the app's own sound, beside the microphone if that's on, with `PeerConfig(audio = AudioConfig(sound = true))`. It takes no
  permission. The README has an example that sends the sound of a shared Android screen. If such a connection sends video too, the audio and the video
  of an Android app have the same `streamId`, so that the other side keeps them together.

## 0.5.1 (2026-12-24)

A fix for the web views that Android 9 and 10 came with, if they were never updated.

- On Android 9 with a web view that was never updated (Chrome 69), closing a connection right after channels opened, or right after asking for `stats()`, could
  lock up all of the app's connections: none got an offer or answer any more until every one was closed. That happened within seconds when an app opened and
  closed many connections one after another, and rarely otherwise. The page now avoids what set it off.

## 0.5.0 (2026-12-24)

An app can send its own pictures as the video, and so share the screen on Android. Like all audio and video, that **hasn't been tried on a real iPhone**, only
in the simulator.

Code that uses `VideoConfig` has to be compiled again, and what implements `PeerConnection` itself has to change.

- `PeerConnection.sendPictures` sends the app's own pictures instead of the camera, such as those of the screen, with
  `PeerConfig(video = VideoConfig(pictures = true))`. It takes no permission.

## 0.4.1 (2026-12-24)

Two fixes for messages that got lost without a word when something closed on a bad line.

- Closing right after sending a lot could lose up to 2 MB per channel, on Android with Chrome 80 to 124 and most likely on iOS, when packets got lost or
  the link was down for a while. There, what was busy a moment ago now closes only once nothing has gone out for 3 seconds, and after an outage
  only once 3 times as long as that has passed, from 18 to 70 seconds. The other side hears that much later that it closed. The app that closes it
  doesn't wait for that, and what was idle closes as fast as before.
- A channel with an agreed id could lose its last messages when the line let nothing through for 9 seconds. It now has 25 seconds to close instead of
  10. If it doesn't manage that, and it was the last one, the other side has a `failure`.
- Android web views before Chrome 80 close exactly as before, as they may lock up more often if closing takes longer. So a channel with an agreed id can
  still lose its last messages there.

## 0.4.0 (2026-12-24)

Group calls, tried with the servers Janus and LiveKit, and calls without a data channel. Like all audio and video, they **haven't been tried on a real
iPhone**, only in the simulator. For apps that only use data channels, there's a fix for messages that got lost right after connecting.

Apps and libraries that use it have to be compiled again. What implements `PeerConnection` itself has to change, and so does what reads
`PeerConfig.channel`, as it can be null.

- Several videos and voices of the other side at once, as servers of group calls send them: `AudioConfig.maxIncoming` and `VideoConfig.maxIncoming` say how
  many to take, and `PeerConnection.remoteAudios` and `remoteVideos` have them. Each has the `mid` and `streamId` that say whose it is, and each
  `AudioTrack` its own `volume`; `stats().audioTracks` tells how loud each is.
- When the other side's video goes to another stream in a new offer, `remoteVideo` is a new `VideoTrack`, and the views of the old one are empty.
- A connection with audio or video no longer needs a data channel. If the other side offers or takes none, as many servers do, `state` follows the link,
  where it was `CONNECTING` for good. With `PeerConfig.channel`, which can be null now, this side needs none either.
  A connection that has only channels fails at once if the other side takes none, and so does any other if that turns everything down.
- An offer with over 100 lines for channels, audio and video is refused, as it could keep a device busy for many seconds.
- A channel that the other side closes before this side is ready has a `failure`, as WebRTC then loses what was sent in it. That can happen right after
  connecting if a packet gets lost, in today's web views too, and nobody was told. It's also much rarer now, as a channel with something in it closes
  1.5 seconds after it opened at the earliest. The app that closes it doesn't wait for that.
- `close()` stops the other side's audio at once. Until now it went on playing while messages were still going out.

## 0.3.1 (2026-12-24)

Two fixes for audio and video. Apps that only use data channels don't need this version.

- On Android, views that come at the same time, such as those for the other side's video and the own camera, always show their own video. Until now
  one could stay empty, and later ones could then show each other's.
- The microphone and the camera also reach another side that has a line for each direction in its offer, as many servers do. Until now they were
  refused, as this side only looked at the first line of each kind, which such a side only sends in.

## 0.3.0 (2026-12-24)

Audio, video and the camera are new, and **haven't been tried on a real iPhone**, only in the simulator.

Apps and libraries that use it have to be compiled again. Only what implements `PeerConnection` itself, such as a fake in a test, has to change.

- Channels with an id both sides agreed on, as other WebRTC libraries may need ("negotiated" channels): `ChannelConfig.id`, for `openChannel`
  and `PeerConfig.channel`. Both sides open them before the first offer or answer.
- When `createOffer`, `acceptOffer` or `acceptAnswer` throws because the connection failed, the state of every channel is `CLOSED` by then.
- Audio from the other side plays with `PeerConfig(audio = AudioConfig())`. `PeerConnection.volume` sets how loud, though iOS can only mute it, and
  `stats().audio` tells how loud it is and whether it plays. It hasn't been tried on a real iPhone.
- `PeerConfig(audio = AudioConfig(microphone = true))` can send the microphone too: `startMicrophone` and `stopMicrophone` work at any time without a new
  offer, and `microphone` tells whether it's on, off, or silenced by the system. Only an app that uses this needs permissions.
- Video from the other side: with `PeerConfig(video = VideoConfig())`, `PeerConnection.remoteVideo` has it, and a `VideoView` on Android
  or in UIKit shows it. Without it, nothing changes: no new permission, and no video in the offer. It hasn't been tried on a real iPhone.
- `PeerConfig(video = VideoConfig(camera = true))` can send the camera too: `startCamera` and `stopCamera` work at any time without a new offer,
  `localVideo` is for showing it in the app, and `camera` tells whether it's on, off, or paused while the app isn't on screen. Only an app that
  uses this needs the permission.
- `tiny-webrtc-compose`, a second artifact, shows a video in Compose with `Video`.
- Audio and video in the other side's offer are turned down unless the app asked for them. Until now they were received, and nobody heard or saw them.
- In web views from before Chrome 72, such as the one Android 9 came with, the app is told when the link is lost. Until now such a connection never
  closed, and never asked for an ICE restart.
- When both sides make a new offer at once, that works in web views from before Chrome 70 too.
- `close()` soon after an outage of over half a minute loses nothing that was sent in it any more, in web views like Chrome 74, which can wait up to a
  minute before they send it again. Until now it only gave them 30 seconds.
- The library is smaller, though it can do more: an app that only uses data channels gets 104 KB of it (106 KB in 0.2.1), and one with audio, video,
  the microphone and the camera 126 KB. R8 leaves out what an app doesn't ask for in its `PeerConfig`.
- `openChannel` and `PeerConfig` refuse a channel whose label and protocol have over 65,524 bytes together, unless it has an `id`. Until now the
  other side never heard of it if it had an old web view.

## 0.2.1 (2026-12-23)

- `createOffer` and `acceptOffer` throw, and the connection closes, if the web view finds no address for this side within a minute after
  `gatheringTimeout`, or makes no offer or answer at all. Until now they never returned then, as on Android 11 with a web view as old as Chrome 83.

## 0.2.0 (2026-12-23)

Apps and libraries that use it have to be compiled again. Only what implements `PeerConnection` itself, such as a fake in a test, has to change.

- Several channels on one connection: `PeerConnection.openChannel` opens one, `incomingChannels` has those the other side opens, and `channel` is
  the main one, which `send`, `incoming` and `bufferedAmount` are still about. Each `DataChannel` has its own state and messages, and closes by
  itself. In 0.1, a second channel from the other side was closed.
- The connection closes with its last channel, which is the main one unless there are others.
- `close()` right after an empty message sends it too.
- Trickle ICE: with `PeerConfig.trickle`, `createOffer` and `acceptOffer` return at once and `PeerConnection.candidates` has this side's ICE
  candidates as they're found. `addCandidate` takes the other side's one by one, at any time and with or without `trickle`. An `IceCandidate` has the
  fields of a browser's `RTCIceCandidateInit`.
- New offers and answers on an open connection, from either side, which leave its channels as they are. `createOffer` and `acceptOffer` can be
  called again, and when both sides make an offer at once, that of the side that made the first one counts. In 0.1, a second offer threw an
  `IllegalStateException`.
- ICE restart, to get a connection back after the network changed: `PeerConnection.offers` has the offers for it when they're needed,
  `restartIce` asks for one at once, and `PeerConfig.restartTimeout` is how long it can take once the link has failed.
- `acceptOffer` and `acceptAnswer` refuse what is out of date, is for another offer or comes from another connection, and leave the
  connection as it is.
- What's sent the moment the other side's channel arrives isn't lost any more in web views like Chrome 124, which drop it without an error. In
  0.1.1, that could happen to the first message of the side that answers.
- `PeerConnection.stats` tells the kind of route in use, the round trip time, and the bytes sent and received, in all and per channel.
- `PeerConfig.iceTransportPolicy` can be `RELAY`, to use only TURN servers and never show the other side the device's address. The connection
  fails if none of them works.

## 0.1.1 (2026-12-23)

- `close()` sends everything given to `send` first, and only gives up when nothing goes out for 30 seconds. In 0.1.0, closing right after sending could lose
  the last message, and most of a large send.
- `send` returns false when 16 MB is waiting to go out. In 0.1.0, the web view closed the connection.
- `createOffer` and `acceptOffer` wait for at least one ICE candidate, however long it takes. In 0.1.0, a slow device could return a
  description without any, which the other side can't reach.
- A message that arrives when the app has no memory left closes the connection with a `failure`. In 0.1.0 it was lost, and later ones could
  still arrive.
- `ChannelConfig` refuses a label or a protocol over 65,535 bytes, which WebRTC can't send.
- `maxMessageSize` follows the other side's SDP in old web views too.
- Tests from web-platform-tests and WebRTC, written again for this library.

## 0.1.0 (2026-12-23)

The first version: one data channel per connection, offering or answering, with text and binary messages, on Android and iOS.
