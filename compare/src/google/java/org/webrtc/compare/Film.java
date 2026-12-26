package org.webrtc.compare;

import android.content.Context;
import org.webrtc.CapturerObserver;
import org.webrtc.VideoFrame;

/** What {@link Peer} films, and what it sees, with Google's library: frames of its own, as nothing real may be filmed */
final class Film {
  /** Not for objects */
  private Film() {}

  /** Has {@code to} get green frames, until the process ends */
  static void start(Context context, CapturerObserver to) {
    Drawing.start(to);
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
