package org.webrtc;

import java.util.Collections;

/** The codecs of the web view, which the factories of Google's library stand for here */
final class WebCodecs {
  /** Not for objects */
  private WebCodecs() {}

  /** Those that every web view has; many have more, such as H.264, which only the descriptions tell */
  static VideoCodecInfo[] all() {
    return new VideoCodecInfo[] {new VideoCodecInfo("VP8", Collections.emptyMap()), new VideoCodecInfo("VP9", Collections.emptyMap())};
  }

  /** What to throw if an app wants to encode or decode something by itself */
  static UnsupportedOperationException refusal() {
    return Unavailable.refuse("VideoEncoder and no VideoDecoder", "the web view encodes and decodes by itself");
  }
}
