package org.webrtc;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.Handler;
import android.util.Base64;
import androidx.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * Has the page draw the frames that an app gives a {@link VideoSource}, such as those of the screen, so that its tracks have them. One at a time, and the page says when there's room
 * for the next. Of those that come meanwhile only the last one is kept: the others would be late, but a screen that stands still has no other than the last.
 */
final class Drawing {
  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** How good the pictures are on their way to the page, up to 100; writing is clear with this */
  private static final int QUALITY = 85;

  /** Where the pictures are for */
  private final Pictures.Source source;

  /** Where they're turned into something the page can read */
  private final Handler painter;

  /** Whether there may be frames: not after a capturer stopped, as one that's late would show the screen again; guarded by this */
  private boolean isOn = true;

  /** The frame that's next, or null; guarded by this */
  @Nullable private VideoFrame next;

  /** Whether one is on its way; guarded by this */
  private boolean isBusy;

  /** How often it was stopped; guarded by this */
  private int turn;

  /** The page that has a picture of it, or null for none; guarded by this */
  @Nullable private HiddenPage at;

  /** The page that still has to say that there's room for the next, or null; guarded by this */
  @Nullable private HiddenPage asked;

  /** Draws for {@code source}, on the thread of {@code painter} */
  Drawing(Pictures.Source source, Handler painter) {
    this.source = source;
    this.painter = painter;
  }

  /** There will be frames */
  synchronized void start() {
    isOn = true;
  }

  /** Has the page show nothing of it any more, whatever is on its way, until {@link #start} */
  synchronized void stop() {
    isOn = false;
    turn++;
    if (next != null) next.release();
    next = null;
    if (at != null) at.run("stopDrawing(" + source.number + ")");
    at = null;
  }

  /** Whether the page has a picture of it */
  synchronized boolean isDrawing() {
    return isOn && (isBusy || at != null);
  }

  /** Draws {@code frame}, or a later one */
  void draw(VideoFrame frame) {
    synchronized (this) {
      if (!isOn) return;
      frame.retain();
      if (next != null) next.release();
      next = frame;
      if (isBusy) return;
      isBusy = true;
    }
    painter.post(this::drawNext);
  }

  /** The page has drawn one, or it's gone and never will */
  void drawn() {
    painter.post(this::drawNext);
  }

  /** {@code page} is gone; the next frame is for another one */
  void gone(HiddenPage page) {
    synchronized (this) {
      if (at == page) at = null;
      if (asked != page) return;
    }
    drawn();
  }

  /** Hands the next frame to the page, on the painter's thread */
  private void drawNext() {
    VideoFrame frame;
    int now;
    synchronized (this) {
      asked = null;
      frame = next;
      next = null;
      now = turn;
      isBusy = frame != null;
      if (frame == null) return;
    }
    String picture = null;
    try {
      picture = encode(frame);
    } catch (RuntimeException e) {
      Logging.e(TAG, "A frame couldn't be sent", e);
    } finally {
      frame.release();
    }
    HiddenPage page = picture == null ? null : source.open();
    synchronized (this) {
      if (page != null && now == turn) {
        at = asked = page;
        page.run("drawFrame(" + source.number + ", " + frame.getRotation() + ", '" + picture + "')");
        return;
      }
    }
    drawn();
  }

  /** {@code frame} as a JPEG in Base64, or null if it's too small to be one */
  @Nullable
  private static String encode(VideoFrame frame) {
    VideoFrame.I420Buffer it = frame.getBuffer().toI420();
    if (it == null) throw new IllegalStateException("The frame has no pixels");
    try {
      // two pixels share a color, in both directions
      int width = it.getWidth() & ~1, height = it.getHeight() & ~1;
      if (width == 0 || height == 0) return null;
      byte[] all = new byte[width * height * 3 / 2], line = new byte[width], other = new byte[width / 2];
      ByteBuffer y = it.getDataY(), u = it.getDataU(), v = it.getDataV();
      for (int row = 0, to = 0; row < height; row++) {
        y.position(row * it.getStrideY());
        y.get(line);
        for (byte one : line) all[to++] = LIGHT[one & 255];
      }
      for (int row = 0, to = width * height; row < height / 2; row++, to += width) {
        v.position(row * it.getStrideV());
        v.get(other);
        for (int i = 0; i < other.length; i++) all[to + 2 * i] = COLOR[other[i] & 255];
        u.position(row * it.getStrideU());
        u.get(other);
        for (int i = 0; i < other.length; i++) all[to + 2 * i + 1] = COLOR[other[i] & 255];
      }
      ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
      if (!new YuvImage(all, ImageFormat.NV21, width, height, null).compressToJpeg(new Rect(0, 0, width, height), QUALITY, jpeg)) {
        throw new IllegalStateException("Android made no JPEG of " + width + " by " + height);
      }
      return Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);
    } finally {
      it.release();
    }
  }

  /** What each value of a frame is in a JPEG: frames have black at 16 and white at 235, and it has them at 0 and 255 */
  private static final byte[] LIGHT = spread(16, 219, 0), COLOR = spread(128, 224, 128);

  /** Each value with its distance from {@code middle} stretched from {@code range} to 255 values, around {@code to} */
  private static byte[] spread(int middle, int range, int to) {
    byte[] all = new byte[256];
    for (int i = 0; i < 256; i++) all[i] = (byte) Math.max(0, Math.min(255, Math.round((i - middle) * 255f / range + to)));
    return all;
  }
}
