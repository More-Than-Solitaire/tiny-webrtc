package org.webrtc;

import android.content.pm.PackageInfo;
import android.os.Build;
import android.webkit.WebView;

/**
 * Encrypts audio and video from device to device, in LiveKit's format, as {@code stream-webrtc-android} has it. <b>Nobody has reviewed it yet.</b> It takes a web view with Chrome 109.
 *
 * <p>Unlike there, nothing goes out by itself that isn't encrypted: while there's a key provider that isn't disposed of, every connection that any factory makes sends and plays only what goes through a
 * {@link FrameCryptor} that was switched on, or switched off by the app, for as long as that connection is there. A track that's meant to go out as it is needs one that's switched off.
 */
public class FrameCryptorFactory {
  /** The first Chrome that can */
  private static final int FIRST = 109;

  /** How many key providers there are that aren't disposed of; guarded by the class */
  private static int providers;

  /** Whether there's one, so that a connection that's made now has to encrypt */
  static synchronized boolean isAskedFor() {
    return providers > 0;
  }

  /** The app gave a key provider up, for the first time */
  static synchronized void forget() {
    providers--;
  }

  /**
   * Holds the keys. It has to be there before the connections, and until {@link FrameCryptorKeyProvider#dispose} all that are made encrypt.
   *
   * @param sharedKey whether all participants have the same keys
   * @param ratchetSalt what keys are derived with, which is the same for everybody
   * @param ratchetWindowSize how many keys further a receiver looks for one that fits, each made from the one before, or 0
   * @param uncryptedMagicBytes see {@link FrameCryptorKeyProvider#setSifTrailer}
   * @param failureTolerance after how many failures in a row a receiver gives up on a key, or -1 for never
   * @param keyRingSize how many keys a participant can have, from 1 to 255
   * @param discardFrameWhenCryptorNotReady whether nothing is sent and played while a cryptor is switched off, instead of everything as it is
   * @throws UnsupportedOperationException if the web view is too old, or doesn't say how old, as before Android 8
   */
  public static FrameCryptorKeyProvider createFrameCryptorKeyProvider(boolean sharedKey, byte[] ratchetSalt, int ratchetWindowSize, byte[] uncryptedMagicBytes, int failureTolerance,
      int keyRingSize, boolean discardFrameWhenCryptorNotReady) {
    int version = version();
    if (version < FIRST) throw Unavailable.refuse("FrameCryptor", "it takes a web view with Chrome " + FIRST + ", and this one has " + (version == 0 ? "an unknown one" : version));
    Unavailable.ignore("Encryption with a FrameCryptor", "connections made while there's a key provider send and play nothing that doesn't go through one, switched on or off");
    FrameCryptorKeyProvider made =
        new FrameCryptorKeyProvider(sharedKey, ratchetSalt, ratchetWindowSize, uncryptedMagicBytes, failureTolerance, keyRingSize, discardFrameWhenCryptorNotReady);
    // only now, as nobody could dispose of one that wasn't made
    synchronized (FrameCryptorFactory.class) {
      providers++;
    }
    return made;
  }

  /**
   * Has what {@code rtpSender} sends go through a new cryptor, with the keys of {@code participantId}; the one before is out of use
   *
   * @throws IllegalStateException if its connection was made without a key provider being there. If the connection is over, also by itself, nothing goes through the cryptor, and it does nothing
   */
  public static FrameCryptor createFrameCryptorForRtpSender(PeerConnectionFactory factory, RtpSender rtpSender, String participantId, FrameCryptorAlgorithm algorithm,
      FrameCryptorKeyProvider keyProvider) {
    return new FrameCryptor(rtpSender.its.encrypt(keyProvider.rules()), participantId, keyProvider);
  }

  /**
   * Has what {@code rtpReceiver} receives go through a new cryptor, with the keys of {@code participantId}; the one before is out of use
   *
   * @throws IllegalStateException if its connection was made without a key provider being there. If the connection is over, also by itself, nothing goes through the cryptor, and it does nothing
   */
  public static FrameCryptor createFrameCryptorForRtpReceiver(PeerConnectionFactory factory, RtpReceiver rtpReceiver, String participantId, FrameCryptorAlgorithm algorithm,
      FrameCryptorKeyProvider keyProvider) {
    return new FrameCryptor(rtpReceiver.its.decrypt(keyProvider.rules()), participantId, keyProvider);
  }

  /** The web view's Chrome, or 0 if it doesn't say */
  private static int version() {
    PackageInfo it = Build.VERSION.SDK_INT < 26 ? null : WebView.getCurrentWebViewPackage();
    String name = it == null ? null : it.versionName;
    int end = name == null ? -1 : name.indexOf('.');
    try {
      return end < 0 ? 0 : Integer.parseInt(name.substring(0, end));
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}
