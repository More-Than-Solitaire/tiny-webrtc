/*
 *  Copyright 2013 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import android.annotation.SuppressLint;
import android.content.Context;
import androidx.annotation.Nullable;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcEngine;
import org.morethansolitaire.tinywebrtc.engine.Engines;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcConfig;
import org.webrtc.audio.AudioDeviceModule;
import org.webrtc.audio.AudioLink;
import org.webrtc.audio.JavaAudioDeviceModule;

/**
 * Makes connections, which share one web page that nobody sees. The page opens with the first connection, and goes once the factory and all its
 * connections are disposed.
 */
public class PeerConnectionFactory {
  /** The value of a field trial that's on */
  public static final String TRIAL_ENABLED = "Enabled";

  /** The name of a field trial */
  @Deprecated public static final String VIDEO_FRAME_EMIT_TRIAL = "VideoFrameEmit";

  /** The app's own context, which lives as long as this class does, or null before {@link #initialize} */
  @SuppressLint("StaticFieldLeak")
  @Nullable
  private static volatile Context context;

  /** Calls the observers of this factory's connections */
  private final WebRtcThread thread = new WebRtcThread("signaling_thread");

  /** Makes the app's own frames ready */
  private final Painter painter = new Painter();

  /** The page of the connections, and all tracks that they can send */
  private final RtcEngine engine;

  /** What the web view can encode and decode */
  private final Codecs codecs;

  /** Follows what the app mutes; the {@link AudioLink} doesn't keep it from being freed */
  private final AudioLink.Factory muting;

  /** Whether {@link #dispose()} was called; guarded by this */
  private boolean disposed;

  /** What {@link PeerConnectionFactory#initialize} takes */
  public static class InitializationOptions {
    /** See {@link #builder} */
    final Context applicationContext;

    /** See {@link Builder#setInjectableLogger} */
    @Nullable final Loggable logger;

    /** See {@link Builder#setInjectableLogger} */
    @Nullable final Logging.Severity severity;

    /** The options of {@code builder} */
    private InitializationOptions(Builder builder) {
      applicationContext = builder.applicationContext;
      logger = builder.logger;
      severity = builder.severity;
    }

    /** Options for the app with this {@code applicationContext}; any context of it does */
    public static Builder builder(Context applicationContext) {
      return new Builder(applicationContext);
    }

    /** Makes {@link InitializationOptions}. Everything but the context and the logger is about native code, which there isn't, and does nothing. */
    public static class Builder {
      /** See {@link InitializationOptions#builder} */
      private final Context applicationContext;

      /** See {@link #setInjectableLogger} */
      @Nullable private Loggable logger;

      /** See {@link #setInjectableLogger} */
      @Nullable private Logging.Severity severity;

      /** See {@link InitializationOptions#builder} */
      Builder(Context applicationContext) {
        this.applicationContext = applicationContext;
      }

      /** Does nothing */
      @Deprecated
      public Builder setFieldTrials(String fieldTrials) {
        ignoreTrials(fieldTrials);
        return this;
      }

      /** Does nothing */
      public Builder setEnableInternalTracer(boolean enableInternalTracer) {
        if (enableInternalTracer) Unavailable.ignore("setEnableInternalTracer", "there's no trace");
        return this;
      }

      /** Does nothing, as there's no native library to load */
      public Builder setNativeLibraryLoader(NativeLibraryLoader nativeLibraryLoader) {
        return this;
      }

      /** Does nothing, as there's no native library to load */
      public Builder setNativeLibraryName(String nativeLibraryName) {
        return this;
      }

      /** Has {@code logger} hear what's logged, from {@code severity} on. Google removed it since; {@link LoggingConfig} came instead. */
      public Builder setInjectableLogger(Loggable logger, Logging.Severity severity) {
        this.logger = logger;
        this.severity = severity;
        return this;
      }

      /** The options */
      public PeerConnectionFactory.InitializationOptions createInitializationOptions() {
        return new InitializationOptions(this);
      }
    }
  }

