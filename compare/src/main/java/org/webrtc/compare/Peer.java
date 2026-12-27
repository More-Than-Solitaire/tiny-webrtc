package org.webrtc.compare;

import android.content.Context;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import org.webrtc.AudioTrack;
import org.webrtc.CapturerObserver;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.FrameCryptor;
import org.webrtc.FrameCryptorAlgorithm;
import org.webrtc.FrameCryptorFactory;
import org.webrtc.FrameCryptorKeyProvider;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStreamTrack;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RTCStats;
import org.webrtc.RTCStatsReport;
import org.webrtc.RtpCapabilities;
import org.webrtc.RtpReceiver;
import org.webrtc.RtpSender;
import org.webrtc.RtpTransceiver;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.SoftwareVideoDecoderFactory;
import org.webrtc.SoftwareVideoEncoderFactory;
import org.webrtc.VideoFrame;
import org.webrtc.VideoSink;
import org.webrtc.VideoSource;
import org.webrtc.VideoTrack;
import org.webrtc.audio.JavaAudioDeviceModule;

/**
 * One side of a connection, with whichever library this flavor has. It does what {@link #run} is told, and says what happens to it, so that a test can
 * have one in its own process and one in the other flavor's.
 */
public class Peer implements PeerConnection.Observer {
  /** Who hears what happens, as a word and what belongs to it. What starts with `to` is for the other side's {@link #run}, without the `to`. */
  public interface Listener {
    /** Something happened; called on any thread */
    void onEvent(String... event);
  }

  /** Makes {@link #connection} */
  private PeerConnectionFactory factory;

  /** The connection */
  private PeerConnection connection;

  /** What has the keys if this side encrypts, or null, and all that encrypt with them */
  private FrameCryptorKeyProvider keys;
  private final List<FrameCryptor> cryptors = new ArrayList<>();

  /** Hears it all */
  private final Listener listener;

  /** The channels, by their labels */
  private final Map<String, DataChannel> channels = new ConcurrentHashMap<>();

  /** This side's candidates from before the other side can take them, or null once it can; guarded by this */
  private List<String[]> early = new ArrayList<>();

  /** What all keys are derived with */
  private static final byte[] SALT = "a salt".getBytes(StandardCharsets.UTF_8);

  /** What this side films, or null; only the last one */
  private VideoTrack film;

  /** What sends what this side says, or null; only the last one */
  private RtpSender speaker;

  /** What the other side says, or null; only the last one */
  private volatile AudioTrack theirs;

  /** Measures {@link #theirs} */
  private Ear ear;

  /** Any app's */
  private final Context app;

