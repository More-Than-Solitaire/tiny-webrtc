package org.webrtc;

import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.widget.FrameLayout;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.ref.WeakReference;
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
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/**
 * Pictures, with cameras that are made up in the page: the first one is red, and the second one green. What a renderer tells has to be so, and whatever turns a camera off
 * has to close it.
 */
public class VideoTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  /** An activity that Android doesn't start would be waited for without an end */
  @Rule public final Timeout limit = Timeout.seconds(4 * PATIENCE_S);

  private static final Instrumentation DEVICE = InstrumentationRegistry.getInstrumentation();
  private static final Context CONTEXT = DEVICE.getTargetContext();

  /**
   * Has the page make up cameras with Android's ids and the names that Chrome gives them, after `wait` ms or not at all if it `refuses`. The stats of a connection have how
   * many are open, which one was opened last, and what's in each view: its feed, whether there's something to see, and whether it goes on.
   */
  private static String madeUp() {
    CameraEnumerator all = new Camera2Enumerator(CONTEXT);
    StringBuilder names = new StringBuilder("[");
    for (String it : all.getDeviceNames()) names.append("'camera2 ").append(it).append(", facing ").append(all.isFrontFacing(it) ? "front" : "back").append("', ");
    return "window.made = { all: [], wait: 0, refuses: false, last: '', names: " + names + "] };\n"
        + "navigator.mediaDevices.enumerateDevices = async () => made.names.map((it) => ({ kind: 'videoinput', deviceId: 'the ' + it, label: it }));\n"
        + "navigator.mediaDevices.getUserMedia = (asks) => new Promise((done) => setTimeout(done, made.wait)).then(() => {\n"
        + "  if (made.refuses) throw new Error('NotReadableError');\n"
        + "  const which = asks.video.deviceId ? asks.video.deviceId.exact.slice(4) : made.names[0], canvas = document.createElement('canvas'), pen = canvas.getContext('2d'); let k = 0;\n"
        + "  canvas.width = asks.video.width.ideal; canvas.height = asks.video.height.ideal; made.last = which;\n"
        + "  const draw = () => { pen.fillStyle = made.names.indexOf(which) === 0 ? '#f00' : '#0f0'; pen.fillRect(0, 0, canvas.width, canvas.height); pen.fillStyle = 'rgba(0,0,0,' + (k++ % 2) / 50 + ')'; pen.fillRect(0, 0, 9, 9); };\n"
        + "  draw(); const track = canvas.captureStream(20).getVideoTracks()[0]; Object.defineProperty(track, 'label', { value: which });\n"
        + "  const timer = setInterval(() => { if (track.readyState === 'ended') clearInterval(timer); else draw(); }, 50); made.all.push(track); return new MediaStream([track]);\n"
        + "});\n"
        + "const real = RTCPeerConnection.prototype.getStats;\n"
        + "RTCPeerConnection.prototype.getStats = function () {\n"
        + "  return real.call(this).then((all) => { const list = new Map(); all.forEach((it, id) => list.set(id, it));\n"
        + "    const seen = Array.from(views.values()).map((it) => it.name + (it.element && it.element.srcObject ? ' has a picture' : ' is empty') + (it.element && it.element.paused ? ' and stands still' : ' and goes on'));\n"
        + "    return list.set('made', { id: 'made', type: 'made', timestamp: Date.now(), kept: [sources, tracks, feeds, counters, views].map((it) => it.size).join(), seen: seen, last: made.last, open: made.all.filter((it) => it.readyState === 'live').length }); });\n"
        + "};";
  }

  private final BlockingQueue<String> camera = new LinkedBlockingQueue<>();
  private final List<Side> sides = new ArrayList<>();
  private final List<SurfaceViewRenderer> renderers = new ArrayList<>();
  private final String[] names = new Camera2Enumerator(CONTEXT).getDeviceNames();
  private ViewActivity activity;
  private PeerConnectionFactory factory;
  private SurfaceTextureHelper helper;
  private VideoSource source;
  private VideoTrack track;
  private CameraVideoCapturer capturer;
  private FactoryPage made;

  @Before
  public void setUp() {
    MadeUp.assumeNothingReal();
    assumeTrue("There's no camera", names.length > 0);
    activity = (ViewActivity) DEVICE.startActivitySync(new Intent(CONTEXT, ViewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(CONTEXT).createInitializationOptions());
    EglBase egl = EglBase.create();
    factory = PeerConnectionFactory.builder().setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(), true, true))
        .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext())).createPeerConnectionFactory();
    egl.release();
    helper = SurfaceTextureHelper.create("CaptureThread", null);
    source = factory.createVideoSource(false);
    track = factory.createVideoTrack("cam", source);
    makeUp();
    capturer = new Camera2Enumerator(CONTEXT).createCapturer(names[0], new CameraVideoCapturer.CameraEventsHandler() {
      @Override public void onCameraError(String errorDescription) { camera.add("error " + errorDescription); }
      @Override public void onCameraDisconnected() { camera.add("disconnected"); }
      @Override public void onCameraFreezed(String errorDescription) { camera.add("freezed"); }
      @Override public void onCameraOpening(String cameraName) { camera.add("opening " + cameraName); }
      @Override public void onFirstFrameAvailable() { camera.add("first frame"); }
      @Override public void onCameraClosed() { camera.add("closed"); }
    });
    capturer.initialize(helper, CONTEXT, source.getCapturerObserver());
  }

  @After
  public void tearDown() throws Exception {
    if (activity == null) return;
    for (Side it : sides) it.connection.dispose();
    DEVICE.runOnMainSync(() -> { for (SurfaceViewRenderer it : renderers) it.release(); });
    capturer.dispose();
    source.dispose();
    helper.dispose();
    factory.dispose();
    activity.finish();
  }

  /** Has the page that the factory has now make up its cameras */
  private void makeUp() {
    FactoryPage page = track.its.page();
    if (page != made) page.run(madeUp());
    made = page;
  }

  /** What a renderer told */
  private static class Told implements RendererCommon.RendererEvents {
    final BlockingQueue<String> all = new LinkedBlockingQueue<>();
    @Override public void onFirstFrameRendered() { all.add("first"); }
    @Override public void onFrameResolutionChanged(int videoWidth, int videoHeight, int rotation) { all.add(videoWidth + "x" + videoHeight + " " + rotation); }
    String next() throws Exception { return all.poll(PATIENCE_S, TimeUnit.SECONDS); }
    /** The first picture, which can be smaller than what's filmed until the network is known */
    void expectPicture() throws Exception {
      expect("first");
      String[] size = next().split("[x ]");
      assertEquals("0", size[2]);
      assertEquals(4 * Integer.parseInt(size[1]), 3 * Integer.parseInt(size[0]));
    }
    void expect(String... wanted) throws Exception { for (String it : wanted) assertEquals(it, next()); }
  }

  /** A renderer on the screen, so far from the left with this size, in pixels; an emulator's screen can have as few as 320 */
  private SurfaceViewRenderer renderer(Told told, int x, int width, int height) {
    SurfaceViewRenderer[] made = new SurfaceViewRenderer[1];
    DEVICE.runOnMainSync(() -> {
      made[0] = new SurfaceViewRenderer(activity);
      made[0].init(null, told);
      FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(width, height);
      place.leftMargin = x;
      activity.root.addView(made[0], place);
      renderers.add(made[0]);
    });
    return made[0];
  }

  /** One side, whose candidates go to the other at once */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection;
    final BlockingQueue<VideoTrack> theirs = new LinkedBlockingQueue<>();
    private final List<IceCandidate> early = new ArrayList<>();
    private Side other;

    Side() {
      connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
      sides.add(this);
    }

    synchronized void trickle(Side other) {
      this.other = other;
      for (IceCandidate it : early) other.connection.addIceCandidate(it);
      early.clear();
    }

    @Override public synchronized void onIceCandidate(IceCandidate candidate) {
      if (other == null) early.add(candidate); else other.connection.addIceCandidate(candidate);
    }
    @Override public void onAddTrack(RtpReceiver receiver, MediaStream[] mediaStreams) { theirs.add((VideoTrack) receiver.track()); }
    @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onDataChannel(DataChannel dataChannel) {}
    @Override public void onRenegotiationNeeded() {}

    /** What the page says of `what`; see {@link #madeUp} */
    Object says(String what) throws Exception {
      CompletableFuture<RTCStatsReport> report = new CompletableFuture<>();
      connection.getStats(report::complete);
      return report.get(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().get("made").getMembers().get(what);
    }

    List<String> views() throws Exception { return Arrays.asList((String[]) says("seen")); }
    int openCameras() throws Exception { return ((Number) says("open")).intValue(); }

    /** Waits until the page says so of its views, in whatever order */
    void waitForViews(String... wanted) throws Exception {
      List<String> all = new ArrayList<>(Arrays.asList(wanted));
      Collections.sort(all);
      List<String> now = null;
      for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end; Thread.sleep(50)) {
        now = new ArrayList<>(views());
        Collections.sort(now);
        if (now.equals(all)) return;
      }
      assertEquals(all, now);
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

  private static void negotiate(Side offering, Side answering) throws Exception {
    SessionDescription offer = wait(it -> offering.connection.createOffer(it, new MediaConstraints()));
    wait(it -> offering.connection.setLocalDescription(it, offer));
    wait(it -> answering.connection.setRemoteDescription(it, offer));
    offering.trickle(answering);
    SessionDescription answer = wait(it -> answering.connection.createAnswer(it, new MediaConstraints()));
    wait(it -> answering.connection.setLocalDescription(it, answer));
    wait(it -> offering.connection.setRemoteDescription(it, answer));
    answering.trickle(offering);
  }

  private void start() throws Exception {
    capturer.startCapture(640, 480, 20);
    assertEquals("opening " + names[0], camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals("first frame", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
  }

  /** The camera shown before there's any call, and then the other side's picture of it */
  @Test
  public void renderersShowTheCameraAndTheOtherSide() throws Exception {
    Told ours = new Told(), theirs = new Told();
    track.addSink(renderer(ours, 0, 150, 110));
    start();
    ours.expect("first", "640x480 0");
    Side us = new Side(), them = new Side();
    assertNotNull(us.connection.addTrack(track, Collections.singletonList("me")));
    negotiate(us, them);
    VideoTrack arrived = them.theirs.poll(PATIENCE_S, TimeUnit.SECONDS);
    SurfaceViewRenderer renderer = renderer(theirs, 160, 150, 110);
    arrived.addSink(renderer);
    theirs.expectPicture();
    assertColor(renderer, Color.RED);
    // no picture is told of that isn't there
    assertNull(ours.all.poll(300, TimeUnit.MILLISECONDS));
  }

  /** Fails unless the middle of {@code view} is of this {@code color}; only on emulators, as nothing of a real device's screen is read */
  private void assertColor(SurfaceViewRenderer view, int color) throws Exception {
    if (!Build.HARDWARE.contains("ranchu") || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
    int seen = 0;
    for (int i = 0; i < 50; i++, Thread.sleep(100)) {
      Bitmap picture = Bitmap.createBitmap(activity.root.getWidth(), activity.root.getHeight(), Bitmap.Config.ARGB_8888);
      CompletableFuture<Integer> done = new CompletableFuture<>();
      PixelCopy.request(activity.getWindow(), picture, done::complete, new Handler(Looper.getMainLooper()));
      if (done.get(PATIENCE_S, TimeUnit.SECONDS) != PixelCopy.SUCCESS) continue;
      int[] place = new int[2];
      view.getLocationInWindow(place);
      seen = picture.getPixel(place[0] + view.getWidth() / 2, place[1] + view.getHeight() / 2);
      boolean isIt = Math.abs(Color.red(seen) - Color.red(color)) < 60 && Math.abs(Color.green(seen) - Color.green(color)) < 60 && Math.abs(Color.blue(seen) - Color.blue(color)) < 60;
      if (isIt) return;
    }
    assertEquals(Integer.toHexString(color), Integer.toHexString(seen));
  }

  /** What Google's sample does: a sink of its own that hands the frames on to whichever renderer it wants */
  private static class Proxy implements VideoSink {
    volatile VideoSink target;
    /** The first one, which this keeps */
    volatile VideoFrame first;
    @Override public void onFrame(VideoFrame frame) {
      if (first == null) {
        frame.retain();
        first = frame;
      }
      VideoSink to = target;
      if (to != null) to.onFrame(frame);
    }
  }

  @Test
  public void framesHaveASizeAndARendererShowsThoseThatAreHandedOn() throws Exception {
    Side us = new Side();
    Proxy proxy = new Proxy();
    track.addSink(proxy);
    start();
    for (int i = 0; i < 600 && proxy.first == null; i++) Thread.sleep(100);
    VideoFrame frame = proxy.first;
    assertEquals("640x480", frame.getRotatedWidth() + "x" + frame.getRotatedHeight());
    VideoFrame.Buffer half = frame.getBuffer().cropAndScale(0, 0, 640, 480, 320, 240);
    assertEquals(320, half.getWidth());
    half.release();
    assertThrows(IllegalStateException.class, half::release);
    frame.release();
    Told first = new Told(), second = new Told();
    SurfaceViewRenderer one = renderer(first, 0, 150, 110), two = renderer(second, 160, 150, 110);
    proxy.target = one;
    first.expect("first", "640x480 0");
    us.waitForViews(track.its.feed + " has a picture and goes on");
    // the other one gets them now, and the first one keeps its last picture
    proxy.target = two;
    second.expect("first", "640x480 0");
    us.waitForViews(track.its.feed + " has a picture and stands still", track.its.feed + " has a picture and goes on");
    proxy.target = one;
    us.waitForViews(track.its.feed + " has a picture and goes on", track.its.feed + " has a picture and stands still");
    track.removeSink(proxy);
    us.waitForViews(track.its.feed + " has a picture and stands still", track.its.feed + " has a picture and stands still");
  }

  @Test
  public void everyFrameIsToldOnce() throws Exception {
    int[] count = new int[1];
    CompletableFuture<Void> enough = new CompletableFuture<>();
    long start = System.nanoTime();
    track.addSink(frame -> { if (++count[0] == 60) enough.complete(null); });
    start();
    enough.get(PATIENCE_S, TimeUnit.SECONDS);
    double seconds = (System.nanoTime() - start) / 1e9;
    assertTrue("60 frames in " + seconds + " s, though there are 20 a second", seconds > 2.5);
  }

  /** The last picture stays until the app takes it away, as with Google's library */
  @Test
  public void theLastPictureStaysUntilItIsCleared() throws Exception {
    Side us = new Side();
    Told told = new Told();
    SurfaceViewRenderer renderer = renderer(told, 0, 150, 110);
    String name = track.its.feed;
    track.addSink(renderer);
    start();
    told.expect("first", "640x480 0");
    track.removeSink(renderer);
    us.waitForViews(name + " has a picture and stands still");
    track.addSink(renderer);
    us.waitForViews(name + " has a picture and goes on");
    renderer.pauseVideo();
    us.waitForViews(name + " has a picture and stands still");
    renderer.disableFpsReduction();
    us.waitForViews(name + " has a picture and goes on");
    capturer.stopCapture();
    assertEquals("closed", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    Thread.sleep(500);
    assertTrue(us.views().toString(), us.views().get(0).startsWith(name + " has a picture"));
    renderer.clearImage();
    // whether it goes on doesn't matter, and the web view decides that by itself once a stream has ended
    for (int i = 0; i < 600 && !us.views().get(0).startsWith(" is empty"); i++) Thread.sleep(100);
    assertTrue(us.views().toString(), us.views().get(0).startsWith(" is empty"));
    // it's told once for each init, whatever comes after
    assertNull(told.all.poll(300, TimeUnit.MILLISECONDS));
    DEVICE.runOnMainSync(renderer::release);
    us.waitForViews();
    // it's still the sink of the track
    DEVICE.runOnMainSync(() -> renderer.init(null, told));
    camera.clear();
    start();
    told.expect("first", "640x480 0");
  }

  /** As when an app moves its views around */
  @Test
  public void aRendererThatComesBackShowsNothingLiveUnlessItIsToGoOn() throws Exception {
    Side us = new Side();
    Told told = new Told();
    SurfaceViewRenderer renderer = renderer(told, 0, 150, 110);
    String name = track.its.feed;
    track.addSink(renderer);
    start();
    told.expect("first", "640x480 0");
    again(renderer);
    us.waitForViews(name + " has a picture and goes on");
    renderer.pauseVideo();
    again(renderer);
    us.waitForViews(name + " has a picture and stands still");
    renderer.disableFpsReduction();
    us.waitForViews(name + " has a picture and goes on");
    track.removeSink(renderer);
    again(renderer);
    us.waitForViews();
  }

  /** Takes {@code renderer} out of the window and puts it back */
  private void again(SurfaceViewRenderer renderer) {
    DEVICE.runOnMainSync(() -> {
      activity.root.removeView(renderer);
      activity.root.addView(renderer);
    });
  }

  /** Google's drops the frames until then */
  @Test
  public void aRendererCanBeASinkBeforeItIsReady() throws Exception {
    Told told = new Told();
    start();
    SurfaceViewRenderer[] renderer = new SurfaceViewRenderer[1];
    DEVICE.runOnMainSync(() -> {
      renderer[0] = new SurfaceViewRenderer(activity);
      activity.root.addView(renderer[0], new FrameLayout.LayoutParams(150, 110));
      renderers.add(renderer[0]);
    });
    track.addSink(renderer[0]);
    assertTrue(new Side().views().isEmpty());
    DEVICE.runOnMainSync(() -> renderer[0].init(null, told));
    told.expect("first", "640x480 0");
  }

  @Test
  public void aCameraThatIsStoppedIsClosedAndOneThatOpensLateToo() throws Exception {
    Side us = new Side();
    track.addSink(renderer(new Told(), 0, 150, 110));
    start();
    assertEquals(1, us.openCameras());
    capturer.stopCapture();
    assertEquals("closed", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals(0, us.openCameras());
    assertFalse(capturer.isCapturing());
    made.run("made.wait = 1000");
    capturer.startCapture(640, 480, 20);
    capturer.stopCapture();
    Thread.sleep(2000);
    assertEquals(0, us.openCameras());
    assertEquals("opening " + names[0], camera.poll());
    assertEquals("closed", camera.poll());
    assertNull(camera.poll());
  }

  @Test
  public void aCameraThatDoesNotOpenIsTold() throws Exception {
    made.run("made.refuses = true");
    capturer.startCapture(640, 480, 20);
    assertEquals("opening " + names[0], camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    String told = camera.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertTrue(told, told.startsWith("error The camera couldn't be opened: "));
    assertFalse(capturer.isCapturing());
    made.run("made.refuses = false");
    start();
  }

  /** The page's words about a camera come some time after the app went on, and mustn't be taken for those about the next one, which would stay open then */
  @Test
  public void whatIsToldOfAnEarlierStartDoesNotCount() throws Exception {
    Side us = new Side();
    for (int i = 0; i < 30; i++) {
      made.run("made.refuses = true; made.wait = " + i % 3);
      capturer.startCapture(640, 480, 20);
      Thread.sleep(i);
      capturer.stopCapture();
      made.run("made.refuses = false");
      capturer.startCapture(640, 480, 20);
      Thread.sleep(i);
      assertTrue(capturer.isCapturing());
      capturer.stopCapture();
      assertFalse(capturer.isCapturing());
    }
    Thread.sleep(500);
    assertEquals(0, us.openCameras());
  }

  /** Android takes the camera from an app that isn't on the screen */
  @Test
  public void theCameraIsClosedWhileTheAppIsAwayAndComesBack() throws Exception {
    Side us = new Side();
    track.addSink(renderer(new Told(), 0, 150, 110));
    start();
    DEVICE.runOnMainSync(() -> activity.moveTaskToBack(true));
    waitForCameras(us, 0);
    assertTrue(capturer.isCapturing());
    // as a tap on the app's icon does
    DEVICE.runOnMainSync(() -> activity.startActivity(new Intent(activity, ViewActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
    waitForCameras(us, 1);
    assertEquals("first frame", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    us.waitForViews(track.its.feed + " has a picture and goes on");
  }

  /** Waits until so many cameras are open */
  private static void waitForCameras(Side side, int wanted) throws Exception {
    for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end && side.openCameras() != wanted; ) Thread.sleep(50);
    assertEquals(wanted, side.openCameras());
  }

  /** What an app may do to have the other side see nothing any more; each is told what the camera is sent with */
  private interface Stopping {
    void run(Side us, RtpSender sender) throws Exception;
  }

  /** How many frames the other side got in {@link #hides} */
  private final int[] seen = new int[1];

  /** Fails unless the other side gets pictures, and none any more some moments after {@code stop} */
  private void hides(Stopping stop) throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track, Collections.singletonList("me"));
    negotiate(us, them);
    start();
    them.theirs.poll(PATIENCE_S, TimeUnit.SECONDS).addSink(frame -> seen[0]++);
    for (int i = 0; i < 600 && seen[0] < 5; i++) Thread.sleep(100);
    assertTrue(seen[0] >= 5);
    stop.run(us, sender);
    // for what's on its way
    Thread.sleep(1500);
    int before = seen[0];
    Thread.sleep(1000);
    assertEquals(before, seen[0]);
  }

  /** As with Google's library, a sender goes on with a track that the app gave up; {@link CameraVideoCapturer#stopCapture} is what closes the camera, also then */
  private void hidesWhatIsDisposed(Stopping stop) throws Exception {
    hides((us, sender) -> {
      RtcTrack its = track.its;
      track.dispose();
      source.dispose();
      Thread.sleep(500);
      int before = seen[0];
      for (int i = 0; i < 600 && seen[0] < before + 5; i++) Thread.sleep(100);
      assertTrue(seen[0] >= before + 5);
      assertFalse(its.isEnded());
      stop.run(us, sender);
      waitForCameras(us, 1);
      capturer.stopCapture();
      waitForCameras(us, 0);
    });
  }

  @Test
  public void aDisposedTrackIsSeenUntilItIsRemoved() throws Exception {
    hidesWhatIsDisposed((us, sender) -> assertTrue(us.connection.removeTrack(sender)));
  }

  @Test
  public void aDisposedTrackIsSeenUntilItsSenderGetsNone() throws Exception {
    hidesWhatIsDisposed((us, sender) -> assertTrue(sender.setTrack(null, false)));
  }

  @Test
  public void aDisposedTrackIsSeenUntilTheCameraStops() throws Exception {
    hides((us, sender) -> {
      track.dispose();
      source.dispose();
      capturer.dispose();
      waitForCameras(us, 0);
    });
  }

  @Test
  public void aTrackThatIsTakenOutIsNotSeen() throws Exception {
    hides((us, sender) -> sender.setTrack(null, false));
  }

  @Test
  public void aTrackThatIsRemovedIsNotSeen() throws Exception {
    hides((us, sender) -> us.connection.removeTrack(sender));
  }

  @Test
  public void aCameraThatIsStoppedIsNotSeen() throws Exception {
    hides((us, sender) -> {
      capturer.stopCapture();
      waitForCameras(us, 0);
    });
  }

  @Test
  public void aSenderThatIsTurnedOffIsNotSeen() throws Exception {
    hides((us, sender) -> {
      RtpParameters parameters = sender.getParameters();
      parameters.encodings.get(0).active = false;
      assertTrue(sender.setParameters(parameters));
    });
  }

  @Test
  public void theCameraWithTheRightNameIsOpenedAndSwitched() throws Exception {
    assumeTrue("There's only one camera", names.length > 1);
    Side us = new Side();
    Told told = new Told();
    SurfaceViewRenderer renderer = renderer(told, 0, 150, 110);
    track.addSink(renderer);
    start();
    told.expect("first", "640x480 0");
    assertTrue(((String) us.says("last")).startsWith("camera2 " + names[0] + ","));
    CompletableFuture<String> done = new CompletableFuture<>();
    capturer.switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
      @Override public void onCameraSwitchDone(boolean isFrontCamera) { done.complete("front " + isFrontCamera); }
      @Override public void onCameraSwitchError(String errorDescription) { done.complete(errorDescription); }
    });
    assertEquals("front " + new Camera2Enumerator(CONTEXT).isFrontFacing(names[1]), done.get(PATIENCE_S, TimeUnit.SECONDS));
    assertTrue(((String) us.says("last")).startsWith("camera2 " + names[1] + ","));
    assertEquals(1, us.openCameras());
    assertColor(renderer, Color.GREEN);
    capturer.changeCaptureFormat(320, 240, 10);
    told.expect("320x240 0");
    // the same cameras by the names that the older enumerator gives them
    Camera1Enumerator older = new Camera1Enumerator();
    assertEquals(names.length, older.getDeviceNames().length);
  }

  @Test
  public void aPageThatGoesTakesTheCameraWithItAndANewOneShowsAgain() throws Exception {
    Told told = new Told();
    SurfaceViewRenderer renderer = renderer(told, 0, 150, 110);
    track.addSink(renderer);
    start();
    told.expect("first", "640x480 0");
    FactoryPage before = made;
    LostPage.lose(before);
    assertEquals("disconnected", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals("closed", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertFalse(capturer.isCapturing());
    // the camera alone brings the preview back, with nobody asking for the track
    made = factory.page();
    made.run(madeUp());
    start();
    Side us = new Side();
    us.waitForViews(track.its.feed + " has a picture and goes on");
  }

  /** An app that waits for the surface, or asks for things that only a surface has */
  @Test
  public void theHolderTellsWhenTheViewIsThereAndHasNoSurface() throws Exception {
    BlockingQueue<String> all = new LinkedBlockingQueue<>();
    SurfaceViewRenderer renderer = renderer(new Told(), 0, 150, 110);
    renderer.getHolder().addCallback(new SurfaceHolder.Callback() {
      @Override public void surfaceCreated(SurfaceHolder holder) { all.add("created"); }
      @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { all.add(width + "x" + height); }
      @Override public void surfaceDestroyed(SurfaceHolder holder) { all.add("destroyed"); }
    });
    assertEquals("created", all.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals("150x110", all.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertThrows(UnsupportedOperationException.class, () -> renderer.getHolder().getSurface());
    DEVICE.runOnMainSync(() -> activity.root.removeView(renderer));
    assertEquals("destroyed", all.poll(PATIENCE_S, TimeUnit.SECONDS));
    renderer.setZOrderMediaOverlay(true);
    assertThrows(UnsupportedOperationException.class, () -> renderer.setSecure(true));
  }

  /** Apps give things up in any order; none of that may throw, hang or open a page that nobody ends */
  @Test
  public void whatIsLeftCanBeGivenUpAfterTheFactory() throws Exception {
    VideoSink counter = frame -> {};
    track.addSink(counter);
    SurfaceViewRenderer renderer = renderer(new Told(), 0, 150, 110);
    track.addSink(renderer);
    start();
    factory.dispose();
    assertThrows(IllegalStateException.class, () -> factory.page());
    track.setEnabled(false);
    track.removeSink(counter);
    track.removeSink(renderer);
    track.dispose();
    capturer.stopCapture();
    source.dispose();
    DEVICE.runOnMainSync(renderer::release);
    // for the end of the test
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
  }

  /** What an app has for each call, usually a whole screen, as in a call that's over then; returns what must not be kept, also of an app that never {@code releases} its renderer */
  private WeakReference<?>[] call(boolean releases) throws Exception {
    BlockingQueue<String> told = new LinkedBlockingQueue<>();
    CameraVideoCapturer.CameraEventsHandler events = new CameraVideoCapturer.CameraEventsHandler() {
      @Override public void onCameraError(String errorDescription) { told.add(errorDescription); }
      @Override public void onCameraDisconnected() { told.add("disconnected"); }
      @Override public void onCameraFreezed(String errorDescription) {}
      @Override public void onCameraOpening(String cameraName) {}
      @Override public void onFirstFrameAvailable() { told.add("first frame"); }
      @Override public void onCameraClosed() { told.add("closed"); }
    };
    VideoSink ours = new Proxy(), theirs = new Proxy();
    Told rendered = new Told();
    SurfaceViewRenderer renderer = renderer(rendered, 0, 150, 110);
    VideoSource source = factory.createVideoSource(false);
    VideoTrack track = factory.createVideoTrack("call", source);
    CameraVideoCapturer capturer = new Camera2Enumerator(CONTEXT).createCapturer(names[0], events);
    capturer.initialize(helper, CONTEXT, source.getCapturerObserver());
    capturer.startCapture(640, 480, 20);
    track.addSink(ours);
    track.addSink(renderer);
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track, Collections.singletonList("me"));
    negotiate(us, them);
    them.theirs.poll(PATIENCE_S, TimeUnit.SECONDS).addSink(theirs);
    assertEquals("first frame", told.poll(PATIENCE_S, TimeUnit.SECONDS));
    rendered.expect("first");
    capturer.stopCapture();
    assertEquals("closed", told.poll(PATIENCE_S, TimeUnit.SECONDS));
    capturer.dispose();
    us.connection.dispose();
    them.connection.dispose();
    track.dispose();
    source.dispose();
    DEVICE.runOnMainSync(() -> {
      if (releases) renderer.release();
      activity.root.removeView(renderer);
    });
    sides.remove(us);
    sides.remove(them);
    renderers.remove(renderer);
    return new WeakReference<?>[] {new WeakReference<>(events), new WeakReference<>(ours), new WeakReference<>(theirs), new WeakReference<>(renderer), new WeakReference<>(capturer)};
  }

  /** An app usually has one factory for its whole life, so nothing of a call may stay in it */
  @Test
  public void nothingIsLeftOfACall() throws Exception {
    Side looking = new Side();
    String before = (String) looking.says("kept");
    List<WeakReference<?>> all = new ArrayList<>();
    for (int i = 0; i < 10; i++) all.addAll(Arrays.asList(call(i % 2 == 0)));
    for (int i = 0; i < 100 && !looking.says("kept").equals(before); i++) Thread.sleep(100);
    // sources, tracks, feeds, counters and views; the test itself has one track
    assertEquals(before, looking.says("kept"));
    List<String> left = null;
    for (int i = 0; i < 100; i++, Thread.sleep(100)) {
      Runtime.getRuntime().gc();
      Runtime.getRuntime().runFinalization();
      left = new ArrayList<>();
      for (int k = 0; k < all.size(); k++) if (all.get(k).get() != null) left.add(k / 5 + ": " + new String[] {"handler", "own sink", "their sink", "renderer", "capturer"}[k % 5]);
      if (left.isEmpty()) return;
    }
    assertEquals(Collections.emptyList(), left);
  }

  /** Such as for a still picture of a call: each listener gets one, whether the track comes before or after it, and none once it's taken back */
  @Test
  public void aRendererGivesPicturesOfWhatItShows() throws Exception {
    SurfaceViewRenderer renderer = renderer(new Told(), 0, 150, 110);
    BlockingQueue<String> given = new LinkedBlockingQueue<>();
    EglRenderer.FrameListener early = it -> given.add("early " + it.getWidth() + "x" + it.getHeight()), late = it -> given.add("late " + it.getWidth() + "x" + it.getHeight() + " "
        + (Color.alpha(it.getPixel(60, 60)) == 255 && it.getPixel(60, 60) != Color.BLACK)), never = it -> given.add("never");
    renderer.addFrameListener(early, 0.5f);
    renderer.addFrameListener(never, 1);
    renderer.removeFrameListener(never);
    track.addSink(renderer);
    start();
    assertEquals("early 320x240", given.poll(PATIENCE_S, TimeUnit.SECONDS));
    AtomicInteger drawings = new AtomicInteger();
    renderer.addFrameListener(late, 0.25f, new GlRectDrawer() {
      @Override public void drawYuv(int[] yuvTextures, float[] texMatrix, int frameWidth, int frameHeight, int viewportX, int viewportY, int viewportWidth, int viewportHeight) {
        drawings.incrementAndGet();
        super.drawYuv(yuvTextures, texMatrix, frameWidth, frameHeight, viewportX, viewportY, viewportWidth, viewportHeight);
      }
    });
    assertEquals("late 160x120 true", given.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals(1, drawings.get());
    // each only once, and nothing is read any more then
    assertEquals(null, given.poll(8, TimeUnit.SECONDS));
    assertEquals(null, TrackPixels.of(track.its));
    renderer.addFrameListener(early, 1);
    renderer.release();
    given.clear();
    assertEquals(null, given.poll(2, TimeUnit.SECONDS));
  }

  /** Frames beside a camera's and codecs would be lost without a word */
  @Test
  public void codecsOfTheAppsOwnAndFramesBesideACamerasThrow() throws Exception {
    start();
    // a source has a camera or the app's own frames
    VideoFrame frame = new VideoFrame(JavaI420Buffer.black(64, 36), 0, 0);
    assertThrows(IllegalStateException.class, () -> source.getCapturerObserver().onFrameCaptured(frame));
    frame.release();
    capturer.stopCapture();
    assertThrows(UnsupportedOperationException.class, () -> PeerConnectionFactory.builder().setVideoEncoderFactory(new VideoEncoderFactory() {
      @Override public VideoEncoder createEncoder(VideoCodecInfo info) { return null; }
      @Override public VideoCodecInfo[] getSupportedCodecs() { return new VideoCodecInfo[0]; }
    }).createPeerConnectionFactory());
    // one that has Google's as its base
    assertThrows(UnsupportedOperationException.class,
        () -> PeerConnectionFactory.builder().setVideoDecoderFactory(new DefaultVideoDecoderFactory(null) {}).createPeerConnectionFactory());
  }
}
