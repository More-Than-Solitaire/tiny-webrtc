package org.webrtc;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/**
 * Gives each {@link EglRenderer.FrameListener} of a {@link SurfaceViewRenderer} one picture of what that shows. The view has them in a web view, so this reads the pixels of the track for as long
 * as somebody waits, and draws them where nobody sees it. An app that never adds a listener has no code for it. Everything happens on the main thread, but for what's said otherwise.
 */
final class Snapshots {
  /** A listener, which hears of one picture */
  final class Once implements EglRenderer.FrameListener {
    /** The app's */
    final EglRenderer.FrameListener listener;

    /** Whether the app took it back; guarded by this */
    private boolean isOver;

    Once(EglRenderer.FrameListener listener) {
      this.listener = listener;
    }

    /** Tells the app, on the thread that draws */
    @Override
    public synchronized void onFrame(Bitmap frame) {
      if (!isOver) listener.onFrame(frame);
      main.post(() -> leave(this));
    }

    /** The app hears nothing more once this returns, on any thread */
    synchronized void end() {
      isOver = true;
    }
  }

  /** The main thread */
  private final Handler main = new Handler(Looper.getMainLooper());

  /** Who waits; guarded by itself */
  private final List<Once> waiting = new ArrayList<>();

  /** Draws, or null while nobody waits */
  @Nullable private EglRenderer renderer;

  /** Whose pictures they get, or null while the view shows nothing */
  @Nullable private RtcTrack track;

  /** Hears of those pictures, or null */
  @Nullable private Sink sink;

  /** {@code listener} waits from now on, so that {@link #remove} finds it, also before {@link #add} is called with what this returns; on any thread */
  Once expect(EglRenderer.FrameListener listener) {
    Once it = new Once(listener);
    synchronized (waiting) {
      waiting.add(it);
    }
    return it;
  }

  /** Has {@code it} get the next picture, {@code scale} times as large as it is, drawn by {@code drawer} unless that's null, and mirrored if it {@code isMirrored} */
  void add(Once it, float scale, @Nullable RendererCommon.GlDrawer drawer, boolean isMirrored) {
    synchronized (waiting) {
      if (!waiting.contains(it)) return;
    }
    if (renderer == null) {
      renderer = new EglRenderer("Snapshots ");
      renderer.init(null, EglBase.CONFIG_PIXEL_BUFFER, new GlRectDrawer());
      renderer.drawNowhere();
      // only for listeners
      renderer.pauseVideo();
    }
    renderer.setMirror(isMirrored);
    renderer.addFrameListener(it, scale, drawer);
    listen();
  }

  /** The view shows {@code track} from now on, or nothing if it's null */
  void follow(@Nullable RtcTrack track) {
    if (this.track == track) return;
    unlisten();
    this.track = track;
    if (renderer != null) listen();
  }

  /** Takes {@code listener} back; it hears nothing more once this returns, on any thread */
  void remove(EglRenderer.FrameListener listener) {
    List<Once> all = new ArrayList<>();
    synchronized (waiting) {
      for (Once it : waiting) if (it.listener == listener) all.add(it);
    }
    for (Once it : all) {
      it.end();
      main.post(() -> leave(it));
    }
  }

  /** Takes all back, as the view ends */
  void end() {
    synchronized (waiting) {
      for (Once it : waiting) it.end();
      waiting.clear();
    }
    stop();
  }

  /** {@code it} waits no more, and once nobody does, this stops */
  private void leave(Once it) {
    synchronized (waiting) {
      if (!waiting.remove(it) || !waiting.isEmpty()) return;
    }
    stop();
  }

  /** Reads and draws nothing any more */
  private void stop() {
    unlisten();
    EglRenderer last = renderer;
    renderer = null;
    // not here, as it waits for its thread, and that can wait for a picture that the web view has to draw here
    if (last != null) new Thread(last::release, "Snapshots").start();
  }

  /** Gets the frames of the track, if there's one */
  private void listen() {
    if (sink != null || track == null) return;
    sink = new Sink(track, renderer);
    track.addFrameListener(sink);
  }

  /** Gets none any more */
  private void unlisten() {
    if (sink != null) track.removeFrameListener(sink);
    sink = null;
  }
}
