/*
 *  Copyright 2013 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/** The microphone, as {@link PeerConnectionFactory#createAudioTrack} gives it, or sound of the other side, which is played by itself */
public class AudioTrack extends MediaStreamTrack {
  /** Throws an {@link UnsupportedOperationException} */
  public AudioTrack(long nativeTrack) {
    super(nativeTrack);
  }

  /** See {@link MediaStreamTrack#MediaStreamTrack(RtcTrack, boolean)} */
  AudioTrack(RtcTrack its, boolean isOwn) {
    super(its, isOwn);
  }

  /** Makes sound of the other side as loud as {@code volume}, from 0 to 10; a web view can't make it louder than it is, so more than 1 is 1 */
  public void setVolume(double volume) {
    handle.check();
    if (volume > 1) Unavailable.ignore("AudioTrack.setVolume with more than 1", "a web view plays it as loud as it is at most");
    its.setVolume(Math.max(0, Math.min(1, volume)));
  }

  @Override
  public void dispose() {
    super.dispose();
  }
}