  /** What {@link Builder#setOptions} takes; none of it can be changed in a web view */
  public static class Options {
    /** Bits for {@link #networkIgnoreMask} */
    public static final int ADAPTER_TYPE_UNKNOWN = 0;
    /** See {@link #ADAPTER_TYPE_UNKNOWN} */
    public static final int ADAPTER_TYPE_ETHERNET = 1 << 0;
    /** See {@link #ADAPTER_TYPE_UNKNOWN} */
    public static final int ADAPTER_TYPE_WIFI = 1 << 1;
    /** See {@link #ADAPTER_TYPE_UNKNOWN} */
    public static final int ADAPTER_TYPE_CELLULAR = 1 << 2;
    /** See {@link #ADAPTER_TYPE_UNKNOWN} */
    public static final int ADAPTER_TYPE_VPN = 1 << 3;
    /** See {@link #ADAPTER_TYPE_UNKNOWN} */
    public static final int ADAPTER_TYPE_LOOPBACK = 1 << 4;
    /** See {@link #ADAPTER_TYPE_UNKNOWN} */
    public static final int ADAPTER_TYPE_ANY = 1 << 5;

    /** Does nothing: a web view uses the networks it wants to */
    public int networkIgnoreMask;

    /** Does nothing: a web view always encrypts */
    public boolean disableEncryption;

    /** Does nothing: a web view follows the network by itself */
    public boolean disableNetworkMonitor;
  }

  /** Makes a {@link PeerConnectionFactory} */
  public static class Builder {
    /** See {@link #setAudioDeviceModule} */
    @Nullable private AudioDeviceModule audio;

    /** The first thing that's native code, or null */
    @Nullable private String nativePart;

    /** Why there's no {@link #nativePart} */
    private String reason;

    /** See {@link PeerConnectionFactory#builder} */
    private Builder() {}

    /** Takes note that the app gave {@code part}, which can't be left out without a word, unless it's null */
    private Builder refuse(String name, @Nullable Object part) {
      return refuse(name, part, "it's native code");
    }

    /** The same because of {@code why} */
    private Builder refuse(String name, @Nullable Object part, String why) {
      if (part == null || nativePart != null) return this;
      nativePart = name;
      reason = why;
      return this;
    }

    /** Does nothing; see {@link Options} */
    public Builder setOptions(Options options) {
      if (options != null && (options.networkIgnoreMask != 0 || options.disableNetworkMonitor)) {
        Unavailable.ignore("PeerConnectionFactory.Options", "the web view uses the networks it wants to");
      }
      if (options != null && options.disableEncryption) Unavailable.ignore("Options.disableEncryption", "a web view always encrypts");
      return this;
    }

    /** Does nothing */
    public Builder setFieldTrials(String fieldTrials) {
      ignoreTrials(fieldTrials);
      return this;
    }

    /** Has the factory use {@code audioDeviceModule}, or its own if that's null. One that isn't a {@link JavaAudioDeviceModule} is native code, and throws. */
    public Builder setAudioDeviceModule(AudioDeviceModule audioDeviceModule) {
      audio = audioDeviceModule;
      return refuse("AudioDeviceModule", audioDeviceModule instanceof JavaAudioDeviceModule ? null : audioDeviceModule);
    }

    /** Takes those of Google's library, which stand for the web view's own; one of the app's throws, as the app would go on as if its codec were used */
    public Builder setVideoEncoderFactory(VideoEncoderFactory videoEncoderFactory) {
      boolean isKnown = videoEncoderFactory == null || WebCodecs.isKnown(videoEncoderFactory);
      return refuse("VideoEncoderFactory of the app's own", isKnown ? null : videoEncoderFactory, "the web view encodes by itself");
    }

    /** The same for decoders */
    public Builder setVideoDecoderFactory(VideoDecoderFactory videoDecoderFactory) {
      boolean isKnown = videoDecoderFactory == null || WebCodecs.isKnown(videoDecoderFactory);
      return refuse("VideoDecoderFactory of the app's own", isKnown ? null : videoDecoderFactory, "the web view decodes by itself");
    }

