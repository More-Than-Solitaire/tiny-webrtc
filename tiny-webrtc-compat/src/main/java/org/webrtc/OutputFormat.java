package org.webrtc;

import androidx.annotation.Nullable;

/** What an app wants of its own frames with {@link VideoSource#adaptOutputFormat}: their shape, size and number, which Google's library has native code for */
final class OutputFormat {
  /** The shape of frames that lie and of those that are upright, or null to leave them as they are; guarded by this, as all below */
  @Nullable private VideoSource.AspectRatio landscape, portrait;

  /** How many pixels each may have, or null for any number */
  @Nullable private Integer landscapePixels, portraitPixels;

  /** How many frames a second there may be, or null for any number */
  @Nullable private Integer rate;

  /** When the next frame may come, by its own time in ns */
  private long nextNs = Long.MIN_VALUE;

  /** Takes what the app wants */
  synchronized void set(VideoSource.AspectRatio landscape, @Nullable Integer landscapePixels, VideoSource.AspectRatio portrait, @Nullable Integer portraitPixels,
      @Nullable Integer rate) {
    this.landscape = landscape;
    this.landscapePixels = landscapePixels;
    this.portrait = portrait;
    this.portraitPixels = portraitPixels;
    this.rate = rate;
    nextNs = Long.MIN_VALUE;
  }

  /** Which part of {@code frame} is sent, how large, and whether it is at all */
  synchronized VideoProcessor.FrameAdaptationParameters adapt(VideoFrame frame) {
    int width = frame.getRotatedWidth(), height = frame.getRotatedHeight();
    boolean lies = width > height;
    VideoSource.AspectRatio shape = lies ? landscape : portrait;
    Integer pixels = lies ? landscapePixels : portraitPixels;
    int cropWidth = width, cropHeight = height;
    if (shape != null && shape.width > 0 && shape.height > 0) {
      cropWidth = Math.min(width, (int) ((long) height * shape.width / shape.height));
      cropHeight = Math.min(height, (int) ((long) width * shape.height / shape.width));
    }
    double scale = pixels == null ? 1 : Math.min(1, Math.sqrt(pixels / ((double) cropWidth * cropHeight)));
    int scaleWidth = scale == 1 ? cropWidth : even(cropWidth * scale), scaleHeight = scale == 1 ? cropHeight : even(cropHeight * scale);
    boolean isTurned = frame.getRotation() % 180 != 0;
    if (isTurned) {
      int other = cropWidth;
      cropWidth = cropHeight;
      cropHeight = other;
      other = scaleWidth;
      scaleWidth = scaleHeight;
      scaleHeight = other;
    }
    // from the middle, and at an even place, as two pixels share a color
    int x = (frame.getBuffer().getWidth() - cropWidth) / 2 & ~1, y = (frame.getBuffer().getHeight() - cropHeight) / 2 & ~1;
    return new VideoProcessor.FrameAdaptationParameters(x, y, cropWidth, cropHeight, scaleWidth, scaleHeight, frame.getTimestampNs(), !isDue(frame.getTimestampNs()));
  }

  /** {@code size} as an even number that isn't 0 */
  private static int even(double size) {
    return Math.max(2, (int) Math.round(size) & ~1);
  }

  /** Whether a frame of {@code nowNs} isn't one too many */
  private boolean isDue(long nowNs) {
    if (rate == null) return true;
    if (rate <= 0) return false;
    long pause = 1_000_000_000L / rate;
    // a little early is in time, as cameras and screens aren't regular; and after a gap, the frames missed don't all come at once
    if (nextNs != Long.MIN_VALUE && nowNs < nextNs - pause / 4 && nowNs > nextNs - 2 * pause) return false;
    nextNs = nextNs == Long.MIN_VALUE || Math.abs(nowNs - nextNs) > pause ? nowNs + pause : nextNs + pause;
    return true;
  }
}
