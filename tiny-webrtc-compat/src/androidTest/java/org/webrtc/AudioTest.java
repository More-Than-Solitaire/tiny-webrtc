package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.webkit.WebSettings;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;
import org.webrtc.audio.JavaAudioDeviceModule;

/**
 * Sound, as the other side hears it. The microphone is made up, a tone in the page, and nothing is played aloud. Above all, whatever an app does to stop its track, the
 * other side mustn't hear anything any more, and the microphone has to be closed.
 */
public class AudioTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  /** What the web view can't do before this version */
  private static final int CHROME = Integer.parseInt(WebSettings.getDefaultUserAgent(
      InstrumentationRegistry.getInstrumentation().getTargetContext()).replaceFirst(".*Chrome/(\\d+).*", "$1"));

  /**
   * Has the page make up its microphones, after `wait` ms or not at all if it `refuses`, and has the stats of a connection say how loud what arrives is, from 0 to 1,
   * whether it's the tone of a telephone's 1, and how many of the microphones are open
   */
  private static final String MADE_UP = "window.made = { all: [], wait: 0, refuses: false, ears: new Map(), context: new AudioContext() };\n"
      + "navigator.mediaDevices.getUserMedia = (asks) => new Promise((done) => setTimeout(done, made.wait)).then(() => {\n"
      + "  if (made.refuses) throw new Error('NotAllowedError');\n"
      + "  const tone = made.context.createOscillator(), out = made.context.createMediaStreamDestination();\n"
      + "  tone.frequency.value = 1000; tone.connect(out); tone.start(); made.all.push(out.stream.getAudioTracks()[0]); return out.stream;\n"
      + "});\n"
      + "const loudness = (track) => {\n"
      + "  if (!made.ears.has(track)) { const ear = made.context.createAnalyser(); made.context.createMediaStreamSource(new MediaStream([track])).connect(ear); made.ears.set(track, ear); }\n"
      + "  const now = new Float32Array(2048); made.ears.get(track).getFloatTimeDomainData(now); return now.reduce((most, it) => Math.max(most, Math.abs(it)), 0);\n"
      + "};\n"
      + "const dialed = (track) => {\n"
      + "  loudness(track); const now = new Float32Array(2048), rate = made.context.sampleRate; made.ears.get(track).getFloatTimeDomainData(now);\n"
      + "  const level = (hertz) => { let a = 0, b = 0; now.forEach((it, i) => { a += it * Math.cos(2 * Math.PI * hertz * i / rate); b += it * Math.sin(2 * Math.PI * hertz * i / rate); });\n"
      + "    return 2 * (a * a + b * b) / now.length / now.length; };\n"
      + "  const power = now.reduce((sum, it) => sum + it * it, 0) / now.length;\n"
      + "  return power > 0.0005 && level(697) + level(1209) > 0.7 * power && Math.min(level(697), level(1209)) > 0.1 * power;\n"
      + "};\n"
      + "const real = RTCPeerConnection.prototype.getStats;\n"
      + "RTCPeerConnection.prototype.getStats = function () {\n"
      + "  return real.call(this).then((all) => { const list = new Map(); all.forEach((it, id) => list.set(id, it));\n"
      + "    const level = this.getReceivers().filter((it) => it.track.kind === 'audio').reduce((most, it) => Math.max(most, loudness(it.track)), 0);\n"
      + "    return list.set('heard', { id: 'heard', type: 'heard', timestamp: Date.now(), level: level, dialed: this.getReceivers().some((it) => it.track.kind === 'audio' && dialed(it.track)), open: made.all.filter((it) => it.readyState === 'live').length }); });\n"
      + "};";

  private final BlockingQueue<String> microphone = new LinkedBlockingQueue<>();
  private JavaAudioDeviceModule module;
  private PeerConnectionFactory factory;
  private AudioSource source;
  private AudioTrack track;
  private final List<Side> sides = new ArrayList<>();

  /** The page that has made-up microphones, and whether there are to be none */
  private FactoryPage made;
  private boolean isReal;

  @Before
  public void setUp() {
    MadeUp.assumeNothingReal();
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions());
    module = JavaAudioDeviceModule.builder(context)
        .setAudioRecordStateCallback(new JavaAudioDeviceModule.AudioRecordStateCallback() {
          @Override public void onWebRtcAudioRecordStart() { microphone.add("start"); }
          @Override public void onWebRtcAudioRecordStop() { microphone.add("stop"); }
        })
        .setAudioRecordErrorCallback(new JavaAudioDeviceModule.AudioRecordErrorCallback() {
          @Override public void onWebRtcAudioRecordInitError(String errorMessage) { microphone.add("refused: " + errorMessage); }
          @Override public void onWebRtcAudioRecordStartError(JavaAudioDeviceModule.AudioRecordStartErrorCode errorCode, String errorMessage) {}
          @Override public void onWebRtcAudioRecordError(String errorMessage) { microphone.add("lost: " + errorMessage); }
        }).createAudioDeviceModule();
    // so nothing is heard in the room
    module.setSpeakerMute(true);
    factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory();
    source = factory.createAudioSource(new MediaConstraints());
    track = factory.createAudioTrack("mic", source);
  }

  @After
  public void tearDown() {
    for (Side it : sides) it.connection.dispose();
    source.dispose();
    factory.dispose();
  }

  /** One side, whose candidates go to the other at once */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection;
    final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    final List<MediaStream> streams = Collections.synchronizedList(new ArrayList<>());
    private final List<IceCandidate> early = new ArrayList<>();
    private Side other;

    Side() {
      connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
      sides.add(this);
      if (made != connection.page() && !isReal) connection.page().run(MADE_UP);
      made = connection.page();
    }

    synchronized void trickle(Side other) {
      this.other = other;
      for (IceCandidate it : early) other.connection.addIceCandidate(it);
      early.clear();
    }

    @Override public synchronized void onIceCandidate(IceCandidate candidate) {
      if (other == null) early.add(candidate); else other.connection.addIceCandidate(candidate);
    }
    @Override public void onTrack(RtpTransceiver transceiver) { events.add("track " + transceiver.getMid() + " " + transceiver.getDirection()); }
    @Override public void onAddTrack(RtpReceiver receiver, MediaStream[] mediaStreams) {
      StringBuilder ids = new StringBuilder();
      for (MediaStream it : mediaStreams) ids.append(' ').append(it.getId()).append(':').append(it.audioTracks.size());
      events.add("add track " + receiver.track().id() + ids);
    }
    @Override public void onAddStream(MediaStream stream) {
      streams.add(stream);
      events.add("add stream " + stream);
    }
    @Override public void onRemoveTrack(RtpReceiver receiver) { events.add("remove track " + receiver.track().id()); }
    @Override public void onRemoveStream(MediaStream stream) { events.add("remove stream " + stream); }
    @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onDataChannel(DataChannel dataChannel) {}
    @Override public void onRenegotiationNeeded() { events.add("needed"); }

    String next() throws Exception {
      String it;
      do it = events.poll(PATIENCE_S, TimeUnit.SECONDS); while ("needed".equals(it));
      return it;
    }

    /** How loud what arrives is, and how many microphones the page has open */
    double[] heard() throws Exception {
      CompletableFuture<RTCStatsReport> report = new CompletableFuture<>();
      connection.getStats(report::complete);
      RTCStats it = report.get(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().get("heard");
      assertNotNull("The connection is closed", it);
      return new double[] {((Number) it.getMembers().get("level")).doubleValue(), ((Number) it.getMembers().get("open")).doubleValue()};
    }

    /** How often in 4 s this side hears the tone of a telephone's 1 and hardly anything else */
    int timesDialed() throws Exception {
      int times = 0;
      for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(4); System.nanoTime() < end; Thread.sleep(50)) {
        CompletableFuture<RTCStatsReport> report = new CompletableFuture<>();
        connection.getStats(report::complete);
        if (Boolean.TRUE.equals(report.get(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().get("heard").getMembers().get("dialed"))) times++;
      }
      return times;
    }

    /** Waits until this side hears something, or nothing for a second */
    void waitFor(boolean isLoud) throws Exception {
      long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S);
      int times = 0;
      double level = 0;
      while (System.nanoTime() < end) {
        level = heard()[0];
        times = (isLoud ? level > 0.1 : level < 0.005) ? times + 1 : 0;
        if (times == (isLoud ? 1 : 10)) return;
        Thread.sleep(100);
      }
      throw new AssertionError("It hears " + level + " after " + PATIENCE_S + " s");
    }

    int openMicrophones() throws Exception {
      return (int) heard()[1];
    }
  }

  private interface Making { void run(SdpObserver observer); }

  private static SessionDescription wait(Making it) throws Exception {
    CompletableFuture<SessionDescription> done = new CompletableFuture<>();
    it.run(new SdpObserver() {
      @Override public void onCreateSuccess(SessionDescription sdp) { done.complete(sdp); }
      @Override public void onSetSuccess() { done.complete(null); }
      @Override public void onCreateFailure(String error) { done.completeExceptionally(new AssertionError(error)); }
      @Override public void onSetFailure(String error) { onCreateFailure(error); }
    });
    return done.get(PATIENCE_S, TimeUnit.SECONDS);
  }

  /** Makes an offer and an answer, and sets both on both sides; returns the offer */
  private static SessionDescription negotiate(Side offering, Side answering) throws Exception {
    SessionDescription offer = wait(it -> offering.connection.createOffer(it, new MediaConstraints()));
    wait(it -> offering.connection.setLocalDescription(it, offer));
    wait(it -> answering.connection.setRemoteDescription(it, offer));
    offering.trickle(answering);
    SessionDescription answer = wait(it -> answering.connection.createAnswer(it, new MediaConstraints()));
    wait(it -> answering.connection.setLocalDescription(it, answer));
    wait(it -> offering.connection.setRemoteDescription(it, answer));
    answering.trickle(offering);
    return offer;
  }

  /** Something an app does so that its track isn't sent any more */
  private interface Stop { void run(Side us, Side them, RtpSender sender) throws Exception; }

  /** Has the other side hear the track, and nothing once {@code stop} ran; {@code open} is how many microphones may still be open then */
  private void silences(int open, Stop stop) throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track, Collections.singletonList("me"));
    negotiate(us, them);
    them.waitFor(true);
    assertEquals(1, them.openMicrophones());
    stop.run(us, them, sender);
    them.waitFor(false);
    assertEquals("start", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
    if (open == 0) assertEquals("stop", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals(open, them.openMicrophones());
  }

  @Test public void aTrackThatIsTurnedOffIsSilentAndBackWhenItIsOn() throws Exception {
    silences(1, (us, them, sender) -> {
      assertTrue(track.setEnabled(false));
      them.waitFor(false);
      assertTrue(track.setEnabled(true));
      them.waitFor(true);
      // whichever object it's turned off with
      assertTrue(sender.track().setEnabled(false));
      assertFalse(track.enabled());
    });
  }
  @Test public void aTrackThatIsTakenOutOfItsSenderIsSilent() throws Exception { silences(0, (us, them, sender) -> assertTrue(sender.setTrack(null, false))); }
  @Test public void aTrackThatIsRemovedIsSilent() throws Exception { silences(0, (us, them, sender) -> assertTrue(us.connection.removeTrack(sender))); }

  /** As with Google's library: a sender goes on with a track that the app gave up, and some apps do that right after adding it. What stops it then closes the microphone too. */
  private void silencesWhatIsDisposed(Stop stop) throws Exception {
    silences(0, (us, them, sender) -> {
      track.dispose();
      source.dispose();
      Thread.sleep(500);
      them.waitFor(true);
      assertEquals(1, them.openMicrophones());
      assertThrows(IllegalStateException.class, () -> track.setEnabled(false));
      stop.run(us, them, sender);
    });
  }
  @Test public void aDisposedTrackIsHeardUntilItIsRemoved() throws Exception { silencesWhatIsDisposed((us, them, sender) -> assertTrue(us.connection.removeTrack(sender))); }
  @Test public void aDisposedTrackIsHeardUntilItsSenderGetsNone() throws Exception { silencesWhatIsDisposed((us, them, sender) -> assertTrue(sender.setTrack(null, false))); }
  @Test public void aDisposedTrackIsHeardUntilItsLineEnds() throws Exception {
    silencesWhatIsDisposed((us, them, sender) -> us.connection.getTransceivers().get(0).stop());
  }
  @Test public void aDisposedTrackIsHeardUntilTheConnectionCloses() throws Exception { silencesWhatIsDisposed((us, them, sender) -> us.connection.close()); }

  /** In two connections, the last one that stops counts */
  @Test
  public void aDisposedTrackIsOverWithItsLastSender() throws Exception {
    Side us = new Side(), them = new Side(), others = new Side();
    RtpSender sender = us.connection.addTrack(track);
    others.connection.addTrack(track);
    RtcTrack its = track.its;
    track.dispose();
    negotiate(us, them);
    them.waitFor(true);
    others.connection.dispose();
    Thread.sleep(500);
    them.waitFor(true);
    assertFalse(its.isEnded());
    assertTrue(us.connection.removeTrack(sender));
    them.waitFor(false);
    assertTrue(its.isEnded());
    assertEquals(0, them.openMicrophones());
    // one that nobody sends is over at once
    AudioTrack unused = factory.createAudioTrack("unused", source);
    unused.dispose();
    assertTrue(unused.its.isEnded());
  }

  @Test public void aMutedMicrophoneIsSilent() throws Exception { silences(1, (us, them, sender) -> module.setMicrophoneMute(true)); }
  @Test public void aConnectionThatMayNotRecordIsSilent() throws Exception { silences(0, (us, them, sender) -> us.connection.setAudioRecording(false)); }
  @Test public void aLineThatEndsIsSilent() throws Exception { silences(0, (us, them, sender) -> us.connection.getTransceivers().get(0).stop()); }
  @Test public void aClosedConnectionIsSilent() throws Exception { silences(0, (us, them, sender) -> us.connection.close()); }
  @Test public void aLineThatOnlyReceivesIsSilent() throws Exception {
    silences(0, (us, them, sender) -> {
      assertTrue(us.connection.getTransceivers().get(0).setDirection(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY));
      negotiate(us, them);
    });
  }
  @Test public void aTrackThatTheOtherSideTurnsDownIsSilent() throws Exception {
    silences(0, (us, them, sender) -> {
      assertTrue(them.connection.getTransceivers().get(0).setDirection(RtpTransceiver.RtpTransceiverDirection.INACTIVE));
      negotiate(them, us);
    });
  }

  @Test
  public void whatStopsWhileTheMicrophoneOpensIsNeverHeard() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.page().run("made.wait = 1500");
    RtpSender sender = us.connection.addTrack(track);
    negotiate(us, them);
    sender.setTrack(null, false);
    AudioTrack second = factory.createAudioTrack("second", source);
    assertTrue(sender.setTrack(second, false));
    second.dispose();
    assertTrue(us.connection.removeTrack(sender));
    Thread.sleep(2500);
    them.waitFor(false);
    assertEquals(0, them.openMicrophones());
    assertNull(microphone.poll());
  }

  @Test
  public void aMicrophoneThatDoesNotOpenIsToldAndTriedAgain() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.page().run("made.refuses = true");
    us.connection.addTrack(track);
    negotiate(us, them);
    String told = microphone.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertTrue(told, told.startsWith("refused: "));
    them.waitFor(false);
    assertEquals(0, them.openMicrophones());
    us.connection.page().run("made.refuses = false");
    track.setEnabled(true);
    them.waitFor(true);
    assertEquals("start", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
  }

  @Test
  public void theMicrophoneIsClosedUntilBothSidesAgree() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    SessionDescription offer = wait(it -> us.connection.createOffer(it, new MediaConstraints()));
    wait(it -> us.connection.setLocalDescription(it, offer));
    Thread.sleep(1000);
    assertEquals(0, them.openMicrophones());
    assertNull(microphone.poll());
  }

  @Test
  public void anotherTrackIsHeardInTheSameLineWithoutAnOffer() throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track);
    negotiate(us, them);
    them.waitFor(true);
    AudioTrack second = factory.createAudioTrack("second", source);
    assertTrue(sender.setTrack(second, true));
    track.dispose();
    assertEquals("second", sender.track().id());
    assertEquals("mic", sender.id());
    Thread.sleep(500);
    them.waitFor(true);
    assertEquals(1, them.openMicrophones());
  }

  @Test
  public void oneTrackInTwoConnectionsIsHeardUntilTheLastOneCloses() throws Exception {
    Side us = new Side(), them = new Side(), usToo = new Side(), themToo = new Side();
    us.connection.addTrack(track);
    usToo.connection.addTrack(track);
    negotiate(us, them);
    negotiate(usToo, themToo);
    them.waitFor(true);
    themToo.waitFor(true);
    assertEquals(1, them.openMicrophones());
    us.connection.close();
    them.waitFor(false);
    themToo.waitFor(true);
    usToo.connection.close();
    themToo.waitFor(false);
    assertEquals(0, them.openMicrophones());
  }

  /** An app that only listens never touches a track with Google's library either */
  @Test
  public void bothSidesHearEachOtherAndTheAppIsToldWhose() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track, Arrays.asList("ann", "all"));
    SessionDescription offer = negotiate(us, them);
    assertTrue(offer.description, offer.description.contains("a=msid:ann mic\r\n") && offer.description.contains("a=msid:all mic\r\n"));
    assertEquals("track 0 RECV_ONLY", them.next());
    assertEquals("add track mic ann:1 all:1", them.next());
    assertEquals("add stream [ann:A=1:V=0]", them.next());
    assertEquals("add stream [all:A=1:V=0]", them.next());
    them.waitFor(true);

    // the other way, in the same line, as Google's library does it
    RtpSender back = them.connection.addTrack(factory.createAudioTrack("their-mic", source), Collections.singletonList("bob"));
    assertEquals(1, them.connection.getTransceivers().size());
    assertEquals(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, them.connection.getTransceivers().get(0).getDirection());
    negotiate(them, us);
    assertEquals("track 0 SEND_RECV", us.next());
    assertTrue(us.next().endsWith(" bob:1"));
    assertEquals("add stream [bob:A=1:V=0]", us.next());
    us.waitFor(true);
    assertEquals(Collections.singletonList("bob"), back.getStreams());

    // and nothing more once it's removed
    AudioTrack theirs = us.streams.get(0).audioTracks.get(0);
    assertEquals(MediaStreamTrack.State.LIVE, theirs.state());
    assertTrue(them.connection.removeTrack(back));
    negotiate(them, us);
    assertTrue(us.next().startsWith("remove track "));
    assertEquals("remove stream [bob:A=0:V=0]", us.next());
    us.waitFor(false);
    them.waitFor(true);
  }

  @Test
  public void aStreamThatHasAnotherIdFromNowOnIsAnotherStream() throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track, Collections.singletonList("one"));
    negotiate(us, them);
    for (int i = 0; i < 2; i++) them.next();
    assertEquals("add stream [one:A=1:V=0]", them.next());
    sender.setStreams(Collections.singletonList("two"));
    negotiate(us, them);
    assertEquals("add stream [two:A=1:V=0]", them.next());
    assertEquals("remove stream [one:A=0:V=0]", them.next());
    them.waitFor(true);
  }

  @Test
  public void theOtherSidesTrackCanBeTurnedOff() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    negotiate(us, them);
    them.waitFor(true);
    AudioTrack theirs = (AudioTrack) them.connection.getReceivers().get(0).track();
    theirs.setVolume(0.5);
    assertTrue(theirs.setEnabled(false));
    them.waitFor(false);
    assertTrue(theirs.setEnabled(true));
    them.waitFor(true);
  }

  @Test
  public void theFirstPacketAndTheStatsOfALine() throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track);
    negotiate(us, them);
    CompletableFuture<MediaStreamTrack.MediaType> first = new CompletableFuture<>();
    RtpReceiver receiver = them.connection.getReceivers().get(0);
    receiver.SetObserver(first::complete);
    assertEquals(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, first.get(PATIENCE_S, TimeUnit.SECONDS));
    assertTrue(types(it -> us.connection.getStats(sender, it)).contains("outbound-rtp"));
    List<String> received = types(it -> them.connection.getStats(receiver, it));
    assertTrue(received.toString(), received.contains("inbound-rtp") && !received.contains("outbound-rtp"));
  }

  private interface Asking { void run(RTCStatsCollectorCallback callback); }

  private static List<String> types(Asking asking) throws Exception {
    CompletableFuture<RTCStatsReport> report = new CompletableFuture<>();
    asking.run(report::complete);
    List<String> types = new ArrayList<>();
    for (RTCStats it : report.get(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().values()) types.add(it.getType());
    return types;
  }

  @Test
  public void anOfferToReceiveOnlyHasALineWithoutATrack() throws Exception {
    Side us = new Side(), them = new Side();
    MediaConstraints constraints = new MediaConstraints();
    constraints.mandatory.add(new MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"));
    SessionDescription offer = wait(it -> us.connection.createOffer(it, constraints));
    assertTrue(offer.description, offer.description.contains("m=audio") && offer.description.contains("a=recvonly"));
    wait(it -> us.connection.setLocalDescription(it, offer));
    wait(it -> them.connection.setRemoteDescription(it, offer));
    // it answers with its microphone
    them.connection.addTrack(track);
    SessionDescription answer = wait(it -> them.connection.createAnswer(it, new MediaConstraints()));
    wait(it -> them.connection.setLocalDescription(it, answer));
    wait(it -> us.connection.setRemoteDescription(it, answer));
    us.trickle(them);
    them.trickle(us);
    us.waitFor(true);
    assertEquals(1, us.connection.getTransceivers().size());
  }

  @Test
  public void whatIsGivenUpCanNotBeUsed() throws Exception {
    Side us = new Side();
    RtpSender sender = us.connection.addTrack(track);
    String id = sender.id();
    RtpSender again = us.connection.getSenders().get(0);
    assertEquals(id, again.id());
    // as Google's library does it, those from before are given up once the app asks again
    us.connection.getSenders();
    assertThrows(IllegalStateException.class, again::id);
    assertThrows(IllegalStateException.class, sender::id);
    // which does nothing to the track
    assertEquals(MediaStreamTrack.State.LIVE, track.state());
    assertThrows(IllegalStateException.class, () -> us.connection.addTrack(track));
    track.dispose();
    assertThrows(IllegalStateException.class, track::id);
    assertThrows(IllegalStateException.class, () -> us.connection.addTransceiver(track));
    // the sender goes on with it
    assertEquals("mic", us.connection.getSenders().get(0).track().id());
    assertThrows(UnsupportedOperationException.class, () -> us.connection.getSenders().get(0).setFrameEncryptor(() -> 1));
    us.connection.close();
    assertThrows(IllegalStateException.class, () -> us.connection.addTrack(factory.createAudioTrack("late", source)));
    assertEquals(1, us.connection.getTransceivers().size());
  }

  /** The other side hears them, though the microphone is off */
  @Test
  public void tonesOfATelephoneAreHeard() throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track);
    DtmfSender tones = sender.dtmf();
    assertFalse("There's nobody yet", tones.canInsertDtmf());
    assertFalse(tones.insertDtmf("1", 200, 50));
    negotiate(us, them);
    them.waitFor(true);
    track.setEnabled(false);
    them.waitFor(false);
    assertTrue(tones.canInsertDtmf());
    assertFalse("No key", tones.insertDtmf("x", 200, 50));
    assertFalse("Too short", tones.insertDtmf("1", 10, 50));
    // Our offer has tones by both clocks. The other web view doesn't get to see one of them, as it would send tones that are too short, and so doesn't answer it.
    assertTrue("The app has to see what it set", them.connection.getRemoteDescription().description.contains("telephone-event/8000"));
    assertFalse(us.connection.getRemoteDescription().description.contains("telephone-event/8000"));
    assertTrue(tones.insertDtmf("159D#", 1000, 50));
    assertEquals(1000, tones.duration());
    assertEquals(50, tones.interToneGap());
    them.waitFor(true);
    for (int i = 0; i < 600 && !tones.tones().isEmpty(); i++) Thread.sleep(50);
    assertEquals("", tones.tones());
    them.waitFor(false);
    us.connection.close();
    assertFalse(tones.canInsertDtmf());
  }

  /** They go past what encrypts, so somebody without the key would hear them */
  @Test
  public void aCallWithAFrameCryptorSendsNoTones() throws Exception {
    assumeTrue(CHROME >= 109);
    Side them = new Side(), plain = new Side(), ear = new Side();
    FrameCryptorKeyProvider keys = FrameCryptorFactory.createFrameCryptorKeyProvider(true, new byte[] {1, 2, 3}, 0, new byte[0], -1, 16, false);
    try {
      keys.setSharedKey(0, new byte[] {1});
      Side us = new Side();
      RtpSender sender = us.connection.addTrack(track);
      FrameCryptor cryptor = FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, keys);
      cryptor.setEnabled(true);
      negotiate(us, them);
      // noise, as it has no key
      them.waitFor(true);
      // the web view takes tones a moment later
      Thread.sleep(3_000);
      StringBuilder all = new StringBuilder();
      int most = 0;
      for (boolean isOn : new boolean[] {true, false}) {
        cryptor.setEnabled(isOn);
        Thread.sleep(1_000);
        boolean can = sender.dtmf().canInsertDtmf(), is = sender.dtmf().insertDtmf("1", 2000, 50);
        int times = them.timesDialed();
        all.append("on ").append(isOn).append(": can ").append(can).append(", is sent ").append(is).append(", heard ").append(times).append(" times; ");
        most = Math.max(most, can || is ? 1 : times);
      }
      // proves that they'd have been noticed
      AudioTrack another = factory.createAudioTrack("another", source);
      RtpSender usual = plain.connection.addTrack(another);
      negotiate(plain, ear);
      ear.waitFor(true);
      Thread.sleep(3_000);
      assertTrue(usual.dtmf().insertDtmf("1", 2000, 50));
      int noticed = ear.timesDialed();
      System.out.println("Tones beside a FrameCryptor: " + all + "without one, heard " + noticed + " times");
      assertTrue("It notices no tones", noticed > 5);
      assertEquals("Tones went out as they are: " + all, 0, most);
    } finally {
      keys.dispose();
    }
  }

  /** Every order of `items`, one after another */
  private static <T> List<List<T>> orders(List<T> items) {
    if (items.isEmpty()) return Collections.singletonList(Collections.emptyList());
    List<List<T>> all = new ArrayList<>();
    for (T first : items) {
      List<T> rest = new ArrayList<>(items);
      rest.remove(first);
      for (List<T> it : orders(rest)) {
        List<T> order = new ArrayList<>(Collections.singletonList(first));
        order.addAll(it);
        all.add(order);
      }
    }
    return all;
  }

  /** Google's sample gives up the connection, the source and the factory, and never the track; other apps have other orders */
  @Test(timeout = 180_000)
  public void everythingCanBeDisposedInAnyOrderAndTwice() throws Exception {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    for (List<String> order : orders(Arrays.asList("track", "source", "connection", "factory", "module"))) {
      JavaAudioDeviceModule module = JavaAudioDeviceModule.builder(context).createAudioDeviceModule();
      module.setSpeakerMute(true);
      PeerConnectionFactory factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory();
      AudioSource source = factory.createAudioSource(new MediaConstraints());
      AudioTrack track = factory.createAudioTrack("mic", source);
      MediaStream stream = factory.createLocalMediaStream("stream");
      assertTrue(stream.addTrack(track));
      PeerConnection connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), new Silent());
      RtpSender sender = connection.addTrack(track, Collections.singletonList(stream.getId()));
      SessionDescription offer = wait(it -> connection.createOffer(it, new MediaConstraints()));
      wait(it -> connection.setLocalDescription(it, offer));
      for (int i = 0; i < 2; i++) {
        for (String it : order) {
          switch (it) {
            case "track": track.dispose(); break;
            case "source": source.dispose(); break;
            case "connection": connection.dispose(); break;
            case "factory": factory.dispose(); break;
            default: module.release();
          }
        }
      }
      // these are in what was disposed already, and some apps do it again
      stream.dispose();
      sender.dispose();
    }
  }

  /** Hears nothing */
  private static class Silent implements PeerConnection.Observer {
    @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
    @Override public void onIceCandidate(IceCandidate candidate) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onDataChannel(DataChannel dataChannel) {}
    @Override public void onRenegotiationNeeded() {}
  }

  /** While both sides talk, too: the other side hears nothing any more, whichever is given up first */
  @Test
  public void aSourceThatIsDisposedFirstLetsTheTrackGoOn() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    negotiate(us, them);
    them.waitFor(true);
    source.dispose();
    Thread.sleep(500);
    them.waitFor(true);
    us.connection.dispose();
    them.waitFor(false);
    track.dispose();
    source.dispose();
    assertEquals(0, them.openMicrophones());
  }

  /** The real one, which only emulators may open; without the permission, nothing opens it */
  @Test
  public void theRealMicrophoneNeedsThePermission() throws Exception {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    boolean isAllowed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    assumeTrue("The microphone of a real device isn't for tests", !isAllowed || org.morethansolitaire.tinywebrtc.devices.GuardedRunnerKt.isEmulator());
    isReal = true;
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    negotiate(us, them);
    String told = microphone.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertTrue(told, isAllowed ? told.equals("start") : told.contains("android.permission.RECORD_AUDIO"));
  }

  /** Each factory has a page, and before Chrome 92 all pages play through one output, which goes with the page that played first */
  @Test
  public void aConnectionIsHeardAfterThoseOfAnotherFactoryClosed() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    negotiate(us, them);
    them.waitFor(true);
    PeerConnectionFactory first = factory;
    AudioSource firstSource = source;
    factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory();
    source = factory.createAudioSource(new MediaConstraints());
    track = factory.createAudioTrack("mic", source);
    Side we = new Side(), others = new Side();
    we.connection.addTrack(track);
    negotiate(we, others);
    others.waitFor(true);
    us.connection.dispose();
    them.connection.dispose();
    sides.removeAll(Arrays.asList(us, them));
    firstSource.dispose();
    first.dispose();
    Thread.sleep(2000);
    others.waitFor(true);
  }

  /** Otherwise an app would go on showing that it records */
  @Test
  public void aPageThatGoesTellsThatTheMicrophoneIsClosed() throws Exception {
    for (int i = 0; i < 2; i++) {
      Side us = new Side(), them = new Side();
      us.connection.addTrack(track);
      negotiate(us, them);
      them.waitFor(true);
      assertEquals("start", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
      FactoryPage page = us.connection.page();
      LostPage.lose(page);
      assertEquals("lost: The system ended the WebView", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
      assertEquals("stop", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
    }
    // one that had it closed has nothing to tell
    Side last = new Side();
    LostPage.lose(last.connection.page());
    assertNull(microphone.poll(1, TimeUnit.SECONDS));
  }

  @Test
  public void aFactoryThatIsDisposedAtOnceHasToldThatTheMicrophoneIsClosed() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    negotiate(us, them);
    them.waitFor(true);
    assertEquals("start", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
    us.connection.dispose();
    them.connection.dispose();
    factory.dispose();
    assertEquals("stop", microphone.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertNull(microphone.poll(1, TimeUnit.SECONDS));
  }
}
