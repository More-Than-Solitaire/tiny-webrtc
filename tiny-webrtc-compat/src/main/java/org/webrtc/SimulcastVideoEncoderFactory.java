package org.webrtc;

/** Stands for the encoders of the web view, which can send several sizes at once by itself, as Stream's version of Google's library has it */
public class SimulcastVideoEncoderFactory implements VideoEncoderFactory, WebCodecs.Own {
  /** For Google's own factories; throws an {@link UnsupportedOperationException} for one of the app's, whose codecs would never be used */
  public SimulcastVideoEncoderFactory(VideoEncoderFactory primary, VideoEncoderFactory fallback) {
    for (VideoEncoderFactory it : new VideoEncoderFactory[] {primary, fallback}) if (it != null && !WebCodecs.isKnown(it)) throw WebCodecs.refusal();
  }

  /** Those that every web view has */
  @Override
  public VideoCodecInfo[] getSupportedCodecs() {
    return WebCodecs.all();
  }

  /** Throws an {@link UnsupportedOperationException} */
  @Override
  public VideoEncoder createEncoder(VideoCodecInfo info) {
    throw WebCodecs.refusal();
  }

  @Override
  public Class<?> itself() {
    return SimulcastVideoEncoderFactory.class;
  }
}
