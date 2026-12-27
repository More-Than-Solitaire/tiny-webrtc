package org.webrtc;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.util.Base64;
import androidx.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.morethansolitaire.tinywebrtc.engine.OwnPicture;

/** A frame of the app's own on its way to the page, which can read a JPEG */
final class Jpeg implements OwnPicture {
  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** How good the pictures are, up to 100; writing is clear with this */
  private static final int QUALITY = 85;

  /** The frame, which this keeps until {@link #release} */
  private final VideoFrame frame;

  /** {@code frame} as one, which is kept for it */
  Jpeg(VideoFrame frame) {
    this.frame = frame;
    frame.retain();
  }

  @Override
  public int getRotation() {
    return frame.getRotation();
  }

  @Override
  public void release() {
    frame.release();
  }

  @Nullable
  @Override
  public String jpeg() {
    try {
      return encode();
    } catch (RuntimeException e) {
      Logging.e(TAG, "A frame couldn't be sent", e);
      return null;
    }
  }

  /** The frame as a JPEG in Base64, or null if it's too small to be one, or one of another track that has no pixels now */
  @Nullable
  private String encode() {
    VideoFrame.I420Buffer it = frame.getBuffer().toI420();
    if (it == null) {
      // the next one may have some, so an app needn't do anything
      Unavailable.ignore("Frames of a track sent on in another", "some had no pixels and were left out, as the web view had drawn none yet, or draws none in the background");
      return null;
    }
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
