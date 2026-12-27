package org.webrtc;

import java.nio.ByteBuffer;

/** Hears the sound of an {@link AudioTrack}, as in Stream's version of Google's library */
public interface AudioTrackSink {
  /**
   * There's more sound, 10 ms of it, in {@code audioData}, which only has it until this returns: samples of {@code bitsPerSample} bits, {@code sampleRate} a second in each of
   * {@code numberOfChannels}, and {@code numberOfFrames} of them. {@code absoluteCaptureTimestampMs} is when it was recorded, or 0 if that isn't known.
   */
  void onData(ByteBuffer audioData, int bitsPerSample, int sampleRate, int numberOfChannels, int numberOfFrames, long absoluteCaptureTimestampMs);
}
