package org.webrtc;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.test.platform.app.InstrumentationRegistry;

/**
 * Devices that are made up in the page, for tests on a phone, where nothing real may be recorded. In a folder of its own, as the tests of compare/ need them too, and in this
 * package, as only that can reach the page.
 */
public final class MadeUp {
  /** A tone instead of the microphone, as loud as the page's `loud`, and red instead of each camera, a little different each time */
  private static final String DEVICES = "navigator.mediaDevices.enumerateDevices = async () => [];\n"
      + "navigator.mediaDevices.getUserMedia = async (asks) => {\n"
      + "  if (asks.audio) {\n"
      + "    const context = window.heard = new AudioContext(), tone = context.createOscillator(), volume = context.createGain(), out = context.createMediaStreamDestination();\n"
      + "    volume.gain.value = window.loud; tone.frequency.value = 1000; tone.connect(volume); volume.connect(out); tone.start(); return out.stream;\n"
      + "  }\n"
      + "  const canvas = document.createElement('canvas'), pen = canvas.getContext('2d'); let k = 0;\n"
      + "  canvas.width = asks.video.width.ideal; canvas.height = asks.video.height.ideal;\n"
      + "  const draw = () => { pen.fillStyle = 'hsl(' + k++ % 5 + ',100%,50%)'; pen.fillRect(0, 0, canvas.width, canvas.height); };\n"
      + "  draw(); const stream = canvas.captureStream(20), track = stream.getVideoTracks()[0];\n"
      + "  const timer = setInterval(() => { if (track.readyState === 'ended') clearInterval(timer); else draw(); }, 50); return stream;\n"
      + "};";

  /** Not for objects */
  private MadeUp() {}

  /** Has {@code factory} use them, without a sound, unless the app may use the real ones, as it may in an emulator, where those are made up as well */
  public static void devices(PeerConnectionFactory factory) {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    boolean isAllowed = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    // the emulator of Android 9 ends itself when an app uses its camera like this
    boolean isBroken = Build.VERSION.SDK_INT == Build.VERSION_CODES.P && Build.HARDWARE.equals("ranchu");
    if (!isAllowed || isBroken) factory.page().run("window.loud = 0; " + DEVICES);
  }

  /** Has the page of {@code connection} use them in any case, with a tone that can be heard */
  public static void devices(PeerConnection connection) {
    connection.page().run("window.loud = 1; " + DEVICES);
  }
}
