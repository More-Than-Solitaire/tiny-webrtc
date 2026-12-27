package org.webrtc;

import java.util.concurrent.atomic.AtomicInteger;
import org.morethansolitaire.tinywebrtc.Device;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.webrtc.audio.AudioDeviceModule;
import org.webrtc.audio.AudioLink;
import org.webrtc.audio.JavaAudioDeviceModule;

/** The microphone and what's played, for all connections of a factory */
final class Sound implements AudioLink.Factory {
  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** The module the app gave the factory, or null */
  private final AudioLink link;

  /** How many tracks the app made */
  private final AtomicInteger made = new AtomicInteger();

  /** The factory's page, or null before the first connection; guarded by this */
  private FactoryPage page;

  /** The page that has the microphone open, or null; only used on the factory's thread */
  private FactoryPage recording;

  /** Whether the app muted the microphone, and what's played; guarded by this */
  private boolean microphone, speaker;

  /** The sound of a factory that the app gave {@code module}, or null */
  Sound(AudioDeviceModule module) {
    link = module == null ? null : AudioLink.of((JavaAudioDeviceModule) module);
    if (link != null) link.add(this);
  }

  /** A number for a track of the app's, which no other one of the factory has */
  int number() {
    return made.incrementAndGet();
  }

  /** The factory has {@code page} from now on */
  synchronized void in(FactoryPage page) {
    this.page = page;
    tellMuted();
  }

  @Override
  public synchronized void mute(boolean microphone, boolean speaker) {
    this.microphone = microphone;
    this.speaker = speaker;
    tellMuted();
  }

  /** Has the page know what's muted */
  private void tellMuted() {
    if (page != null) page.run("muteMicrophone(" + microphone + "); mutePlaying(" + speaker + ")");
  }

  /** Tells the app that the microphone is closed, if {@code page} had it open; on the factory's thread */
  void stopped(FactoryPage page) {
    if (recording != page) return;
    recording = null;
    if (link != null) link.recording(false);
  }

  /** {@code page} is gone because of {@code reason}, which it can't say itself, and with it the microphone if that was open; on the factory's thread */
  void gone(FactoryPage page, String reason) {
    if (recording != page) return;
    if (link != null) link.lost(reason);
    stopped(page);
  }

  /** Follows what {@code from} says of the microphone; on the factory's thread */
  void onPosted(FactoryPage from, String type, String value) {
    switch (type) {
      case "recording":
        if (Boolean.parseBoolean(value)) {
          recording = from;
          if (link != null) link.recording(true);
        } else {
          stopped(from);
        }
        break;
      case "refused": {
        String why = from.refusal(Device.MICROPHONE);
        String reason = "The microphone couldn't be opened: " + (why == null ? value : why);
        Logging.e(TAG, reason);
        if (link != null) link.refused(reason);
        break;
      }
      case "lost":
        Logging.e(TAG, "The microphone was lost: " + value);
        if (link != null) link.lost(value);
        break;
      case "silenced":
        Logging.w(TAG, "Android gives silence instead of the microphone, as it does in the background or while another app records");
        break;
      default:
        throw new IllegalStateException(type);
    }
  }
}
