package org.webrtc.compare;

import org.webrtc.AudioTrack;

/** Would measure what {@link Peer} hears, but with tiny-webrtc-compat, only the page has the sound, so tests have Google's side listen */
final class Ear {
  /** Throws, see above */
  Ear(AudioTrack track) {
    throw new UnsupportedOperationException("Only the page has the sound");
  }

  /** Never comes to it */
  String heard() {
    return "";
  }
}
