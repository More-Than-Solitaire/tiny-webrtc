package org.webrtc;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.morethansolitaire.tinywebrtc.engine.RtcCryptorRules;

/** The keys of {@link FrameCryptor}s: some of each participant's own, or the same for all. {@link FrameCryptorFactory} makes it. Any thread may call this. */
public class FrameCryptorKeyProvider {
  /** The keys of one participant, by their index, null where there's none, and the index of the last one that was set */
  private static class Ring {
    byte[][] keys;
    int last;

    Ring(int size) {
      keys = new byte[size][];
    }

    /** Where {@code index} is, which goes round, or is the last one below 0 */
    int at(int index) {
      return index < 0 ? last : index % keys.length;
    }
  }

  /** What the rings of all participants start from, if they share their keys */
  private final Ring shared;

  /** The others, by the participant */
  private final Map<String, Ring> rings = new HashMap<>();

  /** Who needed to know of new keys so far; see {@link #cryptors()} */
  private final List<FrameCryptor> cryptors = new ArrayList<>();

  /** How everybody goes about it */
  private final byte[] salt;
  private final int window;
  private final int tolerance;
  private final int size;

  /** Whether nothing goes through a cryptor that's switched off */
  final boolean drops;

  /** What frames end with that aren't encrypted and are played all the same */
  private byte[] trailer;

  /** Whether the app still may use this */
  private final Handle handle = new Handle("FrameCryptorKeyProvider");

  /** Throws an {@link UnsupportedOperationException}; {@link FrameCryptorFactory} makes them */
  public FrameCryptorKeyProvider(long nativeKeyProvider) {
    throw Unavailable.refuse("native FrameCryptorKeyProvider", "there's no native code");
  }

