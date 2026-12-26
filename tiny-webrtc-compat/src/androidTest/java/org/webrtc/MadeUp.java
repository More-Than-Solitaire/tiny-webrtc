package org.webrtc;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import androidx.test.platform.app.InstrumentationRegistry;

/** Devices that are made up in the page, for Google's tests on a phone, where nothing real may be recorded */
final class MadeUp {
  /** Silence instead of the microphone, and a changing color instead of each camera */
  private static final String DEVICES = "navigator.mediaDevices.enumerateDevices = async () => [];\n"
      + "navigator.mediaDevices.getUserMedia = async (asks) => {\n"
      + "  if (asks.audio) {\n"
      // without anything to play, there would be no packets
      + "    const context = new AudioContext(), tone = context.createOscillator(), silence = context.createGain(), out = context.createMediaStreamDestination();\n"
      + "    silence.gain.value = 0; tone.connect(silence); silence.connect(out); tone.start(); return out.stream;\n"
      + "  }\n"
      + "  const canvas = document.createElement('canvas'), pen = canvas.getContext('2d'); let k = 0;\n"
      + "  canvas.width = asks.video.width.ideal; canvas.height = asks.video.height.ideal;\n"
      + "  const draw = () => { pen.fillStyle = 'hsl(' + k++ % 360 + ',100%,50%)'; pen.fillRect(0, 0, canvas.width, canvas.height); };\n"
      + "  draw(); const stream = canvas.captureStream(20), track = stream.getVideoTracks()[0];\n"
      + "  const timer = setInterval(() => { if (track.readyState === 'ended') clearInterval(timer); else draw(); }, 50); return stream;\n"
      + "};";

  /** Not for objects */
  private MadeUp() {}

  /** Has {@code factory} use them, unless the app may use the real ones, as it may in an emulator, where those are made up as well */
  static void devices(PeerConnectionFactory factory) {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    boolean isAllowed = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    if (!isAllowed) factory.page().run(DEVICES);
  }
}
