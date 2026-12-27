/*
 *  Copyright 2015 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.widget.FrameLayout;
import androidx.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;
import org.morethansolitaire.tinywebrtc.VideoWindow;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;
import org.morethansolitaire.tinywebrtc.engine.Views;
import org.morethansolitaire.tinywebrtc.engine.Windows;

/**
 * Shows a {@link VideoTrack}, in a web view of its own. With Google's library, this is a {@code SurfaceView}, which can't have a web view in it; here it's another view with the
 * methods of one that apps call. It can be a sink of the track, or get the track's frames from another sink. If the track ends or this isn't its sink any more, the last picture
 * stays until {@link #clearImage}.
 */
public class SurfaceViewRenderer extends FrameLayout implements SurfaceHolder.Callback, VideoSink, RendererCommon.RendererEvents {
  /** What the log says for it */
  private static final String TAG = "SurfaceViewRenderer";

  /** For how long no frame may be handed on before the picture stands still, in ms; the page tells of them ten times a second */
  private static final long STILL_MS = 600;

  /** How many renderers there were; pages call them by their numbers */
  private static final AtomicInteger made = new AtomicInteger();

  /** The renderers, by their numbers */
  private static final Map<Integer, WeakReference<SurfaceViewRenderer>> all = new ConcurrentHashMap<>();

  /** The main thread, where everything about the web view happens */
  private final Handler main = new Handler(Looper.getMainLooper());

  /** What pages call it */
  private final int number = made.incrementAndGet();

  /** See {@link RendererCommon.VideoLayoutMeasure}; only used on the main thread */
  private final RendererCommon.VideoLayoutMeasure measure = new RendererCommon.VideoLayoutMeasure();

  /** See {@link #getHolder} */
  private final Holder holder = new Holder();

  /** What the app wants to be told, or null; written on the main thread */
  @Nullable private volatile RendererCommon.RendererEvents events;

  /** Whether it's between {@link #init} and {@link #release}; written on the main thread */
  private volatile boolean isReady;

  /** Whether the app was told of the first picture since {@link #init}; only used on the factory's thread and in {@link #init} */
  private volatile boolean hasShown;

  /** The size that the app was told of last, or null since {@link #init}; as {@link #hasShown} */
  @Nullable private volatile Point toldSize;

  /** The size of the picture; only used on the main thread */
  private int pictureWidth, pictureHeight;

  /** What it shows, or whose last picture it has; null for nothing. Written on the main thread. */
  @Nullable private volatile RtcTrack shown;

  /** The page that {@link #shown} is in; only used on the main thread */
  @Nullable private FactoryPage page;

  /** The web view, or null while there's none; only used on the main thread */
  @Nullable private VideoWindow window;

  /** Whether this is a sink of the track itself, and doesn't get its frames from another one; only used on the main thread */
  private boolean isSink;

  /** Whether the app paused it; only used on the main thread */
  private boolean isPaused;

  /** Whether the picture goes on, as the page knows it; only used on the main thread */
  private boolean isOn;

  /** Whether it's mirrored; only used on the main thread */
  private boolean isMirrored;

  /** Whether it's in a window; only used on the main thread */
  private boolean isAttached;

  /** When a frame was handed on last, in ms since the device started */
  private volatile long lastFrame;

  /** Follows a track whose sink this is */
  final RtcTrack.Viewer viewer = new RtcTrack.Viewer() {
    @Override
    public void show(RtcTrack track, FactoryPage page) {
      SurfaceViewRenderer.this.show(track, page, true);
    }

    @Override
    public void leave(RtcTrack track) {
      SurfaceViewRenderer.this.leave(track);
    }
  };

  /** Looks whether frames are still handed on; one object, so that there's only one at a time */
  private final Runnable look = this::look;

  /** To show something, {@link #init} has to be called first */
  public SurfaceViewRenderer(Context context) {
    super(context);
  }

  /** The same for a layout */
  public SurfaceViewRenderer(Context context, AttributeSet attrs) {
    super(context, attrs);
  }

  /** Gets it ready, and has {@code rendererEvents} hear of the first picture and of each change of its size, unless it's null; again after {@link #release} */
  public void init(EglBase.Context sharedContext, RendererCommon.RendererEvents rendererEvents) {
    init(sharedContext, rendererEvents, EglBase.CONFIG_PLAIN, null);
  }

