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

import android.util.Base64;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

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

  /** What the log says for a channel */
  private static final String TAG = "DataChannel";

  /** How many bytes can wait, for the network or for an observer; Google's library has the same limits */
  private static final int MOST_WAITING = 16 * 1024 * 1024;

  /** The connection it's in */
  private final PeerConnection connection;

  /** What the page calls it */
  private final int key;

  /** What {@link #label()} says */
  private final String label;

  /** The id both sides agreed on, or -1 if WebRTC chooses one */
  private final int agreedId;

  /** What {@link #id()} says */
  private volatile int id;

  /** Who is told what happens, or null; guarded by this */
  private Observer observer;

  /** What it is; guarded by this */
  private State state = State.CONNECTING;

  /** What the observer was told last; only used on the factory's thread */
  private State told = State.CONNECTING;

  /** What the observer hears of right now, or null while it isn't called; only used on the factory's thread */
  private State telling;

  /** Whether the app closed it, and wants no more messages; guarded by this */
  private boolean closedHere;

  /** Whether the other side closed it, and takes no more messages; guarded by this */
  private boolean closedThere;

  /** How many bytes the app sent, and how many of them went out; guarded by this */
  private long given, sent;

  /** The most a message can have, in bytes; guarded by this */
  private long most;

  /** The messages that wait for an observer, and how many bytes they have; only used on the factory's thread */
  private final Queue<Buffer> waiting = new ArrayDeque<>();

  /** See {@link #waiting} */
  private long waitingBytes;

  /** Whether {@link #dispose()} was called; guarded by this */
  private boolean disposed;

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnection#createDataChannel} makes one */
  public DataChannel(long nativeDataChannel) {
    throw Unavailable.refuse("native DataChannel", "there's no native code");
  }

  /** The channel {@code label} of {@code connection} that the page calls {@code key}; {@code agreedId} is -1 if the other side is told of it */
  DataChannel(PeerConnection connection, int key, String label, int agreedId) {
    this.connection = connection;
    this.key = key;
    this.label = label;
    this.agreedId = agreedId;
    this.id = agreedId;
  }

  /** Throws if the app gave this up already, as Google's library does */
  private void check() {
    if (disposed) throw new IllegalStateException("DataChannel has been disposed.");
  }

  /** Has {@code observer} told what happens, instead of the one before it; first come the messages that nobody has seen */
  public void registerObserver(Observer observer) {
    synchronized (this) {
      check();
      this.observer = observer;
    }
    connection.thread.post(this::deliver);
  }

  /** Ends what {@link #registerObserver} started; messages wait for the next observer */
  public synchronized void unregisterObserver() {
    observer = null;
  }

  /** The channel's name */
  public synchronized String label() {
    check();
    return label;
  }

  /** The channel's id, or -1 while there's none */
  public synchronized int id() {
    check();
    return id;
  }

  /** What the channel is; within {@link Observer#onStateChange}, what that's about */
  public synchronized State state() {
    check();
    return telling != null && connection.thread.isCurrent() ? telling : state;
  }

  /** How many bytes wait for the network */
  public synchronized long bufferedAmount() {
    check();
    return state == State.CLOSED ? 0 : given - sent;
  }

  /** Closes the channel, once what was sent is out */
  public void close() {
    synchronized (this) {
      if (disposed || state == State.CLOSING || state == State.CLOSED) return;
      state = State.CLOSING;
      closedHere = true;
    }
    connection.thread.post(this::closing);
    connection.run("closeChannel(" + key + ")");
  }

  /**
   * Sends a message; false if it wasn't sent, as the channel isn't open, too much waits already, it's larger than the other side takes, it's no
   * text though it says so, or it's empty and the web view is so old that it would lose it.
   */
  public boolean send(Buffer buffer) {
    byte[] bytes = new byte[buffer.data.remaining()];
    buffer.data.get(bytes);
    String data;
    if (buffer.binary) {
      data = "'" + Base64.encodeToString(bytes, Base64.NO_WRAP) + "'";
    } else {
      try {
        data = FactoryPage.quote(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
      } catch (CharacterCodingException e) {
        Logging.e(TAG, "Not sent, as it isn't UTF-8; a message of anything else has to be binary");
        return false;
      }
    }
    synchronized (this) {
      check();
      if (state != State.OPEN || closedThere) return false;
      if (bytes.length > most) {
        Logging.e(TAG, "Not sent, as it has " + bytes.length + " bytes, and the most the other side takes is " + most);
        return false;
      }
      if (bytes.length == 0 && connection.losesEmpty) {
        Logging.e(TAG, "Not sent, as this old web view would lose a message with nothing in it");
        return false;
      }
      if (given - sent + bytes.length > MOST_WAITING) return false;
      given += bytes.length;
      // in here, so that messages go out in the order they're counted
      connection.run((buffer.binary ? "sendBytes(" : "send(") + key + ", " + data + ", " + bytes.length + ")");
    }
    return true;
  }

  /** Lets go of the channel: it can't be used any more, but goes on until the connection or the other side closes it */
  public void dispose() {
    synchronized (this) {
      disposed = true;
      observer = null;
    }
    connection.thread.post(waiting::clear);
  }

  /** Takes note of the id WebRTC chose */
  void identify(int id) {
    this.id = id;
  }

  /** The channel can be used from now on, for messages of up to {@code most} bytes; on the factory's thread */
  void open(long most) {
    synchronized (this) {
      this.most = most;
    }
    change(State.OPEN, State.CONNECTING);
    deliver();
  }

  /** The app closed the channel; on the factory's thread */
  private void closing() {
    change(State.CLOSING, null);
  }

  /** The other side closed the channel, though messages may still come; so the app can't send any more, but is only told once they're here */
  synchronized void closingThere() {
    closedThere = true;
  }

  /** The channel has ended; on the factory's thread */
  void closed() {
    change(State.CLOSING, null);
    change(State.CLOSED, null);
    if (agreedId >= 0) connection.release(agreedId);
  }

  /** Makes this {@code to}, unless that's past or it isn't {@code from}, and tells the observer; {@code from} is null for any */
  private void change(State to, State from) {
    if (to.compareTo(told) <= 0) return;
    Observer observer;
    synchronized (this) {
      if (from != null && state != from) return;
      if (to.compareTo(state) > 0) state = to;
      observer = this.observer;
    }
    told = to;
    if (observer == null) return;
    telling = to;
    try {
      observer.onStateChange();
    } finally {
      telling = null;
    }
  }

  /** {@code total} bytes went out since the channel opened; on the factory's thread */
  void sent(long total) {
    long more;
    Observer observer;
    synchronized (this) {
      more = total - sent;
      if (more <= 0) return;
      sent = total;
      observer = this.observer;
    }
    if (observer != null) observer.onBufferedAmountChange(more);
  }

  /** {@code data} arrived; on the factory's thread */
  void received(byte[] data, boolean binary) {
    synchronized (this) {
      if (disposed || closedHere) return;
    }
    waiting.add(new Buffer(ByteBuffer.wrap(data), binary));
    waitingBytes += data.length;
    deliver();
    if (waitingBytes <= MOST_WAITING) return;
    Logging.e(TAG, "Closed, as 16 MB of messages wait and there's no observer");
    waiting.clear();
    waitingBytes = 0;
    close();
  }

  /** Hands the messages that wait to the observer, if there's one; on the factory's thread */
  private void deliver() {
    while (!waiting.isEmpty()) {
      Observer observer;
      synchronized (this) {
        observer = this.observer;
      }
      if (observer == null) return;
      Buffer it = waiting.remove();
      waitingBytes -= it.data.remaining();
      observer.onMessage(it);
    }
  }
}
