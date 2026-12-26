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

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Pictures of a camera, as {@link PeerConnectionFactory#createVideoTrack} gives them, or of the other side */
public class VideoTrack extends MediaStreamTrack {
  /** The sinks that were added to this object; guarded by itself */
  private final Set<VideoSink> sinks = Collections.newSetFromMap(new IdentityHashMap<>());

  /** Throws an {@link UnsupportedOperationException} */
  public VideoTrack(long nativeTrack) {
    super(nativeTrack);
  }

  /** See {@link MediaStreamTrack#MediaStreamTrack(TrackState, boolean)} */
  VideoTrack(TrackState its, boolean isOwn) {
    super(its, isOwn);
  }

  /**
   * Has {@code sink} show the track if it's a {@link SurfaceViewRenderer}, and hear of each frame otherwise. Those have no pixels, but a renderer that they're handed on to shows
   * the track. They come some ten times a second, several at once if there are more.
   */
  public void addSink(VideoSink sink) {
    if (sink == null) throw new IllegalArgumentException("The VideoSink is not allowed to be null");
    handle.check();
    synchronized (sinks) {
      if (sinks.add(sink)) its.addSink(sink);
    }
  }

  /** Has {@code sink} hear and show nothing more; a renderer keeps the last picture until {@link SurfaceViewRenderer#clearImage} */
  public void removeSink(VideoSink sink) {
    if (handle.isDisposed()) return;
    synchronized (sinks) {
      if (sinks.remove(sink)) its.removeSink(sink);
    }
  }

  /** Gives this object up with the sinks that were added to it; see {@link MediaStreamTrack#dispose} */
  @Override
  public void dispose() {
    synchronized (sinks) {
      for (VideoSink it : sinks) its.removeSink(it);
      sinks.clear();
    }
    super.dispose();
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativeVideoTrack() {
    throw Unavailable.refuse("getNativeVideoTrack", "there's no native code");
  }
}
