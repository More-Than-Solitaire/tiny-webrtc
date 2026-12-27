package org.webrtc;

/** Stands for the decoders of the web view, as Stream's version of Google's library has it */
public class DefaultBlacklistedVideoDecoderFactory implements VideoDecoderFactory, WebCodecs.Own {
  /** The context doesn't count */
  public DefaultBlacklistedVideoDecoderFactory(EglBase.Context eglContext) {}

  /** The same; the web view chooses the decoder, so {@code isHardwareDecoderBlacklisted} isn't asked */
  public DefaultBlacklistedVideoDecoderFactory(EglBase.Context eglContext, java.util.function.Predicate<VideoDecoder> isHardwareDecoderBlacklisted) {}

  /** Those that every web view has */
  @Override
  public VideoCodecInfo[] getSupportedCodecs() {
    return WebCodecs.all();
  }

  /** Throws an {@link UnsupportedOperationException} */
  @Override
  public VideoDecoder createDecoder(VideoCodecInfo info) {
    throw WebCodecs.refusal();
  }

  @Override
  public Class<?> itself() {
    return DefaultBlacklistedVideoDecoderFactory.class;
  }
}
