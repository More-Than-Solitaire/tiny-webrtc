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

  /** What a capturer of this library knows its source by; frames of the app's own have no way into the web view */
  final class Observer implements CapturerObserver {
    @Override
    public void onCapturerStarted(boolean success) {}

    @Override
    public void onCapturerStopped() {}

    /** Throws an {@link UnsupportedOperationException}: the other side would see nothing of them */
    @Override
    public void onFrameCaptured(VideoFrame frame) {
      throw Unavailable.refuse("frames of the app's own", "only the cameras of Camera1Enumerator and Camera2Enumerator can be sent so far");
    }

    /** The source */
    VideoSource source() {
      return VideoSource.this;
    }
  }

  /** What pages know of the source */
  final Pictures.Source its;

  /** See {@link #getCapturerObserver} */
  private final Observer observer = new Observer();

  /** Throws an {@link UnsupportedOperationException} */
  public VideoSource(long nativeSource) {
    super(nativeSource);
    its = null;
  }

  /** Stands for {@code its} */
  VideoSource(Pictures.Source its) {
    this.its = its;
  }

  /** Has the pictures be of at most this size, and at most so many a second; the web view may only take sizes that the camera has */
  public void adaptOutputFormat(int width, int height, int fps) {
    its.limit(width, height, fps);
  }

  /** The same with a size for pictures that are upright, which the web view turns by itself, so only the first size counts */
  public void adaptOutputFormat(int landscapeWidth, int landscapeHeight, int portraitWidth, int portraitHeight, int fps) {
    its.limit(landscapeWidth, landscapeHeight, fps);
  }

  /** Has the pictures be of at most so many pixels, in the first shape, and at most so many a second; null is no limit */
  public void adaptOutputFormat(AspectRatio targetLandscapeAspectRatio, @Nullable Integer maxLandscapePixelCount,
      AspectRatio targetPortraitAspectRatio, @Nullable Integer maxPortraitPixelCount, @Nullable Integer maxFps) {
    double shape = targetLandscapeAspectRatio.height == 0 ? 16 / 9.0 : targetLandscapeAspectRatio.width / (double) targetLandscapeAspectRatio.height;
    int height = maxLandscapePixelCount == null ? 0 : (int) Math.sqrt(maxLandscapePixelCount / shape);
    its.limit((int) (height * shape), height, maxFps == null ? 0 : maxFps);
  }

  /** Whether the pictures are those of a screen, which should stay sharp rather than smooth */
  public void setIsScreencast(boolean isScreencast) {
    its.hint(isScreencast);
  }

  /** Throws an {@link UnsupportedOperationException} unless it's null: there are no pixels that it could change, and an app would send what it wanted to hide */
  public void setVideoProcessor(@Nullable VideoProcessor newVideoProcessor) {
    if (newVideoProcessor != null) throw Unavailable.refuse("VideoProcessor", "the pictures stay in the web view");
  }

  /** Gives it up; its tracks go on, and the camera is the capturer's */
  @Override
  public void dispose() {
    super.dispose();
    its.drop();
  }

  /** What a capturer of {@link Camera1Enumerator} or {@link Camera2Enumerator} is initialized with */
  public CapturerObserver getCapturerObserver() {
    return observer;
  }
}
