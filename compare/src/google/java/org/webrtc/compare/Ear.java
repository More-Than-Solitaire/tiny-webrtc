package org.webrtc.compare;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import org.webrtc.AudioTrack;
import org.webrtc.AudioTrackSink;

/** Measures how long each tone is that {@link Peer} hears, with Google's library, which hands over the very samples it would play */
final class Ear implements AudioTrackSink {
  /** How many pieces of a second are looked at by themselves */
  private static final int PIECES = 500;

  /** How many of them have to be quiet, so that a tone is over: 60 ms, as a busy device gets a tone in pieces, and there are some 110 between two */
  private static final int REST = 30;

  /** The length of each tone so far, in pieces; guarded by this */
  private final List<Integer> all = new ArrayList<>();

  /** How many pieces the tone has that's heard now, and how many were quiet since; guarded by this */
  private int loud, quiet;

  /** Listens to {@code track} from now on */
  Ear(AudioTrack track) {
    track.addSink(this);
  }

  @Override
  public synchronized void onData(ByteBuffer data, int bits, int rate, int channels, int frames, long time) {
    data.order(ByteOrder.LITTLE_ENDIAN);
    int size = rate / PIECES;
    for (int from = 0; from + size <= frames; from += size) {
      int most = 0;
      for (int i = from; i < from + size; i++) most = Math.max(most, Math.abs(data.getShort(data.position() + 2 * i * channels)));
      if (most > 300) {
        loud += quiet + 1;
        quiet = 0;
      } else if (loud > 0 && ++quiet == REST) {
        all.add(loud);
        loud = quiet = 0;
      }
    }
  }

  /** The length of each tone that's over, in ms, with spaces between them; it begins anew then */
  synchronized String heard() {
    StringBuilder text = new StringBuilder();
    for (int it : all) text.append(text.length() == 0 ? "" : " ").append(it * 1000 / PIECES);
    all.clear();
    return text.toString();
  }
}
