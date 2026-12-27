package org.webrtc;

import android.os.Handler;
import android.os.HandlerThread;
import java.util.concurrent.CountDownLatch;
import org.morethansolitaire.tinywebrtc.engine.EngineThread;

/** The thread of a factory that calls every observer, one call at a time, as Google's signaling thread does. It never waits for the main thread. */
final class WebRtcThread implements EngineThread {
  /** What runs it all */
  private final HandlerThread thread;

  /** Puts something on {@link #thread} */
  private final Handler handler;

  /** Whether {@link #end} was called; after that, Android would log an error for whatever comes */
  private volatile boolean ended;

  /** Starts the thread, which Android calls {@code name} */
  WebRtcThread(String name) {
    thread = new HandlerThread(name);
    thread.start();
    handler = new Handler(thread.getLooper());
  }

  /** Whether the caller is on this thread */
  boolean isCurrent() {
    return Thread.currentThread() == thread;
  }

  @Override
  public boolean post(Runnable it) {
    return !ended && handler.post(it);
  }

  /** Runs {@code it} in {@code delayMs}, unless it's {@link #cancel}led before */
  void postDelayed(Runnable it, long delayMs) {
    handler.postDelayed(it, delayMs);
  }

  /** Takes back every {@code it} that hasn't run yet */
  void cancel(Runnable it) {
    handler.removeCallbacks(it);
  }

  /** Runs {@code it}, and returns when it's done: at once on this thread itself, and after everything before it on any other */
  void call(Runnable it) {
    if (isCurrent()) {
      it.run();
      return;
    }
    CountDownLatch done = new CountDownLatch(1);
    if (!post(() -> { it.run(); done.countDown(); })) return;
    boolean interrupted = false;
    // as Google's library, which can't be interrupted there either
    while (true) {
      try {
        done.await();
        break;
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    if (interrupted) Thread.currentThread().interrupt();
  }

  /** Logs what the thread is doing */
  void log() {
    Logging.w("PeerConnectionFactory", thread.getName() + " stacktrace:");
    for (StackTraceElement it : thread.getStackTrace()) Logging.w("PeerConnectionFactory", it.toString());
  }

  @Override
  public void end() {
    ended = true;
    thread.quitSafely();
  }
}
