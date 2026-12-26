package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.os.Build;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

/** When an app hears which codecs the web view has: it's asked once, and the answer comes on the thread that calls the app's observers */
public class CodecsTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  /** Longer than anything takes that doesn't wait, and shorter than {@link Codecs} waits, in ms */
  private static final long AT_ONCE_MS = 5_000;

  /** Has the page not answer until `answer()` */
  private static final String SILENCE = "const answer = tellCodecs; tellCodecs = () => {};";

  @Rule public final Timeout limit = Timeout.seconds(4 * PATIENCE_S);

  private PeerConnectionFactory factory;
  private PeerConnection connection;

  @Before
  public void setUp() {
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
  }

  @After
  public void tearDown() {
    if (connection != null) connection.dispose();
    factory.dispose();
  }

  private RtpCapabilities video() {
    return factory.getRtpReceiverCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO);
  }

  /** What's in {@code all}, in its order */
  private static List<String> names(RtpCapabilities all) {
    List<String> names = new ArrayList<>();
    for (RtpCapabilities.CodecCapability it : all.codecs) names.add(it.name + it.parameters);
    return names;
  }

  /** Only what the page says has header extensions */
  private static boolean isOfThePage(RtpCapabilities all) {
    return !all.headerExtensions.isEmpty();
  }

  /** Has a new connection that only receives, so that the app has no source, set its offer, and runs {@code then} in onSetSuccess */
  private <T> T inAnObserver(Callable<T> then) throws Exception {
    connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), new PeerConnection.Observer() {
      @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
      @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
      @Override public void onIceConnectionReceivingChange(boolean receiving) {}
      @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
      @Override public void onIceCandidate(IceCandidate candidate) {}
      @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
      @Override public void onDataChannel(DataChannel dataChannel) {}
      @Override public void onRenegotiationNeeded() {}
    });
    connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, new RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY));
    CompletableFuture<T> done = new CompletableFuture<>();
    connection.createOffer(new SdpObserver() {
      @Override public void onCreateSuccess(SessionDescription sdp) { connection.setLocalDescription(this, sdp); }
      @Override public void onSetSuccess() {
        try {
          done.complete(then.call());
        } catch (Exception e) {
          done.completeExceptionally(e);
        }
      }
      @Override public void onCreateFailure(String error) { done.completeExceptionally(new AssertionError(error)); }
      @Override public void onSetFailure(String error) { onCreateFailure(error); }
    }, new MediaConstraints());
    return done.get(PATIENCE_S, TimeUnit.SECONDS);
  }

  /** What {@link #video} has in an observer; fails if that waits */
  private RtpCapabilities videoInAnObserver() throws Exception {
    long[] took = new long[1];
    RtpCapabilities all = inAnObserver(() -> {
      long from = System.nanoTime();
      RtpCapabilities it = video();
      took[0] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from);
      return it;
    });
    assertTrue("It held up the observers for " + took[0] + " ms", took[0] < AT_ONCE_MS);
    return all;
  }

  /** The page once it runs, as one that's lost before is opened again by itself, and answers nobody */
  private FactoryPage silentPage() throws Exception {
    assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O);
    factory.page().run(SILENCE);
    inAnObserver(() -> null);
    return factory.page();
  }

  /** The page was asked with the connection, before the offer */
  @Test
  public void anObserverHasThemAll() throws Exception {
    RtpCapabilities all = videoInAnObserver();
    assertTrue(isOfThePage(all));
    assertEquals(names(video()), names(all));
  }

  /** The answer comes on this very thread */
  @Test
  public void anObserverDoesNotWaitForThem() throws Exception {
    factory.page().run(SILENCE);
    assertFalse(isOfThePage(videoInAnObserver()));
    factory.page().run("answer()");
    assertTrue(isOfThePage(video()));
  }

  /** The system can end a page at any time, also before it answered */
  @Test
  public void theNextPageIsAskedAsWell() throws Exception {
    FactoryPage before = silentPage();
    factory.createAudioSource(new MediaConstraints()).dispose();
    LostPage.lose(before);
    while (before.isAlive()) Thread.sleep(10);
    assertTrue(isOfThePage(video()));
  }

  @Test
  public void whoeverWaitsHearsFromTheNextPage() throws Exception {
    FactoryPage before = silentPage();
    CompletableFuture<RtpCapabilities> heard = CompletableFuture.supplyAsync(this::video);
    Thread.sleep(500);
    assertFalse(heard.isDone());
    LostPage.lose(before);
    assertTrue(isOfThePage(heard.get(PATIENCE_S, TimeUnit.SECONDS)));
  }
}
