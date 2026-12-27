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

/** A camera of {@link Camera1Enumerator} */
public class Camera1Capturer extends CameraCapturer {
  /** See {@link #isTexture} */
  private final boolean isTexture;

  /** The camera {@code cameraName}; {@code eventsHandler} hears of it, and can be null. {@code captureToTexture} only counts if the app films by itself, see {@link OwnCapturer}. */
  public Camera1Capturer(String cameraName, CameraEventsHandler eventsHandler, boolean captureToTexture) {
    super(cameraName, eventsHandler, new Camera1Enumerator(captureToTexture));
    isTexture = captureToTexture;
  }

  @Override
  boolean isTexture() {
    return isTexture;
  }

  @Override
  String idOf(String name) {
    return String.valueOf(Camera1Enumerator.getCameraIndex(name));
  }
}
