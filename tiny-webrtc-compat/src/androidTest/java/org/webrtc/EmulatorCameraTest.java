package org.webrtc;

import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.annotation.SuppressLint;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import androidx.test.platform.app.InstrumentationRegistry;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

/**
 * The cameras of an emulator, with nothing made up in the page: whether the web view finds the one that the app names by the name that it has for it, and whether its picture is
 * upright. Only in emulators, as no real camera may film for a test; the one of Android 9 ends itself with its camera.
 */
public class EmulatorCameraTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  /** How many pixels a picture is compared with, in each direction */
  private static final int SIDE = 24;

  /** How many degrees the screen is turned to the left for each of {@link UiAutomation#ROTATION_FREEZE_0} and the next ones */
  private static final int[] TURNS = {0, 90, 270};

  /** A stats entry `look` of a connection, with the picture of each feed: its size and its {@link #SIDE}² pixels, how bright each is */
  private static final String LOOKING = "const eyes = new Map(), real = RTCPeerConnection.prototype.getStats;\n"
      + "RTCPeerConnection.prototype.getStats = function () {\n"
      + "  return real.call(this).then((all) => { const list = new Map(); all.forEach((it, id) => list.set(id, it));\n"
      + "    const look = { id: 'look', type: 'look', timestamp: Date.now() };\n"
      + "    feeds.forEach((stream, name) => { if (!stream) return;\n"
      + "      if (!eyes.has(name) || eyes.get(name).srcObject !== stream) eyes.set(name, play(document, stream));\n"
      + "      const eye = eyes.get(name); if (!eye.videoWidth) return;\n"
      + "      const canvas = document.createElement('canvas'), pen = canvas.getContext('2d'); canvas.width = canvas.height = " + SIDE + ";\n"
      + "      pen.drawImage(eye, 0, 0, " + SIDE + ", " + SIDE + "); const data = pen.getImageData(0, 0, " + SIDE + ", " + SIDE + ").data, all = [];\n"
      + "      for (let i = 0; i < data.length; i += 4) all.push(Math.round(data[i] * 0.3 + data[i + 1] * 0.59 + data[i + 2] * 0.11));\n"
      + "      look[name.startsWith('0/') ? 'ours' : 'theirs'] = [eye.videoWidth, eye.videoHeight].concat(all).join(); });\n"
      + "    return list.set('look', look); });\n"
      + "};";

  /** An activity that Android doesn't start would be waited for without an end */
  @Rule public final Timeout limit = Timeout.seconds(10 * PATIENCE_S);

  private static final Instrumentation DEVICE = InstrumentationRegistry.getInstrumentation();
  private static final Context CONTEXT = DEVICE.getTargetContext();

  private final CameraManager manager = (CameraManager) CONTEXT.getSystemService(Context.CAMERA_SERVICE);
  private final BlockingQueue<String> camera = new LinkedBlockingQueue<>();

  /** The cameras that are open, as Android says it, by their ids */
  private final Set<String> busy = new ConcurrentSkipListSet<>();
  private final CameraManager.AvailabilityCallback following = new CameraManager.AvailabilityCallback() {
    @Override public void onCameraAvailable(String id) { busy.remove(id); }
    @Override public void onCameraUnavailable(String id) { busy.add(id); }
  };
  private HandlerThread thread;
  private Handler handler;
  private ViewActivity activity;
  private PeerConnectionFactory factory;
  private VideoSource source;
  private VideoTrack track;

  @Before
  public void setUp() {
    assumeTrue("No real camera may film", org.morethansolitaire.tinywebrtc.devices.GuardedRunnerKt.isEmulator());
    assumeTrue("The emulator itself would end", Build.VERSION.SDK_INT >= 29);
    thread = new HandlerThread("cameras");
    thread.start();
    handler = new Handler(thread.getLooper());
    manager.registerAvailabilityCallback(following, handler);
    activity = (ViewActivity) DEVICE.startActivitySync(new Intent(CONTEXT, ViewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(CONTEXT).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
    source = factory.createVideoSource(false);
    track = factory.createVideoTrack("camera", source);
  }

  @After
  public void tearDown() {
    if (thread == null) return;
    DEVICE.getUiAutomation().setRotation(UiAutomation.ROTATION_UNFREEZE);
    manager.unregisterAvailabilityCallback(following);
    thread.quitSafely();
    if (factory == null) return;
    track.dispose();
    source.dispose();
    factory.dispose();
    activity.finish();
  }

  private CameraVideoCapturer capturer(CameraEnumerator cameras, String name) {
    CameraVideoCapturer it = cameras.createCapturer(name, new CameraVideoCapturer.CameraEventsHandler() {
      @Override public void onCameraError(String errorDescription) { camera.add("error " + errorDescription); }
      @Override public void onCameraDisconnected() { camera.add("disconnected"); }
      @Override public void onCameraFreezed(String errorDescription) {}
      @Override public void onCameraOpening(String cameraName) {}
      @Override public void onFirstFrameAvailable() { camera.add("films"); }
      @Override public void onCameraClosed() { camera.add("closed"); }
    });
    it.initialize(null, CONTEXT, source.getCapturerObserver());
    return it;
  }

  /** Hands on each frame as it is, and counts them by who asked for it */
  private static class Passing implements VideoProcessor {
    final AtomicInteger count = new AtomicInteger();
    private volatile VideoSink sink;

    @Override public void setSink(VideoSink it) { sink = it; }
    @Override public void onCapturerStarted(boolean success) {}
    @Override public void onCapturerStopped() {}
    @Override public void onFrameCaptured(VideoFrame frame) {
      count.incrementAndGet();
      VideoSink to = sink;
      if (to != null) to.onFrame(frame);
    }

    /** Waits for {@code more} frames */
    void goesOn(int more) throws Exception {
      int wanted = count.get() + more;
      for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end && count.get() < wanted; ) Thread.sleep(20);
      assertTrue(count + " frames instead of " + wanted, count.get() >= wanted);
    }
  }

  private void says(String wanted) throws Exception {
    assertEquals(wanted, camera.poll(PATIENCE_S, TimeUnit.SECONDS));
  }

  /** Switches {@code capturer} to the camera {@code name}, and waits until that's done */
  private static void change(CameraVideoCapturer capturer, String name) throws Exception {
    CompletableFuture<String> done = new CompletableFuture<>();
    capturer.switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
      @Override public void onCameraSwitchDone(boolean isFrontCamera) { done.complete("done"); }
      @Override public void onCameraSwitchError(String errorDescription) { done.complete(errorDescription); }
    }, name);
    assertEquals("done", done.get(PATIENCE_S, TimeUnit.SECONDS));
  }

  /** Whoever sets one has to get every picture from then on, and the web view films again without it */
  private void aProcessorCanComeAndGo(CameraEnumerator cameras) throws Exception {
    String[] names = cameras.getDeviceNames(), ids = manager.getCameraIdList();
    CameraVideoCapturer capturer = capturer(cameras, names[0]);
    capturer.startCapture(640, 480, 30);
    says("films");
    Passing processor = new Passing();
    source.setVideoProcessor(processor);
    assertFalse("The web view goes on filming", source.its.isFilming());
    assertTrue(capturer.isCapturing());
    says("closed");
    says("films");
    processor.goesOn(20);
    assertOpen(ids[0]);
    change(capturer, names[1]);
    says("closed");
    says("films");
    processor.goesOn(20);
    assertOpen(ids[1]);
    capturer.changeCaptureFormat(320, 240, 30);
    says("closed");
    says("films");
    processor.goesOn(20);
    capturer.stopCapture();
    assertFalse(capturer.isCapturing());
    says("closed");
    assertOpen();
    // the same with the web view, which goes on with the camera that the other one was switched to
    source.setVideoProcessor(null);
    int before = processor.count.get();
    capturer.startCapture(640, 480, 30);
    says("films");
    assertTrue(source.its.isFilming());
    assertOpen(ids[1]);
    assertEquals(before, processor.count.get());
    capturer.stopCapture();
    says("closed");
    assertOpen();
    // and from the start
    source.setVideoProcessor(processor);
    capturer.startCapture(640, 480, 30);
    says("films");
    processor.goesOn(20);
    // at once, without waiting for the other one to close
    capturer.stopCapture();
    source.setVideoProcessor(null);
    capturer.startCapture(640, 480, 30);
    for (int i = 0; i < 2; i++) assertTrue(Arrays.asList("closed", "films").contains(camera.poll(PATIENCE_S, TimeUnit.SECONDS)));
    assertTrue(source.its.isFilming());
    // Android's own word on which are open can come in the wrong order here, as one use of the camera pushes the other out
    AtomicInteger count = new AtomicInteger();
    track.addSink(frame -> count.incrementAndGet());
    for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end && count.get() < 10; ) Thread.sleep(50);
    assertTrue(count + " pictures", count.get() >= 10);
    capturer.dispose();
    says("closed");
    assertOpen();
    assertEquals(Collections.emptyList(), new ArrayList<>(camera));
  }

  @Test
  public void aProcessorCanComeAndGoWithTheNewerCapturer() throws Exception {
    aProcessorCanComeAndGo(new Camera2Enumerator(CONTEXT));
  }

  @Test
  public void aProcessorCanComeAndGoWithTheOlderCapturer() throws Exception {
    aProcessorCanComeAndGo(new Camera1Enumerator(true));
  }

  /** Whenever the app stops it, also between the web view's camera and the other one, no camera may be on after that */
  @Test
  public void nothingFilmsAfterAStopWhileTheProcessorTakesOver() throws Exception {
    Camera2Enumerator cameras = new Camera2Enumerator(CONTEXT);
    CameraVideoCapturer capturer = capturer(cameras, cameras.getDeviceNames()[0]);
    for (int wait : new int[] {0, 5, 20, 50, 100, 200, 400}) {
      source.setVideoProcessor(null);
      capturer.startCapture(640, 480, 30);
      says("films");
      Passing processor = new Passing();
      source.setVideoProcessor(processor);
      Thread.sleep(wait);
      capturer.stopCapture();
      assertFalse(capturer.isCapturing());
      Thread.sleep(1500);
      assertOpen();
      int before = processor.count.get();
      Thread.sleep(300);
      assertEquals("after " + wait + " ms", before, processor.count.get());
      camera.clear();
    }
    capturer.dispose();
  }

  /** The app is told that the switch failed, and may take its time with that, while the other camera films already */
  @Test
  public void nothingGoesOutRawIfAProcessorComesWhileTheCameraIsSwitched() throws Exception {
    Camera2Enumerator cameras = new Camera2Enumerator(CONTEXT);
    String[] names = cameras.getDeviceNames();
    CameraVideoCapturer capturer = capturer(cameras, names[0]);
    capturer.startCapture(640, 480, 30);
    says("films");
    AtomicInteger raw = new AtomicInteger(), hidden = new AtomicInteger();
    track.addSink(frame -> {
      // those of the web view have none
      if (((PageBuffer) frame.getBuffer()).hasPixels()) (frame.getBuffer().getWidth() == 64 ? hidden : raw).incrementAndGet();
    });
    CompletableFuture<Integer> whileTold = new CompletableFuture<>();
    capturer.switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
      @Override public void onCameraSwitchDone(boolean isFrontCamera) { whileTold.completeExceptionally(new AssertionError("It was switched before the processor came")); }
      @Override public void onCameraSwitchError(String errorDescription) {
        try {
          Thread.sleep(4000);
        } catch (InterruptedException e) {
          throw new AssertionError(e);
        }
        whileTold.complete(raw.get() + hidden.get());
      }
    }, names[1]);
    source.setVideoProcessor(new Passing() {
      @Override public void onFrameCaptured(VideoFrame frame) {
        VideoFrame black = new VideoFrame(JavaI420Buffer.black(64, 48), 0, frame.getTimestampNs());
        super.onFrameCaptured(black);
        black.release();
      }
    });
    int count = whileTold.get(PATIENCE_S, TimeUnit.SECONDS);
    assertEquals(0, raw.get());
    assertTrue("The camera didn't film while the app was told", count > 0);
    assertTrue(capturer.isCapturing());
    capturer.stopCapture();
    capturer.dispose();
  }

  /** Such as one that films without any connection, or hands on what it changed */
  @Test
  public void anObserverOfTheAppsOwnGetsTheFrames() throws Exception {
    for (CameraEnumerator cameras : new CameraEnumerator[] {new Camera2Enumerator(CONTEXT), new Camera1Enumerator(true), new Camera1Enumerator(false)}) {
      BlockingQueue<String> told = new LinkedBlockingQueue<>();
      AtomicInteger count = new AtomicInteger();
      CameraVideoCapturer capturer = cameras.createCapturer(cameras.getDeviceNames()[0], null);
      SurfaceTextureHelper helper = SurfaceTextureHelper.create("own", null);
      capturer.initialize(helper, CONTEXT, new CapturerObserver() {
        @Override public void onCapturerStarted(boolean success) { told.add("started " + success); }
        @Override public void onCapturerStopped() { told.add("stopped"); }
        @Override public void onFrameCaptured(VideoFrame frame) {
          VideoFrame.I420Buffer pixels = frame.getBuffer().toI420();
          if (count.incrementAndGet() == 10) told.add(pixels.getWidth() + "x" + pixels.getHeight());
          pixels.release();
        }
      });
      capturer.startCapture(640, 480, 30);
      for (String wanted : new String[] {"started true", "640x480"}) assertEquals(wanted, told.poll(PATIENCE_S, TimeUnit.SECONDS));
      capturer.stopCapture();
      assertEquals("stopped", told.poll(PATIENCE_S, TimeUnit.SECONDS));
      assertOpen();
      capturer.dispose();
      helper.dispose();
    }
  }

  /** Waits until Android says that these cameras are open, and no others */
  private void assertOpen(String... ids) throws Exception {
    List<String> wanted = Arrays.asList(ids);
    for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end && !new ArrayList<>(busy).equals(wanted); ) Thread.sleep(50);
    assertEquals(wanted, new ArrayList<>(busy));
  }

  /** Android's id for each of {@code cameras}, which has its own names for them, all in Android's order */
  private void opensThoseThatAreNamed(CameraEnumerator cameras) throws Exception {
    String[] names = cameras.getDeviceNames(), ids = manager.getCameraIdList();
    assertEquals(ids.length, names.length);
    assertTrue("With one camera, any name would do", names.length > 1);
    for (int i = 0; i < names.length; i++) {
      CameraVideoCapturer capturer = capturer(cameras, names[i]);
      capturer.startCapture(640, 480, 30);
      assertEquals(names[i], "films", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
      assertOpen(ids[i]);
      for (int k = 1; k <= names.length; k++) {
        int next = (i + k) % names.length;
        CompletableFuture<String> done = new CompletableFuture<>();
        capturer.switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
          @Override public void onCameraSwitchDone(boolean isFrontCamera) { done.complete("front " + isFrontCamera); }
          @Override public void onCameraSwitchError(String errorDescription) { done.complete(errorDescription); }
        }, names[next]);
        assertEquals("front " + cameras.isFrontFacing(names[next]), done.get(PATIENCE_S, TimeUnit.SECONDS));
        assertEquals("films", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
        assertOpen(ids[next]);
      }
      capturer.stopCapture();
      assertEquals("closed", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
      assertOpen();
    }
  }

  @Test
  public void theWebViewFindsTheCamerasOfTheNewerEnumerator() throws Exception {
    opensThoseThatAreNamed(new Camera2Enumerator(CONTEXT));
  }

  @Test
  public void theWebViewFindsTheCamerasOfTheOlderEnumerator() throws Exception {
    opensThoseThatAreNamed(new Camera1Enumerator());
  }

  /** How bright the camera {@code id} sees each of {@link #SIDE}² parts of its picture, as its sensor has it, so without any turning */
  @SuppressLint("MissingPermission")
  private double[] seenDirectly(String id) throws Exception {
    CompletableFuture<double[]> seen = new CompletableFuture<>();
    ImageReader reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2);
    int[] count = new int[1];
    reader.setOnImageAvailableListener(it -> {
      try (Image image = it.acquireNextImage()) {
        // the first ones can be too dark or too bright
        if (image != null && ++count[0] == 30) seen.complete(shrink(image.getPlanes()[0], image.getWidth(), image.getHeight()));
      }
    }, handler);
    CompletableFuture<CameraDevice> opened = new CompletableFuture<>();
    manager.openCamera(id, new CameraDevice.StateCallback() {
      @Override public void onOpened(CameraDevice it) { opened.complete(it); }
      @Override public void onDisconnected(CameraDevice it) { opened.completeExceptionally(new IllegalStateException("disconnected")); }
      @Override public void onError(CameraDevice it, int error) { opened.completeExceptionally(new IllegalStateException("error " + error)); }
    }, handler);
    try (CameraDevice device = opened.get(PATIENCE_S, TimeUnit.SECONDS)) {
      device.createCaptureSession(Collections.singletonList(reader.getSurface()), new CameraCaptureSession.StateCallback() {
        @Override
        public void onConfigured(CameraCaptureSession session) {
          try {
            CaptureRequest.Builder request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(reader.getSurface());
            session.setRepeatingRequest(request.build(), null, handler);
          } catch (Exception e) {
            seen.completeExceptionally(e);
          }
        }

        @Override public void onConfigureFailed(CameraCaptureSession session) { seen.completeExceptionally(new IllegalStateException("not configured")); }
      }, handler);
      return seen.get(PATIENCE_S, TimeUnit.SECONDS);
    } finally {
      reader.close();
    }
  }

  /** The mean of each of {@link #SIDE}² parts of {@code plane} */
  private static double[] shrink(Image.Plane plane, int width, int height) {
    double[] sum = new double[SIDE * SIDE];
    int[] count = new int[SIDE * SIDE];
    ByteBuffer data = plane.getBuffer();
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int to = y * SIDE / height * SIDE + x * SIDE / width;
        sum[to] += data.get(y * plane.getRowStride() + x * plane.getPixelStride()) & 255;
        count[to]++;
      }
    }
    for (int i = 0; i < sum.length; i++) sum[i] /= count[i];
    return sum;
  }

  /** {@code picture} after a quarter turn to the right */
  private static double[] turned(double[] picture) {
    double[] to = new double[picture.length];
    for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) to[x * SIDE + SIDE - 1 - y] = picture[y * SIDE + x];
    return to;
  }

  /** {@code picture} as in a mirror */
  private static double[] mirrored(double[] picture) {
    double[] to = new double[picture.length];
    for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) to[y * SIDE + SIDE - 1 - x] = picture[y * SIDE + x];
    return to;
  }

  /** How alike two pictures are, however bright each is: 1 is the same, and 0 has nothing to do with each other */
  private static double likeness(double[] a, double[] b) {
    double meanA = Arrays.stream(a).average().orElse(0), meanB = Arrays.stream(b).average().orElse(0), both = 0, squareA = 0, squareB = 0;
    for (int i = 0; i < a.length; i++) {
      both += (a[i] - meanA) * (b[i] - meanB);
      squareA += (a[i] - meanA) * (a[i] - meanA);
      squareB += (b[i] - meanB) * (b[i] - meanB);
    }
    return both / Math.sqrt(squareA * squareB);
  }

  /** What {@code connection} says of `ours` or `theirs`, the width and height before the pixels, or null while there's nothing */
  private static double[] look(PeerConnection connection, String which) throws Exception {
    CompletableFuture<RTCStatsReport> report = new CompletableFuture<>();
    connection.getStats(report::complete);
    Object it = report.get(PATIENCE_S, TimeUnit.SECONDS).getStatsMap().get("look").getMembers().get(which);
    return it == null ? null : Arrays.stream(((String) it).split(",")).mapToDouble(Double::parseDouble).toArray();
  }

  /**
   * Fails unless {@code which} picture shows {@code sensor}, what the camera sees, turned to the right by {@code degrees}, and that far better than any other turn, so that a
   * picture that looks alike in all of them fails too. The same with a mirror. In Android 10 and 15, the right turn had 0.62
   * to 1, as the picture changes a little all the time, a wrong one 0.17 at most, and one in a mirror always at least 0.15 less than the right one.
   */
  private static void assertTurned(String what, PeerConnection connection, String which, double[] sensor, int degrees) throws Exception {
    String said = "nothing";
    for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end; Thread.sleep(500)) {
      double[] seen = look(connection, which);
      if (seen == null) continue;
      double[] pixels = Arrays.copyOfRange(seen, 2, seen.length), turn = sensor;
      double right = 0, wrong = -1, wrongInMirror = -1;
      StringBuilder all = new StringBuilder((int) seen[0] + "x" + (int) seen[1]);
      for (int it = 0; it < 360; it += 90, turn = turned(turn)) {
        double plain = likeness(pixels, turn), mirror = likeness(pixels, mirrored(turn));
        all.append(String.format(" %d: %.2f (mirrored %.2f)", it, plain, mirror));
        if (it == degrees) right = plain; else wrong = Math.max(wrong, plain);
        wrongInMirror = Math.max(wrongInMirror, mirror);
      }
      said = all.toString();
      boolean hasShape = (seen[1] > seen[0]) == (degrees % 180 != 0);
      if (hasShape && right > 0.6 && right > wrong + 0.4 && right > wrongInMirror + 0.1) {
        Logging.w("EmulatorCameraTest", what + ", " + which + ", " + degrees + " wanted: " + said);
        return;
      }
    }
    throw new AssertionError(what + ", " + which + ": should be turned by " + degrees + ", and is " + said);
  }

  /** The app's own picture and what arrives at the other side, with the screen upright and turned to both sides */
  @Test
  public void picturesAreUprightHoweverTheDeviceIsHeld() throws Exception {
    picturesAreUpright(new Camera2Enumerator(CONTEXT));
  }

  @Test
  public void picturesOfTheNewerCapturerAreUprightWithAProcessor() throws Exception {
    source.setVideoProcessor(new Passing());
    picturesAreUpright(new Camera2Enumerator(CONTEXT));
  }

  @Test
  public void picturesOfTheOlderCapturerAreUprightWithAProcessor() throws Exception {
    source.setVideoProcessor(new Passing());
    picturesAreUpright(new Camera1Enumerator(true));
  }

  @Test
  public void picturesOfTheOlderCapturerWithoutTexturesAreUprightWithAProcessor() throws Exception {
    source.setVideoProcessor(new Passing());
    picturesAreUpright(new Camera1Enumerator(false));
  }

  /** The same for {@code cameras} */
  private void picturesAreUpright(CameraEnumerator cameras) throws Exception {
    factory.page().run(LOOKING);
    Side us = new Side(), them = new Side();
    us.other = them;
    them.other = us;
    us.connection.addTrack(track, Collections.singletonList("me"));
    boolean isNegotiated = false;
    List<String> wrong = new ArrayList<>();
    // both kinds have them in Android's order
    String[] ids = manager.getCameraIdList();
    for (int i = 0; i < ids.length; i++) {
      String name = cameras.getDeviceNames()[i];
      DEVICE.getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_0);
      double[] sensor = seenDirectly(ids[i]);
      assertOpen();
      int orientation = manager.getCameraCharacteristics(ids[i]).get(CameraCharacteristics.SENSOR_ORIENTATION);
      CameraVideoCapturer capturer = capturer(cameras, name);
      capturer.startCapture(640, 480, 30);
      assertEquals("films", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
      if (!isNegotiated) negotiate(us, them);
      isNegotiated = true;
      for (int turn : TURNS) {
        assertTrue(DEVICE.getUiAutomation().setRotation(turn / 90));
        // as Android's documentation has it for a camera's picture on a screen that's turned to the left by this
        int degrees = (cameras.isFrontFacing(name) ? orientation + turn : orientation - turn + 360) % 360;
        String what = (cameras.isFrontFacing(name) ? "front " : "back ") + name + " with a sensor at " + orientation + ", the screen at " + turn;
        for (String which : new String[] {"ours", "theirs"}) {
          try {
            assertTurned(what, us.connection, which, sensor, degrees);
          } catch (AssertionError e) {
            wrong.add(e.getMessage());
          }
        }
      }
      capturer.stopCapture();
      assertEquals("closed", camera.poll(PATIENCE_S, TimeUnit.SECONDS));
      assertOpen();
    }
    us.connection.dispose();
    them.connection.dispose();
    assertEquals(Collections.emptyList(), wrong);
  }

  /** One side, whose candidates go to the other at once, or once it can take them */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
    Side other;
    private List<IceCandidate> early = new ArrayList<>();

    synchronized void trickle() {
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
    assertNotNull(offer);
    wait(it -> offering.connection.setLocalDescription(it, offer));
    wait(it -> answering.connection.setRemoteDescription(it, offer));
    offering.trickle();
    SessionDescription answer = wait(it -> answering.connection.createAnswer(it, new MediaConstraints()));
    wait(it -> answering.connection.setLocalDescription(it, answer));
    wait(it -> offering.connection.setRemoteDescription(it, answer));
    answering.trickle();
  }
}
