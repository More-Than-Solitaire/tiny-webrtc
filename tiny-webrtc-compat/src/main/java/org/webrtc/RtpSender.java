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
import java.util.ArrayList;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcLines;
import org.morethansolitaire.tinywebrtc.engine.RtcSender;

/** What sends a track in a line of a {@link PeerConnection}. Several objects can stand for the same one. */
public class RtpSender {
  /** The lines it's among */
  private final RtcLines lines;

  /** The sender this stands for */
  final RtcSender its;

  /** Whether the app still may use this */
  final Handle handle = new Handle("RtpSender");

  /** What {@link #track} says; guarded by this */
  @Nullable private MediaStreamTrack track;

  /** Whether {@link #track} is given up with this; guarded by this */
  private boolean ownsTrack = true;

  /** See {@link #dtmf} */
  @Nullable private final DtmfSender dtmf;

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnection#addTrack} makes one */
  public RtpSender(long nativeRtpSender) {
    throw Unavailable.refuse("native RtpSender", "there's no native code");
  }

  /** Stands for {@code its} */
  RtpSender(Lines lines, RtcSender its) {
    this.lines = lines.its;
    this.its = its;
    dtmf = its.getLine().isAudio() ? new DtmfSender(lines.its, its) : null;
    track = MediaStreamTrack.of(its.getTrack());
  }

  /**
   * Sends {@code track} from now on, without a new offer, or nothing if it's null; false if the line has ended or is for something else. If this
   * {@code takeOwnership}, the track is given up with this.
   */
  public boolean setTrack(@Nullable MediaStreamTrack track, boolean takeOwnership) {
    if (handle.isDisposed() || (track != null && track.handle.isDisposed())) return false;
    if (!lines.setTrack(its, track == null ? null : track.its)) return false;
    MediaStreamTrack before;
    synchronized (this) {
      before = ownsTrack ? this.track : null;
      this.track = track;
      ownsTrack = takeOwnership;
    }
    if (before != null && before != track) before.dispose();
    return true;
  }

  /** What it sends, or null */
  @Nullable
  public synchronized MediaStreamTrack track() {
    return track;
  }

  /** Has the other side see the track in the streams with these ids, once there's a new offer */
  public void setStreams(List<String> streamIds) {
    handle.check();
    lines.setStreams(its, new ArrayList<>(streamIds));
  }

  /** The ids of the streams that the track is in for the other side */
  public List<String> getStreams() {
    handle.check();
    return new ArrayList<>(its.getStreams());
  }

  /** What sends the tones of a telephone's keys here, or null if it's for video */
  @Nullable
  public DtmfSender dtmf() {
    return dtmf;
  }

  /** Has the track be sent as {@code parameters} say, which have to come from {@link #getParameters}; false if they don't fit. If the web view refuses them, that's logged. */
  public boolean setParameters(RtpParameters parameters) {
    handle.check();
    return SenderParameters.set(lines, its, parameters);
  }

  /** How the track is sent, as the app set it; what the web view knows besides, such as codecs, isn't in there */
  public RtpParameters getParameters() {
    handle.check();
    return SenderParameters.of(its);
  }

  /** The id, which is that of its first track */
  public String id() {
    handle.check();
    return its.id;
  }

  /** Throws an {@link UnsupportedOperationException}: an app would go on as if it were encrypted */
  public void setFrameEncryptor(FrameEncryptor frameEncryptor) {
    throw Unavailable.refuse("FrameEncryptor", "it's native code");
  }

  /** Gives this object up; the line goes on sending */
  public void dispose() {
    if (!handle.dispose()) return;
    if (dtmf != null) dtmf.dispose();
    MediaStreamTrack last;
    synchronized (this) {
      last = ownsTrack ? track : null;
    }
    if (last != null) last.dispose();
  }
}
