package org.webrtc;

import android.media.MediaCodecInfo;

/** Stands for the encoders of the web view, which chooses by itself */
public class HardwareVideoEncoderFactory implements VideoEncoderFactory, WebCodecs.Own {
  /** None of this counts: the web view knows best what the device can do */
  public HardwareVideoEncoderFactory(EglBase.Context sharedContext, boolean enableIntelVp8Encoder, boolean enableH264HighProfile) {}

  /** The same; the device's encoders aren't asked, so {@code codecAllowedPredicate} isn't either */
  public HardwareVideoEncoderFactory(EglBase.Context sharedContext, boolean enableIntelVp8Encoder, boolean enableH264HighProfile,
      Predicate<MediaCodecInfo> codecAllowedPredicate) {}

  /** The same without a context */
  public HardwareVideoEncoderFactory(boolean enableIntelVp8Encoder, boolean enableH264HighProfile) {}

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
    return HardwareVideoEncoderFactory.class;
  }
}
