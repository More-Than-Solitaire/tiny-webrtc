package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

/** How long a key provider counts, and for what. Whether what it encrypts can be read is tried in compare/, beside Stream's library. */
public class FrameCryptorTest {
  private PeerConnectionFactory factory;

  /** All that {@link #keys} made */
  private final List<FrameCryptorKeyProvider> providers = new ArrayList<>();

  /** Pictures that come all the time, until {@link #isOver} */
  private VideoSource source;
  private volatile boolean isOver;

  @Before
  public void setUp() {
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
    source = factory.createVideoSource(false);
  }

  @After
  public void tearDown() {
    isOver = true;
    source.dispose();
    factory.dispose();
    // or the next tests' connections would encrypt
    for (FrameCryptorKeyProvider it : providers) {
      try { it.dispose(); } catch (IllegalStateException e) { /* a test did it */ }
    }
    assertEquals(false, FrameCryptorFactory.isAskedFor());
  }

  private FrameCryptorKeyProvider keys() {
    FrameCryptorKeyProvider it = FrameCryptorFactory.createFrameCryptorKeyProvider(true, new byte[] {1, 2, 3}, 0, new byte[0], -1, 16, false);
    providers.add(it);
    return it;
  }

  private PeerConnection connection() {
    return new Side().connection;
  }

  @Test
  public void anOldWebViewIsRefusedAndNothingIsShut() {
    assumeTrue(WebViewVersion.get() < 109);
    assertThrows(UnsupportedOperationException.class, this::keys);
    assertEquals(false, FrameCryptorFactory.isAskedFor());
  }