  /** See {@link FrameCryptorFactory#createFrameCryptorKeyProvider} */
  FrameCryptorKeyProvider(boolean isShared, byte[] salt, int window, byte[] trailer, int tolerance, int size, boolean drops) {
    this.salt = salt.clone();
    this.window = window;
    this.trailer = trailer == null ? new byte[0] : trailer.clone();
    this.tolerance = tolerance;
    this.size = size <= 0 ? 16 : Math.min(size, 255);
    this.drops = drops;
    shared = isShared ? new Ring(this.size) : null;
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativeKeyProvider() {
    throw Unavailable.refuse("native FrameCryptorKeyProvider", "there's no native code");
  }

  /** Has everybody use {@code key} as the key {@code index}; false if they don't share their keys */
  public synchronized boolean setSharedKey(int index, byte[] key) {
    handle.check();
    if (shared == null) return false;
    set(null, shared, index, key.clone());
    return true;
  }

  /** The next key after the shared one with this {@code index}, which everybody uses from now on in its place; empty if there's none */
  public synchronized byte[] ratchetSharedKey(int index) {
    handle.check();
    return ratchet(null, shared, index);
  }

  /** The shared key {@code index}, or empty if there's none */
  public synchronized byte[] exportSharedKey(int index) {
    handle.check();
    return export(shared, index);
  }

  /** Has {@code participantId} use {@code key} as the key {@code index}; always true */
  public synchronized boolean setKey(String participantId, int index, byte[] key) {
    handle.check();
    set(participantId, ring(participantId), index, key.clone());
    return true;
  }

  /** The next key after that of {@code participantId} with this {@code index}, which it uses from now on in its place; empty if there's none */
  public synchronized byte[] ratchetKey(String participantId, int index) {
    handle.check();
    return ratchet(participantId, rings.get(participantId), index);
  }

  /** The key {@code index} of {@code participantId}, or empty if there's none */
  public synchronized byte[] exportKey(String participantId, int index) {
    handle.check();
    return export(rings.get(participantId), index);
  }

  /**
   * Has frames that end with {@code sifTrailer} be played though they aren't encrypted, such as silence that a server puts in; none if it's empty. Any server that knows it can have anything played that
   * way.
   */
  public synchronized void setSifTrailer(byte[] sifTrailer) {
    handle.check();
    trailer = sifTrailer.clone();
    for (FrameCryptor it : cryptors()) it.its.setTrailer(trailer);
  }

  /**
   * Gives this object up. Cryptors that have its keys go on with them, and connections that encrypt go on doing so. Those made after the last key provider was disposed of don't, so they send and play
   * everything as it is.
   */
  public synchronized void dispose() {
    handle.check();
    if (handle.dispose()) FrameCryptorFactory.forget();
  }

  /** How a new cryptor goes about it */
  synchronized RtcCryptorRules rules() {
    handle.check();
    return new RtcCryptorRules(salt, window, tolerance, trailer, drops);
  }

  /** Who needs to know of new keys now, as people come and go in a long call */
  List<FrameCryptor> cryptors() {
    for (int i = cryptors.size() - 1; i >= 0; i--) if (cryptors.get(i).its.isOver()) cryptors.remove(i);
    return cryptors;
  }

  /** Has {@code cryptor} get the keys there are, and those that come */
  synchronized void add(FrameCryptor cryptor) {
    cryptors().add(cryptor);
    byte[][] keys = ring(cryptor.participantId).keys;
    for (int i = 0; i < keys.length; i++) if (keys[i] != null) cryptor.its.setKey(i, keys[i]);
  }

  /** The other side of {@code cryptor} went on {@code steps} keys from the one with this {@code index}, and it did too, so its participant's others have to */
  void follow(FrameCryptor cryptor, int index, int steps) {
    // each step takes a while
    new Thread(() -> {
      synchronized (this) {
        Ring ring = ring(cryptor.participantId);
        byte[] key = ring.keys[index % ring.keys.length];
        for (int i = 0; i < steps && key != null; i++) key = next(key);
        if (key != null) set(cryptor.participantId, ring, index, key);
      }
    }).start();
  }

  /** The keys of {@code participantId}, which start as the shared ones */
  private Ring ring(String participantId) {
    Ring it = rings.get(participantId);
    if (it != null) return it;
    it = new Ring(size);
    if (shared != null) {
      it.keys = shared.keys.clone();
      it.last = shared.last;
    }
    rings.put(participantId, it);
    return it;
  }

  /** Puts {@code key} into {@code ring}, that of {@code participantId} or, if that's null, the shared one, and so into all, and tells whom it's for */
  private void set(String participantId, Ring ring, int index, byte[] key) {
    int at = ring.at(index);
    ring.keys[at] = key;
    ring.last = at;
    if (participantId == null) {
      for (Ring it : rings.values()) {
        it.keys[at] = key;
        it.last = at;
      }
    }
    for (FrameCryptor it : cryptors()) if (participantId == null || participantId.equals(it.participantId)) it.its.setKey(at, key);
  }

  private byte[] ratchet(String participantId, Ring ring, int index) {
    if (ring == null || ring.keys[ring.at(index)] == null) return new byte[0];
    byte[] key = next(ring.keys[ring.at(index)]);
    set(participantId, ring, index, key);
    return key.clone();
  }

  private static byte[] export(Ring ring, int index) {
    byte[] key = ring == null ? null : ring.keys[ring.at(index)];
    return key == null ? new byte[0] : key.clone();
  }

  /** The key after {@code key}: PBKDF2 with SHA-256, 100,000 rounds and 256 bits, which is one block. Android's own takes text for the key, and that isn't always one. */
  private byte[] next(byte[] key) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      mac.update(salt);
      byte[] round = mac.doFinal(new byte[] {0, 0, 0, 1});
      byte[] all = round.clone();
      for (int i = 1; i < 100_000; i++) {
        round = mac.doFinal(round);
        for (int at = 0; at < all.length; at++) all[at] ^= round[at];
      }
      return all;
    } catch (GeneralSecurityException e) {
      // every Android has it
      throw new IllegalStateException(e);
    }
  }
}
