package org.webrtc;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** What Google's library has and this one doesn't */
final class Unavailable {
  /** What the log says for it all */
  private static final String TAG = "tiny-webrtc";

  /** What was logged already; tests start anew */
  static final Set<String> told = Collections.synchronizedSet(new HashSet<>());

  /** Not for objects */
  private Unavailable() {}

  /** What to throw for {@code what}, as going on without it would break the app without a word; {@code why} is the rest of the sentence */
  static UnsupportedOperationException refuse(String what, String why) {
    return new UnsupportedOperationException("tiny-webrtc-compat has no " + what + ": " + why);
  }

  /** Logs {@code what}, the first time only */
  static void warn(String what) {
    if (told.add(what)) Logging.w(TAG, what);
  }

  /** Logs, the first time only, that {@code what} isn't as in Google's library; {@code instead} says what happens */
  static void ignore(String what, String instead) {
    if (told.add(what)) Logging.w(TAG, "Not as in Google's library: " + what + ": " + instead);
  }
}
