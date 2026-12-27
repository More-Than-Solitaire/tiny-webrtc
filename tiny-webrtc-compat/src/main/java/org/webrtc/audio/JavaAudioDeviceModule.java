/*
 *  Copyright 2018 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import java.util.Arrays;
import java.util.concurrent.ScheduledExecutorService;
import org.webrtc.Logging;

/** Tells an app how the microphone is doing, and mutes it and what's played. How sound is recorded and played is up to the web view. */
public class JavaAudioDeviceModule implements AudioDeviceModule {
  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** See {@link AudioLink} */
  final AudioLink link;

  /** For the app with this {@code context}, though none is needed */
  public static Builder builder(Context context) {
    return new Builder();
  }

  /** Makes a {@link JavaAudioDeviceModule} */
  public static class Builder {
    /** See {@link #setAudioRecordErrorCallback} */
    private AudioRecordErrorCallback errors;

    /** See {@link #setAudioRecordStateCallback} */
    private AudioRecordStateCallback states;

    /** Whether the log says that changing the microphone's sound is slow, which is once enough */
    private static volatile boolean hasWarned;

    /** See {@link #setAudioRecordDataCallback} */
    private AudioLink.Listener changer;

    /** See {@link #setSamplesReadyCallback} */
    private AudioLink.Listener samples;

    /** The first thing the app set that does nothing here, or null */
    private String ignored;

    /** See {@link JavaAudioDeviceModule#builder} */
    private Builder() {}

    /** Takes note that {@code what} does nothing */
    private Builder ignore(String what) {
      if (ignored == null) ignored = what;
      return this;
    }

    /** Does nothing: the web view has threads of its own */
    public Builder setScheduler(ScheduledExecutorService scheduler) {
      return this;
    }

    /** Does nothing: the web view chooses the rate */
    public Builder setSampleRate(int sampleRate) {
      return ignore("setSampleRate");
    }

    /** Does nothing: the web view chooses the rate */
    public Builder setInputSampleRate(int inputSampleRate) {
      return ignore("setInputSampleRate");
    }

    /** Does nothing: the web view chooses the rate */
    public Builder setOutputSampleRate(int outputSampleRate) {
      return ignore("setOutputSampleRate");
    }

    /** Does nothing: the web view chooses the source */
    public Builder setAudioSource(int audioSource) {
      return ignore("setAudioSource");
    }

    /** Does nothing: the web view chooses the format */
    public Builder setAudioFormat(int audioFormat) {
      return ignore("setAudioFormat");
    }

    /** Never called: there's nothing that hears of what's played */
    public Builder setAudioTrackErrorCallback(AudioTrackErrorCallback audioTrackErrorCallback) {
      return audioTrackErrorCallback == null ? this : ignore("setAudioTrackErrorCallback");
    }

    /** Has {@code audioRecordErrorCallback} hear if the microphone can't be opened, or is lost */
    public Builder setAudioRecordErrorCallback(AudioRecordErrorCallback audioRecordErrorCallback) {
      errors = audioRecordErrorCallback;
      return this;
    }

    /**
     * Has {@code samplesReadyCallback} hear the microphone while it's open, on the factory's thread. That's after the web view took out echo and noise, and not before as with Google's
     * library, and it's silence while the microphone is muted or its track is off.
     */
    public Builder setSamplesReadyCallback(SamplesReadyCallback samplesReadyCallback) {
      samples = samplesReadyCallback == null ? null : engine -> engine.addMicrophoneListener((data, rate, number) -> {
        // 10 ms at a time, as Google's library has it
        int size = rate / 100 * 2;
        for (int from = 0; from + size <= data.length; from += size) {
          byte[] piece = Arrays.copyOfRange(data, from, from + size);
          samplesReadyCallback.onWebRtcAudioRecordSamplesReady(new AudioSamples(AudioFormat.ENCODING_PCM_16BIT, 1, rate, piece));
        }
      });
      return this;
    }

    /**
     * Has {@code audioRecordDataCallback} change what the microphone records before it's sent, as in Stream's version of Google's library. What it changed is all that's ever sent: if it
     * throws, or takes too long, that's silence. Unlike there, it gets the sound after the web view took out echo and noise, which comes some 60 ms later to the other side then, or up to 200
     * on a slow device. The {@link SamplesReadyCallback} hears the changed sound.
     */
    public Builder setAudioRecordDataCallback(AudioRecordDataCallback audioRecordDataCallback) {
      changer = audioRecordDataCallback == null ? null : engine -> {
        if (!hasWarned) {
            Logging.w(TAG, "Slower than in Stream's library: with an AudioRecordDataCallback, the sound goes from the web view to the app and back, so it arrives some 60 to 200 ms later. The app "
                + "gets it after echo and noise were taken out.");
        }
        hasWarned = true;
        VoiceChanger it = new VoiceChanger(audioRecordDataCallback);
        engine.changeMicrophone(it, it);
      };
      return this;
    }

    /** Never called: there's nothing that hears of what's played */
    public Builder setAudioTrackStateCallback(AudioTrackStateCallback audioTrackStateCallback) {
      return audioTrackStateCallback == null ? this : ignore("setAudioTrackStateCallback");
    }

    /** Has {@code audioRecordStateCallback} hear when the microphone is opened and closed */
    public Builder setAudioRecordStateCallback(AudioRecordStateCallback audioRecordStateCallback) {
      states = audioRecordStateCallback;
      return this;
    }

    /** Does nothing: the web view chooses; whether noise is suppressed at all is up to the constraints of the {@code AudioSource} */
    public Builder setUseHardwareNoiseSuppressor(boolean useHardwareNoiseSuppressor) {
      return this;
    }

