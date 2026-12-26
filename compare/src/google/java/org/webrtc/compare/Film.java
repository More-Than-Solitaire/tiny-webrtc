package org.webrtc.compare;

import android.content.Context;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import org.webrtc.CapturerObserver;
import org.webrtc.JavaI420Buffer;
import org.webrtc.VideoFrame;

/** What {@link Peer} films, and what it sees, with Google's library: frames of its own, as nothing real may be filmed */
final class Film {
  /** Not for objects */
  private Film() {}

  /** Starts to film for {@code to}, in green, until the process ends */
  static void start(Context context, CapturerObserver to) {
    Thread thread = new Thread(() -> {
      to.onCapturerStarted(true);
      while (true) {
        JavaI420Buffer buffer = JavaI420Buffer.allocate(640, 480);
        fill(buffer.getDataY(), 145);
        fill(buffer.getDataU(), 54);
        fill(buffer.getDataV(), 34);
        VideoFrame frame = new VideoFrame(buffer, 0, SystemClock.elapsedRealtimeNanos());
        to.onFrameCaptured(frame);
        frame.release();
        SystemClock.sleep(50);
      }
    });
    thread.setDaemon(true);
    thread.start();
  }

  /** Makes all of {@code plane} the same */
  private static void fill(ByteBuffer plane, int value) {
    while (plane.hasRemaining()) plane.put((byte) value);
    plane.rewind();
  }

  /** What color {@code frame} has in its middle */
  static String color(VideoFrame frame) {
    VideoFrame.I420Buffer it = frame.getBuffer().toI420();
    int x = it.getWidth() / 2, y = it.getHeight() / 2;
    int light = it.getDataY().get(y * it.getStrideY() + x) & 255;
    int blue = it.getDataU().get(y / 2 * it.getStrideU() + x / 2) & 255, red = it.getDataV().get(y / 2 * it.getStrideV() + x / 2) & 255;
    it.release();
    if (red > 180) return "red";
    if (red < 100 && blue < 100) return "green";
    return light < 40 ? "black" : light + "-" + blue + "-" + red;
  }
}