  /** The same; a {@code drawer} throws an {@link UnsupportedOperationException} unless it's null or Google's own, as there are no pixels that it could draw */
  public void init(EglBase.Context sharedContext, RendererCommon.RendererEvents rendererEvents, int[] configAttributes, RendererCommon.GlDrawer drawer) {
    checkThread();
    if (drawer != null) throw Unavailable.refuse("GlDrawer of the app's own", "the pictures stay in the web view");
    if (isReady) throw new IllegalStateException("Already initialized");
    events = rendererEvents;
    pictureWidth = pictureHeight = 0;
    hasShown = false;
    toldSize = null;
    isPaused = false;
    all.put(number, new WeakReference<>(this));
    isReady = true;
    // it may be the sink of a track already
    open();
  }

  /** Ends it with its picture, until {@link #init}; it stays the sink of its track, as with Google's library */
  public void release() {
    isReady = false;
    all.remove(number);
    run(() -> {
      // it may be ready again by now
      if (isReady) return;
      close();
      if (!isSink) forget();
      events = null;
    });
  }

  /** Has it show nothing any more, once the web view is closed */
  private void forget() {
    shown = null;
    page = null;
  }

  /** Runs {@code it} on the main thread, at once if this is it */
  private void run(Runnable it) {
    if (Looper.myLooper() == Looper.getMainLooper()) it.run(); else main.post(it);
  }

  /** Throws unless this is the main thread, as Google's does */
  private static void checkThread() {
    if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Not on main thread!");
  }

  /** Shows {@code track}, which is in {@code page}; {@code isSink} is whether this is a sink of it */
  void show(RtcTrack track, FactoryPage page, boolean isSink) {
    run(() -> {
      // frames that come too late
      if (!isReady && !isSink) return;
      this.isSink = isSink;
      boolean isSamePage = this.page == page && window != null && !window.isClosed();
      if (shown == track && isSamePage) {
        go();
        return;
      }
      if (!isSamePage) close();
      shown = track;
      this.page = page;
      if (isSamePage) {
        page.run(Views.turn(number, track.feed));
        go();
      } else {
        open();
      }
    });
  }

  /** {@code track} isn't shown by this as its sink any more; the last picture stays */
  void leave(RtcTrack track) {
    run(() -> {
      if (shown != track || !isSink) return;
      isSink = false;
      if (isReady) play(false); else forget();
    });
  }

  /** Opens the web view, if this is ready, in a window, and there's something to show */
  private void open() {
    RtcTrack track = shown;
    if (track == null || !isReady || !isAttached || (window != null && !window.isClosed())) return;
    // in another window, there'd be a new picture of a track that this isn't to show any more
    if (!isSink && SystemClock.uptimeMillis() - lastFrame > STILL_MS) return;
    isOn = !isPaused;
    window = new VideoWindow(this);
    Windows.show(page, window, Views.open(number, track.feed, isOn, isMirrored));
    if (!isSink) look();
  }

  /** Ends the web view */
  private void close() {
    main.removeCallbacks(look);
    if (window == null) return;
    page.run(Views.close(number));
    window.close(false);
    window = null;
  }

  /** Has the picture go on, unless the app paused it */
  private void go() {
    play(!isPaused);
    if (!isSink) look();
  }

  /** Has the picture go on or stand still */
  private void play(boolean is) {
    if (isOn == is || window == null) return;
    isOn = is;
    page.run(Views.play(number, is));
  }

  /** Has the picture stand still once no frames are handed on any more, as an app that stops doing that wants it to */
  private void look() {
    main.removeCallbacks(look);
    if (isSink || window == null) return;
    if (SystemClock.uptimeMillis() - lastFrame > STILL_MS) play(false); else main.postDelayed(look, STILL_MS / 2);
  }

  /** Shows the track that {@code frame} is of, as long as more come; a frame of the app's own throws an {@link UnsupportedOperationException} */
  @Override
  public void onFrame(VideoFrame frame) {
    if (!(frame.getBuffer() instanceof PageBuffer)) throw Unavailable.refuse("frames of the app's own", "a renderer can only show tracks");
    if (!isReady) return;
    RtcTrack track = ((PageBuffer) frame.getBuffer()).track;
    boolean wasStill = SystemClock.uptimeMillis() - lastFrame > STILL_MS / 2;
    lastFrame = SystemClock.uptimeMillis();
    if (track != shown || wasStill) show(track, track.page(), false);
  }

