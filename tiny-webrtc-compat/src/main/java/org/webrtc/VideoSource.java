/*
 *  Copyright 2017 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import androidx.annotation.Nullable;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource;

/** What gives tracks the pictures of a camera, once a {@link CameraVideoCapturer} has its {@link #getCapturerObserver} */
public class VideoSource extends MediaSource {
  /** Simple aspect ratio clas for use in constraining output format. */
  public static class AspectRatio {
    public static final AspectRatio UNDEFINED = new AspectRatio(/* width= */ 0, /* height= */ 0);

    public final int width;
    public final int height;

    public AspectRatio(int width, int height) {
      this.width = width;
      this.height = height;
    }
  }

  /** What a capturer of this library knows its source by, and what the app's own frames go to; it does nothing any more once the source is disposed */
  final class Observer implements CapturerObserver {
    @Override
    public void onCapturerStarted(boolean success) {
      tell(success);
      if (handle.isDisposed()) return;
      its.draws(success);
      synchronized (processing) {
        isCapturing = success;
        if (processor != null) processor.onCapturerStarted(success);
      }
    }

    @Override
    public void onCapturerStopped() {
      tell(false);
      if (handle.isDisposed()) return;
      its.draws(false);
      synchronized (processing) {
        isCapturing = false;
        if (processor != null) processor.onCapturerStopped();
      }
    }

    /** Sends a frame of the app's own, through the {@link VideoProcessor} if there's one, but not after {@link #onCapturerStopped}; an {@link IllegalStateException} if a camera is on */
    @Override
    public void onFrameCaptured(VideoFrame frame) {
      if (handle.isDisposed()) return;
      VideoProcessor.FrameAdaptationParameters parameters = format.adapt(frame);
      synchronized (processing) {
        if (processor != null) {
          processor.onFrameCaptured(frame, parameters);
          return;
        }
        // There's a processor that isn't ready yet, or there was one until the source was disposed of just now. It may be there to hide something, so nothing goes out without it.
        if (ownCapturer != null || handle.isDisposed()) return;
      }
      VideoFrame adapted = VideoProcessor.applyFrameAdaptationParameters(frame, parameters);
      if (adapted == null) return;
      try {
        draw(adapted);
      } finally {
        adapted.release();
      }
    }

    /** The web view films, unless there's a {@link VideoProcessor} */
    @Override
    public OwnCapturer.Maker ownCapturer() {
      return ownCapturer;
    }

    /** The source */
    VideoSource source() {
      return VideoSource.this;
    }
  }

  /** What pages know of the source */
  final RtcVideoSource its;

  /** Where the app's own frames are made ready */
  private final Painter painter;

  /** Who films instead of the web view, as there's a {@link VideoProcessor}, or null if there's none */
  @Nullable private volatile OwnCapturer.Maker ownCapturer;

  /** What may have the web view film for this, or null */
  @Nullable private volatile CameraCapturer filming;

  /** See {@link #state} */
  private volatile MediaSource.State state = MediaSource.State.INITIALIZING;

  /** What the app wants of its own frames */
  private final OutputFormat format = new OutputFormat();

  /** Guards what's about the {@link VideoProcessor} */
  private final Object processing = new Object();

  /** Changes the frames before they're sent, or null; written with {@link #processing} only */
  @Nullable private volatile VideoProcessor processor;

  /** Whether a capturer of the app's own is on; guarded by {@link #processing} */
  private boolean isCapturing;

  /** See {@link #getCapturerObserver} */
  private final Observer observer = new Observer();

  /** Throws an {@link UnsupportedOperationException} */
  public VideoSource(long nativeSource) {
    super(nativeSource);
    its = null;
    painter = null;
  }

  /** Stands for {@code its}, for which {@code painter} makes the app's own frames ready */
  VideoSource(RtcVideoSource its, Painter painter) {
    this.its = its;
    this.painter = painter;
  }

  /** {@code capturer} films for this from now on */
  void films(CameraCapturer capturer) {
    filming = capturer;
  }

  /** {@code capturer} doesn't have the web view film for this any more */
  void filmed(CameraCapturer capturer) {
    if (filming != capturer) return;
    filming = null;
    tell(false);
  }

  /** Something gives pictures from now on, or nothing does any more; the tracks go by that too */
  void tell(boolean isLive) {
    state = isLive ? MediaSource.State.LIVE : MediaSource.State.ENDED;
    its.isStopped = !isLive;
  }

  /** {@link MediaSource.State#INITIALIZING} until a capturer has started, and {@link MediaSource.State#ENDED} once one stopped or couldn't start, until the next has */
  @Override
  public MediaSource.State state() {
    handle.check();
    return state;
  }

