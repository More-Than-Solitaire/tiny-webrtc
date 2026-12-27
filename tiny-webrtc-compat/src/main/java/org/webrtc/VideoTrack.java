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

import androidx.annotation.Nullable;
import java.util.IdentityHashMap;
import java.util.Map;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/** Pictures of a camera, as {@link PeerConnectionFactory#createVideoTrack} gives them, or of the other side */
public class VideoTrack extends MediaStreamTrack {
  /** The sinks that were added to this object, and what hands them the frames, or null for a renderer; guarded by itself */
  private final Map<VideoSink, Sink> sinks = new IdentityHashMap<>();

  /** See {@link #shouldReceive} */
  private volatile boolean shouldReceive = true;

  /** Throws an {@link UnsupportedOperationException} */
  public VideoTrack(long nativeTrack) {
    super(nativeTrack);
  }

  /** See {@link MediaStreamTrack#MediaStreamTrack(RtcTrack, boolean)} */
  VideoTrack(RtcTrack its, boolean isOwn) {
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
      if (sinks.containsKey(sink)) return;
      Sink it = sink instanceof SurfaceViewRenderer ? null : new Sink(its, sink);
      sinks.put(sink, it);
      if (it == null) its.addViewer(((SurfaceViewRenderer) sink).viewer); else its.addFrameListener(it);
    }
  }

  /** Has {@code sink} hear and show nothing more; a renderer keeps the last picture until {@link SurfaceViewRenderer#clearImage} */
  public void removeSink(VideoSink sink) {
    if (handle.isDisposed()) return;
    synchronized (sinks) {
      if (sinks.containsKey(sink)) lose(sink, sinks.remove(sink));
    }
  }

  /** Has {@code sink}, which gets its frames from {@code it} unless that's null, hear and show nothing more */
  private void lose(VideoSink sink, @Nullable Sink it) {
    if (it == null) its.removeViewer(((SurfaceViewRenderer) sink).viewer); else its.removeFrameListener(it);
  }

  /** Would have the other side's pictures not decoded any more; a web view goes on, and only the log says so */
  public void setShouldReceive(boolean shouldReceive) {
    if (!shouldReceive) Unavailable.ignore("VideoTrack.setShouldReceive", "the web view decodes what arrives; use RtpTransceiver.setDirection, or setEnabled for a black picture");
    this.shouldReceive = shouldReceive;
  }

  /** What {@link #setShouldReceive} said last, or true */
  public boolean shouldReceive() {
    return shouldReceive;
  }

  /** Gives this object up with the sinks that were added to it; see {@link MediaStreamTrack#dispose} */
  @Override
  public void dispose() {
    synchronized (sinks) {
      for (Map.Entry<VideoSink, Sink> it : sinks.entrySet()) lose(it.getKey(), it.getValue());
      sinks.clear();
    }
    super.dispose();
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativeVideoTrack() {
    throw Unavailable.refuse("getNativeVideoTrack", "there's no native code");
  }
}
