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

/** Sends the tones of a telephone's keys in a line for audio, such as for a menu at the other end */
public class DtmfSender {
  /** The lines it's among */
  private final Lines lines;

  /** Whose line it is */
  private final Lines.Sender its;

  /** Whether the app still may use this */
  private final Handle handle = new Handle("DtmfSender");

  /** Throws an {@link UnsupportedOperationException}; {@link RtpSender#dtmf} has one */
  public DtmfSender(long nativeDtmfSender) {
    throw Unavailable.refuse("native DtmfSender", "there's no native code");
  }

  /** Sends in the line of {@code its} */
  DtmfSender(Lines lines, Lines.Sender its) {
    this.lines = lines;
    this.its = its;
  }

  /** Whether tones can be sent now: once both sides agreed that this one sends, if the other takes tones */
  public boolean canInsertDtmf() {
    handle.check();
    return lines.takesTones(its);
  }

  /**
   * Sends {@code tones}, any of 0 to 9, A to D, # and *, and a comma for 2 s without one, each for {@code duration} ms (40 to 6000) with {@code interToneGap} ms (30 or more)
   * after it; those that still wait are dropped. False if that can't be.
   */
  public boolean insertDtmf(String tones, int duration, int interToneGap) {
    handle.check();
    return lines.sendTones(its, tones, duration, interToneGap);
  }

  /** The tones that still wait, as the web view said last */
  public String tones() {
    handle.check();
    return lines.read(its.line, line -> its.tones);
  }

  /** How long each tone is, in ms */
  public int duration() {
    handle.check();
    return lines.read(its.line, line -> its.toneMs);
  }

  /** How long it's quiet between two tones, in ms */
  public int interToneGap() {
    handle.check();
    return lines.read(its.line, line -> its.gapMs);
  }

  /** Gives this object up; tones that wait are sent all the same */
  public void dispose() {
    handle.dispose();
  }
}
