package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * What an {@link EglRenderer} does later than the app asked for it, when its surface can't be drawn on any more. In Google's class, that ends the app. The render window, which a
 * {@link RenderSynchronizer} opens and closes with the display, is opened and closed by the tests.
 */
public class EglRendererLateTest {
  private final AtomicReference<Throwable> problem = new AtomicReference<>();
  private final EglThread thread = EglThread.create(null, null, EglBase.CONFIG_RGBA);
  private final EglRenderer renderer = new EglRenderer("late ");
  private Thread.UncaughtExceptionHandler before;
  private SurfaceTexture surface;

  @Before
  public void setUp() {
    before = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((thread, e) -> problem.set(e));
    renderer.init(thread, new GlRectDrawer(), false);
    surface = new SurfaceTexture(GlUtil.generateTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES));
    surface.setDefaultBufferSize(4, 4);
    renderer.createEglSurface(surface);
  }

  @After
  public void tearDown() {
    if (problem.get() == null) renderer.release();
    surface.release();
    Thread.setDefaultUncaughtExceptionHandler(before);
  }

  /** Runs this on the renderer's thread, after all that waits there; false if that thread ended */
  private boolean onThread(Runnable what) throws InterruptedException {
    CountDownLatch done = new CountDownLatch(1);
    thread.getHandler().post(() -> {
      what.run();
      done.countDown();
    });
    for (int i = 0; i < 100 && problem.get() == null; i++) if (done.await(100, TimeUnit.MILLISECONDS)) return true;
    return false;
  }

  /** Has the renderer draw a frame, which is only shown once the window opens */
  private void drawForLater() throws InterruptedException {
    thread.onRenderWindowClose();
    VideoFrame frame = new VideoFrame(JavaI420Buffer.black(4, 4), 0, 0);
    renderer.onFrame(frame);
    frame.release();
    assertTrue(onThread(() -> {}));
  }

  /** Makes the renderer's context current here, so that its own thread can't, runs this and gives it back */
  private void whileItCanNotDraw(Runnable what) throws InterruptedException {
    EglBase other = thread.createEglBaseWithSharedConnection();
    other.createDummyPbufferSurface();
    assertTrue(onThread(other::detachCurrent));
    other.makeCurrent();
    what.run();
    onThread(() -> {});
    other.detachCurrent();
    other.releaseSurface();
    assertEquals(null, problem.get());
  }

  /** Fails unless a frame is still drawn and shown */
  private void drawsAgain() throws InterruptedException {
    CountDownLatch shown = new CountDownLatch(1);
    renderer.addRenderListener(time -> shown.countDown());
    VideoFrame frame = new VideoFrame(JavaI420Buffer.black(4, 4), 0, 0);
    renderer.onFrame(frame);
    frame.release();
    assertTrue(shown.await(10, TimeUnit.SECONDS));
    assertEquals(null, problem.get());
  }

  @Test
  public void aFrameThatCanNotBeShownAnyMoreIsLeftOut() throws Exception {
    drawForLater();
    whileItCanNotDraw(thread::onRenderWindowOpen);
    drawsAgain();
  }

  /** As Google's own test does at its end */
  @Test
  public void aSurfaceThatIsGoneBeforeTheFrameIsShownIsNoError() throws Exception {
    drawForLater();
    surface.release();
    thread.onRenderWindowOpen();
    onThread(() -> {});
    assertEquals(null, problem.get());
  }

  @Test
  public void anImageThatCanNotBeClearedStays() throws Exception {
    assertTrue(onThread(() -> {}));
    whileItCanNotDraw(renderer::clearImage);
    drawsAgain();
  }
}
