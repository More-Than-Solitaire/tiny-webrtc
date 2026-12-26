package org.webrtc;

/**
 * What a frame of this library has instead of pixels, which stay in the web view: whose frame it is, and its size, the right way up. A {@link SurfaceViewRenderer} that
 * gets one shows the track.
 */
final class PageBuffer implements VideoFrame.Buffer {
  /** The track that the frame is of */
  final TrackState track;

  /** See {@link #getWidth} */
  private final int width;

  /** See {@link #getHeight} */
  private final int height;

  /** Counts who has it, so that one too many is noticed, as with Google's library */
  private final RefCountDelegate count = new RefCountDelegate(null);

  /** A frame of {@code track} with this size */
  PageBuffer(TrackState track, int width, int height) {
    this.track = track;
    this.width = width;
    this.height = height;
  }

  @Override
  public int getWidth() {
    return width;
  }

  @Override
  public int getHeight() {
    return height;
  }

  /** Throws an {@link UnsupportedOperationException} that says what to do instead */
  @Override
  public VideoFrame.I420Buffer toI420() {
    throw new UnsupportedOperationException("A video frame of tiny-webrtc-compat has no pixels, as they stay in the web view. To show a track, give it a SurfaceViewRenderer with "
        + "addSink, or hand its frames on to one, which works without pixels. To record, filter or save pictures, use Google's library instead.");
  }

  @Override
  public void retain() {
    count.retain();
  }

  @Override
  public void release() {
    count.release();
  }

  @Override
  public VideoFrame.Buffer cropAndScale(int cropX, int cropY, int cropWidth, int cropHeight, int scaleWidth, int scaleHeight) {
    return new PageBuffer(track, scaleWidth, scaleHeight);
  }
}
