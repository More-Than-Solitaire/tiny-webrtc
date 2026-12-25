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

/** Native code that changes what's sent to a TURN server, which a web view can't run; so there's never one */
public class TurnCustomizer {
  /** Throws an {@link UnsupportedOperationException} */
  public TurnCustomizer(long nativeTurnCustomizer) {
    throw Unavailable.refuse("TurnCustomizer", "it's native code");
  }

  /** Does nothing */
  public void dispose() {}
}
