/*
 *  Copyright 2016 The WebRTC Project Authors. All rights reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.filters.SmallTest;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class FileVideoCapturerTest {
  public static class MockCapturerObserver implements CapturerObserver {
    private final ArrayList<VideoFrame> frames = new ArrayList<VideoFrame>();

    @Override
    public void onCapturerStarted(boolean success) {
      assertTrue(success);
    }

    @Override
    public void onCapturerStopped() {
      // Empty on purpose.
    }

    @Override
    // TODO(bugs.webrtc.org/8491): Remove NoSynchronizedMethodCheck suppression.
    @SuppressWarnings("NoSynchronizedMethodCheck")
    public synchronized void onFrameCaptured(VideoFrame frame) {
      frame.retain();
      frames.add(frame);
      notify();
    }

    // TODO(bugs.webrtc.org/8491): Remove NoSynchronizedMethodCheck suppression.
    @SuppressWarnings("NoSynchronizedMethodCheck")
    public synchronized ArrayList<VideoFrame> getMinimumFramesBlocking(int minFrames)
        throws InterruptedException {
      while (frames.size() < minFrames) {
        wait();
      }
      return new ArrayList<VideoFrame>(frames);
    }
  }

  /** tiny-webrtc: Google's `capturetestvideo.y4m`, which its test reads from a folder that apps can't write to any more */
  private static final String VIDEO = "YUV4MPEG2 C420 W4 H4 Ip F30:1 A1:1\nFRAME\nTHIS IS JUST SOME TEXT xFRAME\nTHE SECOND FRAME qwerty.FRAME\nHERE IS THE THRID FRAME!";

  private File file;

  @Before
  public void setUp() throws IOException {
    file = File.createTempFile("capturetestvideo", ".y4m", InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
    try (FileOutputStream out = new FileOutputStream(file)) {
      out.write(VIDEO.getBytes(Charset.forName("US-ASCII")));
    }
  }

  @After
  public void tearDown() {
    assertTrue(file.delete());
  }

  @Test
  @SmallTest
  public void testVideoCaptureFromFile() throws InterruptedException, IOException {
    final int FRAME_WIDTH = 4;
    final int FRAME_HEIGHT = 4;
    final int FRAME_CHROMA_WIDTH = (FRAME_WIDTH + 1) / 2;
    final int FRAME_CHROMA_HEIGHT = (FRAME_HEIGHT + 1) / 2;
    final int FRAME_SIZE_Y = FRAME_WIDTH * FRAME_HEIGHT;
    final int FRAME_SIZE_CHROMA = FRAME_CHROMA_WIDTH * FRAME_CHROMA_HEIGHT;

    final FileVideoCapturer fileVideoCapturer =
        new FileVideoCapturer(file.getPath());
    final MockCapturerObserver capturerObserver = new MockCapturerObserver();
    fileVideoCapturer.initialize(
        null /* surfaceTextureHelper */, null /* applicationContext */, capturerObserver);
    fileVideoCapturer.startCapture(FRAME_WIDTH, FRAME_HEIGHT, 33 /* fps */);

    final String[] expectedFrames = {
        "THIS IS JUST SOME TEXT x", "THE SECOND FRAME qwerty.", "HERE IS THE THRID FRAME!"};

    final ArrayList<VideoFrame> frames =
        capturerObserver.getMinimumFramesBlocking(expectedFrames.length);
    assertEquals(expectedFrames.length, frames.size());

    fileVideoCapturer.stopCapture();
    fileVideoCapturer.dispose();

    // Check the content of the frames.
    for (int i = 0; i < expectedFrames.length; ++i) {
      final VideoFrame frame = frames.get(i);
      final VideoFrame.Buffer buffer = frame.getBuffer();
      assertTrue(buffer instanceof VideoFrame.I420Buffer);
      final VideoFrame.I420Buffer i420Buffer = (VideoFrame.I420Buffer) buffer;

      assertEquals(FRAME_WIDTH, i420Buffer.getWidth());
      assertEquals(FRAME_HEIGHT, i420Buffer.getHeight());

      final ByteBuffer dataY = i420Buffer.getDataY();
      final ByteBuffer dataU = i420Buffer.getDataU();
      final ByteBuffer dataV = i420Buffer.getDataV();

      assertEquals(FRAME_SIZE_Y, dataY.remaining());
      assertEquals(FRAME_SIZE_CHROMA, dataU.remaining());
      assertEquals(FRAME_SIZE_CHROMA, dataV.remaining());

      ByteBuffer frameContents = ByteBuffer.allocate(FRAME_SIZE_Y + 2 * FRAME_SIZE_CHROMA);
      frameContents.put(dataY);
      frameContents.put(dataU);
      frameContents.put(dataV);
      frameContents.rewind(); // Move back to the beginning.

      assertByteBufferContents(
          expectedFrames[i].getBytes(Charset.forName("US-ASCII")), frameContents);
      frame.release();
    }
  }

  // This test that FileVideoCapturer.isCapturing() returns the correct value across the
  // initialize -> start -> stop lifecycle.
  @Test
  @SmallTest
  public void testIsCapturing() throws InterruptedException, IOException {
    final FileVideoCapturer fileVideoCapturer =
        new FileVideoCapturer(file.getPath());
    final MockCapturerObserver capturerObserver = new MockCapturerObserver();
    fileVideoCapturer.initialize(
        null /* surfaceTextureHelper */, null /* applicationContext */, capturerObserver);

    assertFalse(
        "Should not be capturing before startCapture()", fileVideoCapturer.isCapturing());

    fileVideoCapturer.startCapture(4 /* width */, 4 /* height */, 30 /* fps */);
    assertTrue(
        "Should be capturing after startCapture()", fileVideoCapturer.isCapturing());

    fileVideoCapturer.stopCapture();
    assertFalse(
        "Should not be capturing after stopCapture()", fileVideoCapturer.isCapturing());

    fileVideoCapturer.dispose();
  }

  /** tiny-webrtc: in Google's class, a frame that's being read just then ends the app */
  @Test
  public void aFileThatIsClosedWhileAFrameIsReadIsNoError() throws InterruptedException, IOException {
    AtomicReference<Throwable> problem = new AtomicReference<>();
    Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((thread, e) -> problem.set(e));
    try {
      for (int i = 0; i < 300 && problem.get() == null; i++) {
        FileVideoCapturer capturer = new FileVideoCapturer(file.getPath());
        AtomicInteger count = new AtomicInteger();
        capturer.initialize(null, null, new CapturerObserver() {
          @Override public void onCapturerStarted(boolean success) {}
          @Override public void onCapturerStopped() {}
          @Override public void onFrameCaptured(VideoFrame frame) { count.incrementAndGet(); }
        });
        capturer.startCapture(4, 4, 1000);
        while (count.get() < 3 && problem.get() == null) Thread.yield();
        capturer.stopCapture();
        capturer.dispose();
        // an app that calls it by itself gets nothing more either
        if (i == 0) {
          Thread.sleep(100);
          int all = count.get();
          capturer.tick();
          assertEquals(all, count.get());
        }
      }
      Thread.sleep(200);
    } finally {
      Thread.setDefaultUncaughtExceptionHandler(before);
    }
    assertEquals(null, problem.get());
  }

  private static void assertByteBufferContents(byte[] expected, ByteBuffer actual) {
    assertEquals("Unexpected ByteBuffer size.", expected.length, actual.remaining());
    for (int i = 0; i < expected.length; i++) {
      assertEquals("Unexpected byte at index: " + i, expected[i], actual.get());
    }
  }
}
