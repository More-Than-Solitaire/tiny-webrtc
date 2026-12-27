package org.webrtc.audio;

import androidx.annotation.NonNull;
import java.nio.ByteBuffer;

/** Changes what the microphone records before it's sent, as in Stream's version of Google's library; see {@link JavaAudioDeviceModule.Builder#setAudioRecordDataCallback} */
public interface AudioRecordDataCallback {
  /**
   * Changes the sound in {@code audioBuffer} in place: 10 ms of it, {@code sampleRate} samples a second, with one channel and 16 bits each ({@code audioFormat} is
   * {@link android.media.AudioFormat#ENCODING_PCM_16BIT}). If this throws, silence is sent instead. Called on a thread of its own.
   */
  void onAudioDataRecorded(int audioFormat, int channelCount, int sampleRate, @NonNull ByteBuffer audioBuffer);
}
