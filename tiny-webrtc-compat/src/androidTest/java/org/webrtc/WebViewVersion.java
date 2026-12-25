package org.webrtc;

import android.webkit.WebSettings;
import androidx.test.platform.app.InstrumentationRegistry;

/** What the tests need to know about the web view */
class WebViewVersion {
  /** The version of Chrome it has; those of Android 9 and 10 are from 2018 and 2019 if they're never updated */
  static int get() {
    String agent = WebSettings.getDefaultUserAgent(InstrumentationRegistry.getInstrumentation().getTargetContext());
    return Integer.parseInt(agent.replaceFirst(".*Chrome/(\\d+).*", "$1"));
  }
}
