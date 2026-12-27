package org.webrtc.audio;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import org.morethansolitaire.tinywebrtc.engine.RtcEngine;
import org.webrtc.audio.JavaAudioDeviceModule.AudioRecordErrorCallback;
import org.webrtc.audio.JavaAudioDeviceModule.AudioRecordStateCallback;

/** What a {@link JavaAudioDeviceModule} and the factories that have it know of each other. Only for this library, whose two packages it's between. */
public final class AudioLink {
  /** A factory */
  public interface Factory {
    /** Has all connections send silence and play nothing, or not */
    void mute(boolean microphone, boolean speaker);
  }

  /** Hears what the microphone does */
  interface Listener {
    /** Listens to that of {@code engine} from now on */
    void listenTo(RtcEngine engine);
  }

  /** Hears what's recorded, or null; an interface, so that an app without it gets no code for that */
  private final Listener listener;

  /** Changes what's recorded, or null; an interface for the same reason */
  private final Listener changer;

  /** Hears of problems with the microphone, or null */
  private final AudioRecordErrorCallback errors;

  /** Hears whether the microphone is open, or null */
  private final AudioRecordStateCallback states;

  /** The factories; guarded by this */
  private final Set<Factory> factories = Collections.newSetFromMap(new WeakHashMap<>());

  /** Whether the app muted the microphone, and what it plays; guarded by this */
  private boolean microphone, speaker;

  /** For a module with these callbacks */
  AudioLink(AudioRecordErrorCallback errors, AudioRecordStateCallback states, Listener listener, Listener changer) {
    this.errors = errors;
    this.states = states;
    this.listener = listener;
    this.changer = changer;
  }

  /** That of {@code module} */
  public static AudioLink of(JavaAudioDeviceModule module) {
    return module.link;
  }

  /** Has {@code factory} follow what the app mutes, and the app hear what the microphone of its {@code engine} does, from now on */
  public synchronized void add(Factory factory, RtcEngine engine) {
    if (changer != null) changer.listenTo(engine);
    if (listener != null) listener.listenTo(engine);
    factories.add(factory);
    factory.mute(microphone, speaker);
  }

  /** Mutes the microphone, or doesn't any more */
  synchronized void muteMicrophone(boolean is) {
    microphone = is;
    for (Factory it : factories) it.mute(microphone, speaker);
  }

  /** Mutes what's played, or doesn't any more */
  synchronized void muteSpeaker(boolean is) {
    speaker = is;
    for (Factory it : factories) it.mute(microphone, speaker);
  }

  /** The microphone was opened, or closed */
  public void recording(boolean is) {
    if (states == null) return;
    if (is) states.onWebRtcAudioRecordStart(); else states.onWebRtcAudioRecordStop();
  }

  /** The microphone couldn't be opened because of {@code reason} */
  public void refused(String reason) {
    if (errors != null) errors.onWebRtcAudioRecordInitError(reason);
  }

  /** The microphone was open, and isn't any more because of {@code reason} */
  public void lost(String reason) {
    if (errors != null) errors.onWebRtcAudioRecordError(reason);
  }
}
