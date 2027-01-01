package org.webrtc;

import android.os.Looper;
import android.os.Handler;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.function.Supplier;
import java.util.function.IntPredicate;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.View;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;
import org.morethansolitaire.tinywebrtc.devices.GuardedRunnerKt;

/** Frames that an app makes itself, looked at where they arrive. Each has another color in each corner, so that a frame that's turned, mirrored or cut shows it. */
public class FramesTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  /** The corners of a frame: top left, top right, bottom left, bottom right */
  private static final String CORNERS = "red green blue white";

  /** A stats entry `look` with the size of what arrives, the colors of its corners, how many frames came, and how many canvases the page draws on */
  private static final String LOOKING = "const real = RTCPeerConnection.prototype.getStats; let eye = null;\n"
      + "const named = (r, g, b) => { const is = (x, y, z) => Math.abs(r - x) < 45 && Math.abs(g - y) < 45 && Math.abs(b - z) < 45;\n"
      + "  return is(255, 0, 0) ? 'red' : is(0, 255, 0) ? 'green' : is(0, 0, 255) ? 'blue' : is(255, 255, 255) ? 'white' : is(0, 0, 0) ? 'black' : [r, g, b].join('-'); };\n"
      + "RTCPeerConnection.prototype.getStats = function () {\n"
      + "  return real.call(this).then((all) => { const list = new Map(); all.forEach((it, id) => list.set(id, it));\n"
      + "    const look = { id: 'look', type: 'look', timestamp: Date.now(), size: 'nothing', corners: 'nothing', count: 0, drawings: Array.from(sources.values()).filter((it) => it.pen).length };\n"
      + "    feeds.forEach((stream, name) => { if (!stream || name.startsWith('0/')) return;\n"
      + "      if (!eye || eye.srcObject !== stream) eye = play(document, stream); if (!eye.videoWidth) return;\n"
      + "      const w = eye.videoWidth, h = eye.videoHeight, canvas = document.createElement('canvas'), pen = canvas.getContext('2d'); canvas.width = w; canvas.height = h;\n"
      + "      pen.drawImage(eye, 0, 0); look.size = w + 'x' + h; look.count = eye.webkitDecodedFrameCount;\n"
      + "      look.corners = [[1, 1], [3, 1], [1, 3], [3, 3]].map((it) => named(...pen.getImageData(it[0] * w / 4, it[1] * h / 4, 1, 1).data)).join(' '); });\n"
      + "    return list.set('look', look); });\n"
      + "};";

  @Rule public final Timeout limit = Timeout.seconds(4 * PATIENCE_S);

  private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
  private PeerConnectionFactory factory;
  private VideoSource source;
  private VideoTrack track;
  private CapturerObserver to;
  private final List<Side> sides = new ArrayList<>();

  @Before
  public void setUp() {
    FLASHES.clear();
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
    source = factory.createVideoSource(true);
    track = factory.createVideoTrack("own", source);
    to = source.getCapturerObserver();
    factory.page().run(LOOKING);
  }

  @After
  public void tearDown() {
    for (Side it : sides) it.connection.dispose();
    track.dispose();
    source.dispose();
    factory.dispose();
  }

  /** The colors of {@link #CORNERS} as a frame has them: how bright, and how blue and red */
  private static final int[][] YUV = {{81, 90, 240}, {145, 54, 34}, {41, 240, 110}, {235, 128, 128}};

  /** A white picture of 640x360 */
  private static JavaI420Buffer white() {
    JavaI420Buffer it = JavaI420Buffer.allocate(640, 360);
    ByteBuffer[] planes = {it.getDataY(), it.getDataU(), it.getDataV()};
    for (int p = 0; p < 3; p++) while (planes[p].hasRemaining()) planes[p].put((byte) (p == 0 ? 235 : 128));
    return it;
  }

  /** A frame of this size with {@link #CORNERS} */
  private static JavaI420Buffer corners(int width, int height) {
    JavaI420Buffer it = JavaI420Buffer.allocate(width, height);
    ByteBuffer[] planes = {it.getDataY(), it.getDataU(), it.getDataV()};
    for (int p = 0; p < 3; p++) {
      int w = p == 0 ? width : (width + 1) / 2, h = p == 0 ? height : (height + 1) / 2;
      for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) planes[p].put((byte) YUV[(y >= h / 2 ? 2 : 0) + (x >= w / 2 ? 1 : 0)][p]);
    }
    return it;
  }

  /** Sends {@code buffer}, turned by {@code rotation}, and lets go of it */
  private void send(VideoFrame.Buffer buffer, int rotation) {
    VideoFrame frame = new VideoFrame(buffer, rotation, System.nanoTime());
    to.onFrameCaptured(frame);
    frame.release();
  }

  /** One side, whose candidates go to the other at once, or once it can take them */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
    private List<IceCandidate> early = new ArrayList<>();
    private Side other;

    Side() {
      sides.add(this);
    }

    synchronized void trickle(Side other) {
      this.other = other;
      for (IceCandidate it : early) other.connection.addIceCandidate(it);
      early = null;
    }

    @Override public synchronized void onIceCandidate(IceCandidate candidate) {
      if (early != null) early.add(candidate); else other.connection.addIceCandidate(candidate);
    }
    @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onDataChannel(DataChannel dataChannel) {}
    @Override public void onRenegotiationNeeded() {}

    /** What the page says of {@code what}; see {@link #LOOKING} */
    Object says(String what) throws Exception {
      CompletableFuture<RTCStatsReport> report = new CompletableFuture<>();
      connection.getStats(report::complete);
      return report.get(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().get("look").getMembers().get(what);
    }

    /** Waits until this arrives, in this size or a smaller one; see {@link #isLike(String, String)} */
    void sees(String corners, String size) throws Exception {
      String now = null, wanted = size + " " + corners;
      for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end; Thread.sleep(100)) {
        now = says("size") + " " + says("corners");
        if (isLike(now, wanted)) return;
      }
      assertEquals(wanted, now);
    }

    /** Fails unless these colors stay for 5 seconds, in whatever size */
    void keepsSeeing(String corners) throws Exception {
      for (int i = 0; i < 25; i++) {
        assertEquals("After " + i * 200 + " ms, in " + says("size"), corners, says("corners"));
        sleep(200);
      }
    }
  }

  /**
   * Whether {@code seen}, a size and four colors, is {@code wanted} as it can arrive: with the same colors and shape, but maybe smaller, as WebRTC sends a video smaller if the device or the
   * network is too slow. Every test of what arrives has to go by this, and not by the size alone.
   */
  private static boolean isLike(String seen, String wanted) {
    if (seen.equals(wanted)) return true;
    int end = seen.indexOf(' '), other = wanted.indexOf(' ');
    if (!seen.substring(0, Math.max(0, end)).matches("[0-9]+x[0-9]+") || !seen.substring(end).equals(wanted.substring(other))) return false;
    String[] is = seen.substring(0, end).split("x"), full = wanted.substring(0, other).split("x");
    double width = Integer.parseInt(is[0]), height = Integer.parseInt(is[1]), most = Integer.parseInt(full[0]);
    // to a pixel or two, as sizes are rounded
    return width >= 64 && width <= most && Math.abs(height - width * Integer.parseInt(full[1]) / most) <= 2;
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

  /** Two sides, of which the first sends {@link #track} to the second, which is returned */
  private Side connect() throws Exception {
    return connect(new Side());
  }

  /** The same, with {@code us} as the side that sends */
  private Side connect(Side us) throws Exception {
    Side them = new Side();
    us.connection.addTrack(track, Collections.singletonList("me"));
    SessionDescription offer = wait(it -> us.connection.createOffer(it, new MediaConstraints()));
    wait(it -> us.connection.setLocalDescription(it, offer));
    wait(it -> them.connection.setRemoteDescription(it, offer));
    us.trickle(them);
    SessionDescription answer = wait(it -> them.connection.createAnswer(it, new MediaConstraints()));
    wait(it -> them.connection.setLocalDescription(it, answer));
    wait(it -> us.connection.setRemoteDescription(it, answer));
    them.trickle(us);
    return them;
  }

  /** What hides somebody at the other side: black goes out whether there are new frames or not, and the picture comes back */
  @Test
  public void aTrackThatIsTurnedOffIsBlackAtTheOtherSide() throws Exception {
    Side them = connect();
    for (boolean goesOn : new boolean[] {true, false}) {
      Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
      them.sees(CORNERS, "640x360");
      if (!goesOn) stop.run();
      track.setEnabled(false);
      them.sees("black black black black", "640x360");
      them.keepsSeeing("black black black black");
      track.setEnabled(true);
      them.sees(CORNERS, "640x360");
      if (goesOn) stop.run();
    }
  }

  /** Nor is it taken for a picture that isn't there yet, though it's of one color */
  @Test
  public void aBlackVideoHasPixelsFromTheFirstFrameOn() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
    them.sees(CORNERS, "640x360");
    track.setEnabled(false);
    them.sees("black black black black", "640x360");
    Reading sink = new Reading();
    arriving(them).addSink(sink);
    Optional<String> first = sink.seen.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertNotNull("No frame came", first);
    assertTrue("The first one had no pixels", first.isPresent());
    assertTrue(first.get(), first.get().matches("[0-9]+x[0-9]+( \\[[12][0-9], 1[23][0-9], 1[23][0-9]\\]){4}"));
    arriving(them).removeSink(sink);
    stop.run();
  }

  /** Nor is one that's all white held back for good, though a web view can be white before it has the video's first picture */
  @Test
  public void aWhiteVideoArrivesToo() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(FramesTest::white));
    them.sees("white white white white", "640x360");
    Reading sink = new Reading();
    arriving(them).addSink(sink);
    Optional<String> first = sink.seen.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertNotNull("No frame came", first);
    assertTrue("The first one had no pixels", first.isPresent());
    arriving(them).removeSink(sink);
    stop.run();
  }

  /** What doesn't hide anybody, as with Google's library: nothing more is sent, so the last picture stays at the other side */
  @Test
  public void theLastPictureStaysAtTheOtherSideOnceNothingIsSent() throws Exception {
    Map<String, Stopping> ways = new LinkedHashMap<>();
    ways.put("setTrack", us -> assertTrue(us.connection.getSenders().get(0).setTrack(null, false)));
    ways.put("removeTrack", us -> assertTrue(us.connection.removeTrack(us.connection.getSenders().get(0))));
    ways.put("onCapturerStopped", us -> to.onCapturerStopped());
    for (Map.Entry<String, Stopping> way : ways.entrySet()) {
      Side us = new Side(), them = connect(us);
      to.onCapturerStarted(true);
      Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
      them.sees(CORNERS, "640x360");
      sleep(1000);
      way.getValue().run(us);
      try {
        them.keepsSeeing(CORNERS);
      } catch (AssertionError e) {
        throw new AssertionError("After " + way.getKey() + ": " + e.getMessage(), e);
      } finally {
        stop.run();
      }
      // the page only looks at one that receives
      for (Side it : new Side[] {us, them}) {
        it.connection.dispose();
        sides.remove(it);
      }
    }
  }

  /** A way to have nothing sent any more */
  private interface Stopping {
    void run(Side us) throws Exception;
  }

  /** One frame is enough, as with a screen that stands still, also for whoever comes later */
  @Test
  public void aFrameArrivesAsItIsAndStays() throws Exception {
    Side them = connect();
    to.onCapturerStarted(true);
    send(corners(640, 360), 0);
    them.sees(CORNERS, "640x360");
    Side later = connectAnother();
    later.sees(CORNERS, "640x360");
  }

  /** The same track in a second pair of sides, whose stream takes the place of the first one's in what's looked at */
  private Side connectAnother() throws Exception {
    for (Side it : sides) it.connection.dispose();
    sides.clear();
    return connect();
  }

  @Test
  public void framesAreTurnedAsTheySay() throws Exception {
    Side them = connect();
    String[] seen = {CORNERS, "blue red white green", "white blue green red", "green white red blue"};
    for (int i = 0; i < 4; i++) {
      send(corners(640, 360), 90 * i);
      them.sees(seen[i], i % 2 == 0 ? "640x360" : "360x640");
    }
  }

  @Test
  public void allBuffersOfGooglesLibraryCanBeSent() throws Exception {
    Side them = connect();
    int width = 640, height = 360, colors = width * height;
    byte[] nv21 = new byte[colors * 3 / 2];
    ByteBuffer nv12 = ByteBuffer.allocateDirect((width + 32) * (height + 8) * 3 / 2);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int[] color = YUV[(y >= height / 2 ? 2 : 0) + (x >= width / 2 ? 1 : 0)];
        nv21[y * width + x] = (byte) color[0];
        nv12.put(y * (width + 32) + x, (byte) color[0]);
        if (y % 2 != 0) continue;
        nv21[colors + y / 2 * width + x] = (byte) color[x % 2 == 0 ? 2 : 1];
        nv12.put((width + 32) * (height + 8) + y / 2 * (width + 32) + x, (byte) color[x % 2 == 0 ? 1 : 2]);
      }
    }
    AtomicInteger released = new AtomicInteger();
    send(new NV21Buffer(nv21, width, height, released::incrementAndGet), 0);
    them.sees(CORNERS, "640x360");
    send(new NV12Buffer(width, height, width + 32, height + 8, nv12, released::incrementAndGet), 90);
    them.sees("blue red white green", "360x640");
    assertEquals(2, released.get());
  }

  /** What a capturer of the app's own draws with OpenGL or a {@link Canvas}, as {@link ScreenCapturerAndroid} does with the screen */
  @Test
  public void whatIsDrawnOnATextureArrives() throws Exception {
    Side them = connect();
    SurfaceTextureHelper helper = SurfaceTextureHelper.create("texture", null);
    assertNotNull(helper);
    helper.setTextureSize(480, 320);
    helper.startListening(to::onFrameCaptured);
    Surface surface = new Surface(helper.getSurfaceTexture());
    try {
      for (int i = 0; i < 3; i++) {
        Canvas canvas = surface.lockCanvas(null);
        drawCorners(canvas, 480, 320);
        surface.unlockCanvasAndPost(canvas);
        Thread.sleep(100);
      }
      them.sees(CORNERS, "480x320");
    } finally {
      helper.stopListening();
      surface.release();
      helper.dispose();
    }
  }

  /** Nothing of a screen may be seen after its capturer stopped, whatever is still on its way */
  @Test
  public void nothingIsSeenOnceTheCapturerStopped() throws Exception {
    Side them = connect();
    for (int round = 0; round < 5; round++) {
      to.onCapturerStarted(true);
      send(corners(640, 360), 0);
      them.sees(CORNERS, "640x360");
      int before = ((Number) them.says("count")).intValue();
      for (int i = 0; i < 20; i++) send(corners(640, 360), 0);
      Thread.sleep(20 * round);
      to.onCapturerStopped();
      // as from another thread that didn't know yet
      send(corners(640, 360), 0);
      Thread.sleep(1500);
      assertEquals(0, ((Number) them.says("drawings")).intValue());
      int then = ((Number) them.says("count")).intValue();
      Thread.sleep(1500);
      assertEquals(then, ((Number) them.says("count")).intValue());
      assertTrue(then >= before);
    }
  }

  /** Unlike with Google's library, so an app has to be able to find out why */
  @Test
  public void framesAfterACapturerStoppedAreInTheLogOnly() throws Exception {
    Unavailable.told.clear();
    Side them = connect();
    to.onCapturerStarted(true);
    to.onCapturerStopped();
    assertFalse(Unavailable.told.toString(), Unavailable.told.toString().contains("onCapturerStopped"));
    send(corners(640, 360), 0);
    assertTrue(Unavailable.told.toString(), Unavailable.told.toString().contains("onCapturerStopped"));
    to.onCapturerStarted(true);
    send(corners(640, 360), 180);
    them.sees("white blue green red", "640x360");
  }

  /** Many apps never say that their own frames start, and a camera in between is no reason to lose them */
  @Test
  public void framesGoOnAfterACamera() throws Exception {
    MadeUp.assumeNothingReal();
    Camera2Enumerator cameras = new Camera2Enumerator(context);
    assumeTrue("There's no camera", cameras.getDeviceNames().length > 0);
    MadeUp.devices(factory);
    Side them = connect();
    send(corners(640, 360), 0);
    them.sees(CORNERS, "640x360");
    BlockingQueue<String> camera = new LinkedBlockingQueue<>();
    CameraVideoCapturer capturer = cameras.createCapturer(cameras.getDeviceNames()[0], new CameraVideoCapturer.CameraEventsHandler() {
      @Override public void onCameraError(String errorDescription) { camera.add(errorDescription); }
      @Override public void onCameraDisconnected() { camera.add("disconnected"); }
      @Override public void onCameraFreezed(String errorDescription) { camera.add(errorDescription); }
      @Override public void onCameraOpening(String cameraName) {}
      @Override public void onFirstFrameAvailable() { camera.add("first frame"); }
      @Override public void onCameraClosed() {}
    });
    SurfaceTextureHelper helper = SurfaceTextureHelper.create("CaptureThread", null);
    capturer.initialize(helper, context, to);
    capturer.startCapture(640, 480, 15);
    assertEquals("first frame", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
    assertEquals(0, ((Number) them.says("drawings")).intValue());
    assertThrows(IllegalStateException.class, () -> send(corners(640, 360), 0));
    capturer.stopCapture();
    send(corners(640, 360), 180);
    them.sees("white blue green red", "640x360");
    capturer.dispose();
    helper.dispose();
  }

  /** What wasn't sent has to be given back, or an app with a pool of buffers has none left */
  @Test
  public void everyFrameIsReleased() throws Exception {
    connect();
    AtomicInteger released = new AtomicInteger();
    for (int i = 0; i < 100; i++) {
      JavaI420Buffer it = corners(320, 180);
      send(JavaI420Buffer.wrap(320, 180, it.getDataY(), 320, it.getDataU(), 160, it.getDataV(), 160, released::incrementAndGet), 0);
      Thread.sleep(5);
    }
    for (int i = 0; i < 100 && released.get() < 100; i++) Thread.sleep(50);
    assertEquals(100, released.get());
  }

  /** Sinks of the app's own track get its frames at once and with their pixels; one that's turned off is black */
  @Test
  public void sinksOfTheTrackGetThePixels() throws Exception {
    BlockingQueue<String> seen = new LinkedBlockingQueue<>();
    track.addSink(frame -> {
      VideoFrame.I420Buffer it = frame.getBuffer().toI420();
      seen.add(it.getWidth() + "x" + it.getHeight() + " " + frame.getRotation() + " " + (it.getDataY().get(0) & 255));
      it.release();
    });
    send(corners(320, 180), 90);
    assertEquals("320x180 90 81", seen.poll());
    track.setEnabled(false);
    send(corners(320, 180), 0);
    assertEquals("320x180 0 16", seen.poll());
    Thread.sleep(1000);
    // the page counts its frames too, which are the same
    assertNull(seen.poll());
  }

  @Test
  public void framesAreCutAndScaledAsTheAppWants() throws Exception {
    Side them = connect();
    source.adaptOutputFormat(320, 320, 30);
    send(corners(640, 360), 0);
    them.sees(CORNERS, "320x320");
    source.adaptOutputFormat(320, 180, 30);
    send(corners(640, 360), 90);
    them.sees("blue red white green", "180x320");
    // no more than ten a second
    source.adaptOutputFormat(640, 360, 10);
    AtomicInteger count = new AtomicInteger();
    track.addSink(frame -> count.incrementAndGet());
    for (int i = 0; i < 60; i++) {
      VideoFrame frame = new VideoFrame(corners(64, 36), 0, i * 33_333_333L);
      to.onFrameCaptured(frame);
      frame.release();
    }
    assertTrue(count + " of 60 in 2 s", count.get() >= 19 && count.get() <= 21);
  }

  /** Such as one that hides what's behind somebody */
  @Test
  public void aProcessorChangesFramesAndNeverMissesOne() throws Exception {
    Side them = connect();
    List<String> told = new ArrayList<>();
    VideoSink[] sink = new VideoSink[1];
    source.setVideoProcessor(new VideoProcessor() {
      @Override public void setSink(VideoSink it) { sink[0] = it; }
      @Override public void onCapturerStarted(boolean success) { told.add("started " + success); }
      @Override public void onCapturerStopped() { told.add("stopped"); }
      @Override public void onFrameCaptured(VideoFrame frame) {
        VideoFrame other = new VideoFrame(JavaI420Buffer.black(320, 180), 0, frame.getTimestampNs());
        sink[0].onFrame(other);
        other.release();
      }
    });
    to.onCapturerStarted(true);
    send(corners(640, 360), 0);
    them.sees("black black black black", "320x180");
    to.onCapturerStopped();
    source.setVideoProcessor(null);
    assertNull(sink[0]);
    assertEquals("[started true, stopped]", told.toString());
  }

  /** The colors in the middle of the four corners of {@code it}, as {@link #CORNERS} has them, and its size */
  private static String look(VideoFrame.I420Buffer it) {
    StringBuilder all = new StringBuilder(it.getWidth() + "x" + it.getHeight());
    for (int k = 0; k < 4; k++) {
      int x = it.getWidth() * (1 + k % 2 * 2) / 4, y = it.getHeight() * (1 + k / 2 * 2) / 4;
      int[] seen = {it.getDataY().get(y * it.getStrideY() + x) & 255, it.getDataU().get(y / 2 * it.getStrideU() + x / 2) & 255, it.getDataV().get(y / 2 * it.getStrideV() + x / 2) & 255};
      String[] names = CORNERS.split(" ");
      String name = Arrays.toString(seen);
      for (int i = 0; i < 4; i++) if (IntStream.of(0, 1, 2).allMatch(isLike(seen, YUV[i]))) name = names[i];
      all.append(" ").append(name);
    }
    return all.toString();
  }

  /** Whether each of three values is about the same in both: a display shows the green of a small video as another one, as its colors are those of old televisions */
  private static IntPredicate isLike(int[] one, int[] other) {
    return at -> Math.abs(one[at] - other[at]) < 45;
  }

  /** Reads the pixels of each frame, and notes what's odd: two threads at once, or changing ones */
  private static class Reading implements VideoSink {
    /** What each frame looked like, or null for one without pixels */
    final BlockingQueue<Optional<String>> seen = new LinkedBlockingQueue<>();
    final AtomicInteger count = new AtomicInteger();
    volatile boolean reads = true;
    volatile String problem;
    private final AtomicReference<Thread> thread = new AtomicReference<>();
    private final AtomicBoolean isIn = new AtomicBoolean();

    @Override
    public void onFrame(VideoFrame frame) {
      if (!isIn.compareAndSet(false, true)) problem = "Called by two threads at once";
      if (!thread.compareAndSet(null, Thread.currentThread()) && thread.get() != Thread.currentThread()) problem = "Called by " + Thread.currentThread() + " after " + thread;
      count.incrementAndGet();
      if (reads) {
        VideoFrame.I420Buffer it = frame.getBuffer().toI420();
        seen.add(Optional.ofNullable(it).map(FramesTest::look));
        if (it != null) it.release();
      }
      isIn.set(false);
    }

    /** Waits for a frame that looks like this */
    void waitFor(String wanted) throws Exception {
      FramesTest.waitFor(seen, wanted);
    }
  }

  /** The frames of one color among those that a test had read while there was none such to be seen, which an app would have as a flash in a recorded file */
  private static final List<String> FLASHES = Collections.synchronizedList(new ArrayList<>());

  /** Whether {@code look} has one color in all corners */
  private static boolean isPlain(String look) {
    return new HashSet<>(Arrays.asList(look.replaceAll(", ", ",").split(" ")).subList(1, 5)).size() == 1;
  }

  /** Fails if any came on a phone; emulators have some, which the log counts */
  private static void countFlashes(int of) {
    Logging.w("FramesTest", "Of at least " + of + " frames, " + FLASHES.size() + " had one color: " + FLASHES);
    if (!Build.HARDWARE.equals("ranchu")) assertEquals("[]", FLASHES.toString());
  }

  /** Waits until {@code seen} has a frame that looks like this, and says what the last ones were if it never does. Those of one color before that are {@link #FLASHES}. */
  private static void waitFor(BlockingQueue<Optional<String>> seen, String wanted) throws Exception {
    List<String> all = new ArrayList<>();
    for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S / 3); System.nanoTime() < end; ) {
      Optional<String> now = seen.poll(1, TimeUnit.SECONDS);
      if (now != null && now.isPresent() && isLike(now.get(), wanted)) return;
      if (now != null && now.isPresent() && isPlain(now.get())) FLASHES.add(now.get());
      if (now != null) all.add(now.orElse("one without pixels"));
    }
    throw new AssertionError("None of " + all.size() + " was " + wanted + ": " + all.subList(Math.max(0, all.size() - 5), all.size()));
  }

  /** Sends the frame that {@code next} gives every 40 ms, until what's returned is run */
  private Runnable film(AtomicReference<Supplier<VideoFrame.Buffer>> next) {
    AtomicBoolean isOver = new AtomicBoolean();
    Thread films = new Thread(() -> {
      while (!isOver.get()) {
        send(next.get().get(), 0);
        sleep(40);
      }
    });
    films.start();
    return () -> {
      isOver.set(true);
      try {
        films.join();
      } catch (InterruptedException e) {
        throw new AssertionError(e);
      }
    };
  }

  private static VideoTrack arriving(Side side) {
    return (VideoTrack) side.connection.getTransceivers().get(0).getReceiver().track();
  }

  /** To record, filter or analyze it; from the first frame on, each with its own pixels, and only as long as somebody reads them */
  @Test
  public void whatArrivesHasPixelsOnceSomebodyReadsThem() throws Exception {
    Side them = connect();
    AtomicReference<Supplier<VideoFrame.Buffer>> next = new AtomicReference<>(() -> corners(640, 360));
    Runnable stop = film(next);
    them.sees(CORNERS, "640x360");
    VideoTrack arrives = arriving(them);
    Reading sink = new Reading();
    sink.reads = false;
    arrives.addSink(sink);
    sleep(1000);
    sink.reads = true;
    Optional<String> first = sink.seen.poll(PATIENCE_S, TimeUnit.SECONDS);
    assertNotNull("No frame came", first);
    assertTrue("The first one had no pixels", first.isPresent());
    if (isPlain(first.get())) FLASHES.add("the first, " + first.get());
    sink.waitFor("640x360 " + CORNERS);
    // others in between can be cut off, as the web view needs a moment for another size
    next.set(() -> corners(360, 640));
    sink.waitFor("360x640 " + CORNERS);
    // back and forth, which is when a web view could paint something else
    for (int i = 0; i < 5; i++) {
      next.set(() -> corners(640, 360));
      sink.waitFor("640x360 " + CORNERS);
      next.set(() -> corners(360, 640));
      sink.waitFor("360x640 " + CORNERS);
    }
    // and while nothing changes, for 2 seconds
    int still = sink.count.get();
    sleep(2000);
    for (Optional<String> it; (it = sink.seen.poll()) != null; ) if (!it.isPresent() || !isLike(it.get(), "360x640 " + CORNERS)) FLASHES.add("among still ones, " + it);
    assertTrue(sink.count.get() > still);
    countFlashes(sink.count.get());
    // the pixels are as large as the video that the page has, whatever size WebRTC chose
    String size = null, page = null;
    for (int i = 0; i < 50 && (size == null || !size.equals(page)); i++, sleep(200)) {
      Optional<String> last = null;
      for (Optional<String> it; (it = sink.seen.poll()) != null; ) last = it;
      if (last != null && last.isPresent()) size = last.get().split(" ")[0];
      page = (String) them.says("size");
    }
    assertEquals(page, size);
    next.set(() -> JavaI420Buffer.black(360, 640));
    sink.seen.clear();
    // At least half as many as come right after that while nobody reads them. A device that gets busy just then has fewer, so it's tried again: with frames that are always slow to read, all three fail.
    String pace = "";
    boolean isFast = false;
    for (int i = 0; i < 3 && !isFast; i++) {
      sink.reads = true;
      sleep(1000);
      int[] read = framesIn3s(sink);
      assertEquals(null, sink.problem);
      assertTrue(TrackPixels.isDrawing(arrives.its));
      // nobody reads them any more, so the web view doesn't draw them twice, and the frames go on
      sink.reads = false;
      sleep(8000);
      assertNull(TrackPixels.of(arrives.its));
      int[] unread = framesIn3s(sink);
      assertTrue("No frames any more", unread[0] > 0);
      isFast = read[0] >= unread[0] / 2 && read[0] > 5;
      pace += (i == 0 ? "" : ", then ") + read[0] + " read with " + read[1] + "% idle, and " + unread[0] + " unread with " + unread[1] + "%";
    }
    Logging.w("FramesTest", "Frames in 3 s: " + pace);
    assertTrue("Frames in 3 s: " + pace, isFast);
    // and again
    next.set(() -> corners(640, 360));
    sink.seen.clear();
    sink.reads = true;
    sink.waitFor("640x360 " + CORNERS);
    assertEquals(null, sink.problem);
    // the track ends while it's drawn
    stop.run();
    them.connection.dispose();
    sides.remove(them);
    for (int i = 0; i < 100 && TrackPixels.of(arrives.its) != null; i++) sleep(100);
    assertNull(TrackPixels.of(arrives.its));
  }

  /** How many frames {@code sink} gets in the next 3 s, and how much of the device's processor is idle meanwhile, in percent, or -1 if it doesn't say */
  private static int[] framesIn3s(Reading sink) throws IOException {
    long[] processor = processor();
    int before = sink.count.get();
    sleep(3000);
    int count = sink.count.get() - before;
    long[] after = processor();
    long all = after[0] - processor[0];
    return new int[] {count, all > 0 ? (int) ((after[1] - processor[1]) * 100 / all) : -1};
  }

  /** The time that the device's processor had since its start, and how much of it was idle, in hundredths of a second; both are 0 if it doesn't say */
  private static long[] processor() throws IOException {
    ParcelFileDescriptor said = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand("head -1 /proc/stat");
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(said), StandardCharsets.UTF_8))) {
      String line = reader.readLine();
      long[] times = line == null ? new long[0] : Arrays.stream(line.trim().split("\\s+")).skip(1).limit(8).mapToLong(Long::parseLong).toArray();
      return new long[] {Arrays.stream(times).sum(), times.length > 3 ? times[3] : 0};
    }
  }

  /** Whoever wants a part gets that part, also if it's cut before anybody reads a pixel */
  @Test
  public void aPartOfWhatArrivesIsThatPart() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
    them.sees(CORNERS, "640x360");
    CompletableFuture<String> seen = new CompletableFuture<>();
    arriving(them).addSink(frame -> {
      int width = frame.getBuffer().getWidth(), height = frame.getBuffer().getHeight();
      if (seen.isDone() || width < height) return;
      // the lower half on the right, and of that the half on the left, so all of it is white
      VideoFrame.Buffer half = frame.getBuffer().cropAndScale(width / 2, height / 2, width / 2, height / 2, 160, 90), part = half.cropAndScale(0, 0, 80, 90, 80, 90);
      half.release();
      VideoFrame.I420Buffer it = part.toI420(), again = part.toI420();
      part.release();
      if (it == null || again == null) return;
      seen.complete(look(it));
      it.release();
      again.release();
    });
    assertEquals("80x90 white white white white", seen.get(PATIENCE_S, TimeUnit.SECONDS));
    stop.run();
  }

  /** The web view draws on the main thread, so nothing there can wait for it */
  @Test
  public void onTheMainThreadThereAreNoPixelsAtFirst() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
    them.sees(CORNERS, "640x360");
    BlockingQueue<Optional<String>> seen = new LinkedBlockingQueue<>();
    Handler main = new Handler(Looper.getMainLooper());
    arriving(them).addSink(frame -> {
      frame.retain();
      main.post(() -> {
        VideoFrame.I420Buffer it = frame.getBuffer().toI420();
        seen.add(Optional.ofNullable(it).map(FramesTest::look));
        if (it != null) it.release();
        frame.release();
      });
    });
    assertEquals(Optional.empty(), seen.poll(PATIENCE_S, TimeUnit.SECONDS));
    waitFor(seen, "640x360 " + CORNERS);
    countFlashes(1);
    stop.run();
  }

  /** The colors of {@code it} as {@link #look} says them */
  private static String look(Bitmap it) {
    StringBuilder all = new StringBuilder(it.getWidth() + "x" + it.getHeight());
    for (int k = 0; k < 4; k++) {
      int color = it.getPixel(it.getWidth() * (1 + k % 2 * 2) / 4, it.getHeight() * (1 + k / 2 * 2) / 4), r = Color.red(color), g = Color.green(color), b = Color.blue(color);
      // see isLike: a green of a small video has some red in it
      all.append(" ").append(r > 200 && g > 200 && b > 200 ? "white" : r > 200 && g < 60 && b < 60 ? "red" : g > 200 && r < 130 && b < 60 ? "green" : b > 200 && r < 60 && g < 60 ? "blue" : r + "-" + g + "-" + b);
    }
    return all.toString();
  }

  /** Such as in a view of the app's own, which many have instead of {@link SurfaceViewRenderer} */
  @Test
  public void anEglRendererDrawsWhatArrivesAndGivesPicturesOfIt() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
    them.sees(CORNERS, "640x360");
    SurfaceTextureHelper screen = SurfaceTextureHelper.create("screen", null);
    screen.setTextureSize(640, 360);
    BlockingQueue<Optional<String>> drawn = new LinkedBlockingQueue<>(), given = new LinkedBlockingQueue<>();
    screen.startListening(frame -> {
      VideoFrame.I420Buffer it = frame.getBuffer().toI420();
      drawn.add(Optional.of(look(it)));
      it.release();
    });
    EglRenderer renderer = new EglRenderer("test ");
    AtomicInteger drawings = new AtomicInteger();
    GlRectDrawer drawer = new GlRectDrawer() {
      @Override public void drawYuv(int[] yuvTextures, float[] texMatrix, int frameWidth, int frameHeight, int viewportX, int viewportY, int viewportWidth, int viewportHeight) {
        drawings.incrementAndGet();
        super.drawYuv(yuvTextures, texMatrix, frameWidth, frameHeight, viewportX, viewportY, viewportWidth, viewportHeight);
      }
    };
    renderer.init(null, EglBase.CONFIG_PLAIN, drawer);
    renderer.createEglSurface(screen.getSurfaceTexture());
    renderer.addFrameListener(bitmap -> given.add(Optional.of(look(bitmap))), 0.5f);
    VideoTrack arrives = arriving(them);
    arrives.addSink(renderer);
    waitFor(drawn, "640x360 " + CORNERS);
    waitFor(given, "320x180 " + CORNERS);
    assertTrue("The app's own drawer has to draw", drawings.get() > 0);
    // a track that's over has no pixels any more, and the picture stays
    drawn.clear();
    renderer.onFrame(new VideoFrame(new PageBuffer(endedTrack(), 640, 360), 0, 0));
    renderer.setMirror(true);
    waitFor(drawn, "640x360 green red white blue");
    countFlashes(1);
    arrives.removeSink(renderer);
    renderer.release();
    screen.stopListening();
    screen.dispose();
    stop.run();
  }

  /** A track without a picture that never gets one */
  private RtcTrack endedTrack() {
    VideoSource silent = factory.createVideoSource(false);
    VideoTrack it = factory.createVideoTrack("over", silent);
    it.dispose();
    silent.dispose();
    return it.its;
  }

  /** The file has what arrived, in the size that the app asked for, cut to its shape */
  @Test
  public void whatArrivesCanBeWrittenToAFile() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
    them.sees(CORNERS, "640x360");
    File file = File.createTempFile("arrives", ".y4m", context.getCacheDir());
    VideoFileRenderer writer = new VideoFileRenderer(file.getPath(), 320, 180, null);
    VideoTrack arrives = arriving(them);
    arrives.addSink(writer);
    // 20 frames, however long a slow device needs for them
    long enough = 20L * 320 * 180 * 3 / 2;
    for (int i = 0; i < 300 && file.length() < enough; i++) sleep(100);
    arrives.removeSink(writer);
    writer.release();
    stop.run();
    byte[] all = Files.readAllBytes(file.toPath());
    assertTrue(file.delete());
    String header = "YUV4MPEG2 C420 W320 H180 Ip F30:1 A1:1\n";
    assertEquals(header, new String(all, 0, header.length(), StandardCharsets.US_ASCII));
    int size = 320 * 180 * 3 / 2, each = "FRAME\n".length() + size, count = (all.length - header.length()) / each;
    assertEquals(header.length() + count * each, all.length);
    assertTrue(count + " frames in 30 s", count >= 20);
    for (int i = 0; i < count; i++) {
      JavaI420Buffer it = JavaI420Buffer.allocate(320, 180);
      int from = header.length() + i * each + "FRAME\n".length();
      it.getDataY().put(all, from, 320 * 180);
      it.getDataU().put(all, from + 320 * 180, 160 * 90);
      it.getDataV().put(all, from + 320 * 180 * 5 / 4, 160 * 90);
      assertEquals("Frame " + i, "320x180 " + CORNERS, look(it));
      it.release();
    }
  }

  /** What Google's library does with native code, for pictures of any size */
  @Test
  public void aPictureOfPointsBecomesOneOfPlanes() {
    for (int[] size : new int[][] {{64, 36}, {63, 35}}) {
      int width = size[0], height = size[1], stride = 4 * width + 12, half = (width + 1) / 2, rows = (height + 1) / 2;
      ByteBuffer points = ByteBuffer.allocateDirect(stride * height);
      int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE};
      for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
          int color = colors[(y >= height / 2 ? 2 : 0) + (x >= width / 2 ? 1 : 0)];
          points.position(y * stride + 4 * x);
          points.put(new byte[] {(byte) Color.red(color), (byte) Color.green(color), (byte) Color.blue(color), (byte) 255});
        }
      }
      JavaI420Buffer it = JavaI420Buffer.allocate(width, height);
      YuvHelper.ABGRToI420(points, stride, it.getDataY(), it.getStrideY(), it.getDataU(), it.getStrideU(), it.getDataV(), it.getStrideV(), width, height);
      assertEquals(width + "x" + height + " " + CORNERS, look(it));
      // the last point, whose color is of itself alone if the size is odd
      assertEquals(235, it.getDataY().get((height - 1) * it.getStrideY() + width - 1) & 255);
      assertEquals(128, it.getDataU().get((rows - 1) * it.getStrideU() + half - 1) & 255);
      it.release();
    }
  }

  /** As a server in the app would do it, or one that hands on a call */
  @Test
  public void whatArrivesCanBeSentOnAsFramesOfTheAppsOwn() throws Exception {
    Side them = connect();
    Runnable stop = film(new AtomicReference<>(() -> corners(640, 360)));
    them.sees(CORNERS, "640x360");
    VideoSource next = factory.createVideoSource(false);
    VideoTrack on = factory.createVideoTrack("on", next);
    BlockingQueue<Optional<String>> seen = new LinkedBlockingQueue<>();
    arriving(them).addSink(next.getCapturerObserver()::onFrameCaptured);
    on.addSink(frame -> {
      VideoFrame.I420Buffer it = frame.getBuffer().toI420();
      seen.add(Optional.ofNullable(it).map(FramesTest::look));
      if (it != null) it.release();
    });
    waitFor(seen, "640x360 " + CORNERS);
    countFlashes(1);
    stop.run();
    on.dispose();
    next.dispose();
  }

  /** Hides everything: gives a small black frame for each. What it's told to do in between is the test's. */
  private static class Hiding implements VideoProcessor {
    final AtomicInteger count = new AtomicInteger();
    private volatile VideoSink sink;

    @Override public void setSink(VideoSink it) { sink = it; }
    @Override public void onCapturerStarted(boolean success) {}
    @Override public void onCapturerStopped() {}
    @Override public void onFrameCaptured(VideoFrame frame) {
      count.incrementAndGet();
      VideoSink to = sink;
      if (to == null) return;
      VideoFrame black = new VideoFrame(JavaI420Buffer.black(320, 180), 0, frame.getTimestampNs());
      to.onFrame(black);
      black.release();
    }
  }

  /** A camera that the web view has, until a processor is set: then there are frames at once, before that is done, and again when the app is told that switching cameras failed */
  private class Early extends CameraCapturer {
    boolean isDone;

    Early() {
      super("made up", null, new CameraEnumerator() {
        @Override public String[] getDeviceNames() { return new String[] {"made up"}; }
        @Override public boolean isFrontFacing(String deviceName) { return true; }
        @Override public boolean isBackFacing(String deviceName) { return false; }
        @Override public List<CameraEnumerationAndroid.CaptureFormat> getSupportedFormats(String deviceName) { return Collections.emptyList(); }
        @Override public CameraVideoCapturer createCapturer(String deviceName, CameraVideoCapturer.CameraEventsHandler eventsHandler) { return null; }
      });
    }

    @Override String idOf(String name) { return name; }
    @Override boolean isTexture() { return true; }
    @Override Runnable goOwn(OwnCapturer.Maker maker) {
      send(corners(640, 360), 0);
      return () -> {
        send(corners(640, 360), 0);
        isDone = true;
      };
    }
  }

  /** Whoever hides something with it relies on that, whatever the order in which things happen */
  @Test
  public void nothingGoesOutThatAProcessorHasntSeen() throws Exception {
    List<Integer> seen = Collections.synchronizedList(new ArrayList<>());
    track.addSink(frame -> seen.add(frame.getBuffer().getWidth()));
    Early camera = new Early();
    source.films(camera);
    Hiding first = new Hiding();
    source.setVideoProcessor(first);
    assertTrue(camera.isDone);
    assertEquals("Only the second one came after it was there", 1, first.count.get());
    assertEquals("[320]", seen.toString());

    // another one in its place, which doesn't get ready
    seen.clear();
    Hiding broken = new Hiding() {
      @Override public void setSink(VideoSink it) {
        if (it != null) throw new IllegalStateException("no model");
      }
    };
    assertThrows(IllegalStateException.class, () -> source.setVideoProcessor(broken));
    send(corners(640, 360), 0);
    // the camera's early frame went to the first one, which was still there, and the two after that to this one
    assertEquals("[320]", seen.toString());
    assertEquals(2, broken.count.get());

    // and one that takes long to get ready, and to let go
    CountDownLatch letsGo = new CountDownLatch(2);
    Hiding slow = new Hiding() {
      @Override public void setSink(VideoSink it) {
        letsGo.countDown();
        sleep(500);
        super.setSink(it);
      }
    };
    AtomicBoolean isOver = new AtomicBoolean();
    Thread films = new Thread(() -> {
      while (!isOver.get()) send(corners(640, 360), 0);
    });
    films.start();
    source.setVideoProcessor(slow);
    sleep(200);
    // while frames wait for it
    source.dispose();
    sleep(200);
    isOver.set(true);
    films.join();
    assertEquals(0, letsGo.getCount());
    assertTrue(slow.count.get() > 0);
    assertEquals(seen.toString(), Collections.nCopies(seen.size(), 320), new ArrayList<>(seen));
  }

  private static void sleep(int ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      throw new AssertionError(e);
    }
  }

  /** Such as those of a track that's over, or that has no picture yet: they're left out without a word to the app, and what comes after them is sent */
  @Test
  public void framesWithoutPixelsAreLeftOutAndTheNextOnesSent() throws Exception {
    Unavailable.told.clear();
    Side them = connect();
    VideoSource silent = factory.createVideoSource(false);
    VideoTrack over = factory.createVideoTrack("over", silent), empty = factory.createVideoTrack("empty", silent);
    RtcTrack ended = over.its;
    over.dispose();
    assertTrue(ended.isEnded());
    // the first look only begins to play what arrives, and never sees anything
    them.says("size");
    for (int round = 0; round < 2; round++) {
      for (RtcTrack it : new RtcTrack[] {ended, empty.its}) for (int i = 0; i < 5; i++) send(new PageBuffer(it, 640, 360), 0);
      // longer than a first picture is waited for
      sleep(3000);
      assertEquals("nothing", them.says("size"));
    }
    assertEquals(1, Collections.frequency(new ArrayList<>(Unavailable.told), "Frames of a track sent on in another"));
    send(corners(640, 360), 0);
    them.sees(CORNERS, "640x360");
    empty.dispose();
    silent.dispose();
  }

  /** Draws {@link #CORNERS} */
  private static void drawCorners(Canvas canvas, int width, int height) {
    Paint paint = new Paint();
    int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE};
    for (int k = 0; k < 4; k++) {
      paint.setColor(colors[k]);
      canvas.drawRect(k % 2 * width / 2f, k / 2 * height / 2f, k % 2 * width / 2f + width / 2f, k / 2 * height / 2f + height / 2f, paint);
    }
  }

  /** What Google's sample does to share the screen, with Google's own class for it. Only in emulators, whose screen is nobody's. */
  @Test
  public void theScreenArrivesAndIsGoneOnceItsCapturerStops() throws Exception {
    assumeTrue("It's somebody's screen", GuardedRunnerKt.isEmulator());
    Instrumentation device = InstrumentationRegistry.getInstrumentation();
    // so that nobody has to say yes
    GuardedRunnerKt.allowTheScreen();
    ViewActivity activity = (ViewActivity) device.startActivitySync(new Intent(context, ViewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    boolean[] isTurned = new boolean[1];
    View view = new View(activity) {
      @Override
      protected void onDraw(Canvas canvas) {
        canvas.rotate(isTurned[0] ? 180 : 0, getWidth() / 2f, getHeight() / 2f);
        drawCorners(canvas, getWidth(), getHeight());
      }
    };
    device.runOnMainSync(() -> {
      activity.root.addView(view);
      activity.startActivityForResult(context.getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1);
    });
    Intent answer = activity.answer.get(PATIENCE_S, TimeUnit.SECONDS);
    assertNotNull(answer);
    ShareService.started = new CompletableFuture<>();
    context.startForegroundService(new Intent(context, ShareService.class));
    ShareService.started.get(PATIENCE_S, TimeUnit.SECONDS);
    Side them = connect();
    SurfaceTextureHelper helper = SurfaceTextureHelper.create("screen", null);
    ScreenCapturerAndroid capturer = new ScreenCapturerAndroid(answer, new MediaProjection.Callback() {});
    try {
      capturer.initialize(helper, context, to);
      DisplayMetrics screen = new DisplayMetrics();
      activity.getWindowManager().getDefaultDisplay().getRealMetrics(screen);
      int width = 360, height = 360 * screen.heightPixels / screen.widthPixels & ~1;
      capturer.startCapture(width, height, 30);
      them.sees(CORNERS, width + "x" + height);
      isTurned[0] = true;
      device.runOnMainSync(view::invalidate);
      them.sees("white blue green red", width + "x" + height);
      // while another app is in front, which is what screens are shared for
      device.runOnMainSync(() -> activity.moveTaskToBack(true));
      for (int i = 0; i < 100 && them.says("corners").equals("white blue green red"); i++) Thread.sleep(100);
      assertNotEquals("white blue green red", them.says("corners"));
      int before = ((Number) them.says("count")).intValue();
      Thread.sleep(3000);
      assertTrue(((Number) them.says("count")).intValue() > before);
      device.runOnMainSync(() -> activity.startActivity(new Intent(activity, ViewActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
      them.sees("white blue green red", width + "x" + height);
      capturer.changeCaptureFormat(width / 2, height / 2 & ~1, 30);
      them.sees("white blue green red", width / 2 + "x" + (height / 2 & ~1));
      capturer.stopCapture();
      assertFalse(capturer.isCapturing());
      Thread.sleep(1500);
      assertEquals(0, ((Number) them.says("drawings")).intValue());
      int then = ((Number) them.says("count")).intValue();
      Thread.sleep(1500);
      assertEquals(then, ((Number) them.says("count")).intValue());
    } finally {
      capturer.dispose();
      helper.dispose();
      context.stopService(new Intent(context, ShareService.class));
      device.runOnMainSync(activity::finish);
    }
  }

  /** Google's own class for it, which many tests of apps have instead of a camera */
  @Test
  public void aFileArrives() throws Exception {
    Side them = connect();
    File file = new File(context.getCacheDir(), "corners.y4m");
    try (FileOutputStream out = new FileOutputStream(file)) {
      out.write("YUV4MPEG2 W320 H180 F30:1 Ip A1:1 C420\n".getBytes());
      for (int i = 0; i < 3; i++) {
        out.write("FRAME\n".getBytes());
        JavaI420Buffer it = corners(320, 180);
        for (ByteBuffer plane : new ByteBuffer[] {it.getDataY(), it.getDataU(), it.getDataV()}) {
          byte[] all = new byte[plane.remaining()];
          plane.get(all);
          out.write(all);
        }
      }
    }
    FileVideoCapturer capturer = new FileVideoCapturer(file.getPath());
    capturer.initialize(null, context, to);
    capturer.startCapture(320, 180, 10);
    them.sees(CORNERS, "320x180");
    capturer.stopCapture();
    // Google's class doesn't wait for a frame that it's reading, and ends the app if the file is closed meanwhile
    Thread.sleep(500);
    capturer.dispose();
    assertTrue(file.delete());
  }

  /** The page can go at any time, and a factory has another one then */
  @Test
  public void framesGoOnInTheNextPage() throws Exception {
    connect();
    send(corners(640, 360), 0);
    Thread.sleep(500);
    FactoryPage before = factory.page();
    LostPage.lose(before);
    while (before.isAlive()) Thread.sleep(10);
    factory.page().run(LOOKING);
    sides.clear();
    Side them = connect();
    send(corners(640, 360), 180);
    them.sees("white blue green red", "640x360");
  }

  @Test
  public void aSourceThatIsGivenUpSendsNothing() throws Exception {
    Side them = connect();
    send(corners(640, 360), 0);
    them.sees(CORNERS, "640x360");
    source.dispose();
    send(corners(640, 360), 90);
    Thread.sleep(1000);
    assertEquals(0, ((Number) them.says("drawings")).intValue());
    assertFalse(source.its.isDrawing());
    assertThrows(IllegalStateException.class, () -> factory.createVideoTrack("late", source));
  }
}
