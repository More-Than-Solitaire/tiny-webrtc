/*
 *  Copyright 2016 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import android.graphics.Bitmap;

/** Would draw frames on a surface; only its interface is here, for the methods of {@link SurfaceViewRenderer} that have it */
public class EglRenderer implements VideoSink {
  /** Would get a frame as a picture */
  public interface FrameListener {
    /** Gets the {@code frame} */
    void onFrame(Bitmap frame);
  }

  /** What the app calls it */
  protected final String name;

  /** Throws an {@link UnsupportedOperationException}: there are no pixels to draw */
  public EglRenderer(String name) {
    this.name = name;
    throw Unavailable.refuse("EglRenderer", "the pictures stay in the web view, so use a SurfaceViewRenderer");
  }

  @Override
  public void onFrame(VideoFrame frame) {}
}
