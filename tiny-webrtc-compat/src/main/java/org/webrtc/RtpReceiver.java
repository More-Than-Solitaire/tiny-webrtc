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
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver;

/** What receives in a line of a {@link PeerConnection}. Several objects can stand for the same one. */
public class RtpReceiver {
  /** Hears when something arrives; called on the factory's thread */
  public static interface Observer {
    /** The first packet arrived */
    public void onFirstPacketReceived(MediaStreamTrack.MediaType media_type);

    /** The first packet arrived, or the first one since the line receives again after it didn't */
    public default void onFirstPacketReceivedAfterReceptiveChange(MediaStreamTrack.MediaType media_type) {}
  }

  /** The line whose receiver this stands for */
  final RtcTransceiver its;

  /** Whether the app still may use this */
  final Handle handle = new Handle("RtpReceiver");

  /** What {@link #track} says */
  private final MediaStreamTrack track;

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnection} makes them */
  public RtpReceiver(long nativeRtpReceiver) {
    throw Unavailable.refuse("native RtpReceiver", "there's no native code");
  }

  /** Stands for the receiver of {@code its} */
  RtpReceiver(RtcTransceiver its) {
    this.its = its;
    track = MediaStreamTrack.of(its.remoteTrack);
  }

  /** What the other side sends, which is played by itself; it's also there if that sends nothing */
  @Nullable
  public MediaStreamTrack track() {
    return track;
  }

  /** The codecs, header extensions and reports that both sides agreed on, as the last answer has them; none before that. There's one encoding, about which nothing is known. */
  public RtpParameters getParameters() {
    handle.check();
    return AgreedParameters.of(its, SenderParameters.one(), null);
  }

  /** The id, which is that of its track */
  public String id() {
    handle.check();
    return its.remoteTrack.id;
  }

  /** Gives this object up; what arrives is played all the same */
  public void dispose() {
    if (handle.dispose()) track.dispose();
  }

  /** Tells {@code observer} when something arrives, or nobody any more if it's null */
  public void SetObserver(Observer observer) {
    if (observer == null && handle.isDisposed()) return;
    handle.check();
    MediaStreamTrack.MediaType type = Lines.typeOf(its);
    its.watch(observer == null ? null : isFirst -> {
      if (isFirst) observer.onFirstPacketReceived(type);
      observer.onFirstPacketReceivedAfterReceptiveChange(type);
    });
  }

  /** Throws an {@link UnsupportedOperationException} unless it's null */
  public void setFrameDecryptor(FrameDecryptor frameDecryptor) {
    if (frameDecryptor != null) throw Unavailable.refuse("FrameDecryptor", "it's native code");
  }
}
