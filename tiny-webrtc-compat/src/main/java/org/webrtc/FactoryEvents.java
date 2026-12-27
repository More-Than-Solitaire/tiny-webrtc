package org.webrtc;

import androidx.annotation.Nullable;
import org.morethansolitaire.tinywebrtc.engine.RtcEngine;
import org.webrtc.audio.AudioDeviceModule;
import org.webrtc.audio.AudioLink;
import org.webrtc.audio.JavaAudioDeviceModule;

/** Tells the app's {@link AudioDeviceModule} and renderers what the engine of a factory says */
final class FactoryEvents implements RtcEngine.Events {
  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** The module the app gave the factory, or null */
  @Nullable final AudioLink link;

  /** Waits for what the web view can encode and decode; set right after the engine is made */
  Codecs codecs;

  /** Those of a factory that the app gave {@code module}, or null */
  FactoryEvents(@Nullable AudioDeviceModule module) {
    link = module == null ? null : AudioLink.of((JavaAudioDeviceModule) module);
  }

  @Override
  public void onMicrophone(boolean isOpen) {
    if (link != null) link.recording(isOpen);
  }

  @Override
  public void onMicrophoneRefused(String reason) {
    if (link != null) link.refused(reason);
  }

  @Override
  public void onMicrophoneLost(String reason) {
    if (link != null) link.lost(reason);
  }

  @Override
  public void onShown(int number, int width, int height) {
    SurfaceViewRenderer.shown(number, width, height);
  }

  @Override
  public void onCodecs() {
    codecs.changed();
  }

  @Override
  public void onProblem(String text, boolean isError) {
    if (isError) Logging.e(TAG, text); else Logging.w(TAG, text);
  }
}
