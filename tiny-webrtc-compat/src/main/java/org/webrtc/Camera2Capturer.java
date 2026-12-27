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

import android.content.Context;

/** A camera of {@link Camera2Enumerator} */
public class Camera2Capturer extends CameraCapturer {
  /** The camera {@code cameraName}; {@code eventsHandler} hears of it, and can be null */
  public Camera2Capturer(Context context, String cameraName, CameraEventsHandler eventsHandler) {
    super(cameraName, eventsHandler, new Camera2Enumerator(context));
  }

  @Override
  String idOf(String name) {
    return name;
  }

  @Override
  boolean isTexture() {
    return true;
  }
}
