package org.webrtc;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import androidx.annotation.Nullable;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;
import org.morethansolitaire.tinywebrtc.engine.TrackDrawing;

/**
 * Has the web view draw the pictures of a track for the app too, while that reads their pixels. The first {@link VideoFrame.Buffer#toI420} of a frame that the page only told of begins it,
 * and waits for the first picture. From then on the track's sinks get each picture that was drawn with its own pixels, on the factory's thread as before. Once nobody has read any for
 * {@link #IDLE_MS}, it ends. Only {@link PageBuffer#toI420} uses this, so an app that never calls that has no code for it.
 */
final class TrackPixels implements TrackDrawing.Target {
  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** How long the first picture may take, in ms */
  private static final int PATIENCE_MS = 2000;

  /** After how long without anybody reading pixels it ends, in ms */
  private static final int IDLE_MS = 5000;

  /** Those that are drawn now; guarded by itself */
  private static final Map<RtcTrack, TrackPixels> all = new IdentityHashMap<>();

  /** The main thread, where the web view draws, and where everything about {@link #drawing} and {@link #surface} happens */
  private final Handler main = new Handler(Looper.getMainLooper());

  /** See {@link #look()}; one object, so that it can be taken back */
  private final Runnable look = this::look;

  /** Whose pictures they are */
  private final RtcTrack track;

  /** Gives them as frames, on a thread of its own, or null if there's no OpenGL */
  @Nullable private final SurfaceTextureHelper helper = SurfaceTextureHelper.create("pixels", null);

  /** Has the web view draw */
  private final TrackDrawing drawing;

  /** Where to; only used on the main thread */
  @Nullable private Surface surface;

  /** How many wait for the first picture; guarded by this */
  private int waiting;

  /** What they wait for, or null; guarded by this */
  @Nullable private VideoFrame.I420Buffer first;

  /** Whether nobody waits any more until something is drawn, as it took too long once, such as in the background; guarded by this */
  private boolean isStuck;

  /** Whether the sinks get what's drawn, and nothing any more of what the page only counts */
  private volatile boolean isDrawing;

  /** Whether it ended */
  private volatile boolean isClosed;

  /** When somebody read pixels last, in ms since the device started */
  private volatile long lastRead = SystemClock.uptimeMillis();

  /** Has {@code track} drawn, whose pictures probably have this size */
  private TrackPixels(RtcTrack track, int width, int height) {
    this.track = track;
    Unavailable.ignore("toI420() of a track's frames",
        "the web view draws each picture a second time for that, which takes 0.5 to 0.8 of a processor core on a mid-range phone, until nobody has read any for " + IDLE_MS / 1000 + " seconds");
    drawing = new TrackDrawing(track.engine, this, width, height);
    if (helper == null) return;
    helper.startListening(this::onDrawn);
    track.addViewer(drawing);
    main.postDelayed(look, IDLE_MS);
  }

  /** What draws {@code track} now, or null if nobody reads its pixels */
  @Nullable
  static TrackPixels of(RtcTrack track) {
    synchronized (all) {
      return all.get(track);
    }
  }

  /** Whether the sinks of {@code track} get what's drawn */
  static boolean isDrawing(RtcTrack track) {
    TrackPixels it = of(track);
    return it != null && it.isDrawing;
  }

  /**
   * The next picture of {@code track}, in this size, for a frame that the page only told of. Null, as Google's library has it if that fails, if there's none within {@link #PATIENCE_MS}, or on
   * the main thread, where the web view would have to draw it meanwhile. Frames that come after that have pixels.
   */
  @Nullable
  static VideoFrame.I420Buffer read(RtcTrack track, int width, int height) {
    boolean isMain = Looper.myLooper() == Looper.getMainLooper();
    TrackPixels it;
    synchronized (all) {
      it = all.get(track);
      if (it == null) {
        if (track.isEnded()) return null;
        it = new TrackPixels(track, width, height);
        if (it.helper == null) return null;
        all.put(track, it);
        if (isMain) Logging.w(TAG, "toI420() on the main thread gives null for a track's first frames, as the web view needs that thread to draw them");
      }
      it.touch();
    }
    if (isMain) return null;
    VideoFrame.I420Buffer found = it.next();
    if (found == null || found.getWidth() == width && found.getHeight() == height) return found;
    // it was told of before the pictures had another size
    try {
      return (VideoFrame.I420Buffer) found.cropAndScale(0, 0, found.getWidth(), found.getHeight(), width, height);
    } finally {
      found.release();
    }
  }