  /** The web view of the renderer {@code number} shows a picture of this size, the first one or one of another size; on the factory's thread */
  static void shown(int number, int width, int height) {
    WeakReference<SurfaceViewRenderer> it = all.get(number);
    SurfaceViewRenderer renderer = it == null ? null : it.get();
    if (renderer == null || !renderer.isReady) return;
    if (!renderer.hasShown) {
      renderer.hasShown = true;
      renderer.onFirstFrameRendered();
    }
    Point size = new Point(width, height);
    // a view that opens again shows the same size once more
    if (size.equals(renderer.toldSize)) return;
    renderer.toldSize = size;
    renderer.onFrameResolutionChanged(width, height, 0);
  }

  @Override
  public void onFirstFrameRendered() {
    RendererCommon.RendererEvents it = events;
    if (it != null) it.onFirstFrameRendered();
  }

  /** The {@code rotation} is always 0, as the web view turns pictures the right way up, and the size is that after it */
  @Override
  public void onFrameResolutionChanged(int videoWidth, int videoHeight, int rotation) {
    run(() -> {
      pictureWidth = videoWidth;
      pictureHeight = videoHeight;
      requestLayout();
    });
    RendererCommon.RendererEvents it = events;
    if (it != null) it.onFrameResolutionChanged(videoWidth, videoHeight, rotation);
  }

  /** Takes the last picture away */
  public void clearImage() {
    run(() -> {
      if (window != null) page.run(Views.clear(number));
      // so that the same track is shown again if it goes on
      if (!isSink) shown = null;
    });
  }

  /** Mirrors the picture, as people expect it of a front camera */
  public void setMirror(boolean mirror) {
    run(() -> {
      isMirrored = mirror;
      if (window != null) page.run(Views.mirror(number, mirror));
    });
  }

  /** How large this is if it may choose; what doesn't fit into it is cut off */
  public void setScalingType(RendererCommon.ScalingType scalingType) {
    checkThread();
    measure.setScalingType(scalingType);
    requestLayout();
  }

  /** The same, for pictures that are upright or not as this is, and for others */
  public void setScalingType(RendererCommon.ScalingType scalingTypeMatchOrientation, RendererCommon.ScalingType scalingTypeMismatchOrientation) {
    checkThread();
    measure.setScalingType(scalingTypeMatchOrientation, scalingTypeMismatchOrientation);
    requestLayout();
  }

  /** Does nothing, unless {@code fps} is 0, which is {@link #pauseVideo}: the web view shows every picture */
  public void setFpsReduction(float fps) {
    if (fps > 0 && !Float.isInfinite(fps)) Unavailable.ignore("SurfaceViewRenderer.setFpsReduction", "the web view shows every picture");
    pause(fps == 0);
  }

  /** Ends {@link #pauseVideo} */
  public void disableFpsReduction() {
    pause(false);
  }

  /** Has the picture stand still until {@link #disableFpsReduction} */
  public void pauseVideo() {
    pause(true);
  }

  /** Has the picture stand still, or go on */
  private void pause(boolean is) {
    run(() -> {
      isPaused = is;
      if (isSink || SystemClock.uptimeMillis() - lastFrame < STILL_MS) play(!is);
    });
  }

  /** Does nothing: the web view takes care of that */
  public void setEnableHardwareScaler(boolean enabled) {
    checkThread();
  }

  /** Throws an {@link UnsupportedOperationException}: an app would wait for a picture */
  public void addFrameListener(EglRenderer.FrameListener listener, float scale) {
    addFrameListener(listener, scale, null);
  }

  /** Throws an {@link UnsupportedOperationException}: an app would wait for a picture */
  public void addFrameListener(EglRenderer.FrameListener listener, float scale, RendererCommon.GlDrawer drawerParam) {
    throw Unavailable.refuse("FrameListener", "the pictures stay in the web view");
  }

  /** Does nothing, as there can't be any */
  public void removeFrameListener(EglRenderer.FrameListener listener) {}

  @Override
  protected void onMeasure(int widthSpec, int heightSpec) {
    Point size = measure.measure(widthSpec, heightSpec, pictureWidth, pictureHeight);
    super.onMeasure(MeasureSpec.makeMeasureSpec(size.x, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(size.y, MeasureSpec.EXACTLY));
  }

  @Override
  protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
    super.onLayout(changed, left, top, right, bottom);
    if (changed) holder.change();
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    isAttached = true;
    holder.create();
    open();
  }

