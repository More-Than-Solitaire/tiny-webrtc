package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Where a [PeerConnection] or a [DataChannel] stands */
public enum class PeerConnectionState {
    /** Not open yet */
    CONNECTING,

    /** Messages can be sent; or, for a [PeerConnection] that has no channels to wait for, the other side can be reached ([PeerConnection.state]) */
    OPEN,

    /** The network dropped, and WebRTC is trying to get the link back by itself, or with an [ICE restart][PeerConnection.offers] */
    INTERRUPTED,

    /** Closed by either side, or failed ([PeerConnection.failure], [DataChannel.failure]); it can't open again */
    CLOSED,
}

/** Whether a [PeerConnection] sends the microphone */
public enum class MicrophoneState {
    /** It isn't in use: it wasn't started, or was stopped, by the app, by the system or as the other side takes no audio */
    OFF,

    /** It's sent */
    ON,

    /** The system gives silence instead of it, mostly as the app isn't on screen; it goes [ON] by itself */
    SILENCED,
}

/** Connecting failed, or the connection or a channel was lost */
public class PeerConnectionException(message: String) : Exception(message)

/** A message from the other side */
public sealed interface Message {
    /** A message sent as text */
    public class Text(public val text: String) : Message

    /** A message sent as bytes */
    public class Binary(public val bytes: ByteArray) : Message
}

/**
 * A WebRTC peer connection. One side calls [createOffer] and the other [acceptOffer]; the app carries the offer and the
 * answer between them, in any way it likes. Every function can be called from any thread.
 *
 * It starts with one data channel, [channel], which [send], [incoming] and [bufferedAmount] are about. Either side can open
 * more, and each works by itself.
 */
public interface PeerConnection {
    /**
     * Where the connection stands. It opens with [channel], and closes with the last channel that's left: with [channel],
     * unless there are others.
     *
     * A call with audio or video needn't have channels, and many servers offer none. If the other side's first offer or answer has no line for them, or
     * [PeerConfig.channel] is null, it follows the link instead, whatever happens to channels: it opens when the other side can be
     * reached, which doesn't mean that [send] works, and closes when that's lost for good or the other side closes.
     */
    public val state: StateFlow<PeerConnectionState>

    /**
     * Why it closed, set before [state] is [PeerConnectionState.CLOSED]; null if it's open or either side closed it. It isn't null if the other side
     * closed its last channel before this side was ready, or ended without closing it; see [DataChannel.failure].
     */
    public val failure: PeerConnectionException?

    /**
     * The main channel, which is [PeerConfig.channel] of the side that makes the offer, or of each side if it has an
     * [id][ChannelConfig.id]; it can be closed before the others. If nobody opens one, it's [PeerConnectionState.CONNECTING] for good, or
     * [PeerConnectionState.CLOSED] once the other side turned it down.
     */
    public val channel: DataChannel

    /**
     * The channels the other side opens besides [channel], with what's sent in them, which wait in memory until they're
     * collected. Each goes to one collector only; close one you don't want. It ends once the connection is closed and every channel is
     * collected.
     */
    public val incomingChannels: Flow<DataChannel>

    /**
     * The messages the other side sends in [channel], which wait in memory until they're collected. If the app runs out of it, the
     * connection closes with a [failure]. Each goes to one collector only. It ends once the channel is closed and every message is
     * collected.
     */
    public val incoming: Flow<Message>

    /** The bytes given to [send] that haven't gone out yet, or 0 once [channel] is closed; wait for it to fall when sending a lot */
    public val bufferedAmount: StateFlow<Long>

    /** The most bytes one message can have, in any channel; 0 until the connection opens */
    public val maxMessageSize: Long

    /**
     * This side's ICE candidates for the other side's [addCandidate], if [PeerConfig.trickle] is set, and otherwise none. The last has an
     * empty [IceCandidate.candidate]. They wait in memory until they're collected, so collect them once the offer or answer is sent, as a
     * web page refuses those that come before it. Each goes to one collector only. It ends once the connection is closed.
     */
    public val candidates: Flow<IceCandidate>

