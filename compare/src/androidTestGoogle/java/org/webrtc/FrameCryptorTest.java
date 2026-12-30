package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.os.Build;
import androidx.test.platform.app.InstrumentationRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * What tiny-webrtc-compat's README says of the encryption in Google's library, as Stream has it: when it lets pictures out as they are. A receiver without a key sees
 * exactly those.
 */
public class FrameCryptorTest {
  /** Where all keys are derived with */
  private static final byte[] SALT = "a salt".getBytes(StandardCharsets.UTF_8);

  /** Somebody's key */
  private static final byte[] KEY = "a secret nobody may see".getBytes(StandardCharsets.UTF_8);

  /** Makes everything */
  private PeerConnectionFactory factory;

  /** The side that sends, and the one that looks */
  private PeerConnection from;
  private PeerConnection to;

  /** What the made-up pictures come from, and whether they still do */
  private VideoSource source;
  private volatile boolean isOver;

  /** Sends them */
  private RtpSender sender;

  /** How many pictures the other side saw */
  private final AtomicInteger seen = new AtomicInteger();

  /** What the cryptors said */
  private final List<FrameCryptor.FrameCryptionState> states = new CopyOnWriteArrayList<>();

  @Before
  public void connect() throws Exception {
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).createInitializationOptions());
    factory = PeerConnectionFactory.builder().setVideoEncoderFactory(new SoftwareVideoEncoderFactory()).setVideoDecoderFactory(new SoftwareVideoDecoderFactory())
        .createPeerConnectionFactory();
    source = factory.createVideoSource(false);
    PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(List.of());
    config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
    CountDownLatch connected = new CountDownLatch(2);
    // a side that doesn't know the other's description yet throws candidates away
    CompletableFuture<Void> agreed = new CompletableFuture<>();
    from = factory.createPeerConnection(config, new Observer(connected) {
      @Override public void onIceCandidate(IceCandidate it) { agreed.thenRun(() -> to.addIceCandidate(it)); }
    });
    to = factory.createPeerConnection(config, new Observer(connected) {
      @Override public void onIceCandidate(IceCandidate it) { agreed.thenRun(() -> from.addIceCandidate(it)); }
      @Override public void onTrack(RtpTransceiver it) { ((VideoTrack) it.getReceiver().track()).addSink(frame -> seen.incrementAndGet()); }
    });
    sender = from.addTrack(factory.createVideoTrack("gray", source), List.of("stream"));
    new Thread(this::film).start();
    SessionDescription offer = Description.of(it -> from.createOffer(it, new MediaConstraints()));
    Description.of(it -> from.setLocalDescription(it, offer));
    Description.of(it -> to.setRemoteDescription(it, offer));
    SessionDescription answer = Description.of(it -> to.createAnswer(it, new MediaConstraints()));
    Description.of(it -> to.setLocalDescription(it, answer));
    Description.of(it -> from.setRemoteDescription(it, answer));
    agreed.complete(null);
    assertTrue("They didn't connect", connected.await(20, TimeUnit.SECONDS));
  }

  @After
  public void end() throws Exception {
    isOver = true;
    Thread.sleep(100);
    from.dispose();
    to.dispose();
    source.dispose();
    factory.dispose();
  }

  /** Makes pictures of one gray after another */
  private void film() {
    source.getCapturerObserver().onCapturerStarted(true);
    for (int i = 0; !isOver; i++) {
      JavaI420Buffer it = JavaI420Buffer.allocate(320, 240);
      for (int at = 0; at < it.getDataY().capacity(); at++) it.getDataY().put(at, (byte) (i * 8 + at / 320));
      VideoFrame frame = new VideoFrame(it, 0, System.nanoTime());
      source.getCapturerObserver().onFrameCaptured(frame);
      frame.release();
      try { Thread.sleep(50); } catch (InterruptedException e) { return; }
    }
  }

  /** Whether the other side sees pictures now, once what was under way is through */
  private boolean seesPictures() throws Exception {
    Thread.sleep(1_000);
    int before = seen.get();
    Thread.sleep(1_500);
    return seen.get() > before + 5;
  }

  /** Fails unless the other side soon sees no more pictures, saying {@code when}: what was under way can take seconds on an emulator. A few in 1.5 s are leftovers. */
  private void assertUnseen(String when) throws Exception {
    Thread.sleep(1_000);
    long start = System.nanoTime();
    List<Integer> each = new ArrayList<>();
    do {
      int before = seen.get();
      Thread.sleep(1_500);
      each.add(seen.get() - before);
      if (each.get(each.size() - 1) <= 5) return;
    } while (System.nanoTime() - start < 13_500_000_000L);
    fail("Pictures are still seen " + when + ", in each 1.5 s: " + each);
  }

  /** Fails unless the other side sees pictures soon, once what was under way is through, saying {@code when}; an emulator can take seconds for a few. More than a second's, so that they aren't leftovers. */
  private void assertSeen(String when) throws Exception {
    Thread.sleep(1_000);
    int before = seen.get();
    long start = System.nanoTime();
    while (seen.get() <= before + 20 && System.nanoTime() - start < 30_000_000_000L) Thread.sleep(50);
    int more = seen.get() - before;
    assertTrue("Only " + more + " pictures " + when + ", after " + before, more > 20);
    System.out.println("FrameCryptorTest: " + more + " pictures " + when + " in " + (System.nanoTime() - start) / 1_000_000 + " ms");
  }

  /** Only logs whether the other side sees pictures {@code when} the cryptor is off, as that depends on the device: the library leaves a setting open when it copies its options */
  private void logWhetherSeen(String when) throws Exception {
    System.out.println("FrameCryptorTest: " + when + ", Android " + Build.VERSION.SDK_INT + " sends " + (seesPictures() ? "pictures as they are" : "nothing"));
  }

  private FrameCryptorKeyProvider keys(boolean discards) {
    return FrameCryptorFactory.createFrameCryptorKeyProvider(true, SALT, 0, new byte[0], -1, 16, discards);
  }

  /** Has what {@link #sender} sends go through a cryptor with {@code keys} */
  private FrameCryptor encrypts(FrameCryptorKeyProvider keys) {
    FrameCryptor it = FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, keys);
    it.setObserver((who, state) -> states.add(state));
    return it;
  }

  @Test
  public void sendsNothingAsItIsOnceSwitchedOn() throws Exception {
    assertSeen("before there's a cryptor");
    FrameCryptorKeyProvider keys = keys(false);
    keys.setSharedKey(0, KEY);
    FrameCryptor it = encrypts(keys);
    assertEquals("a new one is switched off", false, it.isEnabled());
    logWhetherSeen("with a cryptor that nobody switched on");
    it.setEnabled(true);
    assertUnseen("once it was switched on");
    sender.setTrack(factory.createVideoTrack("another", source), false);
    assertUnseen("with another track");
    it.setEnabled(false);
    logWhetherSeen("switched off again");
    it.setEnabled(true);
    assertUnseen("once it was on again");
    it.dispose();
    assertUnseen("without the cryptor's object");
    assertEquals(List.of(FrameCryptor.FrameCryptionState.OK), states);
  }

  @Test
  public void sendsNothingWithoutAKey() throws Exception {
    FrameCryptor it = encrypts(keys(false));
    it.setEnabled(true);
    assertUnseen("without a key");
    assertEquals(List.of(FrameCryptor.FrameCryptionState.MISSINGKEY), states);
  }

  /** It's told to drop them before that too, but an app can't rely on it: a phone and Android 15 sent them, and Android 9 and 10 didn't, also without being told */
  @Test
  public void sendsNothingAsItIsOnceSwitchedOnIfToldToDropThat() throws Exception {
    FrameCryptorKeyProvider keys = keys(true);
    keys.setSharedKey(0, KEY);
    FrameCryptor it = encrypts(keys);
    logWhetherSeen("told to drop them, and not switched on");
    it.setEnabled(true);
    assertUnseen("once it was switched on");
  }

  @Test
  public void isUnderstoodWithTheSameKey() throws Exception {
    FrameCryptorKeyProvider keys = keys(false);
    keys.setSharedKey(0, KEY);
    encrypts(keys).setEnabled(true);
    FrameCryptor it = FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, to.getReceivers().get(0), "them", FrameCryptorAlgorithm.AES_GCM, keys);
    it.setEnabled(true);
    assertSeen("with the same key");
  }

  /** What a call with descriptions gives */
  private static class Description implements SdpObserver {
    private final CountDownLatch done = new CountDownLatch(1);
    private SessionDescription it;
    private String error;

    interface Call { void with(SdpObserver observer); }

    static SessionDescription of(Call call) throws Exception {
      Description d = new Description();
      call.with(d);
      assertTrue(d.done.await(20, TimeUnit.SECONDS));
      assertEquals(null, d.error);
      return d.it;
    }

    @Override public void onCreateSuccess(SessionDescription made) { it = made; done.countDown(); }
    @Override public void onSetSuccess() { done.countDown(); }
    @Override public void onCreateFailure(String why) { error = why; done.countDown(); }
    @Override public void onSetFailure(String why) { error = why; done.countDown(); }
  }

  /** Counts down once it's connected */
  private abstract static class Observer implements PeerConnection.Observer {
    private final CountDownLatch connected;

    Observer(CountDownLatch connected) { this.connected = connected; }

    @Override public void onConnectionChange(PeerConnection.PeerConnectionState now) { if (now == PeerConnection.PeerConnectionState.CONNECTED) connected.countDown(); }
    @Override public void onSignalingChange(PeerConnection.SignalingState now) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState now) {}
    @Override public void onIceConnectionReceivingChange(boolean is) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState now) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] them) {}
    @Override public void onAddStream(MediaStream it) {}
    @Override public void onRemoveStream(MediaStream it) {}
    @Override public void onDataChannel(DataChannel it) {}
    @Override public void onRenegotiationNeeded() {}
  }
}
