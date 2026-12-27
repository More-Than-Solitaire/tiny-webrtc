package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.webrtc.audio.JavaAudioDeviceModule;

/** The sound of tracks and of the microphone as samples, and what both sides agreed on. The microphone is made up, a tone in the page, and nothing is played aloud. */
public class SamplesTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  private PeerConnectionFactory factory;
  private AudioSource source;
  private AudioTrack track;
  private final Ear microphone = new Ear();
  private final List<Side> sides = new ArrayList<>();

  /** Hears a tone, or silence */
  private static class Ear implements AudioTrackSink {
    /** How often it was called, and how loud the last piece was, from 0 to 1; guarded by this */
    private int count;
    private double level;

    /** What isn't as it should be, or null; guarded by this */
    private String problem;

    @Override
    public void onData(ByteBuffer audioData, int bitsPerSample, int sampleRate, int numberOfChannels, int numberOfFrames, long absoluteCaptureTimestampMs) {
      if (!audioData.isDirect() || bitsPerSample != 16 || numberOfChannels != 1 || numberOfFrames != sampleRate / 100 || audioData.remaining() != 2 * numberOfFrames) {
        fail(bitsPerSample + " bits, " + sampleRate + " Hz, " + numberOfChannels + " channels, " + numberOfFrames + " samples, " + audioData);
      }
      hear(audioData.order(ByteOrder.LITTLE_ENDIAN));
    }

    synchronized void fail(String what) {
      problem = what;
    }

    synchronized void hear(ByteBuffer samples) {
      int most = 0;
      while (samples.remaining() > 1) most = Math.max(most, Math.abs(samples.getShort()));
      level = most / 32768.0;
      count++;
    }

    synchronized int count() {
      return count;
    }

    /** Waits until it hears something, or has got nothing but silence for half a second */
    void waitFor(boolean isLoud) throws Exception {
      long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S);
      for (int times = 0; System.nanoTime() < end; Thread.sleep(100)) {
        synchronized (this) {
          assertEquals(null, problem);
          times = count > 0 && (isLoud ? level > 0.1 : level < 0.005) ? times + 1 : 0;
        }
        if (times == (isLoud ? 1 : 5)) return;
      }
      throw new AssertionError("It should be " + (isLoud ? "loud" : "silent") + ", and after " + count() + " pieces it's " + level);
    }
  }

  /** One side, whose candidates go to the other at once */
  private class Side implements PeerConnection.Observer {
    final PeerConnection connection = factory.createPeerConnection(new PeerConnection.RTCConfiguration(Collections.emptyList()), this);
    final CompletableFuture<RtpReceiver> receiver = new CompletableFuture<>();
    private final List<IceCandidate> early = new ArrayList<>();
    private Side other;

    Side() {
      sides.add(this);
      MadeUp.devices(connection);
    }

    synchronized void trickle(Side other) {
      this.other = other;
      for (IceCandidate it : early) other.connection.addIceCandidate(it);
    }

    @Override public synchronized void onIceCandidate(IceCandidate candidate) {
      if (other == null) early.add(candidate); else other.connection.addIceCandidate(candidate);
    }
    @Override public void onAddTrack(RtpReceiver receiver, MediaStream[] streams) { this.receiver.complete(receiver); }
    @Override public void onSignalingChange(PeerConnection.SignalingState newState) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState newState) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState newState) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onAddStream(MediaStream stream) {}
    @Override public void onRemoveStream(MediaStream stream) {}
    @Override public void onDataChannel(DataChannel dataChannel) {}
    @Override public void onRenegotiationNeeded() {}
  }

  private static class Done extends CompletableFuture<SessionDescription> implements SdpObserver {
    @Override public void onCreateSuccess(SessionDescription sdp) { complete(sdp); }
    @Override public void onSetSuccess() { complete(null); }
    @Override public void onCreateFailure(String error) { completeExceptionally(new AssertionError(error)); }
    @Override public void onSetFailure(String error) { completeExceptionally(new AssertionError(error)); }

    SessionDescription await() throws Exception {
      return get(PATIENCE_S, TimeUnit.SECONDS);
    }
  }

  private interface Step { void run(SdpObserver observer); }

  private static SessionDescription done(Step step) throws Exception {
    Done done = new Done();
    step.run(done);
    return done.await();
  }

  private static void negotiate(Side us, Side them) throws Exception {
    SessionDescription offer = done(it -> us.connection.createOffer(it, new MediaConstraints()));
    done(it -> us.connection.setLocalDescription(it, offer));
    done(it -> them.connection.setRemoteDescription(it, offer));
    SessionDescription answer = done(it -> them.connection.createAnswer(it, new MediaConstraints()));
    done(it -> them.connection.setLocalDescription(it, answer));
    done(it -> us.connection.setRemoteDescription(it, answer));
    us.trickle(them);
    them.trickle(us);
  }

  @Before
  public void setUp() {
    MadeUp.assumeNothingReal();
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions());
    JavaAudioDeviceModule module = JavaAudioDeviceModule.builder(context).setSamplesReadyCallback(it -> {
      if (it.getAudioFormat() != 2 || it.getChannelCount() != 1 || it.getData().length != it.getSampleRate() / 100 * 2) microphone.fail(it.getAudioFormat() + " " + it.getData().length);
      microphone.hear(ByteBuffer.wrap(it.getData()).order(ByteOrder.LITTLE_ENDIAN));
    }).createAudioDeviceModule();
    module.setSpeakerMute(true);
    factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory();
    source = factory.createAudioSource(new MediaConstraints());
    track = factory.createAudioTrack("mic", source);
  }

  @After
  public void tearDown() {
    for (Side it : sides) it.connection.dispose();
    if (factory == null) return;
    source.dispose();
    factory.dispose();
  }

  @Test
  public void bothSidesTracksAndTheMicrophoneAreHeard() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    Ear ours = new Ear();
    track.addSink(ours);
    track.addSink(ours);
    assertThrows(IllegalArgumentException.class, () -> track.addSink(null));
    negotiate(us, them);
    AudioTrack arrives = (AudioTrack) them.receiver.get(PATIENCE_S, TimeUnit.SECONDS).track();
    Ear theirs = new Ear();
    arrives.addSink(theirs);
    for (Ear it : Arrays.asList(ours, theirs, microphone)) it.waitFor(true);
    track.setEnabled(false);
    for (Ear it : Arrays.asList(ours, theirs, microphone)) it.waitFor(false);
    track.setEnabled(true);
    theirs.waitFor(true);
    arrives.removeSink(theirs);
    track.removeSink(ours);
    // what was on its way
    Thread.sleep(500);
    int before = theirs.count(), ourBefore = ours.count(), microphones = microphone.count();
    Thread.sleep(500);
    assertEquals(before, theirs.count());
    assertEquals(ourBefore, ours.count());
    assertTrue("The microphone goes on", microphone.count() > microphones);
  }

  /** Not even with the second half of the same 20 ms, as it may have closed its file */
  @Test
  public void aSinkThatRemovesItselfIsNeverCalledAgain() throws Exception {
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    Ear other = new Ear();
    AtomicInteger count = new AtomicInteger();
    track.addSink(new AudioTrackSink() {
      @Override
      public void onData(ByteBuffer audioData, int bitsPerSample, int sampleRate, int numberOfChannels, int numberOfFrames, long absoluteCaptureTimestampMs) {
        count.incrementAndGet();
        track.removeSink(this);
      }
    });
    track.addSink(other);
    negotiate(us, them);
    other.waitFor(true);
    assertEquals(1, count.get());
  }

  @Test
  public void whatBothSidesAgreedOnIsThere() throws Exception {
    Side us = new Side(), them = new Side();
    RtpSender sender = us.connection.addTrack(track);
    assertTrue("Nobody has answered", sender.getParameters().codecs.isEmpty());
    negotiate(us, them);
    RtpReceiver receiver = them.receiver.get(PATIENCE_S, TimeUnit.SECONDS);
    for (RtpParameters it : new RtpParameters[] {sender.getParameters(), receiver.getParameters()}) {
      RtpParameters.Codec opus = null;
      for (RtpParameters.Codec one : it.codecs) if (one.name.equalsIgnoreCase("opus")) opus = one;
      assertNotNull("There's no Opus among " + it.codecs.size(), opus);
      assertEquals(48_000, (int) opus.clockRate);
      assertEquals(2, (int) opus.numChannels);
      assertTrue("" + opus.payloadType, opus.payloadType > 0);
      assertEquals("1", opus.parameters.get("useinbandfec"));
      assertFalse(it.getHeaderExtensions().isEmpty());
      assertTrue(it.getHeaderExtensions().get(0).getId() > 0);
      assertEquals(1, it.getEncodings().size());
    }
    // with them in there, they can be set again
    assertTrue(sender.setParameters(sender.getParameters()));
  }

  @Test
  public void googlesOwnFactoriesStandForTheWebViews() {
    EglBase.Context none = null;
    VideoEncoderFactory hardware = new HardwareVideoEncoderFactory(none, true, true);
    PeerConnectionFactory.builder().setAudioEncoderFactoryFactory(new BuiltinAudioEncoderFactoryFactory()).setAudioDecoderFactoryFactory(new BuiltinAudioDecoderFactoryFactory())
        .setVideoEncoderFactory(new SimulcastVideoEncoderFactory(hardware, new SoftwareVideoEncoderFactory())).setVideoDecoderFactory(new WrappedVideoDecoderFactory(none))
        .createPeerConnectionFactory().dispose();
    PeerConnectionFactory.builder().setVideoEncoderFactory(new SimulcastAlignedVideoEncoderFactory(none, true, true, ResolutionAdjustment.MULTIPLE_OF_16))
        .setVideoDecoderFactory(new PlatformSoftwareVideoDecoderFactory(none)).createPeerConnectionFactory().dispose();
    // one that an app made of it may have codecs of its own
    VideoEncoderFactory own = new SoftwareVideoEncoderFactory() {};
    assertThrows(UnsupportedOperationException.class, () -> new SimulcastVideoEncoderFactory(own, null));
    assertThrows(UnsupportedOperationException.class, () -> PeerConnectionFactory.builder().setVideoEncoderFactory(own).createPeerConnectionFactory());
    AudioEncoderFactoryFactory native_ = () -> 1;
    assertThrows(UnsupportedOperationException.class, () -> PeerConnectionFactory.builder().setAudioEncoderFactoryFactory(native_).createPeerConnectionFactory());
    assertThrows(NullPointerException.class, () -> PeerConnectionFactory.builder().setAudioEncoderFactoryFactory(null));
    assertEquals(16, ResolutionAdjustment.MULTIPLE_OF_16.getValue());
    assertEquals(5, ResolutionAdjustment.getEntries().size());
    assertEquals(InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext(), ContextUtils.getApplicationContext());
  }
}