    /**
     * The video of the other side, or null if it hasn't said that it sends any, if [PeerConfig.video] is null or once the
     * connection is closed. It can send later, or stop for a while: [VideoTrack.size] says whether there are pictures.
     */
    public val remoteVideo: StateFlow<VideoTrack?>

    /**
     * Every video of the other side, up to [VideoConfig.maxIncoming], of which [remoteVideo] is the first. It only changes with an offer
     * or answer, and is right once [acceptOffer] or [acceptAnswer] returns. A track is never handed on: if its line goes to somebody
     * else, whose [stream id][VideoTrack.streamId] is another, there's a new one in its place, and the views of the old one are empty.
     * Only a server sends several; two apps with this library send one each.
     */
    public val remoteVideos: StateFlow<List<VideoTrack>>

    /** The same for the other side's audio, up to [AudioConfig.maxIncoming], which all plays by itself */
    public val remoteAudios: StateFlow<List<AudioTrack>>

    /** Whether the camera is sent, which [startCamera] and [stopCamera] change, and the system can too */
    public val camera: StateFlow<CameraState>

    /** This side's camera, for the app to show; null while [camera] is [CameraState.OFF] */
    public val localVideo: StateFlow<VideoTrack?>

    /**
     * Sends the camera, if [PeerConfig.video] has [camera][VideoConfig.camera], and returns once it does. It can start and stop at any time after
     * the first offer or answer, before or after connecting. The app needs the user's permission first; iOS asks for it here. If the camera
     * is on already, it's closed and this one opened. While the app isn't on screen the camera is [CameraState.PAUSED].
     * @throws PeerConnectionException if the app or the page may not use the camera, there's none, the other side has no video, or it's
     * stopped or the connection closes meanwhile; the camera is off then, and the connection goes on
     * @throws IllegalStateException if [PeerConfig.video] doesn't have that, or there's no offer or answer yet
     */
    public suspend fun startCamera(config: CameraConfig = CameraConfig())

    /**
     * Sends the app's own pictures as the video, if [PeerConfig.video] has [pictures][VideoConfig.pictures], such as those of its screen: each a JPEG or
     * PNG of up to 16 megapixels, which can be of another size than the one before. It calls [next] for each once there's room for one, up to some 30
     * times a second. [next] can take as long as it likes: meanwhile the last picture stays.
     *
     * It goes on until it's cancelled. It also returns once the connection closes, the other side takes no more video, or something else is sent
     * instead: of the camera and this, what started last is sent, and the other is off. [localVideo] doesn't have these pictures.
     * @throws PeerConnectionException if the other side takes no video, or a picture can't be read or is too large; nothing is sent then, and the
     * connection goes on. What [next] throws is thrown here too.
     * @throws IllegalStateException if [PeerConfig.video] doesn't have that, or there's no offer or answer yet
     */
    public suspend fun sendPictures(next: suspend () -> ByteArray)

    /** Stops sending the camera and lets go of it; does nothing if it's off */
    public fun stopCamera()

    /**
     * New offers for the other side's [acceptOffer], to send as they come; it gets nothing before the first one is answered. Each is made
     * with [createOffer] when the connection needs it: for an ICE restart, as [restartIce] was called or the link has been down for some
     * seconds, or again if it isn't answered. They're only made while this is collected, by one collector. It ends once the connection is
     * closed.
     */
    public val offers: Flow<String>

    /**
     * Makes the channel and returns the offer for the other side's [acceptOffer], an SDP with its ICE candidates in it, unless they
     * [trickle][PeerConfig.trickle]. On a connection that has one, it makes a new offer, which leaves the channels as they are; until it's
     * answered, this returns the same offer again, with the candidates found since. If the other side's offer comes first, it waits
     * until that's answered.
     * @throws PeerConnectionException if the web view or WebRTC fails, or finds no address for this side within a minute, both of which close a
     * connection that has no offer yet; or if the connection is closed meanwhile
     */
    public suspend fun createOffer(): String

