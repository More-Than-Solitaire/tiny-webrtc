package org.webrtc;

/** Takes back what a key provider asks for, which counts for all connections of the app from then on, and so for those of the next test */
public class Encryption {
  /** Has new factories make connections as if there had never been a key provider */
  public static void forget() {
    FrameCryptorFactory.isAskedFor = false;
  }
}
