package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.os.ParcelFileDescriptor;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.webrtc.audio.JavaAudioDeviceModule;

/** Goes through what the README says is ignored and logged once, or throws. Whoever adds something to its lists adds it here. */
public class UnavailableTest {
  /** Something that an app does */
  private interface Use {
    void run() throws Exception;
  }

  private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
  private PeerConnectionFactory factory;
  private PeerConnection connection;

  @Before
  public void setUp() {
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
    connection = connect(it -> {});
  }

  @After
  public void tearDown() {
    connection.dispose();
    factory.dispose();
  }

  /** A connection for which {@code changes} sets something */
  private PeerConnection connect(Consumer<PeerConnection.RTCConfiguration> changes) {
    PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(Collections.singletonList(PeerConnection.IceServer.builder("stun:127.0.0.1").createIceServer()));
    changes.accept(config);
    return factory.createPeerConnection(config, new CustomObserver());
  }

  /** The same for an ICE server */
  private Use server(Consumer<PeerConnection.IceServer.Builder> changes) {
    return () -> {
      PeerConnection.IceServer.Builder it = PeerConnection.IceServer.builder("stun:127.0.0.1");
      changes.accept(it);
      connect(config -> config.iceServers = Collections.singletonList(it.createIceServer())).dispose();
    };
  }

  private Use config(Consumer<PeerConnection.RTCConfiguration> changes) {
    return () -> connect(changes).dispose();
  }

  private static Use module(Consumer<JavaAudioDeviceModule.Builder> changes) {
    return () -> {
      JavaAudioDeviceModule.Builder it = JavaAudioDeviceModule.builder(InstrumentationRegistry.getInstrumentation().getTargetContext());
      changes.accept(it);
      it.createAudioDeviceModule().release();
    };
  }

  private static MediaConstraints constraints(String name) {
    MediaConstraints it = new MediaConstraints();
    it.mandatory.add(new MediaConstraints.KeyValuePair(name, "true"));
    return it;
  }