    /**
     * Takes the other side's [offer] and returns the answer for its [acceptAnswer], an SDP with its ICE candidates in it, unless they
     * [trickle][PeerConfig.trickle]. If both sides made one, the offer of the side that made the connection's first one counts: that side
     * refuses the other's, and the other's is taken back, and made again if it's still needed. One with over 100 lines for channels, audio
     * and video is always refused, and leaves the connection as it is.
     * @throws PeerConnectionException if the offer isn't one, is out of date or doesn't count, which closes a connection that has none yet, and
     * otherwise leaves it as it is, with nothing to send; or if the web view or WebRTC fails, or the connection is closed meanwhile. Also if
     * the first offer has channels with other [ids][ChannelConfig.id]: open the same and call this again. A first offer that has nothing for this
     * side, neither channels nor any audio or video if it wants that, closes the connection too.
     */
    public suspend fun acceptOffer(offer: String): String

    /**
     * Takes the other side's [answer] to [createOffer], after which [state] opens or closes.
     * @throws PeerConnectionException if the answer isn't one, or isn't for the last offer, which leaves the connection as it is; or if the first
     * one turns down everything this side offered, which closes it
     */
    public suspend fun acceptAnswer(answer: String)

    /**
     * Looks for new ways to reach the other side, for when this device's network changed. It takes an offer, which [offers] has next, or
     * [createOffer] returns; the messages in the channels go on. Does nothing before there's an offer or answer to replace.
     */
    public fun restartIce()

    /**
     * Takes one of the other side's ICE candidates, whether or not this side trickles its own. One that comes before the description it
     * belongs to is kept until then, so don't wait for the result before giving that.
     * @return completes once it's in use, or fails with a [PeerConnectionException] if WebRTC refuses it, which leaves the connection as
     * it is, or if the connection closes first. News that there are no more is never refused.
     */
    public fun addCandidate(candidate: IceCandidate): Deferred<Unit>

    /**
     * Sends [text] in [channel]; false, sending nothing, unless it's open and [bufferedAmount] has room for it: 16 MB at most.
     * @throws IllegalArgumentException if it's over [maxMessageSize] in UTF-8
     */
    public fun send(text: String): Boolean

    /**
     * Sends [bytes] in [channel]; false, sending nothing, unless it's open and [bufferedAmount] has room for them: 16 MB at most.
     * @throws IllegalArgumentException if they're over [maxMessageSize]
     */
    public fun send(bytes: ByteArray): Boolean

    /**
     * Opens another channel, before or after connecting, which the other side gets from [incomingChannels]. It's the app's
     * to use once its state is [PeerConnectionState.OPEN]. If the connection is closed, so is the channel. If a side takes no channels, as with
     * [PeerConfig.channel] null on the side that offers, it closes with a [DataChannel.failure] once that's known.
     *
     * One with an [id][ChannelConfig.id] isn't announced: both sides open it, before the first [createOffer] or [acceptOffer].
     * @throws IllegalStateException if it has an id and there was an offer or answer already
     * @throws IllegalArgumentException if another channel has its id, or if it has none and its [label][ChannelConfig.label] and protocol are too long
     */
    public fun openChannel(config: ChannelConfig): DataChannel

    /**
     * How loud the other side's audio is played, from 0, which mutes it, to 1, which is as loud as it comes and what it starts with. iOS
     * leaves that to the user, so there anything above 0 is like 1.
     * @throws IllegalArgumentException when it's set to anything else
     */
    public var volume: Double

