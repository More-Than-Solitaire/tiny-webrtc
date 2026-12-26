package org.webrtc;

/** A microphone that nobody speaks into: in here, as only this package can reach the page of tiny-webrtc-compat */
public final class MadeUp {
  private MadeUp() {}

  /** Has the page of {@code connection} give a tone instead of the microphone */
  public static void microphone(PeerConnection connection) {
    connection.page().run("window.made = new AudioContext(); navigator.mediaDevices.getUserMedia = async () => {"
        + " const tone = made.createOscillator(), out = made.createMediaStreamDestination(); tone.frequency.value = 1000; tone.connect(out); tone.start(); return out.stream; }");
  }
}
