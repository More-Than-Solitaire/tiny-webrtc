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

/** Native code that changes what the microphone hears, which a web view can't run, so none of this is ever called */
public interface AudioProcessingFactory {
  /** What Google's library calls today; it has no default there, but an app's class can only have the one of its version */
  default long createNative(long webrtcEnvRef) {
    return 0;
  }

  /** What it called before */
  default long createNative() {
    return 0;
  }
}
