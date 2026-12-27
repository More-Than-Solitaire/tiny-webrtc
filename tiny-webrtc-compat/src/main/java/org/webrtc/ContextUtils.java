package org.webrtc;

import android.content.Context;

/** Knows the app's context, which {@link PeerConnectionFactory#initialize} got */
public class ContextUtils {
  /** Sets it; {@link PeerConnectionFactory#initialize} does that as well */
  public static void initialize(Context applicationContext) {
    if (applicationContext == null) throw new IllegalArgumentException("Application context cannot be null for ContextUtils.initialize.");
    PeerConnectionFactory.setContext(applicationContext);
  }

  /** The app's context, or null before {@link PeerConnectionFactory#initialize} */
  public static Context getApplicationContext() {
    return PeerConnectionFactory.getContext();
  }
}
