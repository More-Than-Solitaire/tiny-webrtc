package org.webrtc;

import androidx.annotation.Nullable;

/** Stands for the decoders of the web view, which chooses by itself, also those of the device */
public class PlatformSoftwareVideoDecoderFactory extends MediaCodecVideoDecoderFactory implements WebCodecs.Own {
  /** The context doesn't count */
  public PlatformSoftwareVideoDecoderFactory(@Nullable EglBase.Context sharedContext) {}

  @Override
  public Class<?> itself() {
    return PlatformSoftwareVideoDecoderFactory.class;
  }
}