    /**
     * Gives this side another key for audio and video, in place of the one with the same [index][EncryptionKey.index] if there is one, which is gone
     * then. It returns once nothing is encrypted with another key any more, or, if this one isn't [used][isUsed] yet, once it can decrypt; that takes some
     * milliseconds. Before the first offer or answer it returns at once, as nothing is sent yet. To change a key during a call, give it to everyone
     * without using it first, then have everyone use it, and then [remove][removeEncryptionKey] the old one.
     * @throws PeerConnectionException if the connection closes first
     * @throws IllegalStateException if there's no [PeerConfig.encryption], or if the key this side uses would be replaced by one it doesn't use
     */
    @UnreviewedEncryption
    public suspend fun setEncryptionKey(key: EncryptionKey, isUsed: Boolean = true)

    /**
     * Forgets the key with this [index], and returns once nothing encrypted with it can be decrypted any more.
     * @throws PeerConnectionException if the connection closes first
     * @throws IllegalStateException if there's no [PeerConfig.encryption], or if this side encrypts with that key
     */
    @UnreviewedEncryption
    public suspend fun removeEncryptionKey(index: Int)

    /** Whether the microphone is sent, which [startMicrophone] and [stopMicrophone] change, and the system can too */
    public val microphone: StateFlow<MicrophoneState>

    /**
     * The microphone's sound while it's sent, as the other side gets it: without [sendSound], and after the echo is taken out. Nothing comes while it's off, and there's
     * silence while Android gives it none. It's like [AudioTrack.samples] in everything else, and goes on until the connection closes.
     * @throws IllegalStateException if [PeerConfig.audio] doesn't have both [microphone][AudioConfig.microphone] and [samples][AudioConfig.samples]
     */
    public val microphoneSamples: Flow<AudioBlock>

    /**
     * Sends the microphone, if [PeerConfig.audio] has [microphone][AudioConfig.microphone], and returns once it does. It can start and stop at any time
     * after the first offer or answer, before or after connecting. The app needs the user's permission first; iOS asks for it here.
     * [echoCancellation] keeps the other side from hearing itself, and puts an Android phone in call mode, which can change its volume
     * and speaker. If the microphone is on already, it starts again with that. If the other side then answers that it takes no audio, the
     * microphone stops, and [microphone] is [MicrophoneState.OFF].
     * @throws PeerConnectionException if the app or the page may not use the microphone, there's none, the other side takes no audio, or it's
     * stopped or the connection closes meanwhile; none of that changes the connection
     * @throws IllegalStateException if [PeerConfig.audio] doesn't have that, or there's no offer or answer yet
     */
    public suspend fun startMicrophone(echoCancellation: Boolean = true)

    /**
     * Sends the app's own sound, if [PeerConfig.audio] has [sound][AudioConfig.sound], such as that of a video it shares: 16-bit samples of one
     * channel, [sampleRate] a second. It calls [next] for each block, up to half a second before that's sent, and sends them without a gap between them;
     * nothing is heard on this device. If the microphone is on too, the other side hears both.
     *
     * A block can be of any length; an empty one is skipped. From 100 ms on they cost the least, and 20 ms are heard a little sooner. [next] can take
     * as long as it likes, and there's silence meanwhile. Sound that's recorded should drop what's old then, or it stays late. Where the network has
     * room, the audio gets up to 128 kbit/s meanwhile, as music needs more than a voice.
     *
     * All web views of an app have about ten sound outputs together, and each `sendSound` takes one until it ends. So does a connection with
     * [tones][AudioConfig.tones] or [samples][AudioConfig.samples], and any page of the app with an `AudioContext`. Beyond that it waits, without asking [next] for more, until
     * another one ends, and then goes on by itself; the microphone goes on meanwhile, and the device's log says so after some seconds.
     *
     * It goes on until it's cancelled. It also returns once the connection closes, and at the next block if the other side takes no more audio or it was
     * called again.
     * @throws PeerConnectionException if the other side takes no audio, or the web view can't play it; the connection and the microphone go on
     * then. What [next] throws is thrown here too, but for a `CancellationException`, as from a cancelled channel, which ends it.
     * @throws IllegalArgumentException if [sampleRate] isn't from 8,000 to 96,000
     * @throws IllegalStateException if [PeerConfig.audio] doesn't have that, or there's no offer or answer yet
     */
    public suspend fun sendSound(sampleRate: Int = 48_000, next: suspend () -> ShortArray)