    /** Takes Google's own, which stands for the web view's encoders; one of the app's is native code, and throws */
    public Builder setAudioEncoderFactoryFactory(AudioEncoderFactoryFactory audioEncoderFactoryFactory) {
      if (audioEncoderFactoryFactory == null) {
        throw new NullPointerException("PeerConnectionFactory.Builder does not accept a null AudioEncoderFactoryFactory.");
      }
      return refuse("AudioEncoderFactoryFactory of the app's own", WebCodecs.isKnown(audioEncoderFactoryFactory) ? null : audioEncoderFactoryFactory);
    }

    /** The same for decoders */
    public Builder setAudioDecoderFactoryFactory(AudioDecoderFactoryFactory audioDecoderFactoryFactory) {
      if (audioDecoderFactoryFactory == null) {
        throw new NullPointerException("PeerConnectionFactory.Builder does not accept a null AudioDecoderFactoryFactory.");
      }
      return refuse("AudioDecoderFactoryFactory of the app's own", WebCodecs.isKnown(audioDecoderFactoryFactory) ? null : audioDecoderFactoryFactory);
    }

    /** Has {@link #createPeerConnectionFactory} throw an {@link UnsupportedOperationException} */
    public Builder setAudioProcessingFactory(AudioProcessingFactory audioProcessingFactory) {
      if (audioProcessingFactory == null) {
        throw new NullPointerException("PeerConnectionFactory builder does not accept a null AudioProcessingFactory.");
      }
      return refuse("AudioProcessingFactory", audioProcessingFactory);
    }

    /** Has {@link #createPeerConnectionFactory} throw an {@link UnsupportedOperationException} unless it's null */
    public Builder setFecControllerFactoryFactoryInterface(FecControllerFactoryFactoryInterface fecControllerFactoryFactory) {
      return refuse("FecControllerFactoryFactoryInterface", fecControllerFactoryFactory);
    }

    /** Has {@link #createPeerConnectionFactory} throw an {@link UnsupportedOperationException} unless it's null */
    public Builder setNetworkControllerFactoryFactory(NetworkControllerFactoryFactory networkControllerFactoryFactory) {
      return refuse("NetworkControllerFactoryFactory", networkControllerFactoryFactory);
    }

    /** Has {@link #createPeerConnectionFactory} throw an {@link UnsupportedOperationException} unless it's null */
    public Builder setNetworkStatePredictorFactoryFactory(NetworkStatePredictorFactoryFactory networkStatePredictorFactoryFactory) {
      return refuse("NetworkStatePredictorFactoryFactory", networkStatePredictorFactoryFactory);
    }

    /** Has {@link #createPeerConnectionFactory} throw an {@link UnsupportedOperationException} unless it's null */
    public Builder setNetEqFactoryFactory(NetEqFactoryFactory neteqFactoryFactory) {
      return refuse("NetEqFactoryFactory", neteqFactoryFactory);
    }

    /** Has {@link #createPeerConnectionFactory} throw an {@link UnsupportedOperationException} unless it's null, or none itself */
    public Builder setAudioFrameProcessor(AudioFrameProcessor audioFrameProcessor) {
      boolean isNone = audioFrameProcessor == null || audioFrameProcessor.getNativeAudioFrameProcessor() == 0;
      return refuse("AudioFrameProcessor", isNone ? null : audioFrameProcessor);
    }

    /** The factory; throws an {@link IllegalStateException} before {@link PeerConnectionFactory#initialize} */
    public PeerConnectionFactory createPeerConnectionFactory() {
      if (context == null) {
        throw new IllegalStateException("PeerConnectionFactory.initialize was not called before creating a PeerConnectionFactory.");
      }
      if (nativePart != null) throw Unavailable.refuse(nativePart, reason);
      return new PeerConnectionFactory(new FactoryEvents(audio));
    }
  }

  /** See {@link Builder#createPeerConnectionFactory} */
  private PeerConnectionFactory(FactoryEvents events) {
    engine = Engines.RtcEngine(context, events, thread);
    codecs = events.codecs = new Codecs(engine.getCodecs(), thread);
    muting = engine::mute;
    if (events.link != null) events.link.add(muting, engine);
  }

  /** A builder with nothing set */
  public static Builder builder() {
    return new Builder();
  }

