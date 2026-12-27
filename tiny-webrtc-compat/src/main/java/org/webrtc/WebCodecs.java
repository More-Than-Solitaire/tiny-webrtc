package org.webrtc;

import java.util.Collections;

/** The codecs of the web view, which the factories of Google's library stand for here */
final class WebCodecs {
  /** A factory of Google's library that stands for what the web view has. An interface and no list of them, so that an app only gets the ones it uses. */
  interface Own {
    /** Its class, and not one that an app made of it, whose codecs would never be used */
    Class<?> itself();
  }

  /** Not for objects */
  private WebCodecs() {}

  /** Those that every web view has; many have more, such as H.264, which only the descriptions tell */
  static VideoCodecInfo[] all() {
    return new VideoCodecInfo[] {new VideoCodecInfo("VP8", Collections.emptyMap()), new VideoCodecInfo("VP9", Collections.emptyMap())};
  }

  /** Whether {@code factory} is one of Google's, see {@link Own} */
  static boolean isKnown(Object factory) {
    return factory instanceof Own && ((Own) factory).itself() == factory.getClass();
  }

  /** What to throw if an app wants to encode or decode something by itself */
  static UnsupportedOperationException refusal() {
    return Unavailable.refuse("VideoEncoder and no VideoDecoder", "the web view encodes and decodes by itself");
  }
}
