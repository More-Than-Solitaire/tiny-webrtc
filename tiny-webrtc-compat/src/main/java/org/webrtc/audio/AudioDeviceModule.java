package org.webrtc.audio;

/** How WebRTC records and plays, for {@code PeerConnectionFactory.Builder.setAudioDeviceModule}, which only takes a {@link JavaAudioDeviceModule} */
public interface AudioDeviceModule {
  /** A pointer to native code, which there isn't here */
  default long getNative(long webrtcEnvRef) {
    throw new UnsupportedOperationException("tiny-webrtc-compat has no native AudioDeviceModule: there's no native code");
  }

  /** The same in Stream's version of Google's library */
  default long getNativeAudioDeviceModulePointer() {
    return getNative(0);
  }

  /** Has to be called once the app needs it no more */
  void release();

  /** Turns off what this side plays of all connections, or on again */
  void setSpeakerMute(boolean mute);

  /** Has all connections send silence instead of the microphone, or not any more */
  void setMicrophoneMute(boolean mute);

  /** Whether the noise suppression could be turned on or off, which it can't */
  default boolean setNoiseSuppressorEnabled(boolean enabled) {
    return false;
  }

  /** Whether the microphone could be told how far away the speaker is, which it can't */
  default boolean setPreferredMicrophoneFieldDimension(float direction) {
    return false;
  }
}
