package org.webrtc;

import androidx.annotation.Nullable;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/**
 * What a frame of a track has: whose frame it is, and its size. The web view has the pixels, the right way up, and gives them once somebody asks; see {@link TrackPixels}. Only the app's own
 * frames have them from the start. A {@link SurfaceViewRenderer} that gets one shows the track.
 */
final class PageBuffer implements VideoFrame.Buffer {
  /** The track that the frame is of */
  final RtcTrack track;

  /** The pixels, or null while they're only in the web view; this gives them back. Written once, with the lock of this. */
  @Nullable private volatile VideoFrame.Buffer pixels;

  /** What drew them, which wants to hear that somebody reads them, or null */
  @Nullable private final TrackPixels from;

  /** What this is a part of, which this gives back, or null if it's a whole frame */
  @Nullable private final PageBuffer whole;

  /** Which part: where it is, how large, and how large it's to be */
  @Nullable private final int[] part;

  /** See {@link #getWidth} */
  private final int width;

  /** See {@link #getHeight} */
  private final int height;

  /** Counts who has it, so that one too many is noticed, as with Google's library */
  private final RefCountDelegate count = new RefCountDelegate(this::letGo);

  /** A frame of {@code track} with this size, whose pixels are only in the web view */
  PageBuffer(RtcTrack track, int width, int height) {
    this(track, null, null, null, null, width, height);
  }

  /** A frame of {@code track} that the app made of {@code pixels}, which are released with this */
  PageBuffer(RtcTrack track, VideoFrame.Buffer pixels) {
    this(track, pixels, null);
  }

  /** The same with what the web view drew, which {@code from} gave */
  PageBuffer(RtcTrack track, VideoFrame.Buffer pixels, @Nullable TrackPixels from) {
    this(track, pixels, from, null, null, pixels.getWidth(), pixels.getHeight());
  }

  /** One with all of that */
  private PageBuffer(RtcTrack track, @Nullable VideoFrame.Buffer pixels, @Nullable TrackPixels from, @Nullable PageBuffer whole, @Nullable int[] part, int width, int height) {
    this.track = track;
    this.pixels = pixels;
    this.from = from;
    this.whole = whole;
    this.part = part;
    this.width = width;
    this.height = height;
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

  /**
   * The pixels, or null if there are none. The first call for a track waits for the web view to draw its next picture, 2 seconds at most, and gives null on the main thread. That costs
   * 0.5 to 0.8 of a processor core as long as somebody reads them.
   */
  @Nullable
  @Override
  public VideoFrame.I420Buffer toI420() {
    if (from != null) from.touch();
    VideoFrame.Buffer it = pixels;
    if (it != null) return it.toI420();
    synchronized (this) {
      if (pixels == null) pixels = whole == null ? TrackPixels.read(track, width, height) : cut(whole.toI420());
      return pixels == null ? null : pixels.toI420();
    }
  }

  /** Whether {@code it} has pixels, for which this waits if it's a frame of a track that has none yet; see {@link #toI420} */
  static boolean isReadable(VideoFrame.Buffer it) {
    if (!(it instanceof PageBuffer) || ((PageBuffer) it).hasPixels()) return true;
    VideoFrame.I420Buffer all = it.toI420();
    if (all == null) return false;
    all.release();
    return true;
  }

  /** The {@link #part} of {@code all}, which it lets go of; null if that's null */
  @Nullable
  private VideoFrame.Buffer cut(@Nullable VideoFrame.I420Buffer all) {
    if (all == null) return null;
    try {
      return all.cropAndScale(part[0], part[1], part[2], part[3], width, height);
    } finally {
      all.release();
    }
  }

  @Override
  public void retain() {
    count.retain();
  }

  @Override
  public void release() {
    count.release();
  }

  /** Nobody has it any more */
  private void letGo() {
    if (pixels != null) pixels.release();
    if (whole != null) whole.release();
  }

  @Override
  public VideoFrame.Buffer cropAndScale(int cropX, int cropY, int cropWidth, int cropHeight, int scaleWidth, int scaleHeight) {
    VideoFrame.Buffer it = pixels;
    if (it != null) return new PageBuffer(track, it.cropAndScale(cropX, cropY, cropWidth, cropHeight, scaleWidth, scaleHeight), from);
    // only once somebody reads it
    retain();
    return new PageBuffer(track, null, null, this, new int[] {cropX, cropY, cropWidth, cropHeight}, scaleWidth, scaleHeight);
  }
}
