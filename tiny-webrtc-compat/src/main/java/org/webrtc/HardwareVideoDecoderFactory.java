package org.webrtc;

import android.media.MediaCodecInfo;

/** Stands for the decoders of the web view, which chooses by itself */
public class HardwareVideoDecoderFactory extends MediaCodecVideoDecoderFactory implements WebCodecs.Own {
  /** Without a context */
  public HardwareVideoDecoderFactory() {}

  /** The context doesn't count */
  public HardwareVideoDecoderFactory(EglBase.Context sharedContext) {}

  /** The same; the device's decoders aren't asked, so {@code codecAllowedPredicate} isn't either */
  public HardwareVideoDecoderFactory(EglBase.Context sharedContext, Predicate<MediaCodecInfo> codecAllowedPredicate) {}

  @Override
  public Class<?> itself() {
    return HardwareVideoDecoderFactory.class;
  }
}
