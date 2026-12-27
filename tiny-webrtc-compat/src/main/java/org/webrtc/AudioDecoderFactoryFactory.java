package org.webrtc;

/** Would make what decodes sound; only its interface is here, as the web view does that by itself */
public interface AudioDecoderFactoryFactory {
  /** Would give a pointer to native code */
  long createNativeAudioDecoderFactory();
}
