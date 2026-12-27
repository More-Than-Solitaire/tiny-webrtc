package org.webrtc;

/** Stands for the encoders of the web view, which sends every size as it is, as Stream's version of Google's library has it */
public final class SimulcastAlignedVideoEncoderFactory implements VideoEncoderFactory, WebCodecs.Own {
  /** None of this counts: the web view knows best what the device can do */
  public SimulcastAlignedVideoEncoderFactory(EglBase.Context eglContext, boolean enableIntelVp8Encoder, boolean enableH264HighProfile, ResolutionAdjustment resolutionAdjustment) {}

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
    return SimulcastAlignedVideoEncoderFactory.class;
  }
}
