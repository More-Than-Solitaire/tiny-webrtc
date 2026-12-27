package org.webrtc;

import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/** Hands the frames of a track to a sink of the app's */
final class Sink implements RtcTrack.FrameListener {
  /** The track */
  private final RtcTrack track;

  /** Who gets them */
  final VideoSink sink;

  /** Has {@code sink} get the frames of {@code track}, once it's among its listeners */
  Sink(RtcTrack track, VideoSink sink) {
    this.track = track;
    this.sink = sink;
  }

  @Override
  public void onFrames(int count, int width, int height) {
    // each of these comes by itself with its pixels while somebody reads them, which can begin with one of those here
    for (int i = 0; i < count && !TrackPixels.isDrawing(track); i++) {
      VideoFrame frame = new VideoFrame(new PageBuffer(track, width, height), 0, System.nanoTime());
      sink.onFrame(frame);
      frame.release();
    }
  }

  /** The app has a {@code frame} of its own for {@code track}, whose sinks get it with its pixels, on the app's thread; a black one while it's turned off, as with Google's library */
  static void tell(RtcTrack track, VideoFrame frame) {
    List<RtcTrack.FrameListener> all = track.frameListeners();
    if (all.isEmpty()) return;
    VideoFrame.Buffer pixels = frame.getBuffer();
    if (track.isEnabled()) pixels.retain(); else pixels = JavaI420Buffer.black(pixels.getWidth(), pixels.getHeight());
    VideoFrame it = new VideoFrame(new PageBuffer(track, pixels), frame.getRotation(), frame.getTimestampNs());
    for (RtcTrack.FrameListener one : all) ((Sink) one).sink.onFrame(it);
    it.release();
  }
}
