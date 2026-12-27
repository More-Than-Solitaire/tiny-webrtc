package org.webrtc;

/** Stands for what the web view encodes sound with */
public class BuiltinAudioEncoderFactoryFactory implements AudioEncoderFactoryFactory, WebCodecs.Own {
  /** Throws an {@link UnsupportedOperationException} */
  @Override
  public long createNativeAudioEncoderFactory() {
    throw Unavailable.refuse("createNativeAudioEncoderFactory", "there's no native code");
  }

  @Override
  public Class<?> itself() {
    return BuiltinAudioEncoderFactoryFactory.class;
  }
}
