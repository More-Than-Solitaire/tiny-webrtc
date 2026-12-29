/*
 *  Copyright 2018 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver;

/** A line of a {@link PeerConnection}, with what sends and what receives in it. Several objects can stand for the same one. */
public class RtpTransceiver {
  /** Java version of webrtc::RtpTransceiverDirection - the ordering must be kept in sync. */
  public enum RtpTransceiverDirection {
    SEND_RECV(0),
    SEND_ONLY(1),
    RECV_ONLY(2),
    INACTIVE(3),
    STOPPED(4);

    private final int nativeIndex;

    private RtpTransceiverDirection(int nativeIndex) {
      this.nativeIndex = nativeIndex;
    }
  }

  /** What {@link PeerConnection#addTransceiver} makes a line with */
  public static final class RtpTransceiverInit {
    /** What the line is for */
    final RtpTransceiverDirection direction;

    /** The ids of the streams that the track is in for the other side */
    final List<String> streamIds;

    /** How the track is sent; empty for once, as WebRTC wants to */
    final List<RtpParameters.Encoding> sendEncodings;

    /** For sending and receiving, in no stream */
    public RtpTransceiverInit() {
      this(RtpTransceiverDirection.SEND_RECV);
    }

    /** For {@code direction}, in no stream */
    public RtpTransceiverInit(RtpTransceiverDirection direction) {
      this(direction, Collections.emptyList());
    }

    /** For {@code direction}, in the streams with these ids */
    public RtpTransceiverInit(RtpTransceiverDirection direction, List<String> streamIds) {
      this(direction, streamIds, Collections.emptyList());
    }

    /** For {@code direction}, in the streams with these ids, sent in {@code sendEncodings}, such as several sizes at once */
    public RtpTransceiverInit(RtpTransceiverDirection direction, List<String> streamIds, List<RtpParameters.Encoding> sendEncodings) {
      this.direction = direction;
      this.streamIds = new ArrayList<>(streamIds);
      this.sendEncodings = new ArrayList<>(sendEncodings);
    }
  }

  /** The lines it's among */
  private final Lines lines;

  /** The line this stands for */
  private final RtcTransceiver its;

  /** Whether the app still may use this */
  private final Handle handle = new Handle("RtpTransceiver");

  /** What {@link #getSender} says */
  private final RtpSender sender;

  /** What {@link #getReceiver} says */
  private final RtpReceiver receiver;

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnection#addTransceiver} makes one */
  protected RtpTransceiver(long nativeRtpTransceiver) {
    throw Unavailable.refuse("native RtpTransceiver", "there's no native code");
  }

  /** Stands for {@code its} */
  RtpTransceiver(Lines lines, RtcTransceiver its) {
    this.lines = lines;
    this.its = its;
    sender = new RtpSender(its.getSender());
    receiver = new RtpReceiver(its);
  }

  /** What the line is for */
  public MediaStreamTrack.MediaType getMediaType() {
    handle.check();
    return Lines.typeOf(its);
  }

  /** What both sides call the line, or null before a description with it is set */
  public String getMid() {
    handle.check();
    return its.getMid();
  }

  /** What sends in the line, which is always there */
  public RtpSender getSender() {
    return sender;
  }

  /** What receives in the line, which is always there */
  public RtpReceiver getReceiver() {
    return receiver;
  }

  /** Whether the line has ended */
  public boolean isStopped() {
    handle.check();
    return its.isStopped();
  }

  /** What this side wants to do in the line with the next offer or answer */
  public RtpTransceiverDirection getDirection() {
    handle.check();
    return Lines.of(its.getDirection());
  }

  /** What both sides agreed on, or null before they did and once the line has ended */
  public RtpTransceiverDirection getCurrentDirection() {
    handle.check();
    return Lines.of(its.getCurrentDirection());
  }

  /** Has the next offer or answer use the line this way; false if it has ended */
  public boolean setDirection(RtpTransceiverDirection rtpTransceiverDirection) {
    handle.check();
    return its.setDirection(Lines.of(rtpTransceiverDirection));
  }

  /** Same as {@link #stopInternal} */
  public void stop() {
    stopInternal();
  }

  /**
   * Has the next offer or answer name only {@code codecs} for the line, in this order, or all again if it's empty. They come from
   * {@link PeerConnectionFactory#getRtpSenderCapabilities} or the one for receiving. Returns an error if they don't fit, and before Chrome 76.
   */
  public RtcError setCodecPreferences(List<RtpCapabilities.CodecCapability> codecs) {
    handle.check();
    return lines.setCodecPreferences(its, codecs);
  }

  /**
   * Ends the line at once for this side, and for the other one with the next offer. In web views from before Chrome 88, and up to Chrome 93 if it's the first of the lines,
   * the other side only sees it as inactive, and it stays in the descriptions.
   */
  public void stopInternal() {
    handle.check();
    its.stop(true);
  }

  /** Stops sending and receiving, and ends the line with the next offer, in old web views as {@link #stopInternal} does */
  public void stopStandard() {
    handle.check();
    its.stop(false);
  }

  /** Gives this object up with its sender and receiver; the line goes on */
  public void dispose() {
    if (!handle.dispose()) return;
    sender.dispose();
    receiver.dispose();
  }
}
