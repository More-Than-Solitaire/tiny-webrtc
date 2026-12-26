package org.webrtc;

import androidx.annotation.IntDef;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** How much the packets of an {@link RtpParameters.Encoding} matter; in Google's library, this is made from native code */
@IntDef({Priority.VERY_LOW, Priority.LOW, Priority.MEDIUM, Priority.HIGH})
@Retention(RetentionPolicy.SOURCE)
public @interface Priority {
  int VERY_LOW = 0;
  int LOW = 1;
  int MEDIUM = 2;
  int HIGH = 3;
}
