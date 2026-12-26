package org.webrtc.compare;

import android.content.Context;
import org.webrtc.Camera2Enumerator;
import org.webrtc.CapturerObserver;
import org.webrtc.VideoCapturer;
import org.webrtc.VideoFrame;

/** What {@link Peer} films, and what it sees, with tiny-webrtc-compat: a camera, which the tests have made up in the page */
final class Film {
  /** Not for objects */
  private Film() {}

  /** Starts to film for {@code to} */
  static void start(Context context, CapturerObserver to) {
    Camera2Enumerator all = new Camera2Enumerator(context);
    VideoCapturer camera = all.createCapturer(all.getDeviceNames()[0], null);
    camera.initialize(null, context, to);
    camera.startCapture(640, 480, 20);
  }

  /** What color {@code frame} has, which only the page could tell */
  static String color(VideoFrame frame) {
    return "something";
  }
}
