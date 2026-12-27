package org.webrtc;

import androidx.annotation.Nullable;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/**
 * What a frame of a track has: whose frame it is, and its size. Only the app's own frames have pixels too, as all others stay in the web view, the right way up. A
 * {@link SurfaceViewRenderer} that gets one shows the track.
 */
final class PageBuffer implements VideoFrame.Buffer {
  /** The track that the frame is of */
  final RtcTrack track;

  /** The pixels, or null if they stay in the web view; this gives them back */
  @Nullable private final VideoFrame.Buffer pixels;

  /** See {@link #getWidth} */
  private final int width;

  /** See {@link #getHeight} */
  private final int height;

  /** Counts who has it, so that one too many is noticed, as with Google's library */
  private final RefCountDelegate count;

  /** A frame of {@code track} with this size, whose pixels stay in the web view */
  PageBuffer(RtcTrack track, int width, int height) {
    this.track = track;
    this.width = width;
    this.height = height;
    pixels = null;
    count = new RefCountDelegate(null);
  }

  /** A frame of {@code track} that the app made of {@code pixels}, which are released with this */
  PageBuffer(RtcTrack track, VideoFrame.Buffer pixels) {
    this.track = track;
    this.pixels = pixels;
    width = pixels.getWidth();
    height = pixels.getHeight();
    count = new RefCountDelegate(pixels::release);
  }

  /** Whether the pixels are here, as those of the app's own frames are */
  boolean hasPixels() {
    return pixels != null;
  }

  @Override
  public int getWidth() {
    return width;
  }

  @Override
  public int getHeight() {
    return height;
  }

  /** Throws an {@link UnsupportedOperationException} that says what to do instead, unless it's a frame of the app's own */
  @Override
  public VideoFrame.I420Buffer toI420() {
    if (pixels != null) return pixels.toI420();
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
    if (pixels == null) return new PageBuffer(track, scaleWidth, scaleHeight);
    return new PageBuffer(track, pixels.cropAndScale(cropX, cropY, cropWidth, cropHeight, scaleWidth, scaleHeight));
  }
}
