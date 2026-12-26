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

import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.HandlerThread;

/** What apps make for a {@link VideoCapturer}. The cameras of this library don't need it, so it's only a thread, and has no texture. */
public class SurfaceTextureHelper {
  /** The thread */
  private final HandlerThread thread;

  /** Puts something on {@link #thread} */
  private final Handler handler;

  /** One with a thread of this name; {@code sharedContext} does nothing */
  public static SurfaceTextureHelper create(String threadName, EglBase.Context sharedContext) {
    return create(threadName, sharedContext, false);
  }

  /** One with a thread of this name; {@code sharedContext} and {@code alignTimestamps} do nothing */
  public static SurfaceTextureHelper create(String threadName, EglBase.Context sharedContext, boolean alignTimestamps) {
    return new SurfaceTextureHelper(threadName);
  }

  /** See {@link #create} */
  private SurfaceTextureHelper(String threadName) {
    thread = new HandlerThread(threadName);
    thread.start();
    handler = new Handler(thread.getLooper());
  }

  /** Puts something on its thread */
  public Handler getHandler() {
    return handler;
  }

  /** Throws an {@link UnsupportedOperationException}: whatever is drawn there would go nowhere */
  public SurfaceTexture getSurfaceTexture() {
    throw refusal();
  }

  /** Throws an {@link UnsupportedOperationException}: no frame would ever come */
  public void startListening(VideoSink listener) {
    throw refusal();
  }

  /** Why there's no texture */
  private static UnsupportedOperationException refusal() {
    return Unavailable.refuse("texture of a SurfaceTextureHelper", "pictures of the app's own can't be sent so far");
  }

  /** Does nothing */
  public void stopListening() {}

  /** Does nothing */
  public void setTextureSize(int textureWidth, int textureHeight) {}

  /** Does nothing */
  public void setFrameRotation(int rotation) {}

  /** Always false */
  public boolean isTextureInUse() {
    return false;
  }

  /** Ends the thread */
  public void dispose() {
    thread.quitSafely();
  }
}
