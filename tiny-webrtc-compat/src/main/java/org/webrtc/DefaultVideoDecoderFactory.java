package org.webrtc;

/** Stands for the decoders of the web view, which chooses by itself */
public class DefaultVideoDecoderFactory implements VideoDecoderFactory, WebCodecs.Own {
  /** The context doesn't count */
  public DefaultVideoDecoderFactory(EglBase.Context eglContext) {}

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
    return DefaultVideoDecoderFactory.class;
  }
}