  /** A side without a connection yet; any {@code context} does */
  public Peer(Context context, Listener listener) {
    this.listener = listener;
    // Google's library ends the app if this context goes away before it, as a service's does
    app = context.getApplicationContext();
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions());
    // so nothing is heard in the room
    JavaAudioDeviceModule audio = JavaAudioDeviceModule.builder(app).createAudioDeviceModule();
    audio.setSpeakerMute(true);
    factory = PeerConnectionFactory.builder().setAudioDeviceModule(audio).setVideoEncoderFactory(new SoftwareVideoEncoderFactory())
        .setVideoDecoderFactory(new SoftwareVideoDecoderFactory()).createPeerConnectionFactory();
    connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
  }

  /** The connection, for tests that need more than {@link #run} */
  public PeerConnection connection() {
    return connection;
  }

  /** Does what the first word of {@code order} says, with what follows it */
  public void run(String... order) {
    switch (order[0]) {
      case "open": {
        DataChannel.Init init = new DataChannel.Init();
        if (order.length > 2) {
          init.negotiated = true;
          init.id = Integer.parseInt(order[2]);
        }
        follow(connection.createDataChannel(order[1], init));
        break;
      }
      case "encrypt":
        // with one key for everybody, following the other side so many steps; with tiny-webrtc-compat, only connections from after that encrypt
        connection.dispose();
        if (order.length > 2) {
          // the device's own codecs too, as Google's library has no H.264 itself
          factory.dispose();
          factory = PeerConnectionFactory.builder().setVideoEncoderFactory(new DefaultVideoEncoderFactory(null, true, true))
              .setVideoDecoderFactory(new DefaultVideoDecoderFactory(null)).createPeerConnectionFactory();
        }
        keys = FrameCryptorFactory.createFrameCryptorKeyProvider(true, SALT, Integer.parseInt(order[1]), new byte[0], -1, 16, false);
        connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
        break;
      case "key":
        keys.setSharedKey(Integer.parseInt(order[1]), order[2].getBytes(StandardCharsets.UTF_8));
        break;
      case "ratchet":
        keys.ratchetSharedKey(Integer.parseInt(order[1]));
        break;
      case "export":
        // that of everybody, or of one of the cryptors
        int index = Integer.parseInt(order[1]);
        listener.onEvent("key", sum(order.length > 2 ? keys.exportKey(order[2], index) : keys.exportSharedKey(index)));
        break;
      case "seal":
        // all that's sent, and tells how it goes
        for (RtpSender it : connection.getSenders()) {
          if (it.track() != null) seal(FrameCryptorFactory.createFrameCryptorForRtpSender(factory, it, "sends " + it.track().kind(), FrameCryptorAlgorithm.AES_GCM, keys));
        }
        break;
      case "unseal":
        for (RtpReceiver it : connection.getReceivers()) {
          seal(FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, it, "receives " + it.track().kind(), FrameCryptorAlgorithm.AES_GCM, keys));
        }
        break;
      case "codecs":
        // of the pictures that arrive, by their packets so far
        connection.getStats(report -> {
          for (RTCStats it : report.getStatsMap().values()) {
            RTCStats codec = report.getStatsMap().get(String.valueOf(it.getMembers().get("codecId")));
            if (it.getType().equals("inbound-rtp") && "video".equals(it.getMembers().get("kind")) && codec != null) listener.onEvent("gets", (String) codec.getMembers().get("mimeType"));
          }
        });
        break;
      case "prefer":
        // a codec for the pictures it sends; says whether there is one
        List<RtpCapabilities.CodecCapability> all = new ArrayList<>();
        for (RtpCapabilities.CodecCapability it : factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs) if (it.name.equals(order[1])) all.add(it);
        for (RtpTransceiver it : connection.getTransceivers()) {
          if (!all.isEmpty() && it.getMediaType() == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO) it.setCodecPreferences(all);
        }
        listener.onEvent("prefers", String.valueOf(!all.isEmpty()));
        break;
      case "use":
        for (FrameCryptor it : cryptors) it.setKeyIndex(Integer.parseInt(order[1]));
        break;
      case "speak":
        // a track with an id, in the streams that follow
        AudioTrack voice = factory.createAudioTrack(order[1], factory.createAudioSource(new MediaConstraints()));
        speaker = connection.addTrack(voice, Arrays.asList(order).subList(2, order.length));
        break;
      case "dial":
        // tones, each so long with such a gap, both in ms
        listener.onEvent("dialed", String.valueOf(speaker.dtmf().insertDtmf(order[1], Integer.parseInt(order[2]), Integer.parseInt(order[3]))));
        break;
      case "ear":
        ear = new Ear(theirs);
        break;
      case "heard":
        listener.onEvent("heard", ear.heard());
        break;
      case "draw":
      case "film": {
        // the same with pictures, which the app makes itself or has of a camera
        VideoSource source = factory.createVideoSource(false);
        film = factory.createVideoTrack(order[1], source);
        connection.addTrack(film, Arrays.asList(order).subList(2, order.length));
        if (order[0].equals("draw")) Drawing.start(source.getCapturerObserver()); else Film.start(app, source.getCapturerObserver());
        break;
      }
      case "states":
        listener.onEvent("states", states());
        break;
      case "cover":
        film.setEnabled(false);
        break;
      case "uncover":
        film.setEnabled(true);
        break;
      case "listen":
        connection.getStats(it -> listener.onEvent("loud", String.valueOf(loudness(it) > 0.1)));
        break;
      case "start":
        describe("tooffer", order.length > 1);
        break;
      case "offer":
        connection.setRemoteDescription(then(it -> describe("toanswer", false)), new SessionDescription(SessionDescription.Type.OFFER, order[1]));
        break;
      case "answer":
        connection.setRemoteDescription(then(it -> {
          listener.onEvent("toready");
          ready();
        }), new SessionDescription(SessionDescription.Type.ANSWER, order[1]));
        break;
      case "ready":
        ready();
        break;
      case "candidate":
        connection.addIceCandidate(new IceCandidate(order[1], Integer.parseInt(order[2]), order[3]));
        break;
      case "text":
        send(order[1], order[2].getBytes(StandardCharsets.UTF_8), false);
        break;
      case "bytes":
        // so many messages of a size, each with another content
        for (int i = 0; i < Integer.parseInt(order[2]); i++) send(order[1], block(i, Integer.parseInt(order[3])), true);
        break;
      case "close":
        channels.get(order[1]).close();
        break;
      case "end":
        connection.close();
        break;
      case "dispose":
        // the order that Google's documentation asks for
        for (DataChannel it : channels.values()) {
          it.unregisterObserver();
          it.dispose();
        }
        // before what they use, or a thread of Google's library can still read that when it's gone, which ends the app
        for (FrameCryptor it : cryptors) {
          it.setObserver(null);
          it.dispose();
        }
        connection.dispose();
        if (keys != null) keys.dispose();
        factory.dispose();
        break;
      default:
        throw new IllegalArgumentException(order[0]);
    }
  }

  /** Switches {@code cryptor} on and tells what it says */
  private void seal(FrameCryptor cryptor) {
    cryptors.add(cryptor);
    cryptor.setObserver((who, state) -> listener.onEvent("cryptor", who, state.name()));
    cryptor.setEnabled(true);
  }

  /** What a source and its track say of themselves while a capturer comes and goes, and then the track alone once the source is disposed of */
  private String states() {
    VideoSource source = factory.createVideoSource(false);
    VideoTrack track = factory.createVideoTrack("states", source);
    CapturerObserver to = source.getCapturerObserver();
    StringBuilder all = new StringBuilder("new " + source.state() + " " + track.state());
    RtpSender sender = connection.addTrack(track);
    for (Boolean it : new Boolean[] {true, null, true, false, true, null}) {
      if (it == null) to.onCapturerStopped(); else to.onCapturerStarted(it);
      // Google's library tells the track on another thread, so it can still say what was before
      boolean isLive = it != null && it;
      for (int i = 0; i < 200 && (track.state() == MediaStreamTrack.State.LIVE) != isLive; i++) SystemClock.sleep(10);
      all.append(", ").append(it == null ? "stopped" : it ? "started" : "refused").append(" ").append(source.state()).append(" ").append(track.state()).append(" ").append(sender.track().state());
    }
    source.dispose();
    all.append(", disposed ").append(track.state());
    connection.removeTrack(sender);
    track.dispose();
    return all.toString();
  }

  /** How loud what arrives is, from 0 to 1 */
  private static double loudness(RTCStatsReport report) {
    double most = 0;
    for (RTCStats it : report.getStatsMap().values()) {
      Object level = it.getMembers().get("audioLevel");
      // Chrome 74 has the level with the track
      boolean isTheirs = it.getType().equals("inbound-rtp") || (it.getType().equals("track") && Boolean.TRUE.equals(it.getMembers().get("remoteSource")));
      if (isTheirs && level instanceof Number) most = Math.max(most, ((Number) level).doubleValue());
    }
    return most;
  }

  /** The bytes of the message {@code number} with this {@code size} */
  private static byte[] block(int number, int size) {
    byte[] bytes = new byte[size];
    for (int i = 0; i < size; i++) bytes[i] = (byte) (i * 31 + number);
    return bytes;
  }

  /** What the event for {@link #block} says */
  public static String sum(int number, int size) {
    return sum(block(number, size));
  }

  /** The size and a checksum of {@code bytes} */
  private static String sum(byte[] bytes) {
    CRC32 sum = new CRC32();
    sum.update(bytes);
    return bytes.length + ":" + sum.getValue();
  }

  /** Sends {@code bytes}, and says so if that's refused */
  private void send(String label, byte[] bytes, boolean binary) {
    if (!channels.get(label).send(new DataChannel.Buffer(ByteBuffer.wrap(bytes), binary))) listener.onEvent("refused", label);
  }

  /** Makes a description, sets it and hands it to the other side as {@code event}; {@code restarts} is whether it looks for new candidates */
  private void describe(String event, boolean restarts) {
    MediaConstraints constraints = new MediaConstraints();
    if (restarts) constraints.mandatory.add(new MediaConstraints.KeyValuePair("IceRestart", "true"));
    SdpObserver made = then(it -> connection.setLocalDescription(then(done -> listener.onEvent(event, it.description)), it));
    if (event.equals("tooffer")) connection.createOffer(made, constraints); else connection.createAnswer(made, constraints);
  }

  /** Hands over the candidates found so far, and from now on each as it's found */
  private synchronized void ready() {
    if (early == null) return;
    for (String[] it : early) listener.onEvent(it);
    early = null;
  }

  /** What goes on with a description, or with null once one is set */
  private interface Next {
    /** Goes on */
    void run(SessionDescription description);
  }

  /** Goes on with {@code next}, or says that it `failed` */
  private SdpObserver then(Next next) {
    return new SdpObserver() {
      @Override
      public void onCreateSuccess(SessionDescription sdp) {
        next.run(sdp);
      }

      @Override
      public void onSetSuccess() {
        next.run(null);
      }

      @Override
      public void onCreateFailure(String error) {
        listener.onEvent("failed", error);
      }

      @Override
      public void onSetFailure(String error) {
        listener.onEvent("failed", error);
      }
    };
  }

  /** Says what happens in {@code channel}, each with its label */
  private void follow(DataChannel channel) {
    String label = channel.label();
    channels.put(label, channel);
    AtomicBoolean isOpen = new AtomicBoolean();
    channel.registerObserver(new DataChannel.Observer() {
      @Override
      public void onBufferedAmountChange(long previousAmount) {}

      @Override
      public void onStateChange() {
        DataChannel.State state = channel.state();
        if (state != DataChannel.State.OPEN || !isOpen.getAndSet(true)) listener.onEvent("state", label, state.name());
      }

      @Override
      public void onMessage(DataChannel.Buffer buffer) {
        byte[] bytes = new byte[buffer.data.remaining()];
        buffer.data.get(bytes);
        if (buffer.binary) listener.onEvent("bytes", label, sum(bytes)); else listener.onEvent("text", label, new String(bytes, StandardCharsets.UTF_8));
      }
    });
    // Google's library can open one before it has an observer
    if (channel.state() == DataChannel.State.OPEN && !isOpen.getAndSet(true)) listener.onEvent("state", label, "OPEN");
  }

  @Override
  public synchronized void onIceCandidate(IceCandidate candidate) {
    String[] it = {"tocandidate", candidate.sdpMid, String.valueOf(candidate.sdpMLineIndex), candidate.sdp};
    if (early != null) early.add(it); else listener.onEvent(it);
  }

  @Override
  public void onDataChannel(DataChannel dataChannel) {
    follow(dataChannel);
  }

  @Override
  public void onConnectionChange(PeerConnection.PeerConnectionState newState) {
    listener.onEvent("connection", newState.name());
  }

  @Override
  public void onSignalingChange(PeerConnection.SignalingState newState) {}

  @Override
  public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}

  @Override
  public void onIceConnectionReceivingChange(boolean receiving) {}

  @Override
  public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}

  @Override
  public void onIceCandidatesRemoved(IceCandidate[] candidates) {}

  @Override
  public void onAddStream(org.webrtc.MediaStream stream) {}

  @Override
  public void onRemoveStream(org.webrtc.MediaStream stream) {}

  @Override
  public void onAddTrack(org.webrtc.RtpReceiver receiver, org.webrtc.MediaStream[] mediaStreams) {
    StringBuilder ids = new StringBuilder();
    for (org.webrtc.MediaStream it : mediaStreams) ids.append(' ').append(it.getId());
    listener.onEvent("speaker", receiver.track().id() + ids);
    if (receiver.track() instanceof AudioTrack) theirs = (AudioTrack) receiver.track();
    if (receiver.track() instanceof VideoTrack) ((VideoTrack) receiver.track()).addSink(new Eye());
  }

  @Override
  public void onRemoveTrack(org.webrtc.RtpReceiver receiver) {
    listener.onEvent("quiet");
  }

  /** Says what's seen of a track, whenever that's another color or shape than before */
  private final class Eye implements VideoSink {
    /** What was said last */
    private String last;

    @Override
    public void onFrame(VideoFrame frame) {
      String now = Film.color(frame) + " " + Math.round(frame.getRotatedWidth() * 3.0 / frame.getRotatedHeight()) + ":3";
      if (now.equals(last)) return;
      last = now;
      listener.onEvent("sees", now);
    }
  }

  @Override
  public void onRenegotiationNeeded() {}
}
