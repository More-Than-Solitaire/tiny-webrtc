package org.webrtc;

/** Native code that decrypts what arrives; {@link RtpReceiver#setFrameDecryptor} throws */
public interface FrameDecryptor {
  /** A pointer to it */
  long getNativeFrameDecryptor();
}