  /** A descriptor that whoever gets it closes */
  private int file() throws Exception {
    File it = File.createTempFile("dump", null, context.getCacheDir());
    return ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_WRITE).detachFd();
  }

  @SuppressWarnings("unchecked")
  private static void forgetWhatWasTold() throws Exception {
    Unavailable.told.clear();
    Field audio = JavaAudioDeviceModule.class.getDeclaredField("told");
    audio.setAccessible(true);
    ((Set<String>) audio.get(null)).clear();
  }

  @Test
  public void whatIsIgnoredIsLoggedOnceByItsName() throws Exception {
    AudioDeviceInfo[] inputs = ((AudioManager) context.getSystemService(Context.AUDIO_SERVICE)).getDevices(AudioManager.GET_DEVICES_INPUTS);
    VideoSource source = factory.createVideoSource(false);
    VideoTrack track = factory.createVideoTrack("track", source);
    RtpSender sender = connection.addTrack(track);
    AudioTrack voice = factory.createAudioTrack("voice", factory.createAudioSource(new MediaConstraints()));
    JavaAudioDeviceModule module = JavaAudioDeviceModule.builder(context).createAudioDeviceModule();
    PeerConnectionFactory.InitializationOptions.Builder options = PeerConnectionFactory.InitializationOptions.builder(context);
    Map<String, Use> all = new LinkedHashMap<>();
    // connecting
    all.put("GATHER_CONTINUALLY", config(it -> it.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY));
    all.put("LOW_COST", config(it -> it.candidateNetworkPolicy = PeerConnection.CandidateNetworkPolicy.LOW_COST));
    all.put("PeerConnectionFactory.Options", () -> {
      PeerConnectionFactory.Options it = new PeerConnectionFactory.Options();
      it.networkIgnoreMask = 1;
      PeerConnectionFactory.builder().setOptions(it);
    });
    all.put("TcpCandidatePolicy.DISABLED", config(it -> it.tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED));
    all.put("portAllocator", config(it -> it.portAllocatorMinPort = 5000));
    all.put("intervals, limits and preferences", config(it -> it.iceConnectionReceivingTimeout = 1000));
    all.put("removeIceCandidates", () -> assertFalse(connection.removeIceCandidates(new IceCandidate[0])));
    // encryption
    all.put("Options.disableEncryption", () -> {
      PeerConnectionFactory.Options it = new PeerConnectionFactory.Options();
      it.disableEncryption = true;
      PeerConnectionFactory.builder().setOptions(it);
    });
    all.put("CryptoOptions.Srtp", config(it -> it.cryptoOptions = CryptoOptions.builder().setEnableGcmCryptoSuites(true).createCryptoOptions()));
    all.put("RtcpMuxPolicy.NEGOTIATE", config(it -> it.rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.NEGOTIATE));
    all.put("TLS_CERT_POLICY_INSECURE_NO_CHECK", server(it -> it.setTlsCertPolicy(PeerConnection.TlsCertPolicy.TLS_CERT_POLICY_INSECURE_NO_CHECK)));
    all.put("hostname, tlsAlpnProtocols and tlsEllipticCurves", server(it -> it.setHostname("example.com")));
    // data channels
    all.put("DataChannel.Init.id", () -> {
      DataChannel.Init it = new DataChannel.Init();
      it.id = 5;
      assertNotNull(connection.createDataChannel("id", it));
    });
    // audio
    all.put("setSampleRate", module(it -> it.setSampleRate(16_000)));
    all.put("setInputSampleRate", module(it -> it.setInputSampleRate(16_000)));
    all.put("setOutputSampleRate", module(it -> it.setOutputSampleRate(16_000)));
    all.put("setAudioSource", module(it -> it.setAudioSource(MediaRecorder.AudioSource.MIC)));
    all.put("setAudioFormat", module(it -> it.setAudioFormat(android.media.AudioFormat.ENCODING_PCM_16BIT)));
    all.put("setUseStereoInput", module(it -> it.setUseStereoInput(true)));
    all.put("setAudioAttributes", module(it -> it.setAudioAttributes(new android.media.AudioAttributes.Builder().build())));
    all.put("setAudioTrackErrorCallback", module(it -> it.setAudioTrackErrorCallback(new JavaAudioDeviceModule.AudioTrackErrorCallback() {
      @Override public void onWebRtcAudioTrackInitError(String errorMessage) {}
      @Override public void onWebRtcAudioTrackStartError(JavaAudioDeviceModule.AudioTrackStartErrorCode errorCode, String errorMessage) {}
      @Override public void onWebRtcAudioTrackError(String errorMessage) {}
    })));
    all.put("setAudioTrackStateCallback", module(it -> it.setAudioTrackStateCallback(new JavaAudioDeviceModule.AudioTrackStateCallback() {
      @Override public void onWebRtcAudioTrackStart() {}
      @Override public void onWebRtcAudioTrackStop() {}
    })));
    if (inputs.length > 0) all.put("setPreferredInputDevice", () -> module.setPreferredInputDevice(inputs[0]));
    all.put("MediaConstraints for an AudioSource", () -> factory.createAudioSource(constraints("googHighpassFilter")).dispose());
    all.put("setVolume with more than 1", () -> voice.setVolume(2));
    // video
    all.put("minBitrateBps", () -> {
      RtpParameters it = sender.getParameters();
      it.encodings.get(0).minBitrateBps = 1000;
      sender.setParameters(it);
    });
    all.put("setFpsReduction", () -> InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> new SurfaceViewRenderer(context).setFpsReduction(10)));
    all.put("setShouldReceive", () -> track.setShouldReceive(false));
    // the rest
    all.put("MediaConstraints for an offer or answer", () -> connection.createOffer(new Ignoring(), constraints("VoiceActivityDetection")));
    all.put("setBitrate", () -> connection.setBitrate(null, 100_000, null));
    all.put("Field trials", () -> options.setFieldTrials("WebRTC-Any/Enabled/"));
    all.put("setEnableInternalTracer", () -> options.setEnableInternalTracer(true));
    all.put("startInternalTracingCapture", () -> assertFalse(PeerConnectionFactory.startInternalTracingCapture("trace")));
    all.put("startAecDump", () -> assertFalse(factory.startAecDump(file(), 1000)));
    all.put("startRtcEventLog", () -> assertFalse(connection.startRtcEventLog(file(), 1000)));

    List<String> heard = Collections.synchronizedList(new ArrayList<>()), wrong = new ArrayList<>();
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
        .setInjectableLogger((message, severity, tag) -> heard.add(message), Logging.Severity.LS_WARNING).createInitializationOptions());
    try {
      for (Map.Entry<String, Use> it : all.entrySet()) {
        forgetWhatWasTold();
        heard.clear();
        for (int i = 0; i < 2; i++) it.getValue().run();
        List<String> told = new ArrayList<>(heard);
        told.removeIf(one -> !one.startsWith("Not as in Google's library: "));
        if (told.size() != 1 || !told.get(0).contains(it.getKey())) wrong.add(it.getKey() + ": " + told);
      }
    } finally {
      PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).setInjectableLogger(null, null).createInitializationOptions());
    }
    assertEquals(String.join("\n", wrong), 0, wrong.size());
    voice.dispose();
    track.dispose();
    source.dispose();
  }

  /** Hears nothing */
  private static class Ignoring implements SdpObserver {
    @Override public void onCreateSuccess(SessionDescription sdp) {}
    @Override public void onSetSuccess() {}
    @Override public void onCreateFailure(String error) {}
    @Override public void onSetFailure(String error) {}
  }

  @Test
  public void whatAnAppWouldRelyOnThrows() {
    RtpTransceiver line = connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO);
    Map<String, Use> all = new LinkedHashMap<>();
    for (PeerConnection.IceTransportsType type : new PeerConnection.IceTransportsType[] {PeerConnection.IceTransportsType.NONE, PeerConnection.IceTransportsType.NOHOST}) {
      all.put("IceTransportsType." + type, config(it -> it.iceTransportsType = type));
    }
    all.put("PLAN_B", config(it -> it.sdpSemantics = PeerConnection.SdpSemantics.PLAN_B));
    all.put("certificate", config(it -> it.certificate = new RtcCertificatePem("key", "certificate")));
    all.put("generateCertificate", RtcCertificatePem::generateCertificate);
    all.put("SSLCertificateVerifier", () -> factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()),
        PeerConnectionDependencies.builder(new CustomObserver()).setSSLCertificateVerifier(it -> true).createPeerConnectionDependencies()));
    all.put("requireFrameEncryption", config(it -> it.cryptoOptions = CryptoOptions.builder().setRequireFrameEncryption(true).createCryptoOptions()));
    all.put("FrameEncryptor", () -> line.getSender().setFrameEncryptor(() -> 1));
    all.put("FrameDecryptor", () -> line.getReceiver().setFrameDecryptor(() -> 1));
    all.put("TurnCustomizer", () -> new TurnCustomizer(1));
    all.put("AudioDeviceModule", () -> PeerConnectionFactory.builder().setAudioDeviceModule(new org.webrtc.audio.AudioDeviceModule() {
      @Override public long getNative(long webrtcEnvRef) { return 1; }
      @Override public void release() {}
      @Override public void setSpeakerMute(boolean mute) {}
      @Override public void setMicrophoneMute(boolean mute) {}
    }).createPeerConnectionFactory());
    all.put("VideoEncoderFactory", () -> PeerConnectionFactory.builder().setVideoEncoderFactory(new VideoEncoderFactory() {
      @Override public VideoEncoder createEncoder(VideoCodecInfo info) { return null; }
      @Override public VideoCodecInfo[] getSupportedCodecs() { return new VideoCodecInfo[0]; }
    }).createPeerConnectionFactory());
    all.put("VideoDecoderFactory", () -> PeerConnectionFactory.builder().setVideoDecoderFactory(info -> null).createPeerConnectionFactory());
    all.put("a GlDrawer for a SurfaceViewRenderer", () -> onMain(() -> new SurfaceViewRenderer(context).init(null, null, EglBase.CONFIG_PLAIN, new GlRectDrawer())));
    all.put("frames of the app's own for a SurfaceViewRenderer", () -> onMain(() -> new SurfaceViewRenderer(context).onFrame(new VideoFrame(JavaI420Buffer.black(2, 2), 0, 0))));
    all.put("a native PeerConnection", connection::getNativePeerConnection);
    all.put("a native PeerConnectionFactory", factory::getNativePeerConnectionFactory);
    all.put("a pointer to a track", () -> new VideoTrack(1));
    List<String> wrong = new ArrayList<>();
    for (Map.Entry<String, Use> it : all.entrySet()) {
      try {
        it.getValue().run();
        wrong.add(it.getKey() + " did nothing");
      } catch (UnsupportedOperationException e) {
        if (e.getMessage() == null || !e.getMessage().startsWith("tiny-webrtc-compat has no ")) wrong.add(it.getKey() + " says " + e.getMessage());
      } catch (Exception e) {
        wrong.add(it.getKey() + " threw " + e);
      }
    }
    assertEquals(String.join("\n", wrong), 0, wrong.size());
    // none is fine, as with Google's library
    line.getSender().setFrameEncryptor(null);
    line.getReceiver().setFrameDecryptor(null);
    assertThrows(NullPointerException.class, () -> PeerConnectionFactory.builder().setAudioEncoderFactoryFactory(null));
  }

  /** Runs {@code it} on the main thread, and throws here what it throws */
  private static void onMain(Runnable it) {
    RuntimeException[] thrown = new RuntimeException[1];
    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
      try {
        it.run();
      } catch (RuntimeException e) {
        thrown[0] = e;
      }
    });
    if (thrown[0] != null) throw thrown[0];
  }

  /** Hears of nothing */
  private static class CustomObserver implements PeerConnection.Observer {
    @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
    @Override public void onIceCandidate(IceCandidate candidate) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onAddStream(MediaStream stream) {}
    @Override public void onRemoveStream(MediaStream stream) {}
    @Override public void onDataChannel(DataChannel dataChannel) {}
    @Override public void onRenegotiationNeeded() {}
  }
}
