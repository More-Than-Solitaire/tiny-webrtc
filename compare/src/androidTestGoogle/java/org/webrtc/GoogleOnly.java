package org.webrtc;

/** What Google's tests load, which is what the published library is called */
class TestConstants {
  public static final String NATIVE_LIBRARY = "jingle_peerconnection_so";
}

/** Google's library has no web view, and so none of an old one's limits */
class WebViewVersion {
  /** Newer than any */
  static int get() {
    return Integer.MAX_VALUE;
  }
}