  /**
   * Sends {@code frame}, and hands it to the sinks of its tracks; throws an {@link IllegalStateException} if a camera is on, and an
   * {@link UnsupportedOperationException} for a frame without pixels
   */
  private void draw(VideoFrame frame) {
    if (frame.getBuffer() instanceof PageBuffer && !((PageBuffer) frame.getBuffer()).hasPixels()) {
      throw Unavailable.refuse("frames of another track sent on", "their pixels stay in the web view; send the track itself");
    }
    its.checkNotFilming();
    if (painter.isEnded()) return;
    List<RtcTrack> all = its.tracks();
    for (RtcTrack it : all) Sink.tell(it, frame);
    // as with Google's library, nobody gets a frame from before there was a track
    if (all.isEmpty() || its.draw(new Jpeg(frame), painter)) return;
    Unavailable.ignore("Frames after onCapturerStopped", "they aren't sent until onCapturerStarted(true), as a late one would show a screen again");
  }

  /** Has the pictures be of at most this size, whichever way they're turned, and at most so many a second. The app's own are also cut to this shape, and a camera's aren't. */
  public void adaptOutputFormat(int width, int height, int fps) {
    adaptOutputFormat(Math.max(width, height), Math.min(width, height), Math.min(width, height), Math.max(width, height), fps);
  }

  /** The same with a size of its own for pictures that are upright; for a camera, the first size counts, as the web view turns it by itself */
  public void adaptOutputFormat(int landscapeWidth, int landscapeHeight, int portraitWidth, int portraitHeight, int fps) {
    its.limit(landscapeWidth, landscapeHeight, fps);
    format.set(new AspectRatio(landscapeWidth, landscapeHeight), landscapeWidth * landscapeHeight, new AspectRatio(portraitWidth, portraitHeight), portraitWidth * portraitHeight,
        fps);
  }

  /** Has the pictures be of at most so many pixels, in these shapes, and at most so many a second; null is no limit */
  public void adaptOutputFormat(AspectRatio targetLandscapeAspectRatio, @Nullable Integer maxLandscapePixelCount,
      AspectRatio targetPortraitAspectRatio, @Nullable Integer maxPortraitPixelCount, @Nullable Integer maxFps) {
    double shape = targetLandscapeAspectRatio.height == 0 ? 16 / 9.0 : targetLandscapeAspectRatio.width / (double) targetLandscapeAspectRatio.height;
    int height = maxLandscapePixelCount == null ? 0 : (int) Math.sqrt(maxLandscapePixelCount / shape);
    its.limit((int) (height * shape), height, maxFps == null ? 0 : maxFps);
    format.set(targetLandscapeAspectRatio, maxLandscapePixelCount, targetPortraitAspectRatio, maxPortraitPixelCount, maxFps);
  }

  /** Whether the pictures are those of a screen, which should stay sharp rather than smooth */
  public void setIsScreencast(boolean isScreencast) {
    its.hint(isScreencast);
  }

  /**
   * Has {@code newVideoProcessor} change the frames before they're sent, or nobody any more if it's null: those of the app's own, and those of a camera, which the app's process films then,
   * and not the web view. If the web view films right now, it closes the camera first, and nothing is sent until the processor has frames.
   */
  public void setVideoProcessor(@Nullable VideoProcessor newVideoProcessor) {
    Runnable last = null;
    if (newVideoProcessor != null) {
      // From here on, nothing goes out that no processor has seen: whatever films drops its frames until the processor is there, however long that takes.
      ownCapturer = OwnCapturer.MAKER;
      CameraCapturer films = filming;
      if (films != null) last = films.goOwn(OwnCapturer.MAKER);
    }
    try {
      change(newVideoProcessor);
    } finally {
      // the app's own code, which may take its time
      if (last != null) last.run();
    }
  }

  /** Has {@code next} get the frames instead of the last processor, which hears of its end; nobody if it's null */
  private void change(@Nullable VideoProcessor next) {
    synchronized (processing) {
      VideoProcessor before = processor;
      if (before != null) {
        before.setSink(null);
        if (isCapturing) before.onCapturerStopped();
      }
      processor = next;
      ownCapturer = next == null ? null : OwnCapturer.MAKER;
      if (next == null) return;
      next.setSink(frame -> {
        // one that works on a thread of its own can be late, when the web view may film again
        if (!handle.isDisposed() && processor == next) draw(frame);
      });
      if (isCapturing) next.onCapturerStarted(true);
    }
  }

  /** Gives it up; its tracks go on, and the camera is the capturer's. The app's own frames are over. */
  @Override
  public void dispose() {
    // first, so that no frame goes out in between that a processor should have had
    super.dispose();
    setVideoProcessor(null);
    its.release();
  }

  /** What a capturer is initialized with, and what the app's own frames go to */
  public CapturerObserver getCapturerObserver() {
    return observer;
  }
}