  /** Has to be called once before a factory can be made */
  public static void initialize(InitializationOptions options) {
    setContext(options.applicationContext);
    Logging.inject(options.logger, options.severity);
  }

  /** Keeps the app's context, which {@code any} of its contexts has */
  static void setContext(Context any) {
    context = any.getApplicationContext();
  }

  /** The app's context, or null before it's set */
  @Nullable
  static Context getContext() {
    return context;
  }

  /** Logs that {@code trials} do nothing, if there are any */
  private static void ignoreTrials(@Nullable String trials) {
    if (trials != null && !trials.isEmpty()) Unavailable.ignore("Field trials", "a web view has its own");
  }

  /** Does nothing */
  @Deprecated
  public static void initializeFieldTrials(String fieldTrialsInitString) {
    ignoreTrials(fieldTrialsInitString);
  }

  /** An empty text, as there are no field trials; Google removed it since */
  public static String fieldTrialsFindFullName(String name) {
    return "";
  }

  /** Does nothing */
  public static void shutdownInternalTracer() {}

  /** Does nothing, and returns false: a web view has no trace for apps */
  public static boolean startInternalTracingCapture(String tracingFilename) {
    Unavailable.ignore("startInternalTracingCapture", "there's no trace");
    return false;
  }

  /** Does nothing */
  public static void stopInternalTracingCapture() {}

  /** A connection; see {@link #createPeerConnection(PeerConnection.RTCConfiguration, PeerConnection.Observer)}. The constraints do nothing. */
  @Nullable
  @Deprecated
  public PeerConnection createPeerConnection(
      PeerConnection.RTCConfiguration rtcConfig, MediaConstraints constraints, PeerConnection.Observer observer) {
    if (constraints != null && !(constraints.mandatory.isEmpty() && constraints.optional.isEmpty())) {
      Unavailable.ignore("MediaConstraints for a PeerConnection", "RTCConfiguration has what counts");
    }
    return createPeerConnection(rtcConfig, observer);
  }

  /** A connection; see {@link #createPeerConnection(PeerConnection.RTCConfiguration, PeerConnection.Observer)}. The constraints do nothing. */
  @Nullable
  @Deprecated
  public PeerConnection createPeerConnection(
      List<PeerConnection.IceServer> iceServers, MediaConstraints constraints, PeerConnection.Observer observer) {
    return createPeerConnection(new PeerConnection.RTCConfiguration(iceServers), constraints, observer);
  }

  /** A connection with these ICE servers; see {@link #createPeerConnection(PeerConnection.RTCConfiguration, PeerConnection.Observer)} */
  @Nullable
  public PeerConnection createPeerConnection(List<PeerConnection.IceServer> iceServers, PeerConnection.Observer observer) {
    return createPeerConnection(new PeerConnection.RTCConfiguration(iceServers), observer);
  }

  /**
   * A connection, or null if WebRTC doesn't take {@code rtcConfig}.
   *
   * @throws UnsupportedOperationException if {@code rtcConfig} asks for something that isn't possible here and the app would rely on
   */
  @Nullable
  public PeerConnection createPeerConnection(PeerConnection.RTCConfiguration rtcConfig, PeerConnection.Observer observer) {
    RtcConfig settings = ConnectionSettings.of(rtcConfig);
    if (settings == null) return null;
    // an app that only receives makes no source, and may want to know in its first observer
    codecs.ask();
    synchronized (this) {
      if (disposed) throw new IllegalStateException("PeerConnectionFactory has been disposed.");
      if (FrameCryptorFactory.isAskedFor) engine.encrypts();
      return new PeerConnection(engine.connect(), thread, codecs, rtcConfig, settings, observer);
    }
  }

  /** The page, which opens if there's none; also without a connection, as an app can show its camera before it calls anybody */
  FactoryPage page() {
    checkDisposed();
    return engine.page();
  }

