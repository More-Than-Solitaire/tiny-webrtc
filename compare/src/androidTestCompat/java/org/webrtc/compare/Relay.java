package org.webrtc.compare;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;

/** Stands between two sides on this device, and loses their messages for a moment, as a bad network does. Each side only gets the relay's candidate for the other. */
final class Relay implements AutoCloseable {
  /** What's larger than this carries messages, in bytes; the rest is what connects both sides and answers them */
  private static final int LARGE = 600;

  /** How many large packets get through before the outage */
  private final int before;

  /** For how long none does then, in ms */
  private final long outageMs;

  /** What stands for each side */
  private final DatagramSocket[] sockets = {new DatagramSocket(), new DatagramSocket()};

  /** Where each side really is, or null while that's not known */
  private final InetSocketAddress[] places = new InetSocketAddress[2];

  /** How many large packets came so far; guarded by this */
  private int large;

  /** When the outage began, as {@link System#nanoTime}; guarded by this */
  private long since;

  /** How many packets were lost; guarded by this */
  private int lost;

  /** One that loses each large packet for {@code outageMs} once {@code before} of them got through */
  Relay(int before, long outageMs) throws IOException {
    this.before = before;
    this.outageMs = outageMs;
    for (int i = 0; i < 2; i++) {
      // the relay itself has to keep up
      sockets[i].setReceiveBufferSize(4 << 20);
      int side = i;
      new Thread(() -> forward(side), "relay " + i).start();
    }
  }

  /** The candidate of {@code side}, 0 or 1, as the other one gets it, or null for one it doesn't get */
  synchronized String candidate(int side, String sdp) {
    String[] it = sdp.split(" ");
    // address and port are the fifth and sixth word; one per side is enough
    if (places[side] != null || !it[2].equalsIgnoreCase("udp") || it[4].contains(":") || !sdp.contains("typ host")) return null;
    places[side] = new InetSocketAddress(it[4], Integer.parseInt(it[5]));
    it[5] = String.valueOf(sockets[side].getLocalPort());
    return String.join(" ", it);
  }

  /** How many packets were lost */
  synchronized int lost() {
    return lost;
  }

  /** Whether a packet of {@code length} bytes is lost */
  private synchronized boolean loses(int length) {
    if (length <= LARGE || ++large <= before) return false;
    if (lost == 0) since = System.nanoTime();
    if (System.nanoTime() - since > outageMs * 1_000_000) return false;
    lost++;
    return true;
  }

  /** Hands what comes for {@code side} on to it, from what stands for the other one, until it's closed */
  private void forward(int side) {
    DatagramPacket packet = new DatagramPacket(new byte[2048], 2048);
    while (true) {
      try {
        packet.setLength(2048);
        sockets[side].receive(packet);
        InetSocketAddress place;
        synchronized (this) {
          place = places[side];
        }
        if (place == null || loses(packet.getLength())) continue;
        packet.setSocketAddress(place);
        sockets[1 - side].send(packet);
      } catch (IOException e) {
        // the side can be gone already
        if (sockets[side].isClosed()) return;
      }
    }
  }

  @Override
  public void close() {
    for (DatagramSocket it : sockets) it.close();
  }
}
