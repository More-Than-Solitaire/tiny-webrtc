package org.webrtc.audio;

import android.media.AudioFormat;
import android.os.Process;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import org.morethansolitaire.tinywebrtc.engine.EngineWorker;
import org.morethansolitaire.tinywebrtc.engine.RtcEngine;

/** Has an {@link AudioRecordDataCallback} change the microphone's sound, on a thread of its own */
final class VoiceChanger implements RtcEngine.SoundChanger, EngineWorker {
  /** The app's */
  private final AudioRecordDataCallback callback;

  /** The thread, which starts with the first sound */
  private final ExecutorService thread = Executors.newSingleThreadExecutor(it -> new Thread(() -> {
    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
    it.run();
  }, "AudioRecordJavaThread"));

  /** For {@code callback}, and one engine */
  VoiceChanger(AudioRecordDataCallback callback) {
    this.callback = callback;
  }

  /** Hands on 10 ms at a time, as Google's library has it */
  @Override
  public void change(byte[] data, int rate) {
    int size = rate / 100 * 2;
    // native code gives one outside of Java's memory, and an app may count on that
    ByteBuffer piece = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    for (int from = 0; from + size <= data.length; from += size) {
      piece.clear();
      piece.put(data, from, size).flip();
      callback.onAudioDataRecorded(AudioFormat.ENCODING_PCM_16BIT, 1, rate, piece);
      // wherever the app left off
      piece.clear();
      piece.get(data, from, size);
    }
  }

  @Override
  public boolean post(Runnable it) {
    try {
      thread.execute(it);
      return true;
    } catch (RejectedExecutionException e) {
      return false;
    }
  }

  @Override
  public void end() {
    thread.shutdown();
  }
}