    /** Does nothing: the web view chooses; whether echo is cancelled at all is up to the constraints of the {@code AudioSource} */
    public Builder setUseHardwareAcousticEchoCanceler(boolean useHardwareAcousticEchoCanceler) {
      return this;
    }

    /** Does nothing: the web view records in mono */
    public Builder setUseStereoInput(boolean useStereoInput) {
      return useStereoInput ? ignore("setUseStereoInput") : this;
    }

    /** Does nothing: the web view plays in stereo if it can */
    public Builder setUseStereoOutput(boolean useStereoOutput) {
      return this;
    }

    /** Does nothing: the web view chooses */
    public Builder setUseLowLatency(boolean useLowLatency) {
      return this;
    }

    /** Does nothing: the web view chooses them */
    public Builder setAudioAttributes(AudioAttributes audioAttributes) {
      return audioAttributes == null ? this : ignore("setAudioAttributes");
    }

    /** Does nothing */
    public Builder setEnableVolumeLogger(boolean enableVolumeLogger) {
      return this;
    }

    /** The module */
    public JavaAudioDeviceModule createAudioDeviceModule() {
      if (ignored != null) Logging.w(TAG, "Not as in Google's library: JavaAudioDeviceModule.Builder." + ignored + ": the web view records and plays as it wants to");
      return new JavaAudioDeviceModule(new AudioLink(errors, states, samples, changer));
    }
  }

  /** Why recording didn't start */
  public enum AudioRecordStartErrorCode {
    AUDIO_RECORD_START_EXCEPTION,
    AUDIO_RECORD_START_STATE_MISMATCH,
  }

  /** Hears of problems with the microphone; called on the factory's thread */
  public static interface AudioRecordErrorCallback {
    /** The microphone couldn't be opened, for example as the app has no permission; it's tried again when a track is turned on */
    void onWebRtcAudioRecordInitError(String errorMessage);

    /** Never called */
    void onWebRtcAudioRecordStartError(AudioRecordStartErrorCode errorCode, String errorMessage);

    /** The system took the microphone away */
    void onWebRtcAudioRecordError(String errorMessage);
  }

  /** Hears when the microphone is opened and closed; called on the factory's thread */
  public static interface AudioRecordStateCallback {
    /** It was opened */
    void onWebRtcAudioRecordStart();

    /** It was closed */
    void onWebRtcAudioRecordStop();
  }

  /** Recorded sound */
  public static class AudioSamples {
    private final int audioFormat;
    private final int channelCount;
    private final int sampleRate;
    private final byte[] data;

    /** {@code data} with this format, so many channels and this rate */
    public AudioSamples(int audioFormat, int channelCount, int sampleRate, byte[] data) {
      this.audioFormat = audioFormat;
      this.channelCount = channelCount;
      this.sampleRate = sampleRate;
      this.data = data;
    }

    /** What Android calls the format */
    public int getAudioFormat() {
      return audioFormat;
    }

    /** How many channels there are */
    public int getChannelCount() {
      return channelCount;
    }

    /** How many samples a second there are */
    public int getSampleRate() {
      return sampleRate;
    }

    /** The samples */
    public byte[] getData() {
      return data;
    }
  }

  /** Hears what's recorded; see {@link Builder#setSamplesReadyCallback} */
  public static interface SamplesReadyCallback {
    /** {@code samples} were recorded */
    void onWebRtcAudioRecordSamplesReady(AudioSamples samples);
  }

  /** Why playing didn't start */
  public enum AudioTrackStartErrorCode {
    AUDIO_TRACK_START_EXCEPTION,
    AUDIO_TRACK_START_STATE_MISMATCH,
  }

  /** Would hear of problems with playing; never called */
  public static interface AudioTrackErrorCallback {
    /** Never called */
    void onWebRtcAudioTrackInitError(String errorMessage);

    /** Never called */
    void onWebRtcAudioTrackStartError(AudioTrackStartErrorCode errorCode, String errorMessage);

    /** Never called */
    void onWebRtcAudioTrackError(String errorMessage);
  }

  /** Would hear when playing starts and stops; never called */
  public static interface AudioTrackStateCallback {
    /** Never called */
    void onWebRtcAudioTrackStart();

    /** Never called */
    void onWebRtcAudioTrackStop();
  }

  /** Whether the device has an echo canceller of its own */
  public static boolean isBuiltInAcousticEchoCancelerSupported() {
    return AcousticEchoCanceler.isAvailable();
  }

  /** Whether the device has a noise suppressor of its own */
  public static boolean isBuiltInNoiseSuppressorSupported() {
    return NoiseSuppressor.isAvailable();
  }

  /** See {@link Builder#createAudioDeviceModule} */
  private JavaAudioDeviceModule(AudioLink link) {
    this.link = link;
  }

  @Override
  public long getNative(long webrtcEnvRef) {
    return AudioDeviceModule.super.getNative(webrtcEnvRef);
  }

  @Override
  public long getNativeAudioDeviceModulePointer() {
    return AudioDeviceModule.super.getNativeAudioDeviceModulePointer();
  }

  /** Does nothing: there's nothing to let go of */
  @Override
  public void release() {}

  @Override
  public void setSpeakerMute(boolean mute) {
    link.muteSpeaker(mute);
  }

  @Override
  public void setMicrophoneMute(boolean mute) {
    link.muteMicrophone(mute);
  }

  @Override
  public boolean setNoiseSuppressorEnabled(boolean enabled) {
    return false;
  }

  /** Does nothing: the web view records from what Android says */
  public void setPreferredInputDevice(AudioDeviceInfo preferredInputDevice) {
    if (preferredInputDevice != null) Logging.w(TAG, "Not as in Google's library: setPreferredInputDevice: the web view records from what Android says");
  }
}