  /** The same with {@code dependencies}, of which an {@link SSLCertificateVerifier} throws an {@link UnsupportedOperationException} */
  @Nullable
  public PeerConnection createPeerConnection(PeerConnection.RTCConfiguration rtcConfig, PeerConnectionDependencies dependencies) {
    if (dependencies.getSSLCertificateVerifier() != null) {
      throw Unavailable.refuse("SSLCertificateVerifier", "the web view checks the certificates of TURN servers by itself");
    }
    return createPeerConnection(rtcConfig, dependencies.getObserver());
  }

  /** A stream for tracks of the app, to keep them together; {@link PeerConnection#addTrack} only needs its id */
  public MediaStream createLocalMediaStream(String label) {
    checkDisposed();
    return new MediaStream(label);
  }

  /** The microphone, with the echo cancellation, noise suppression and gain control that {@code constraints} ask for, or all three. It isn't opened by this. */
  public AudioSource createAudioSource(MediaConstraints constraints) {
    checkDisposed();
    codecs.ask();
    return new AudioSource(constraints);
  }

  /** A track of {@code source}. The microphone is only opened once a connection sends the track, and closed when none does. */
  public AudioTrack createAudioTrack(String id, AudioSource source) {
    checkDisposed();
    source.handle.check();
    return new AudioTrack(engine.microphone(id, source.echo, source.noise, source.gain), true);
  }

  /** What gives tracks the pictures of a camera; {@code isScreencast} is whether they should stay sharp rather than smooth */
  public VideoSource createVideoSource(boolean isScreencast) {
    return createVideoSource(isScreencast, true);
  }

  /** The same; {@code alignTimestamps} does nothing */
  public VideoSource createVideoSource(boolean isScreencast, boolean alignTimestamps) {
    checkDisposed();
    codecs.ask();
    VideoSource it = new VideoSource(engine.source(), painter);
    if (isScreencast) it.setIsScreencast(true);
    return it;
  }

  /** A track of {@code source}, which has pictures while its camera is on */
  public VideoTrack createVideoTrack(String id, VideoSource source) {
    checkDisposed();
    source.handle.check();
    return new VideoTrack(engine.video(id, source.its), true);
  }

  /** What the web view can send of {@code mediaType}; see {@link #getRtpReceiverCapabilities} */
  public RtpCapabilities getRtpSenderCapabilities(MediaStreamTrack.MediaType mediaType) {
    checkDisposed();
    return codecs.get(true, mediaType);
  }

  /**
   * What the web view can receive of {@code mediaType}. It's asked when the app makes its first source or connection, or by this. Until it has answered, this waits for some seconds,
   * or has only VP8, VP9 and Opus if it's called on the main thread or in an observer.
   */
  public RtpCapabilities getRtpReceiverCapabilities(MediaStreamTrack.MediaType mediaType) {
    checkDisposed();
    return codecs.get(false, mediaType);
  }

  /** Throws an {@link IllegalStateException} if the app gave this up */
  private synchronized void checkDisposed() {
    if (disposed) throw new IllegalStateException("PeerConnectionFactory has been disposed.");
  }

  /** Closes the file and returns false: a web view can't record this */
  public boolean startAecDump(int file_descriptor, int filesize_limit_bytes) {
    Unavailable.ignore("startAecDump", "there's no dump");
    PeerConnection.closeFile(file_descriptor);
    return false;
  }

  /** Does nothing */
  public void stopAecDump() {}

  /**
   * Lets go of the page, once nothing of its connections waits to go out any more, for which it has some seconds. They have to be disposed first.
   */
  public void dispose() {
    // whoever disposed something in a callback counts on it being done after this
    thread.call(() -> {});
    synchronized (this) {
      if (disposed) return;
      disposed = true;
      painter.end();
      engine.close();
    }
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativePeerConnectionFactory() {
    throw Unavailable.refuse("getNativePeerConnectionFactory", "there's no native code");
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativeOwnedFactoryAndThreads() {
    throw Unavailable.refuse("getNativeOwnedFactoryAndThreads", "there's no native code");
  }

  /** Does nothing, as only an object knows its thread */
  @Deprecated
  public static void printStackTraces() {}

  /** Logs what the thread that calls the observers is doing; there's no native code to print */
  public void printInternalStackTraces(boolean printNativeStackTraces) {
    thread.log();
  }
}
