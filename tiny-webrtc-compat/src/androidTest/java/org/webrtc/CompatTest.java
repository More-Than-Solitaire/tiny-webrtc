package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** What Google's own tests don't look at: messages that must not get lost, and what isn't possible here */
public class CompatTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  private PeerConnectionFactory factory;
  private final List<Side> sides = new ArrayList<>();

  @Before
  public void setUp() {
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions
        .builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
  }

  @After
  public void tearDown() {
    for (Side it : sides) it.connection.dispose();
    factory.dispose();
  }

  /** What comes in one channel, as texts: `state …`, `text …`, `bytes …` */
  private static class Log implements DataChannel.Observer {
    final BlockingQueue<String> all = new LinkedBlockingQueue<>();
    final DataChannel channel;

    Log(DataChannel channel) {
      this.channel = channel;
      channel.registerObserver(this);
    }

    @Override
    public void onBufferedAmountChange(long previousAmount) {}

    @Override
    public void onStateChange() {
      all.add("state " + channel.state());
    }

    @Override
    public void onMessage(DataChannel.Buffer buffer) {
      byte[] bytes = new byte[buffer.data.remaining()];
      buffer.data.get(bytes);
      all.add(buffer.binary ? "bytes " + Arrays.toString(bytes) : "text " + new String(bytes, StandardCharsets.UTF_8));
    }

    String next() throws InterruptedException {
      String it = all.poll(PATIENCE_S, TimeUnit.SECONDS);
      assertNotNull("Nothing came for " + PATIENCE_S + " s", it);
      return it;
    }
  }

  /** One side of a connection, whose candidates go to the other at once */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection;
    final BlockingQueue<DataChannel> channels = new LinkedBlockingQueue<>();
    final BlockingQueue<PeerConnection.PeerConnectionState> states = new LinkedBlockingQueue<>();
    final Set<Thread> threads = Collections.synchronizedSet(new HashSet<>());
    private final List<IceCandidate> early = new ArrayList<>();
    private Side other;

    Side(PeerConnection.RTCConfiguration config) {
      connection = factory.createPeerConnection(config, this);
      sides.add(this);
    }

    /** Has the candidates go to `other`, which knows this side's description by now */
    synchronized void trickle(Side other) {
      this.other = other;
      for (IceCandidate it : early) assertTrue(other.connection.addIceCandidate(it));
    }

    @Override
    public synchronized void onIceCandidate(IceCandidate candidate) {
      threads.add(Thread.currentThread());
      if (other == null) early.add(candidate); else other.connection.addIceCandidate(candidate);
    }

    @Override
    public void onDataChannel(DataChannel dataChannel) {
      threads.add(Thread.currentThread());
      channels.add(dataChannel);
    }

    @Override
    public void onConnectionChange(PeerConnection.PeerConnectionState newState) {
      states.add(newState);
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
    public void onRenegotiationNeeded() {}
  }

  /** Waits for a description, or for one to be set */
  private static class Waiting implements SdpObserver {
    private final CountDownLatch done = new CountDownLatch(1);
    private final AtomicReference<SessionDescription> description = new AtomicReference<>();
    private final AtomicReference<String> failure = new AtomicReference<>();

    @Override
    public void onCreateSuccess(SessionDescription sdp) {
      description.set(sdp);
      done.countDown();
    }

    @Override
    public void onSetSuccess() {
      done.countDown();
    }

    @Override
    public void onCreateFailure(String error) {
      failure.set(error);
      done.countDown();
    }

    @Override
    public void onSetFailure(String error) {
      onCreateFailure(error);
    }

    /** The description, or null if it was one that was set */
    SessionDescription get() throws InterruptedException {
      assertNull(failure());
      return description.get();
    }

    /** Why it failed, or null if it didn't */
    String failure() throws InterruptedException {
      assertTrue("No answer for " + PATIENCE_S + " s", done.await(PATIENCE_S, TimeUnit.SECONDS));
      return failure.get();
    }
  }

  private static PeerConnection.RTCConfiguration config() {
    return new PeerConnection.RTCConfiguration(Collections.emptyList());
  }

  private Side side() {
    return new Side(config());
  }

  /** Makes an offer and an answer, and sets both on both sides */
  private static void negotiate(Side offering, Side answering) throws InterruptedException {
    Waiting offer = new Waiting();
    offering.connection.createOffer(offer, new MediaConstraints());
    set(it -> offering.connection.setLocalDescription(it, get(offer)));
    set(it -> answering.connection.setRemoteDescription(it, get(offer)));
    offering.trickle(answering);
    Waiting answer = new Waiting();
    answering.connection.createAnswer(answer, new MediaConstraints());
    set(it -> answering.connection.setLocalDescription(it, get(answer)));
    set(it -> offering.connection.setRemoteDescription(it, get(answer)));
    answering.trickle(offering);
  }

  private static SessionDescription get(Waiting it) {
    try {
      return it.get();
    } catch (InterruptedException e) {
      throw new AssertionError(e);
    }
  }

  private interface Setting {
    void run(SdpObserver observer);
  }

  private static void set(Setting it) throws InterruptedException {
    Waiting done = new Waiting();
    it.run(done);
    done.get();
  }

  private static DataChannel.Buffer text(String text) {
    return new DataChannel.Buffer(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)), false);
  }

  private static Log open(DataChannel channel) throws InterruptedException {
    Log log = new Log(channel);
    if (channel.state() != DataChannel.State.OPEN) assertEquals("state OPEN", log.next());
    return log;
  }

  @Test
  public void everythingSentRightBeforeClosingArrives() throws Exception {
    Side us = side(), them = side();
    DataChannel ours = us.connection.createDataChannel("last words", new DataChannel.Init());
    Log log = new Log(ours);
    negotiate(us, them);
    assertEquals("state OPEN", log.next());
    byte[] large = new byte[60_000];
    for (int i = 0; i < 50; i++) assertTrue(ours.send(new DataChannel.Buffer(ByteBuffer.wrap(large), true)));
    assertTrue(ours.send(text("the end")));
    // the whole connection: Google's library would throw away what waits
    us.connection.close();
    assertEquals(PeerConnection.SignalingState.CLOSED, us.connection.signalingState());
    assertEquals(DataChannel.State.CLOSED, ours.state());

    DataChannel theirs = them.channels.poll(PATIENCE_S, TimeUnit.SECONDS);
    // an observer that comes late still gets it all
    Thread.sleep(1000);
    Log got = new Log(theirs);
    int blocks = 0;
    String it = got.next();
    while (it.startsWith("bytes") || it.equals("state OPEN")) {
      if (it.startsWith("bytes")) blocks++;
      it = got.next();
    }
    assertEquals("text the end", it);
    assertEquals(50, blocks);
    String closing = got.all.poll(PATIENCE_S, TimeUnit.SECONDS);
    if (closing == null && WebViewVersion.get() < 80) {
      // now and then, those never hear that a channel closed (see ROADMAP.md); nothing is lost
      System.out.println("closing got stuck");
      return;
    }
    assertEquals("state CLOSING", closing);
    assertEquals("state CLOSED", got.next());
  }

  @Test
  public void whatTheOtherSideSendsAtOnceIsAnswered() throws Exception {
    Side us = side(), them = side();
    DataChannel ours = us.connection.createDataChannel("\"</script>\u2028é😀", new DataChannel.Init());
    Log log = new Log(ours);
    negotiate(us, them);
    DataChannel theirs = them.channels.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertEquals("\"</script>\u2028é😀", theirs.label());
    assertTrue(theirs.id() >= 0);
    Log got = open(theirs);
    // right when it opens, which Chrome 124 would lose by itself
    assertTrue(theirs.send(text("hello \"</script>\u2028é😀")));
    assertTrue(theirs.send(new DataChannel.Buffer(ByteBuffer.wrap(new byte[] {0, -1, 127}), true)));
    // old web views would lose it, and then it isn't sent
    boolean sendsEmpty = theirs.send(text(""));
    assertEquals(WebViewVersion.get() >= 100, sendsEmpty);
    assertEquals("state OPEN", log.next());
    assertEquals("text hello \"</script>\u2028é😀", log.next());
    assertEquals("bytes [0, -1, 127]", log.next());
    if (sendsEmpty) assertEquals("text ", log.next());
    assertEquals(theirs.id(), ours.id());
    // all observers are called by one thread, and it isn't the main one
    Set<Thread> threads = new HashSet<>(us.threads);
    threads.addAll(them.threads);
    assertEquals(1, threads.size());
    assertFalse(threads.contains(Looper.getMainLooper().getThread()));
    ours.close();
    assertEquals("state CLOSING", got.next());
    assertEquals("state CLOSED", got.next());
  }

  @Test
  public void refusesWhatCanNotBeSent() throws Exception {
    Side us = side(), them = side();
    DataChannel ours = us.connection.createDataChannel("limits", new DataChannel.Init());
    assertFalse(ours.send(text("too early")));
    negotiate(us, them);
    open(ours);
    // half of a character
    assertFalse(ours.send(new DataChannel.Buffer(ByteBuffer.wrap(new byte[] {(byte) 0xc3}), false)));
    assertFalse(ours.send(new DataChannel.Buffer(ByteBuffer.allocate(17 * 1024 * 1024), true)));
    assertEquals(DataChannel.State.OPEN, ours.state());
    assertTrue(ours.send(text("this can")));
  }

  @Test
  public void channelsWithAnAgreedIdOpenOnBothSides() throws Exception {
    Side us = side(), them = side();
    DataChannel.Init init = new DataChannel.Init();
    init.negotiated = true;
    init.id = 7;
    DataChannel ours = us.connection.createDataChannel("agreed", init);
    DataChannel theirs = them.connection.createDataChannel("agreed", init);
    assertEquals(7, ours.id());
    assertNull("The id is in use", us.connection.createDataChannel("again", init));
    init.id = -1;
    assertNull("It has no id", us.connection.createDataChannel("none", init));
    init = new DataChannel.Init();
    init.maxRetransmits = 1;
    init.maxRetransmitTimeMs = 1;
    assertNull("Only one limit is possible", us.connection.createDataChannel("both", init));
    negotiate(us, them);
    open(ours);
    Log got = open(theirs);
    assertTrue(ours.send(text("7")));
    assertEquals("text 7", got.next());
    assertTrue(them.channels.isEmpty());
  }

  @Test
  public void statsHaveGooglesTypes() throws Exception {
    Side us = side(), them = side();
    DataChannel ours = us.connection.createDataChannel("stats", new DataChannel.Init());
    negotiate(us, them);
    open(ours);
    assertTrue(ours.send(text("12345")));
    BlockingQueue<RTCStatsReport> reports = new LinkedBlockingQueue<>();
    // what the web view says can be a little old
    RTCStats channel = null;
    for (int i = 0; i < 50 && channel == null; i++) {
      us.connection.getStats(reports::add);
      for (RTCStats it : reports.poll(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().values()) {
        if (it.getType().equals("data-channel") && BigInteger.valueOf(5).equals(it.getMembers().get("bytesSent"))) channel = it;
      }
      Thread.sleep(100);
    }
    assertNotNull(channel);
    assertEquals(1L, channel.getMembers().get("messagesSent"));
    assertEquals("stats", channel.getMembers().get("label"));
    assertTrue(Math.abs(channel.getTimestampUs() / 1000 - System.currentTimeMillis()) < 60_000);
    us.connection.close();
    us.connection.getStats(reports::add);
    assertFalse("After closing, there are the last ones", reports.poll(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().isEmpty());
  }

  @Test
  public void anOffersAudioAndVideoAreTaken() throws Exception {
    Side us = side(), them = side();
    us.connection.createDataChannel("data", new DataChannel.Init());
    Waiting offer = new Waiting();
    us.connection.createOffer(offer, new MediaConstraints());
    String sdp = offer.get().description;
    StringBuilder transport = new StringBuilder(), both = new StringBuilder(sdp);
    for (String it : sdp.split("\r\n")) if (it.matches("a=(ice-|fingerprint|setup).*")) transport.append(it).append("\r\n");
    // the lines as another library than Chrome's could write them
    for (String[] it : new String[][] {{"audio", "111 opus/48000/2"}, {"video", "96 VP8/90000"}}) {
      both.append("m=").append(it[0]).append(" 9 UDP/TLS/RTP/SAVPF ").append(it[1].split(" ")[0]).append("\r\nc=IN IP4 0.0.0.0\r\na=rtcp:9 IN IP4 0.0.0.0\r\na=mid:")
          .append(it[0]).append("\r\na=sendrecv\r\na=rtcp-mux\r\na=rtpmap:").append(it[1]).append("\r\na=msid:them ").append(it[0]).append("\r\n").append(transport);
    }
    String mid = sdp.replaceFirst("(?s).*a=mid:(\\S+).*", "$1");
    String all = both.toString().replaceFirst("a=group:BUNDLE " + mid, "a=group:BUNDLE " + mid + " audio video");
    set(it -> them.connection.setRemoteDescription(it, new SessionDescription(SessionDescription.Type.OFFER, all)));
    Waiting answer = new Waiting();
    them.connection.createAnswer(answer, new MediaConstraints());
    String answered = answer.get().description;
    int video = answered.indexOf("m=video");
    assertTrue(answered, answered.substring(answered.indexOf("m=audio"), video).contains("a=recvonly"));
    assertTrue(answered, answered.substring(video).contains("a=recvonly"));
  }

  @Test
  public void anOfferInTheWayIsOnlyTakenBackIfTheAppSaysSo() throws Exception {
    Side us = side(), them = side();
    us.connection.createDataChannel("us", new DataChannel.Init());
    them.connection.createDataChannel("them", new DataChannel.Init());
    set(us.connection::setLocalDescription);
    set(them.connection::setLocalDescription);
    assertEquals(PeerConnection.SignalingState.HAVE_LOCAL_OFFER, them.connection.signalingState());
    Waiting refused = new Waiting();
    them.connection.setRemoteDescription(refused, us.connection.getLocalDescription());
    assertNotNull(refused.failure());
    assertEquals(PeerConnection.SignalingState.HAVE_LOCAL_OFFER, them.connection.signalingState());
    assertNull(them.connection.getRemoteDescription());
  }

  /** Sends back whatever comes, and has the only reference to its channel, so that nothing outside of the connections holds on to them */
  private static class Player implements DataChannel.Observer {
    private final DataChannel channel;
    private final AtomicInteger count;
    private final AtomicBoolean stops;

    Player(DataChannel channel, AtomicInteger count, AtomicBoolean stops) {
      this.channel = channel;
      this.count = count;
      this.stops = stops;
    }

    @Override
    public void onBufferedAmountChange(long previousAmount) {}

    @Override
    public void onStateChange() {}

    @Override
    public void onMessage(DataChannel.Buffer buffer) {
      count.incrementAndGet();
      if (stops.get()) channel.close(); else new Handler(Looper.getMainLooper()).postDelayed(() -> channel.send(text("ball")), 20);
    }
  }

  /** Has two sides play ping-pong, and forgets them */
  private void play(AtomicInteger count, AtomicBoolean stops) throws Exception {
    Side us = side(), them = side();
    DataChannel ours = us.connection.createDataChannel("ball", new DataChannel.Init());
    negotiate(us, them);
    open(ours);
    ours.registerObserver(new Player(ours, count, stops));
    DataChannel theirs = them.channels.poll(PATIENCE_S, TimeUnit.SECONDS);
    theirs.registerObserver(new Player(theirs, count, stops));
    assertTrue(ours.send(text("ball")));
    sides.clear();
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
  }

  /** Google's library goes on until something is disposed, and apps may only keep what they were told */
  @Test
  public void goesOnThoughTheAppHoldsOnToNothing() throws Exception {
    AtomicInteger count = new AtomicInteger();
    AtomicBoolean stops = new AtomicBoolean();
    play(count, stops);
    for (int i = 0; i < 10; i++) {
      Runtime.getRuntime().gc();
      System.runFinalization();
      Thread.sleep(300);
    }
    int before = count.get();
    Thread.sleep(3000);
    stops.set(true);
    assertTrue("Nothing came any more after " + before + " messages", count.get() > before);
  }

  @Test
  public void whenThePageGoesEverybodyIsTold() throws Exception {
    // before Android 8, that ends the app
    assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O);
    Side us = side(), them = side();
    DataChannel ours = us.connection.createDataChannel("gone", new DataChannel.Init());
    negotiate(us, them);
    Log log = open(ours);
    us.states.clear();
    // what the web view does when its process ends, which nothing here can make it do
    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> us.connection.page().onGone("The WebView crashed"));
    assertEquals("state CLOSING", log.next());
    assertEquals("state CLOSED", log.next());
    // the channel can be open a moment before the connection says that it is
    PeerConnection.PeerConnectionState now = us.states.poll(PATIENCE_S, TimeUnit.SECONDS);
    if (now == PeerConnection.PeerConnectionState.CONNECTED) now = us.states.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertEquals(PeerConnection.PeerConnectionState.FAILED, now);
    Waiting refused = new Waiting();
    us.connection.createOffer(refused, new MediaConstraints());
    assertNotNull(refused.failure());
    BlockingQueue<RTCStatsReport> reports = new LinkedBlockingQueue<>();
    us.connection.getStats(reports::add);
    assertNotNull(reports.poll(PATIENCE_S, TimeUnit.SECONDS));
    // the factory opens another page
    Side next = side(), other = side();
    DataChannel again = next.connection.createDataChannel("again", new DataChannel.Init());
    negotiate(next, other);
    open(again);
  }

  /** That Android ended the page's process, as it does to have more memory */
  private static class Killed extends RenderProcessGoneDetail {
    @Override
    public boolean didCrash() {
      return false;
    }

    @Override
    public int rendererPriorityAtExit() {
      return WebView.RENDERER_PRIORITY_BOUND;
    }
  }

  /** The web view of {@code page} right now; only on the main thread */
  private static WebView webView(HiddenPage page) {
    try {
      Field script = HiddenPage.class.getDeclaredField("page");
      script.setAccessible(true);
      Object its = script.get(page);
      Field web = its.getClass().getDeclaredField("web");
      web.setAccessible(true);
      return (WebView) web.get(its);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  /** The library loads such a page again, and then that one has to get all that was asked for meanwhile, once */
  @Test
  public void aPageThatEndsBeforeItSaidAnythingLoadsAgain() throws Exception {
    assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O);
    Side[] both = new Side[2];
    List<WebView> views = Collections.synchronizedList(new ArrayList<>());
    // the page loads on the main thread once this is over, and what's posted here comes right after, before it can say anything
    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
      both[0] = side();
      Handler main = new Handler(Looper.getMainLooper());
      main.post(() -> {
        WebView first = webView(both[0].connection.page());
        views.add(first);
        first.getWebViewClient().onRenderProcessGone(first, new Killed());
        main.post(() -> views.add(webView(both[0].connection.page())));
      });
    });
    both[1] = side();
    DataChannel one = both[0].connection.createDataChannel("one", new DataChannel.Init());
    DataChannel two = both[0].connection.createDataChannel("two", new DataChannel.Init());
    negotiate(both[0], both[1]);
    for (DataChannel it : new DataChannel[] {one, two}) {
      open(it);
      assertTrue(it.send(text(it.label())));
    }
    Set<String> heard = new HashSet<>();
    for (int i = 0; i < 2; i++) {
      DataChannel there = both[1].channels.poll(PATIENCE_S, TimeUnit.SECONDS);
      assertNotNull(there);
      Log log = new Log(there);
      String message = log.next();
      while (message.startsWith("state")) message = log.next();
      assertEquals("text " + there.label(), message);
      heard.add(there.label());
    }
    assertEquals(new HashSet<>(Arrays.asList("one", "two")), heard);
    assertNull("A channel was opened twice", both[1].channels.poll(1, TimeUnit.SECONDS));
    assertEquals(2, views.size());
    assertNotNull(views.get(0));
    assertNotNull(views.get(1));
    assertNotSame(views.get(0), views.get(1));
  }

  /** Everything in Android's log from this app's process; the web view's own process also writes there, which nothing here can change */
  private static String androidsLog() throws IOException {
    Process it = new ProcessBuilder("logcat", "-d", "-v", "raw", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start();
    ByteArrayOutputStream all = new ByteArrayOutputStream();
    byte[] part = new byte[8192];
    try (InputStream from = it.getInputStream()) {
      for (int size = from.read(part); size >= 0; size = from.read(part)) all.write(part, 0, size);
    }
    return new String(all.toByteArray(), StandardCharsets.UTF_8);
  }

  /** What a web view says of something it refuses can have all of it in it */
  @Test
  public void noSecretGetsIntoTheLog() throws Exception {
    String password = "TurnPassword5ecret", key = "IcePwd5ecret5ecret5ecret", message = "Message5ecret";
    List<String> heard = Collections.synchronizedList(new ArrayList<>());
    PeerConnectionFactory.InitializationOptions.Builder options = PeerConnectionFactory.InitializationOptions
        .builder(InstrumentationRegistry.getInstrumentation().getTargetContext());
    PeerConnectionFactory.initialize(options
        .setInjectableLogger((text, severity, tag) -> heard.add(tag + ": " + text), Logging.Severity.LS_VERBOSE).createInitializationOptions());
    try {
      List<PeerConnection.IceServer> servers = new ArrayList<>();
      // the second is only refused by the web view, the third already before
      for (String url : new String[] {"turn:127.0.0.1:9", "turn:example.com:99999", "turn:"}) {
        servers.add(PeerConnection.IceServer.builder(url).setUsername("somebody").setPassword(password).createIceServer());
      }
      Side us = new Side(new PeerConnection.RTCConfiguration(servers.subList(0, 1))), them = side();
      DataChannel ours = us.connection.createDataChannel("secrets", new DataChannel.Init());
      negotiate(us, them);
      open(ours);
      assertTrue(ours.send(text(message)));
      assertFalse(ours.send(new DataChannel.Buffer(ByteBuffer.wrap((message + "\u00ff").getBytes(StandardCharsets.ISO_8859_1)), false)));
      assertTrue(us.connection.setConfiguration(new PeerConnection.RTCConfiguration(servers.subList(1, 2))));
      assertFalse(us.connection.setConfiguration(new PeerConnection.RTCConfiguration(servers.subList(2, 3))));
      new Side(new PeerConnection.RTCConfiguration(servers.subList(1, 2)));
      String sdp = us.connection.getLocalDescription().description;
      String[] broken = {
          sdp.replaceAll("a=ice-pwd:.*", "a=ice-pwd:" + key + " " + key),
          sdp.replaceAll("a=ice-pwd:.*", "a=ice-pwd:" + key + "\r\na=setup:" + key),
          "v=0\r\na=ice-pwd:" + key,
      };
      String refusal = null;
      for (String it : broken) {
        Waiting refused = new Waiting();
        us.connection.setRemoteDescription(refused, new SessionDescription(SessionDescription.Type.OFFER, it));
        refusal = refused.failure();
      }
      // web views from around 2019 take the first
      assertNotNull("It took " + broken[2], refusal);
      assertTrue(us.connection.addIceCandidate(new IceCandidate("0", 0, "candidate:1 1 udp 1 " + key + " x typ host")));
      // steps go in order, so once this is answered, the ones before were too
      Waiting last = new Waiting();
      us.connection.createOffer(last, new MediaConstraints());
      last.failure();
      String log = String.join("\n", heard) + "\n" + androidsLog();
      assertTrue("Nothing was logged", log.contains("A candidate was refused"));
      for (String secret : new String[] {password, key, message}) {
        for (String line : log.split("\n")) assertFalse("The log has " + line, line.contains(secret));
      }
    } finally {
      PeerConnectionFactory.initialize(options.setInjectableLogger(null, null).createInitializationOptions());
    }
  }

  @Test
  public void refusesWhatIsNotPossible() {
    PeerConnection.RTCConfiguration config = config();
    for (PeerConnection.IceTransportsType it : new PeerConnection.IceTransportsType[] {
        PeerConnection.IceTransportsType.NONE, PeerConnection.IceTransportsType.NOHOST}) {
      config.iceTransportsType = it;
      assertThrows(UnsupportedOperationException.class, () -> new Side(config));
    }
    config.iceTransportsType = PeerConnection.IceTransportsType.ALL;
    config.sdpSemantics = PeerConnection.SdpSemantics.PLAN_B;
    assertThrows(UnsupportedOperationException.class, () -> new Side(config));
    config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
    config.cryptoOptions = CryptoOptions.builder().setRequireFrameEncryption(true).createCryptoOptions();
    assertThrows(UnsupportedOperationException.class, () -> new Side(config));
    config.cryptoOptions = null;
    config.certificate = new RtcCertificatePem("key", "certificate");
    assertThrows(UnsupportedOperationException.class, () -> new Side(config));
    config.certificate = null;
    assertThrows(UnsupportedOperationException.class, () -> factory.createPeerConnection(config,
        PeerConnectionDependencies.builder(null).setSSLCertificateVerifier(it -> true).createPeerConnectionDependencies()));
    assertThrows(UnsupportedOperationException.class, RtcCertificatePem::generateCertificate);
    // these aren't servers, which Google's library answers with null
    for (String it : new String[] {"http://example.com", "turn:example.com"}) {
      config.iceServers = Collections.singletonList(PeerConnection.IceServer.builder(it).createIceServer());
      assertNull(factory.createPeerConnection(config, (PeerConnection.Observer) null));
    }
  }

  @Test
  public void whatDoesNothingIsLoggedOnce() {
    List<String> heard = Collections.synchronizedList(new ArrayList<>());
    PeerConnectionFactory.InitializationOptions.Builder options = PeerConnectionFactory.InitializationOptions
        .builder(InstrumentationRegistry.getInstrumentation().getTargetContext());
    PeerConnection connection = side().connection;
    // other tests in this process may have had it logged
    Unavailable.told.clear();
    PeerConnectionFactory.initialize(options
        .setInjectableLogger((message, severity, tag) -> heard.add(message), Logging.Severity.LS_WARNING).createInitializationOptions());
    try {
      MediaConstraints constraints = new MediaConstraints();
      constraints.mandatory.add(new MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"));
      constraints.mandatory.add(new MediaConstraints.KeyValuePair("IceRestart", "true"));
      connection.createOffer(new Waiting(), constraints);
      connection.createDataChannel("usual", new DataChannel.Init());
      assertEquals(Collections.emptyList(), heard);
      constraints.mandatory.set(0, new MediaConstraints.KeyValuePair("VoiceActivityDetection", "true"));
      DataChannel.Init init = new DataChannel.Init();
      init.id = 5;
      for (int i = 0; i < 2; i++) {
        connection.createOffer(new Waiting(), constraints);
        assertNotNull(connection.createDataChannel("id", init));
        assertTrue(connection.setBitrate(null, 100_000, null));
        options.setEnableInternalTracer(true);
      }
      assertEquals(heard.toString(), 4, heard.size());
    } finally {
      PeerConnectionFactory.initialize(options.setInjectableLogger(null, null).createInitializationOptions());
    }
  }

  /** Google removed these since, but apps for its published versions still use them */
  @Test
  public void anInjectedLoggerHearsWhatIsLogged() {
    List<String> heard = new ArrayList<>();
    Logging.enableLogToDebugOutput(Logging.Severity.LS_INFO);
    PeerConnectionFactory.InitializationOptions.Builder options = PeerConnectionFactory.InitializationOptions
        .builder(InstrumentationRegistry.getInstrumentation().getTargetContext());
    PeerConnectionFactory.initialize(options
        .setInjectableLogger((message, severity, tag) -> heard.add(severity + " " + tag + " " + message), Logging.Severity.LS_WARNING)
        .createInitializationOptions());
    Logging.d("CompatTest", "not worth a warning");
    Logging.e("CompatTest", "this is");
    // initializing again without one ends it, as in Google's library
    PeerConnectionFactory.initialize(options.setInjectableLogger(null, null).createInitializationOptions());
    Logging.e("CompatTest", "nobody hears this");
    assertEquals(Collections.singletonList("LS_ERROR CompatTest this is"), heard);
  }

  @Test
  public void aDisposedConnectionAnswersAsGooglesDoes() throws Exception {
    Side us = side();
    DataChannel channel = us.connection.createDataChannel("gone", new DataChannel.Init());
    us.connection.dispose();
    assertEquals(PeerConnection.PeerConnectionState.CLOSED, us.states.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals(DataChannel.State.CLOSED, channel.state());
    assertNull(us.connection.createDataChannel("late", new DataChannel.Init()));
    assertNull(us.connection.getLocalDescription());
    assertFalse(us.connection.addIceCandidate(new IceCandidate("0", 0, "candidate:1 1 udp 1 127.0.0.1 9 typ host")));
    assertEquals(PeerConnection.SignalingState.CLOSED, us.connection.signalingState());
    channel.dispose();
    assertThrows(IllegalStateException.class, channel::state);
  }
}
