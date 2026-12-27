package org.webrtc;

/** Stands for the encoders of the web view, which chooses by itself, also those of the device */
public class SoftwareVideoEncoderFactory implements VideoEncoderFactory, WebCodecs.Own {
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
    return SoftwareVideoEncoderFactory.class;
  }
}
