package org.webrtc;

/** Would make what encodes sound; only its interface is here, as the web view does that by itself */
public interface AudioEncoderFactoryFactory {
  /** Would give a pointer to native code */
  long createNativeAudioEncoderFactory();
}
