package org.webrtc;

import androidx.annotation.Nullable;
import org.morethansolitaire.tinywebrtc.engine.RtcCryptor;

/**
 * Encrypts what an {@link RtpSender} sends, or decrypts what an {@link RtpReceiver} receives; see {@link FrameCryptorFactory}. Nobody has reviewed how yet. A new one lets nothing through until
 * {@link #setEnabled} was called. Any thread may call this.
 */
public class FrameCryptor {
  /** Hears how it goes; called on the factory's thread */
  public interface Observer {
    /**
     * It's {@code newState} now, for {@code participantId}, as given to {@link FrameCryptorFactory}. It's told after each {@link FrameCryptor#setEnabled}, so {@link FrameCryptionState#OK} says that
     * from now on nothing goes out that isn't encrypted.
     */
    void onFrameCryptionStateChanged(String participantId, FrameCryptionState newState);
  }

  /** How it goes */
  public enum FrameCryptionState {
    /** Nothing came through yet; never told */
    NEW,
    /** Frames are encrypted, or decrypted */
    OK,
    /** Frames can't be encrypted, such as those of a codec other than VP8, VP9, H.264 and Opus, and aren't sent */
    ENCRYPTIONFAILED,
    /** Frames can't be decrypted, more in a row than the key provider allows, and aren't played */
    DECRYPTIONFAILED,
    /** There's no key with the index that's needed, so nothing is sent, or played */
    MISSINGKEY,
    /** The other side went on to a further key by itself, and so did this one */
    KEYRATCHETED,
    /** What encrypts failed, and nothing is sent or played any more; the log says why */
    INTERNALERROR,
  }

  /** Does it */
  final RtcCryptor its;

  /** Whose keys it takes, and where from */
  final String participantId;
  private final FrameCryptorKeyProvider keys;

  /** Whether the app still may use this */
  private final Handle handle = new Handle("FrameCryptor");

  /** What the app set last */
  private volatile boolean isEnabled;
  private volatile int keyIndex;

  /** Throws an {@link UnsupportedOperationException}; {@link FrameCryptorFactory} makes them */
  public FrameCryptor(long nativeFrameCryptor) {
    throw Unavailable.refuse("native FrameCryptor", "there's no native code");
  }

  /** Stands for {@code its}, with the keys of {@code participantId} */
  FrameCryptor(RtcCryptor its, String participantId, FrameCryptorKeyProvider keys) {
    this.its = its;
    this.participantId = participantId;
    this.keys = keys;
    listen(null);
    keys.add(this);
  }

  /** Hears {@code its}, for {@code observer} if there's one */
  private void listen(@Nullable Observer observer) {
    its.setListener(new RtcCryptor.Listener() {
      @Override
      public void onState(String state) {
        if (observer != null) observer.onFrameCryptionStateChanged(participantId, FrameCryptionState.valueOf(state));
      }

      @Override
      public void onRatcheted(int index, int steps) {
        keys.follow(FrameCryptor.this, index, steps);
      }
    });
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativeFrameCryptor() {
    throw Unavailable.refuse("native FrameCryptor", "there's no native code");
  }

  /**
   * Encrypts, or decrypts, from now on if {@code enabled}, and otherwise sends and plays everything as it is, unless the key provider says to discard that. Switched on after it was off, what's on its
   * way to the web view still goes out as it is, for some ms, until the observer hears {@link FrameCryptionState#OK}.
   */
  public void setEnabled(boolean enabled) {
    handle.check();
    isEnabled = enabled;
    if (!enabled && !keys.drops) Unavailable.warn("A FrameCryptor was switched off, so what it sends isn't encrypted");
    its.turn(enabled);
  }

  /** Whether it's switched on, which it isn't at first */
  public boolean isEnabled() {
    handle.check();
    return isEnabled;
  }

  /** Which key it encrypts with, 0 at first */
  public int getKeyIndex() {
    handle.check();
    return keyIndex;
  }

  /** Encrypts with the key {@code index} from now on; what's received says itself which one it needs */
  public void setKeyIndex(int index) {
    handle.check();
    keyIndex = index;
    its.use(index);
  }

  /** Tells {@code observer} how it goes, or nobody any more if it's null */
  public void setObserver(@Nullable Observer observer) {
    handle.check();
    listen(observer);
  }

  /** Gives this object up. What's sent and received goes on through it as it was, never back to being sent as it is. */
  public void dispose() {
    handle.check();
    handle.dispose();
  }
}
