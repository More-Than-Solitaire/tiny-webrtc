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
      if (handle.isDisposed()) return;
      its.draws(success);
      synchronized (processing) {
        isCapturing = success;
        if (processor != null) processor.onCapturerStarted(success);
      }
    }

    @Override
    public void onCapturerStopped() {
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
      }
      VideoFrame adapted = VideoProcessor.applyFrameAdaptationParameters(frame, parameters);
      if (adapted == null) return;
      try {
        draw(adapted);
      } finally {
        adapted.release();
      }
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

  /** Whether the app has a {@link VideoProcessor}, which can't have a camera's pictures */
  private volatile boolean isProcessed;

  /** What the app wants of its own frames */
  private final OutputFormat format = new OutputFormat();

  /** Guards what's about the {@link VideoProcessor} */
  private final Object processing = new Object();

  /** Changes the app's own frames before they're sent, or null; guarded by {@link #processing} */
  @Nullable private VideoProcessor processor;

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

  /** Throws an {@link UnsupportedOperationException} if a camera mustn't be opened, as the app wants to change its pictures first */
  void checkCamera() {
    if (isProcessed) throw refusal();
  }

  /** What to throw for a {@link VideoProcessor} with a camera: the app would send what it wanted to hide */
  private static UnsupportedOperationException refusal() {
    return Unavailable.refuse("VideoProcessor for a camera of this library", "the camera's pictures stay in the web view");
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
   * Has {@code newVideoProcessor} change the app's own frames before they're sent, or nobody any more if it's null. With a camera of this library, this or {@code startCapture}
   * throws an {@link UnsupportedOperationException}, whichever comes last: its pictures stay in the web view, and an app would send what it wanted to hide.
   */
  public void setVideoProcessor(@Nullable VideoProcessor newVideoProcessor) {
    if (newVideoProcessor != null && its.isFilming()) throw refusal();
    isProcessed = newVideoProcessor != null;
    synchronized (processing) {
      if (processor != null) {
        processor.setSink(null);
        if (isCapturing) processor.onCapturerStopped();
      }
      processor = newVideoProcessor;
      if (newVideoProcessor == null) return;
      newVideoProcessor.setSink(frame -> {
        if (!handle.isDisposed()) draw(frame);
      });
      if (isCapturing) newVideoProcessor.onCapturerStarted(true);
    }
  }

  /** Gives it up; its tracks go on, and the camera is the capturer's. The app's own frames are over. */
  @Override
  public void dispose() {
    setVideoProcessor(null);
    super.dispose();
    its.release();
  }

  /** What a capturer is initialized with, and what the app's own frames go to */
  public CapturerObserver getCapturerObserver() {
    return observer;
  }
}
