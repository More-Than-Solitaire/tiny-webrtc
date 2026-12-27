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
    // as Google's library does it: up to half the size, what's between the nearest values, and below that the mean of all, so that none is left out
    if (width <= 2 * toWidth && height <= 2 * toHeight) {
      interpolate(from, stride, step, x, y, width, height, to, toStride, toWidth, toHeight);
      return;
    }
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

  /** {@link #scale} with what's between the nearest four values */
  private static void interpolate(ByteBuffer from, int stride, int step, int x, int y, int width, int height, ByteBuffer to, int toStride, int toWidth, int toHeight) {
    byte[] above = new byte[(width - 1) * step + 1], below = new byte[above.length], out = new byte[toWidth];
    // where each value is in the row, in parts of 256
    int[] places = new int[toWidth];
    for (int i = 0; i < toWidth; i++) places[i] = place(i, width, toWidth);
    for (int line = 0; line < toHeight; line++) {
      int at = place(line, height, toHeight), first = at >> 8, share = at & 255;
      from.position((y + first) * stride + x * step);
      from.get(above);
      from.position((y + Math.min(first + 1, height - 1)) * stride + x * step);
      from.get(below);
      for (int i = 0; i < toWidth; i++) {
        int left = (places[i] >> 8) * step, right = Math.min((places[i] >> 8) + 1, width - 1) * step, part = places[i] & 255;
        int high = (above[left] & 255) * (256 - part) + (above[right] & 255) * part, low = (below[left] & 255) * (256 - part) + (below[right] & 255) * part;
        out[i] = (byte) ((high * (256 - share) + low * share + 32768) >> 16);
      }
      to.position(line * toStride);
      to.put(out);
    }
  }

  /** Where the middle of the value {@code i} of {@code to} is among {@code from} values, in parts of 256 */
  private static int place(int i, int from, int to) {
    return (int) Math.max(0, Math.min((from - 1) * 256L, (2L * i + 1) * from * 128 / to - 128));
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

  /** All of {@code it} from its start, wherever it was read to, as native code has it */
  private static ByteBuffer whole(ByteBuffer it) {
    ByteBuffer all = it.duplicate();
    all.clear();
    return all;
  }

  /** Copies a part of {@code width} by {@code height} from the start */
  static void copyPlane(ByteBuffer from, int stride, ByteBuffer to, int toStride, int width, int height) {
    ByteBuffer source = whole(from), target = whole(to);
    byte[] row = new byte[width];
    for (int y = 0; y < height; y++) {
      source.position(y * stride);
      source.get(row);
      target.position(y * toStride);
      target.put(row);
    }
  }

  /** The same with a picture's three parts */
  static void i420Copy(ByteBuffer y, int strideY, ByteBuffer u, int strideU, ByteBuffer v, int strideV, ByteBuffer toY, int toStrideY, ByteBuffer toU, int toStrideU,
      ByteBuffer toV, int toStrideV, int width, int height) {
    int half = (width + 1) / 2, rows = (height + 1) / 2;
    copyPlane(y, strideY, toY, toStrideY, width, height);
    copyPlane(u, strideU, toU, toStrideU, half, rows);
    copyPlane(v, strideV, toV, toStrideV, half, rows);
  }

  /** The same with both colors in one part, by turns */
  static void i420ToNV12(ByteBuffer y, int strideY, ByteBuffer u, int strideU, ByteBuffer v, int strideV, ByteBuffer toY, int toStrideY, ByteBuffer toUV, int toStrideUV,
      int width, int height) {
    copyPlane(y, strideY, toY, toStrideY, width, height);
    int half = (width + 1) / 2;
    ByteBuffer sourceU = whole(u), sourceV = whole(v), target = whole(toUV);
    byte[] rowU = new byte[half], rowV = new byte[half], both = new byte[2 * half];
    for (int line = 0; line < (height + 1) / 2; line++) {
      sourceU.position(line * strideU);
      sourceU.get(rowU);
      sourceV.position(line * strideV);
      sourceV.get(rowV);
      for (int i = 0; i < half; i++) {
        both[2 * i] = rowU[i];
        both[2 * i + 1] = rowV[i];
      }
      target.position(line * toStrideUV);
      target.put(both);
    }
  }

  /** Turns a picture of {@code width} by {@code height} to the right by {@code degrees}, which are 0, 90, 180 or 270 */
  static void i420Rotate(ByteBuffer y, int strideY, ByteBuffer u, int strideU, ByteBuffer v, int strideV, ByteBuffer toY, int toStrideY, ByteBuffer toU, int toStrideU,
      ByteBuffer toV, int toStrideV, int width, int height, int degrees) {
    int half = (width + 1) / 2, rows = (height + 1) / 2;
    rotate(y, strideY, toY, toStrideY, width, height, degrees);
    rotate(u, strideU, toU, toStrideU, half, rows, degrees);
    rotate(v, strideV, toV, toStrideV, half, rows, degrees);
  }

  /** The same with one part of it */
  private static void rotate(ByteBuffer from, int stride, ByteBuffer to, int toStride, int width, int height, int degrees) {
    if (degrees == 0) {
      copyPlane(from, stride, to, toStride, width, height);
      return;
    }
    if (degrees != 90 && degrees != 180 && degrees != 270) throw new IllegalArgumentException("Not a rotation: " + degrees);
    // from an array, as each of a buffer's values by itself takes far longer
    byte[] all = new byte[width * height];
    ByteBuffer source = whole(from), target = whole(to);
    for (int line = 0; line < height; line++) {
      source.position(line * stride);
      source.get(all, line * width, width);
    }
    boolean isTurned = degrees != 180;
    int toWidth = isTurned ? height : width, toHeight = isTurned ? width : height;
    byte[] row = new byte[toWidth];
    for (int line = 0; line < toHeight; line++) {
      for (int i = 0; i < toWidth; i++) {
        row[i] = degrees == 90 ? all[(height - 1 - i) * width + line] : degrees == 180 ? all[(height - 1 - line) * width + width - 1 - i] : all[i * width + width - 1 - line];
      }
      target.position(line * toStride);
      target.put(row);
    }
  }

  /** Makes a picture of one that has red, green, blue and a value that doesn't count for each point, by the older BT.601 as Google's library does. Four points share a color. */
  static void abgrToI420(ByteBuffer from, int stride, ByteBuffer toY, int toStrideY, ByteBuffer toU, int toStrideU, ByteBuffer toV, int toStrideV, int width, int height) {
    int half = (width + 1) / 2;
    ByteBuffer source = whole(from), y = whole(toY), u = whole(toU), v = whole(toV);
    byte[] row = new byte[4 * width], light = new byte[width], blue = new byte[half], red = new byte[half];
    int[] sums = new int[3 * half];
    for (int line = 0; line < height; line++) {
      source.position(line * stride);
      source.get(row);
      // the last line counts twice if there's no other for it, and so does the last point of each
      int times = line % 2 == 0 && line == height - 1 ? 2 : 1;
      for (int i = 0; i < width; i++) {
        int r = row[4 * i] & 255, g = row[4 * i + 1] & 255, b = row[4 * i + 2] & 255, all = i % 2 == 0 && i == width - 1 ? 2 * times : times, k = 3 * (i / 2);
        light[i] = (byte) ((66 * r + 129 * g + 25 * b + 0x1080) >> 8);
        sums[k] += r * all;
        sums[k + 1] += g * all;
        sums[k + 2] += b * all;
      }
      y.position(line * toStrideY);
      y.put(light);
      if (line % 2 == 0 && line != height - 1) continue;
      for (int i = 0; i < half; i++) {
        int r = (sums[3 * i] + 2) >> 2, g = (sums[3 * i + 1] + 2) >> 2, b = (sums[3 * i + 2] + 2) >> 2;
        blue[i] = (byte) ((112 * b - 74 * g - 38 * r + 0x8080) >> 8);
        red[i] = (byte) ((112 * r - 94 * g - 18 * b + 0x8080) >> 8);
      }
      java.util.Arrays.fill(sums, 0);
      u.position(line / 2 * toStrideU);
      u.put(blue);
      v.position(line / 2 * toStrideV);
      v.put(red);
    }
  }
}
