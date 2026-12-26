package org.webrtc;

import java.nio.ByteBuffer;

/** Copies and scales the parts of a picture: how bright it is, and its two colors. Google's library has native code for that. */
final class Planes {
  /** Not for objects */
  private Planes() {}

  /**
   * Puts a part of {@code from}, which starts at {@code x} and {@code y} and is {@code width} by {@code height} large, into {@code to} with the size {@code toWidth} by
   * {@code toHeight}. {@code step} is how many bytes are from one value to the next, as two colors can be in one plane.
   */
  static void scale(ByteBuffer from, int stride, int step, int x, int y, int width, int height, ByteBuffer to, int toStride, int toWidth, int toHeight) {
    byte[] row = new byte[(width - 1) * step + 1], out = new byte[toWidth];
    int[] sums = new int[toWidth];
    for (int line = 0; line < toHeight; line++) {
      java.util.Arrays.fill(sums, 0);
      // The mean of all that go into one, each as much as it's in there, as leaving some out makes writing on a screen hard to read. Lengths are in parts of a value, of which
      // it has toHeight here, and a line of the result has height; the same across with the widths.
      for (int source = (int) ((long) line * height / toHeight); source * (long) toHeight < (line + 1L) * height; source++) {
        int share = (int) (Math.min((source + 1L) * toHeight, (line + 1L) * height) - Math.max((long) source * toHeight, (long) line * height));
        from.position((y + source) * stride + x * step);
        from.get(row);
        for (int i = 0, k = 0, left = toWidth; i < toWidth; i++) {
          int sum = 0;
          for (int missing = width; missing > 0; ) {
            int part = Math.min(missing, left);
            sum += (row[k * step] & 255) * part;
            missing -= part;
            left -= part;
            if (left == 0) {
              k++;
              left = toWidth;
            }
          }
          // with some bits more, so that nothing gets darker by rounding twice
          sums[i] += (int) (((long) sum << 4) / width) * share;
        }
      }
      for (int i = 0; i < toWidth; i++) out[i] = (byte) ((sums[i] / height + 8) >> 4);
      to.position(line * toStride);
      to.put(out);
    }
  }

  /** {@link VideoFrame.I420Buffer#cropAndScale} of the planes of a picture, whose colors are {@code step} bytes apart, into a new buffer */
  static JavaI420Buffer scale(ByteBuffer y, int strideY, ByteBuffer u, int strideU, ByteBuffer v, int strideV, int step, int cropX, int cropY, int cropWidth, int cropHeight,
      int scaleWidth, int scaleHeight) {
    JavaI420Buffer to = JavaI420Buffer.allocate(scaleWidth, scaleHeight);
    int width = (cropWidth + 1) / 2, height = (cropHeight + 1) / 2, toWidth = (scaleWidth + 1) / 2, toHeight = (scaleHeight + 1) / 2;
    scale(y, strideY, 1, cropX, cropY, cropWidth, cropHeight, to.getDataY(), to.getStrideY(), scaleWidth, scaleHeight);
    scale(u, strideU, step, cropX / 2, cropY / 2, width, height, to.getDataU(), to.getStrideU(), toWidth, toHeight);
    scale(v, strideV, step, cropX / 2, cropY / 2, width, height, to.getDataV(), to.getStrideV(), toWidth, toHeight);
    return to;
  }
}