    /**
     * Sends dial tones (DTMF), if [PeerConfig.audio] has [tones][AudioConfig.tones], such as to a telephone menu behind a gateway, and returns once they're over. They can
     * be digits, `A` to `D`, `*` and `#`, and `,` for a pause of 2 seconds. Each is [duration] long, from 40 ms to 6 seconds, with a [gap] of 30 ms to 6 seconds after it. The other
     * side hears nothing else of this one meanwhile. If there's no connection yet, they wait for it, and a second call waits for the first. If this is cancelled, the rest isn't sent,
     * but for the tone that has begun.
     * Only set [tones][AudioConfig.tones] in an app that dials: from its first sound on, such a connection sends silence whenever there's nothing else, until it closes, since dial
     * tones after a pause may not be heard. That costs battery, some 14 kbit/s and one of the app's ten or so sound outputs.
     * @throws PeerConnectionException if the other side takes no audio or no tones, or the connection closes first, after which some may have been sent
     * @throws IllegalArgumentException if there's anything else in [tones], or a time isn't in its range
     * @throws IllegalStateException if [PeerConfig.audio] doesn't have that, or there's no offer or answer yet
     */
    public suspend fun sendTones(tones: String, duration: Duration = 100.milliseconds, gap: Duration = 70.milliseconds)

    /**
     * Uses other STUN and TURN servers, such as with a new password, and other ways to the other side if [iceTransportPolicy] isn't null. The connection goes on as it is, and they
     * count from the next ICE restart on, so call [restartIce] to use them now. A direct way that's in use stays so, though, also with [IceTransportPolicy.RELAY]: to hide this device's
     * address, start with that, and allow [IceTransportPolicy.ALL] later. Before the first offer or answer, they count from that on.
     * @throws PeerConnectionException if WebRTC can't read an address, after which the servers are as before, or if the connection closes first
     */
    public suspend fun setIceServers(iceServers: List<IceServer>, iceTransportPolicy: IceTransportPolicy? = null)

    /** Stops sending the microphone and lets go of it; does nothing if it's off */
    public fun stopMicrophone()

    /**
     * Has this side send its video, with all [layers][VideoConfig.layers] together, with at most [maxBitrate] bits a second from now on, or as many as there's room for if it's null; the other side needn't do
     * anything. Returns once it counts, or at once before the first offer or answer. WebRTC gets down to it within some 2 seconds, and takes longer to go up again.
     * @throws PeerConnectionException if the web view refuses it, after which the limit is as before, or if the connection closes first
     * @throws IllegalArgumentException if it's under 10,000
     * @throws IllegalStateException if there's no [PeerConfig.video]
     */
    public suspend fun limitVideo(maxBitrate: Int?)

    /** The same for this side's audio, with [PeerConfig.audio]; [AudioConfig.maxBitrate] says what there is without a limit */
    public suspend fun limitAudio(maxBitrate: Int?)

    /**
     * How the connection is doing right now. Nothing in it is known before there's an offer or an answer, once the connection is
     * closed, or if the web view doesn't answer within 10 seconds, as when the system paused it; it never throws for those.
     */
    public suspend fun stats(): ConnectionStats

    /**
     * Closes the connection and every channel. What was sent still goes out before the web view is freed, for as long as about 1 KB a second or more gets through, but
     * for 10 minutes at most if it's less than 8 KB a second. It's given up after 30 seconds without anything getting through, or up to 100 if packets got lost: then the log says so here, and the
     * other side has a [failure], but this one doesn't. So if a message matters, wait for an answer before you close. [state] is [PeerConnectionState.CLOSED] at once. Does nothing the second time.
     */
    public fun close()
}