  @Test
  public void aConnectionFromBeforeTheKeysTakesNoCryptor() {
    assumeTrue(WebViewVersion.get() >= 109);
    PeerConnection before = connection();
    RtpSender sender = before.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).getSender();
    FrameCryptorKeyProvider keys = keys();
    assertThrows(IllegalStateException.class, () -> FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, keys));
    before.dispose();
  }

  /** The app disposed of it between making a connection and its first track. That one stays shut, and takes a cryptor of the next provider; those made without one send as always. */
  @Test
  public void aConnectionStaysShutWithoutItsProvider() throws Exception {
    assumeTrue(WebViewVersion.get() >= 109);
    film();
    Side plain = new Side(), viewer = new Side();
    FrameCryptorKeyProvider keys = keys();
    Side sender = new Side();
    keys.dispose();
    assertThrows(IllegalStateException.class, keys::dispose);
    Side after = new Side();
    sender.sendTo(viewer);
    after.sendTo(plain);
    plain.waitForPictures();
    Thread.sleep(4_000);
    assertEquals("Pictures went out as they are", 0, viewer.seen.get());
    FrameCryptor cryptor = FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender.connection.getSenders().get(0), "me", FrameCryptorAlgorithm.AES_GCM, keys());
    // proves that they'd have arrived
    cryptor.setEnabled(false);
    viewer.waitForPictures();
  }

  @Test
  public void aSecondProviderRightAfterTheLastOneCounts() throws Exception {
    assumeTrue(WebViewVersion.get() >= 109);
    film();
    Side viewer = new Side(), plain = new Side();
    FrameCryptorKeyProvider first = keys();
    first.dispose();
    FrameCryptorKeyProvider second = keys();
    // giving up the first one again doesn't count for the second
    assertThrows(IllegalStateException.class, first::dispose);
    Side sender = new Side();
    // nor does a third one that comes and goes
    keys().dispose();
    Side another = new Side();
    sender.sendTo(viewer, true);
    another.sendTo(plain);
    Thread.sleep(6_000);
    assertEquals("Pictures went out as they are", 0, viewer.seen.get() + plain.seen.get());
    FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender.connection.getSenders().get(0), "me", FrameCryptorAlgorithm.AES_GCM, second).setEnabled(false);
    viewer.waitForPictures();
    assertEquals("Pictures went out as they are", 0, plain.seen.get());
  }

  /** Has {@link #source} give pictures from now on */
  private void film() {
    source.getCapturerObserver().onCapturerStarted(true);
    new Thread(() -> {
      for (int i = 0; !isOver; i++) {
        JavaI420Buffer it = JavaI420Buffer.allocate(320, 240);
        for (int at = 0; at < it.getDataY().capacity(); at++) it.getDataY().put(at, (byte) (i * 8 + at / 320));
        VideoFrame frame = new VideoFrame(it, 0, System.nanoTime());
        try {
          source.getCapturerObserver().onFrameCaptured(frame);
          frame.release();
          Thread.sleep(100);
        } catch (Exception e) {
          // the test is over
          return;
        }
      }
    }).start();
  }

  /** Neither before the app makes a cryptor nor after that, though the other side names another source than it sends */
  @Test
  public void playsNothingThatIsNotEncrypted() throws Exception {
    assumeTrue(WebViewVersion.get() >= 109);
    film();
    FrameCryptorKeyProvider keys = keys();
    Side viewer = new Side(), sender = new Side();
    sender.sendTo(viewer, true, FrameCryptorTest::withAnotherSource);
    FrameCryptor sends = FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender.connection.getSenders().get(0), "me", FrameCryptorAlgorithm.AES_GCM, keys);
    sends.setEnabled(false);
    sender.waitUntilSent(50);
    assertEquals("Pictures were played without a cryptor", 0, viewer.decoded() + viewer.seen.get());
    FrameCryptor receives = FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, viewer.receiver, "me", FrameCryptorAlgorithm.AES_GCM, keys);
    Thread.sleep(1_000);
    receives.setEnabled(true);
    Thread.sleep(1_000);
    keys.setSharedKey(0, new byte[] {1});
    Thread.sleep(1_000);
    assertEquals("Pictures were played that aren't encrypted", 0, viewer.decoded() + viewer.seen.get());
    sends.setEnabled(true);
    for (long end = System.nanoTime() + 60_000_000_000L; viewer.decoded() < 5 && System.nanoTime() < end;) Thread.sleep(100);
    assertTrue("Nothing encrypted was played", viewer.decoded() >= 5);
    // a track has only what comes from the source that its line names
    sender.offer(viewer, it -> it);
    viewer.waitForPictures();
    sends.setEnabled(false);
    // what's on its way
    Thread.sleep(1_000);
    int before = viewer.seen.get();
    long decoded = viewer.decoded();
    receives.dispose();
    Thread.sleep(2_000);
    assertEquals("Pictures were played after the cryptor was gone", decoded + before, viewer.decoded() + viewer.seen.get());
  }

  /** What the test above is good for: the web view alone does play some */
  @Test
  public void aWebViewAlonePlaysWhatIsNotEncrypted() throws Exception {
    assumeTrue(WebViewVersion.get() >= 109);
    film();
    FrameCryptorKeyProvider keys = keys();
    // the first connection brings the script that holds it back
    FactoryPage page = new Side().connection.page();
    String isDone = "";
    for (long end = System.nanoTime() + 20_000_000_000L; !isDone.equals("true") && System.nanoTime() < end;) {
      CompletableFuture<String> done = new CompletableFuture<>();
      // it isn't there before the page is
      String script = "typeof PlainConnection === 'function' && !!(window.RTCPeerConnection = class extends PlainConnection { guardAs() {} })";
      InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> LostPage.webView(page).evaluateJavascript(script, done::complete));
      isDone = done.get(20, TimeUnit.SECONDS);
      Thread.sleep(50);
    }
    assertEquals("true", isDone);
    Side viewer = new Side(), sender = new Side();
    sender.sendTo(viewer, true, FrameCryptorTest::withAnotherSource);
    FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender.connection.getSenders().get(0), "me", FrameCryptorAlgorithm.AES_GCM, keys).setEnabled(false);
    sender.waitUntilSent(50);
    long decoded = viewer.decoded();
    System.out.println("By itself, the web view played " + decoded + " pictures that weren't encrypted, and the app got " + viewer.seen.get());
    assertTrue("The web view plays nothing that isn't encrypted by itself either", decoded > 0);
  }

  /** That would make its lines anew, and the web view may play what comes in them as it is then */
  @Test
  public void aConnectionThatEncryptsTakesNothingBack() throws Exception {
    assumeTrue(WebViewVersion.get() >= 109);
    film();
    keys();
    Side viewer = new Side(), sender = new Side();
    sender.connection.addTrack(factory.createVideoTrack("gray", source));
    // only an offer that has no answer yet can be taken back
    SessionDescription offer = made(it -> sender.connection.createOffer(it, new MediaConstraints()));
    made(it -> sender.connection.setLocalDescription(it, offer));
    made(it -> viewer.connection.setRemoteDescription(it, offer));
    SessionDescription back = new SessionDescription(SessionDescription.Type.ROLLBACK, "");
    for (Step step : new Step[] {it -> viewer.connection.setRemoteDescription(it, back), it -> sender.connection.setLocalDescription(it, back)}) {
      Throwable refusal = assertThrows(ExecutionException.class, () -> made(step)).getCause();
      assertTrue(refusal.getMessage(), refusal.getMessage().contains("takes no rollback"));
    }
    // and both go on
    assertEquals(PeerConnection.SignalingState.HAVE_REMOTE_OFFER, viewer.connection.signalingState());
    assertEquals(PeerConnection.SignalingState.HAVE_LOCAL_OFFER, sender.connection.signalingState());
    SessionDescription answer = made(it -> viewer.connection.createAnswer(it, new MediaConstraints()));
    made(it -> viewer.connection.setLocalDescription(it, answer));
    made(it -> sender.connection.setRemoteDescription(it, answer));
    assertEquals(PeerConnection.SignalingState.STABLE, sender.connection.signalingState());
  }

  /** {@code it} with another source in place of each of its own */
  private static SessionDescription withAnotherSource(SessionDescription it) {
    return new SessionDescription(it.type, it.description.replaceAll("(?m)^a=ssrc-group:.*\r?\n", "").replaceAll("(?m)^a=ssrc:\\d+", "a=ssrc:1000"));
  }

  /** The system can end the page at any time, also right before the app makes its cryptors. Google's library has nothing like that, so an app doesn't expect an exception there. */
  @Test
  public void aCryptorForALostConnectionDoesNothing() throws Exception {
    assumeTrue(WebViewVersion.get() >= 109);
    FrameCryptorKeyProvider keys = keys();
    keys.setSharedKey(0, new byte[] {1});
    Side side = new Side();
    RtpTransceiver line = side.connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO);
    // a page that said nothing yet would load again instead
    made(it -> side.connection.createOffer(it, new MediaConstraints()));
    LostPage.lose(side.connection.page());
    for (long end = System.nanoTime() + 20_000_000_000L; side.connection.connectionState() != PeerConnection.PeerConnectionState.FAILED && System.nanoTime() < end;) Thread.sleep(50);
    assertEquals(PeerConnection.PeerConnectionState.FAILED, side.connection.connectionState());
    FrameCryptor sends = FrameCryptorFactory.createFrameCryptorForRtpSender(factory, line.getSender(), "me", FrameCryptorAlgorithm.AES_GCM, keys);
    FrameCryptor receives = FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, line.getReceiver(), "them", FrameCryptorAlgorithm.AES_GCM, keys);
    for (FrameCryptor it : new FrameCryptor[] {sends, receives}) {
      it.setEnabled(true);
      it.setKeyIndex(0);
      assertTrue(it.isEnabled());
    }
    keys.setSharedKey(1, new byte[] {2});
    assertTrue(keys.cryptors().isEmpty());
    sends.dispose();
    receives.dispose();
    // the next page has a connection that works
    assertEquals(PeerConnection.SignalingState.STABLE, connection().signalingState());
  }

  /** People come and go in a long call, and each new key goes to all that are there */
  @Test
  public void cryptorsOfThoseWhoLeftAreForgotten() {
    assumeTrue(WebViewVersion.get() >= 109);
    FrameCryptorKeyProvider keys = keys();
    List<PeerConnection> connections = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      PeerConnection it = connection();
      connections.add(it);
      RtpTransceiver line = it.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO);
      FrameCryptorFactory.createFrameCryptorForRtpSender(factory, line.getSender(), "me", FrameCryptorAlgorithm.AES_GCM, keys);
      FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, line.getReceiver(), "them", FrameCryptorAlgorithm.AES_GCM, keys);
    }
    assertEquals(6, keys.cryptors().size());
    connections.remove(0).dispose();
    assertEquals(4, keys.cryptors().size());
    // another one for the same sender takes the place of the first
    RtpSender sender = connections.get(0).getSenders().get(0);
    FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, keys);
    assertEquals(4, keys.cryptors().size());
    for (PeerConnection it : connections) it.dispose();
    assertTrue(keys.cryptors().isEmpty());
    assertTrue(keys.setSharedKey(0, new byte[] {4}));
  }

  /** A side of a call, whose candidates go to the other one */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(new ArrayList<>()), this);

    /** Where the pictures arrive, once there are some; a second call of getReceivers would dispose of it, and of its track */
    RtpReceiver receiver;

    /** How many pictures arrived */
    final AtomicInteger seen = new AtomicInteger();

    private final CompletableFuture<Side> other = new CompletableFuture<>();

    /** Sends {@link #source} to {@code them} from now on */
    void sendTo(Side them) throws Exception {
      sendTo(them, false);
    }

    /** The same, in a line that's made for it if {@code inOwnLine} */
    void sendTo(Side them, boolean inOwnLine) throws Exception {
      sendTo(them, inOwnLine, it -> it);
    }

    /** The same, where {@code them} are told what {@code change} makes of the offer */
    void sendTo(Side them, boolean inOwnLine, UnaryOperator<SessionDescription> change) throws Exception {
      VideoTrack track = factory.createVideoTrack("gray", source);
      if (inOwnLine) connection.addTransceiver(track); else connection.addTrack(track);
      offer(them, change);
      them.receiver = them.connection.getReceivers().get(0);
      ((VideoTrack) them.receiver.track()).addSink(frame -> them.seen.incrementAndGet());
      other.complete(them);
      them.other.complete(this);
    }

    /** Has both agree on what this side offers, of which {@code them} are told what {@code change} makes of it */
    void offer(Side them, UnaryOperator<SessionDescription> change) throws Exception {
      SessionDescription offer = made(it -> connection.createOffer(it, new MediaConstraints()));
      made(it -> connection.setLocalDescription(it, offer));
      made(it -> them.connection.setRemoteDescription(it, change.apply(offer)));
      SessionDescription answer = made(it -> them.connection.createAnswer(it, new MediaConstraints()));
      made(it -> them.connection.setLocalDescription(it, answer));
      made(it -> connection.setRemoteDescription(it, answer));
    }

    /** The sum of {@code name} in the stats of this kind */
    private long sum(String type, String name) throws Exception {
      CompletableFuture<Long> sum = new CompletableFuture<>();
      connection.getStats(report -> {
        long all = 0;
        for (RTCStats it : report.getStatsMap().values()) {
          Object value = it.getType().equals(type) ? it.getMembers().get(name) : null;
          if (value != null) all += ((Number) value).longValue();
        }
        sum.complete(all);
      });
      return sum.get(20, TimeUnit.SECONDS);
    }

    /** How many pictures of the other side were decoded */
    long decoded() throws Exception {
      return sum("inbound-rtp", "framesDecoded");
    }

    /** Waits until this many packets went out */
    void waitUntilSent(int count) throws Exception {
      for (long end = System.nanoTime() + 60_000_000_000L; sum("outbound-rtp", "packetsSent") < count && System.nanoTime() < end;) Thread.sleep(100);
      assertTrue("Too little was sent", sum("outbound-rtp", "packetsSent") >= count);
      Thread.sleep(500);
    }

    void waitForPictures() throws Exception {
      for (long end = System.nanoTime() + 60_000_000_000L; seen.get() < 5 && System.nanoTime() < end;) Thread.sleep(100);
      String decoded = seen.get() >= 5 ? "" : ", of " + decoded() + " that were decoded and " + sum("inbound-rtp", "packetsReceived") + " packets";
      assertTrue("Only " + seen.get() + " pictures arrived" + decoded, seen.get() >= 5);
    }

    @Override public void onIceCandidate(IceCandidate it) { other.thenAccept(them -> them.connection.addIceCandidate(it)); }
    @Override public void onSignalingChange(PeerConnection.SignalingState now) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState now) {}
    @Override public void onIceConnectionReceivingChange(boolean is) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState now) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] them) {}
    @Override public void onDataChannel(DataChannel it) {}
    @Override public void onRenegotiationNeeded() {}
  }

  private interface Step { void run(SdpObserver observer); }

  /** What {@code step} makes, once it's done */
  private static SessionDescription made(Step step) throws Exception {
    CompletableFuture<SessionDescription> done = new CompletableFuture<>();
    step.run(new SdpObserver() {
      @Override public void onCreateSuccess(SessionDescription it) { done.complete(it); }
      @Override public void onSetSuccess() { done.complete(null); }
      @Override public void onCreateFailure(String error) { done.completeExceptionally(new AssertionError(error)); }
      @Override public void onSetFailure(String error) { onCreateFailure(error); }
    });
    return done.get(20, TimeUnit.SECONDS);
  }
}
