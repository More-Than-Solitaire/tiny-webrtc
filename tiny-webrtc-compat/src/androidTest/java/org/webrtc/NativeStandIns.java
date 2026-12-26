package org.webrtc;

/** What Google's tests load, of which there's nothing here */
class NativeLibrary {
  /** Would find the library */
  static class DefaultLoader {}

  static void initialize(DefaultLoader loader, String name) {}
}

/** Java for what {@link VideoFrameBufferTest} asks native code */
class VideoFrameBufferTestJni implements VideoFrameBufferTest.Natives {
  static VideoFrameBufferTest.Natives get() {
    return new VideoFrameBufferTestJni();
  }

  @Override
  public int getBufferType(VideoFrame.Buffer buffer) {
    return buffer.getBufferType();
  }

  @Override
  public VideoFrame.Buffer getNativeI420Buffer(VideoFrame.I420Buffer it) {
    return Planes.scale(it.getDataY(), it.getStrideY(), it.getDataU(), it.getStrideU(), it.getDataV(), it.getStrideV(), 1, 0, 0, it.getWidth(), it.getHeight(), it.getWidth(),
        it.getHeight());
  }
}