  @Override
  protected void onDetachedFromWindow() {
    super.onDetachedFromWindow();
    isAttached = false;
    close();
    holder.destroy();
  }

  /** Touches are for this view and its listeners, not for the web view in it */
  @Override
  public boolean onInterceptTouchEvent(MotionEvent event) {
    return true;
  }

  /** Has this above the views before it, as that of a {@code SurfaceView} is above other ones: puts it on top of those in the same parent */
  public void setZOrderMediaOverlay(boolean isMediaOverlay) {
    setTranslationZ(isMediaOverlay ? 1 : 0);
  }

  /** The same, above those that are a {@link #setZOrderMediaOverlay} */
  public void setZOrderOnTop(boolean onTop) {
    setTranslationZ(onTop ? 2 : 0);
  }

  /** Throws an {@link UnsupportedOperationException} if it's true, as a web view can't be kept out of screenshots by itself; {@code FLAG_SECURE} does it for the whole window */
  public void setSecure(boolean isSecure) {
    if (isSecure) throw Unavailable.refuse("SurfaceView.setSecure", "only the whole window can be kept out of screenshots, with FLAG_SECURE");
  }

  /** What tells callbacks when this is in a window and how large it is. It has no surface to draw on, and throws an {@link UnsupportedOperationException} if it's asked for one. */
  public SurfaceHolder getHolder() {
    return holder;
  }

  @Override
  public void surfaceCreated(SurfaceHolder holder) {}

  @Override
  public void surfaceDestroyed(SurfaceHolder holder) {}

  @Override
  public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

  /** See {@link #getHolder}; its callbacks are called on the main thread */
  private final class Holder implements SurfaceHolder {
    /** Who hears of it */
    private final Set<Callback> callbacks = new CopyOnWriteArraySet<>();

    /** Those of {@link #callbacks} that were told that this is in a window, as they mustn't hear of a size before */
    private final Set<Callback> told = new CopyOnWriteArraySet<>();

    /** What the app asked for, which does nothing */
    private int format = PixelFormat.RGBA_8888;

    /** Tells that this is in a window */
    void create() {
      for (Callback it : callbacks) if (told.add(it)) it.surfaceCreated(this);
      change();
    }

    /** Tells how large this is */
    void change() {
      if (isAttached && getWidth() > 0 && getHeight() > 0) for (Callback it : told) it.surfaceChanged(this, format, getWidth(), getHeight());
    }

    /** Tells that this is in no window any more */
    void destroy() {
      for (Callback it : told) it.surfaceDestroyed(this);
      told.clear();
    }

    /** Has {@code callback} hear of it, at once if this is in a window already */
    @Override
    public void addCallback(Callback callback) {
      if (!callbacks.add(callback)) return;
      main.post(() -> {
        if (!isAttached || !callbacks.contains(callback) || !told.add(callback)) return;
        callback.surfaceCreated(this);
        if (getWidth() > 0 && getHeight() > 0) callback.surfaceChanged(this, format, getWidth(), getHeight());
      });
    }

    @Override
    public void removeCallback(Callback callback) {
      callbacks.remove(callback);
      told.remove(callback);
    }

    @Override
    public boolean isCreating() {
      return false;
    }

    @Override
    @Deprecated
    public void setType(int type) {}

    @Override
    public void setFixedSize(int width, int height) {}

    @Override
    public void setSizeFromLayout() {}

    @Override
    public void setFormat(int format) {
      this.format = format;
    }

    @Override
    public void setKeepScreenOn(boolean screenOn) {
      SurfaceViewRenderer.this.setKeepScreenOn(screenOn);
    }

    /** What to throw if the app wants to draw */
    private UnsupportedOperationException refusal() {
      return Unavailable.refuse("Surface of a SurfaceViewRenderer", "it shows the pictures in a web view");
    }

    @Override
    public Canvas lockCanvas() {
      throw refusal();
    }

    @Override
    public Canvas lockCanvas(Rect dirty) {
      throw refusal();
    }

    @Override
    public void unlockCanvasAndPost(Canvas canvas) {
      throw refusal();
    }

    @Override
    public Rect getSurfaceFrame() {
      return new Rect(0, 0, getWidth(), getHeight());
    }

    @Override
    public Surface getSurface() {
      throw refusal();
    }
  }
}
