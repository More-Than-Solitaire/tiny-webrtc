package org.webrtc;

/** Stands for the encoders of the web view, which chooses by itself */
public class DefaultVideoEncoderFactory implements VideoEncoderFactory, WebCodecs.Own {
  /** None of this counts: the web view knows best what the device can do */
  public DefaultVideoEncoderFactory(EglBase.Context eglContext, boolean enableIntelVp8Encoder, boolean enableH264HighProfile) {}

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
    return DefaultVideoEncoderFactory.class;
  }
}
