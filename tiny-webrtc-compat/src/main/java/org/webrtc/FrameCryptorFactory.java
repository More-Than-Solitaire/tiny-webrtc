package org.webrtc;

import android.content.pm.PackageInfo;
import android.os.Build;
import android.webkit.WebView;

/**
 * Encrypts audio and video from device to device, in LiveKit's format, as {@code stream-webrtc-android} has it. <b>Nobody has reviewed it yet.</b> It takes a web view with Chrome 109.
 *
 * <p>Unlike there, nothing goes out by itself that isn't encrypted: once there's a key provider, every connection that any factory makes sends and plays only what goes through a {@link FrameCryptor} that was
 * switched on, or switched off by the app. A track that's meant to go out as it is needs one that's switched off. That holds until the app's process ends.
 */
public class FrameCryptorFactory {
  /** The first Chrome that can */
  private static final int FIRST = 109;

  /** Whether the app has a key provider, so that all connections from then on encrypt */
  static volatile boolean isAskedFor;

  /**
   * Holds the keys. It has to be there before the connections.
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
    isAskedFor = true;
    Unavailable.ignore("Encryption with a FrameCryptor", "connections made from now on send and play nothing that doesn't go through one, switched on or off");
    return new FrameCryptorKeyProvider(sharedKey, ratchetSalt, ratchetWindowSize, uncryptedMagicBytes, failureTolerance, keyRingSize, discardFrameWhenCryptorNotReady);
  }

  /**
   * Has what {@code rtpSender} sends go through a new cryptor, with the keys of {@code participantId}; the one before is out of use
   *
   * @throws IllegalStateException if its connection was made before the first key provider, or is closed
   */
  public static FrameCryptor createFrameCryptorForRtpSender(PeerConnectionFactory factory, RtpSender rtpSender, String participantId, FrameCryptorAlgorithm algorithm,
      FrameCryptorKeyProvider keyProvider) {
    return new FrameCryptor(rtpSender.its.encrypt(keyProvider.rules()), participantId, keyProvider);
  }

  /**
   * Has what {@code rtpReceiver} receives go through a new cryptor, with the keys of {@code participantId}; the one before is out of use
   *
   * @throws IllegalStateException if its connection was made before the first key provider, or is closed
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
