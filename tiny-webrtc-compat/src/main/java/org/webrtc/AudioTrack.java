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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.IdentityHashMap;
import java.util.Map;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/** The microphone, as {@link PeerConnectionFactory#createAudioTrack} gives it, or sound of the other side, which is played by itself */
public class AudioTrack extends MediaStreamTrack {
  /** The sinks that were added to this object, and what hands them the sound; guarded by itself */
  private final Map<AudioTrackSink, RtcTrack.SampleListener> sinks = new IdentityHashMap<>();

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

  /**
   * Has {@code sink} hear the track, on the factory's thread: what the other side sends, as loud as it sent it, or what this side sends while the microphone is open. It has one channel, and
   * comes 20 ms at a time in two calls. When it was recorded isn't known, so that's 0. All web views of an app can only give the sound of some ten factories.
   */
  public void addSink(AudioTrackSink sink) {
    if (sink == null) throw new IllegalArgumentException("The AudioTrackSink is not allowed to be null");
    handle.check();
    synchronized (sinks) {
      if (sinks.containsKey(sink)) return;
      RtcTrack.SampleListener it = new RtcTrack.SampleListener() {
        @Override
        public void onSamples(byte[] data, int rate, long number) {
          hand(this, sink, data, rate);
        }
      };
      sinks.put(sink, it);
      its.addSampleListener(it);
    }
  }

  /**
   * Has {@code sink} hear nothing more. Unlike with Google's library, this doesn't wait: a call that has already begun goes on to its end, unless this is called on the factory's thread. A sink
   * that writes to a file needs a lock of its own for writing and closing.
   */
  public void removeSink(AudioTrackSink sink) {
    if (handle.isDisposed()) return;
    synchronized (sinks) {
      RtcTrack.SampleListener it = sinks.remove(sink);
      if (it != null) its.removeSampleListener(it);
    }
  }

  /** Hands {@code sink} the sound in {@code data}, {@code rate} samples a second, in pieces of 10 ms, as long as it's there with {@code it} */
  private void hand(RtcTrack.SampleListener it, AudioTrackSink sink, byte[] data, int rate) {
    int count = rate / 100, size = 2 * count;
    // native code gives one outside of Java's memory, and an app may count on that
    ByteBuffer piece = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    for (int from = 0; from + size <= data.length; from += size) {
      synchronized (sinks) {
        if (sinks.get(sink) != it) return;
      }
      piece.clear();
      piece.put(data, from, size).flip();
      sink.onData(piece, 16, rate, 1, count, 0);
    }
  }

  /** Gives this object up with the sinks that were added to it; see {@link MediaStreamTrack#dispose} */
  @Override
  public void dispose() {
    synchronized (sinks) {
      for (RtcTrack.SampleListener it : sinks.values()) its.removeSampleListener(it);
      sinks.clear();
    }
    super.dispose();
  }
}
