package org.webrtc.compare;

import android.os.SystemClock;
import java.nio.ByteBuffer;
import org.webrtc.CapturerObserver;
import org.webrtc.JavaI420Buffer;
import org.webrtc.VideoFrame;

/** Frames that the app makes itself, with the same code for both libraries */
final class Drawing {
  /** Not for objects */
  private Drawing() {}

  /** Gives {@code to} green frames until the process ends */
  static void start(CapturerObserver to) {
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
  }
}
