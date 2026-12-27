package org.webrtc;

import androidx.annotation.Nullable;
import org.morethansolitaire.tinywebrtc.engine.EngineThread;

/** Where the app's own frames are turned into what a page can read; there's no thread before the first */
final class Painter implements EngineThread {
  /** The thread, or null before the first frame; guarded by this */
  @Nullable private WebRtcThread thread;

  /** Whether {@link #end} was called; guarded by this */
  private boolean ended;

  @Override
  public synchronized boolean post(Runnable it) {
    if (ended) return false;
    if (thread == null) thread = new WebRtcThread("frames");
    return thread.post(it);
  }

  @Override
  public synchronized void end() {
    ended = true;
    if (thread != null) thread.end();
  }

  /** Whether it has ended, and nothing is sent any more */
  synchronized boolean isEnded() {
    return ended;
  }
}
