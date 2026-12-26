package org.webrtc;

/** Native code that encrypts what's sent; {@link RtpSender#setFrameEncryptor} throws */
public interface FrameEncryptor {
  /** A pointer to it */
  long getNativeFrameEncryptor();
}
