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
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import org.morethansolitaire.tinywebrtc.engine.RtcChannel;
import org.morethansolitaire.tinywebrtc.engine.RtcChannelState;

/** A channel for messages between both sides of a {@link PeerConnection} */
public class DataChannel {
  /** Java wrapper for WebIDL RTCDataChannel. */
  public static class Init {
    /** Whether messages arrive in the order they were sent */
    public boolean ordered = true;

    /** For how long a message is sent again if it gets lost, in ms; -1 is no limit */
    public int maxRetransmitTimeMs = -1;

    /** How often a message is sent again if it gets lost; -1 is no limit */
    public int maxRetransmits = -1;

    /** What the app calls the kind of messages; both sides see it */
    public String protocol = "";

    /** Whether both sides open the channel with the same {@link #id}, instead of one announcing it */
    public boolean negotiated;

    /** The channel's id if it's {@link #negotiated}; -1 is none */
    public int id = -1;
  }

  /** A message */
  public static class Buffer {
    /** The bytes of the message, of which those from its position on count */
    public final ByteBuffer data;

    /** Whether {@link #data} is something else than a text in UTF-8 */
    public final boolean binary;

    /** A message of {@code data} */
    public Buffer(ByteBuffer data, boolean binary) {
      this.data = data;
      this.binary = binary;
    }
  }

  /** What happens in a channel; called on the factory's own thread */
  public interface Observer {
    /** {@code previousAmount} bytes went out, whatever the name says, as Google's library does it; {@link DataChannel#bufferedAmount} has what's left */
    public void onBufferedAmountChange(long previousAmount);

    /** {@link DataChannel#state} changed */
    public void onStateChange();

    /** A message arrived */
    public void onMessage(Buffer buffer);
  }

  /** What a channel can be */
  public enum State {
    CONNECTING,
    OPEN,
    CLOSING,
    CLOSED;
  }

  /** The channel itself */
  private final RtcChannel its;

  /** Where the observer is called */
  private final WebRtcThread thread;

  /** Whether the app still may use this */
  private final Handle handle = new Handle("DataChannel");

  /** What the observer hears of right now, or null while it isn't called; only used on the factory's thread */
  private State telling;

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnection#createDataChannel} makes one */
  public DataChannel(long nativeDataChannel) {
    throw Unavailable.refuse("native DataChannel", "there's no native code");
  }

  /** Stands for {@code its}, whose observer is called on {@code thread} */
  DataChannel(RtcChannel its, WebRtcThread thread) {
    this.its = its;
    this.thread = thread;
  }

  /** Has {@code observer} told what happens, instead of the one before it; first come the messages that nobody has seen */
  public void registerObserver(Observer observer) {
    handle.check();
    its.listen(observer == null ? null : new RtcChannel.Listener() {
      @Override
      public void onState(RtcChannelState state) {
        telling = of(state);
        try {
          observer.onStateChange();
        } finally {
          telling = null;
        }
      }

      @Override
      public void onSent(long bytes) {
        observer.onBufferedAmountChange(bytes);
      }

      @Override
      public void onMessage(byte[] data, boolean isText) {
        observer.onMessage(new Buffer(ByteBuffer.wrap(data), !isText));
      }
    });
  }

  /** What Google calls {@code state}, whose order is the same */
  private static State of(RtcChannelState state) {
    return State.values()[state.ordinal()];
  }

  /** Ends what {@link #registerObserver} started; messages wait for the next observer */
  public void unregisterObserver() {
    its.listen(null);
  }

  /** The channel's name */
  public String label() {
    handle.check();
    return its.label;
  }

  /** The channel's id, or -1 while there's none */
  public int id() {
    handle.check();
    return its.getId();
  }

  /** What the channel is; within {@link Observer#onStateChange}, what that's about */
  public State state() {
    handle.check();
    State now = thread.isCurrent() ? telling : null;
    return now == null ? of(its.getState()) : now;
  }

  /** How many bytes wait for the network */
  public long bufferedAmount() {
    handle.check();
    return its.getBufferedAmount();
  }

  /** Closes the channel, once what was sent is out */
  public void close() {
    its.close();
  }

  /**
   * Sends a message; false if it wasn't sent, as the channel isn't open, too much waits already, it's larger than the other side takes, it's no
   * text though it says so, or it's empty and the web view is so old that it would lose it.
   */
  public boolean send(Buffer buffer) {
    byte[] bytes = new byte[buffer.data.remaining()];
    buffer.data.get(bytes);
    handle.check();
    if (buffer.binary) return its.send(bytes);
    try {
      return its.send(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
    } catch (CharacterCodingException e) {
      Logging.e("DataChannel", "Not sent, as it isn't UTF-8; a message of anything else has to be binary");
      return false;
    }
  }

  /** Lets go of the channel: it can't be used any more, but goes on until the connection or the other side closes it */
  public void dispose() {
    if (handle.dispose()) its.release();
  }
}
