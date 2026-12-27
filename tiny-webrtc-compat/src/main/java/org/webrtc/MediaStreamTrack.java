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

/** A track of this app or of the other side. Several objects can stand for the same one. */
public class MediaStreamTrack {
  /** What {@link #kind} says of sound */
  public static final String AUDIO_TRACK_KIND = "audio";

  /** What {@link #kind} says of pictures */
  public static final String VIDEO_TRACK_KIND = "video";

  /** Tracks MediaStreamTrackInterface.TrackState */
  public enum State {
    LIVE,
    ENDED;
  }

  /** What a line is for */
  public enum MediaType {
    MEDIA_TYPE_AUDIO(0),
    MEDIA_TYPE_VIDEO(1);

    private final int nativeIndex;

    private MediaType(int nativeIndex) {
      this.nativeIndex = nativeIndex;
    }
  }

  /** The track this stands for */
  final RtcTrack its;

  /** Whether the app still may use this */
  final Handle handle = new Handle("MediaStreamTrack");

  /** Whether the app made the track itself, so that it's over once the app gives this up */
  private final boolean isOwn;

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnectionFactory} makes tracks */
  public MediaStreamTrack(long nativeTrack) {
    throw Unavailable.refuse("native MediaStreamTrack", "there's no native code");
  }

  /** Stands for {@code its}, which ends with this if it {@code isOwn} */
  MediaStreamTrack(RtcTrack its, boolean isOwn) {
    this.its = its;
    this.isOwn = isOwn;
  }

  /** Another object for {@code its}, or null if that's null */
  static MediaStreamTrack of(RtcTrack its) {
    if (its == null) return null;
    return its.kind.equals(AUDIO_TRACK_KIND) ? new AudioTrack(its, false) : new VideoTrack(its, false);
  }

  /** The id. That of the other side's track is the one it was given there only if its line is new to this side, as with Google's library. */
  public String id() {
    handle.check();
    return its.id;
  }

  /** {@link #AUDIO_TRACK_KIND} or {@link #VIDEO_TRACK_KIND} */
  public String kind() {
    handle.check();
    return its.kind;
  }

  /** Whether it's on */
  public boolean enabled() {
    handle.check();
    return its.isEnabled();
  }

  /** Turns it on or off; the other side hears nothing of one that's off. False if it was that already. */
  public boolean setEnabled(boolean enable) {
    handle.check();
    return its.enable(enable);
  }

  /** Whether it's over. That of the app's own video also is once its source's capturer stopped, and is {@link State#LIVE} again with the next. */
  public State state() {
    handle.check();
    return its.isEnded() || its.isStopped() ? State.ENDED : State.LIVE;
  }

  /**
   * Gives this object up. As with Google's library, a sender that has the track goes on with it, until it gets another one or none, is removed, or its line or connection
   * ends. A track that the app made is over once no sender has it either.
   */
  public void dispose() {
    if (handle.dispose() && isOwn) its.release();
  }

  /** Whether {@link #dispose} was called; only Stream's version of Google's library has this */
  public boolean isDisposed() {
    return handle.isDisposed();
  }
}
