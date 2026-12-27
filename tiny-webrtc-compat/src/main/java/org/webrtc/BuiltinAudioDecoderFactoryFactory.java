package org.webrtc;

/** Stands for what the web view decodes sound with */
public class BuiltinAudioDecoderFactoryFactory implements AudioDecoderFactoryFactory, WebCodecs.Own {
  /** Throws an {@link UnsupportedOperationException} */
  @Override
  public long createNativeAudioDecoderFactory() {
    throw Unavailable.refuse("createNativeAudioDecoderFactory", "there's no native code");
  }

  @Override
  public Class<?> itself() {
    return BuiltinAudioDecoderFactoryFactory.class;
  }
}
