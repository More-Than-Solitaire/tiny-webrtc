package org.webrtc;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The codecs of the web view, which the factories of Google's library stand for here */
final class WebCodecs {
  /** The factories of Google's library */
  private static final List<Class<?>> KNOWN = Arrays.asList(DefaultVideoEncoderFactory.class, SoftwareVideoEncoderFactory.class, HardwareVideoEncoderFactory.class,
      DefaultVideoDecoderFactory.class, SoftwareVideoDecoderFactory.class, HardwareVideoDecoderFactory.class);

  /** Not for objects */
  private WebCodecs() {}

  /** Those that every web view has; many have more, such as H.264, which only the descriptions tell */
  static VideoCodecInfo[] all() {
    return new VideoCodecInfo[] {new VideoCodecInfo("VP8", Collections.emptyMap()), new VideoCodecInfo("VP9", Collections.emptyMap())};
  }

  /** Whether {@code factory} is one of Google's, and not one that an app made of it, whose codecs would never be used */
  static boolean isKnown(Object factory) {
    return KNOWN.contains(factory.getClass());
  }

  /** What to throw if an app wants to encode or decode something by itself */
  static UnsupportedOperationException refusal() {
    return Unavailable.refuse("VideoEncoder and no VideoDecoder", "the web view encodes and decodes by itself");
  }
}