  /** Somebody read pixels just now */
  void touch() {
    lastRead = SystemClock.uptimeMillis();
  }

  /** Waits for the next picture; null if there's none */
  @Nullable
  private synchronized VideoFrame.I420Buffer next() {
    if (isStuck) return null;
    waiting++;
    try {
      long end = SystemClock.uptimeMillis() + PATIENCE_MS;
      for (long left = PATIENCE_MS; first == null && !isClosed && left > 0; left = end - SystemClock.uptimeMillis()) wait(left);
      if (first == null) {
        isStuck = true;
        Logging.w(TAG, "The web view drew no picture of a track within " + PATIENCE_MS + " ms, so toI420() gives null");
        return null;
      }
      first.retain();
      return first;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } finally {
      if (--waiting == 0 && first != null) {
        first.release();
        first = null;
      }
    }
  }

  /** The web view drew {@code frame}; on the helper's thread, which never waits for the app, or a sink that waits for a picture would never get it */
  private void onDrawn(VideoFrame frame) {
    synchronized (this) {
      if (isClosed) return;
      isDrawing = true;
      isStuck = false;
      if (waiting > 0) {
        if (first == null) first = frame.getBuffer().toI420();
        notifyAll();
        return;
      }
    }
    frame.retain();
    if (!track.engine.thread.post(() -> hand(frame))) frame.release();
  }

  /** Hands {@code frame} to the sinks and lets go of it, after which the next one can be drawn; on the factory's thread */
  private void hand(VideoFrame frame) {
    try {
      List<RtcTrack.FrameListener> sinks = track.frameListeners();
      if (isClosed || sinks.isEmpty()) return;
      frame.getBuffer().retain();
      VideoFrame it = new VideoFrame(new PageBuffer(track, frame.getBuffer(), this), 0, frame.getTimestampNs());
      for (RtcTrack.FrameListener one : sinks) ((Sink) one).sink.onFrame(it);
      it.release();
    } finally {
      frame.release();
    }
  }

  /** Ends it if nobody has read any pixels for long enough, and looks again once that could be; on the main thread */
  private void look() {
    long left;
    synchronized (all) {
      left = lastRead + IDLE_MS - SystemClock.uptimeMillis();
      // whoever reads one from here on begins anew
      if (left <= 0) forget();
    }
    if (left <= 0) end(); else main.postDelayed(look, left);
  }

  /** Is none of {@link #all} any more, unless the next one took its place already; needs the lock of that */
  private void forget() {
    if (all.get(track) == this) all.remove(track);
  }

  /** The track is over */
  @Override
  public void onEnd() {
    synchronized (all) {
      forget();
    }
    end();
  }

  /** Ends it; whoever waits for a picture gets none. On the main thread. */
  private void end() {
    main.removeCallbacks(look);
    synchronized (this) {
      if (isClosed) return;
      isClosed = true;
      isDrawing = false;
      notifyAll();
    }
    track.removeViewer(drawing);
    drawing.close();
    if (surface != null) surface.release();
    helper.dispose();
  }

  @Override
  public Surface surface(int width, int height) {
    if (surface != null) surface.release();
    helper.setTextureSize(width, height);
    return surface = new Surface(helper.getSurfaceTexture());
  }

  @Override
  public void onRefused(String reason) {
    Logging.e(TAG, "The pictures of a track have no pixels: " + reason);
  }
}
