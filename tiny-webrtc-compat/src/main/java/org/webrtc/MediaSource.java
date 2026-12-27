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

/** What a track of the app is made from */
public class MediaSource {
  /** Tracks MediaSourceInterface.SourceState */
  public enum State {
    INITIALIZING,
    LIVE,
    ENDED,
    MUTED;
  }

  /** Whether the app still may use this */
  final Handle handle = new Handle("MediaSource");

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnectionFactory} makes sources */
  public MediaSource(long nativeSource) {
    throw Unavailable.refuse("native MediaSource", "there's no native code");
  }

  /** For the sources of this library */
  MediaSource() {}

  /** {@link State#LIVE}, but for a {@link VideoSource} without a capturer that's on */
  public State state() {
    handle.check();
    return State.LIVE;
  }

  /** Gives it up; the tracks that were made from it go on */
  public void dispose() {
    handle.dispose();
  }

  /** Throws an {@link UnsupportedOperationException} */
  protected long getNativeMediaSource() {
    throw Unavailable.refuse("getNativeMediaSource", "there's no native code");
  }
}
