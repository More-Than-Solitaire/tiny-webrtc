package org.webrtc;

/** Stands for the decoders of the web view, as Stream's version of Google's library has it */
public class WrappedVideoDecoderFactory implements VideoDecoderFactory, WebCodecs.Own {
  /** The context doesn't count */
  public WrappedVideoDecoderFactory(EglBase.Context eglContext) {}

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
    return WrappedVideoDecoderFactory.class;
  }
}
