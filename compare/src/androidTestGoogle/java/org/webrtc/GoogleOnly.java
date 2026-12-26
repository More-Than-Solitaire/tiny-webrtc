package org.webrtc;

import static org.junit.Assume.assumeTrue;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import androidx.test.platform.app.InstrumentationRegistry;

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

/** Google's library can only use real devices */
class MadeUp {
  /** Skips the test unless the app may use them, as in an emulator */
  static void devices(PeerConnectionFactory factory) {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    for (String it : new String[] {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}) {
      assumeTrue("Nothing real may be recorded", context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED);
    }
  }
}
