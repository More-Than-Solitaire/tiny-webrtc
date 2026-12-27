package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Build;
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
import org.webrtc.audio.AudioRecordDataCallback;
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

    /** How loud the loudest piece was so far; guarded by this */
    private double loudest;

    /** Whether any piece since that was asked for wasn't as loud as the microphone is, and wasn't silent either; guarded by this */
    private boolean isQuiet;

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
      loudest = Math.max(loudest, level);
      isQuiet |= level > 0.02 && level < 0.2;
      count++;
    }

    synchronized int count() {
      return count;
    }

    synchronized double loudest() {
      return loudest;
    }

    /** Waits until something is heard that isn't as loud as the microphone is. Any piece will do, as a slow emulator has silence between those that came back in time. */
    void hearsQuietly() throws Exception {
      synchronized (this) {
        isQuiet = false;
      }
      for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S); System.nanoTime() < end; Thread.sleep(50)) {
        synchronized (this) {
          if (isQuiet) return;
        }
      }
      throw new AssertionError("Nothing arrived, after " + count() + " pieces");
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

  /** Takes a new factory whose microphone, which is as loud as it can be, is changed by {@code changer}, and returns what's heard of it here and there, after a while of listening */
  private Ear[] heardThrough(AudioRecordDataCallback changer) throws Exception {
    source.dispose();
    factory.dispose();
    JavaAudioDeviceModule module = JavaAudioDeviceModule.builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).setAudioRecordDataCallback(changer)
        .createAudioDeviceModule();
    module.setSpeakerMute(true);
    factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory();
    source = factory.createAudioSource(new MediaConstraints());
    track = factory.createAudioTrack("mic", source);
    Side us = new Side(), them = new Side();
    us.connection.addTrack(track);
    Ear ours = new Ear(), theirs = new Ear();
    track.addSink(ours);
    them.receiver.thenAccept(it -> ((AudioTrack) it.track()).addSink(theirs));
    negotiate(us, them);
    return new Ear[] {ours, theirs};
  }

  /** Makes it a sixteenth as loud, wherever it's asked to in the buffer */
  private static void hush(ByteBuffer sound) {
    for (int i = 0; i + 1 < sound.limit(); i += 2) sound.putShort(i, (short) (sound.getShort(i) / 16));
  }

  /** From the first sample on, as whoever changes a voice may want to hide it */
  @Test
  public void onlyWhatTheAppMadeOfTheMicrophoneIsSent() throws Exception {
    AtomicInteger count = new AtomicInteger();
    CompletableFuture<String> got = new CompletableFuture<>();
    Ear[] all = heardThrough((format, channels, rate, sound) -> {
      count.incrementAndGet();
      got.complete(format + " " + channels + " " + (sound.remaining() == rate / 100 * 2) + " " + sound.isDirect() + " " + Thread.currentThread().getName());
      hush(sound);
    });
    for (Ear it : all) it.hearsQuietly();
    assertEquals("2 1 true true AudioRecordJavaThread", got.get());
    Thread.sleep(3000);
    for (Ear it : all) assertTrue("The microphone went out as it was: " + it.loudest(), it.loudest() < 0.2);
    // an emulator can be too slow to give the app all of them
    assertTrue(count + " pieces in 3 s", count.get() > (Build.HARDWARE.equals("ranchu") ? 10 : 200));
    // muted, it's silent for the app too, which goes on
    track.setEnabled(false);
    for (Ear it : all) it.waitFor(false);
    track.setEnabled(true);
    for (Ear it : all) it.hearsQuietly();
    for (Ear it : all) assertTrue(it.loudest() < 0.2);
  }

  /** It fails at first and now and then, and takes too long now and then */
  @Test
  public void anAppThatFailsOrIsLateSendsSilenceAndNotTheMicrophone() throws Exception {
    AtomicInteger count = new AtomicInteger();
    Ear[] all = heardThrough((format, channels, rate, sound) -> {
      int number = count.incrementAndGet();
      if (number < 100 || number % 50 == 0) throw new IllegalStateException("no model");
      if (number % 120 == 0) sleep(700);
      hush(sound);
    });
    for (Ear it : all) it.hearsQuietly();
    Thread.sleep(5000);
    for (Ear it : all) assertTrue("The microphone went out as it was: " + it.loudest(), it.loudest() < 0.2);
  }

  /** One that can't keep up at all gets silence sent, and doesn't hold up anything else */
  @Test
  public void anAppThatIsFarTooSlowSendsSilence() throws Exception {
    AtomicInteger count = new AtomicInteger();
    Ear[] all = heardThrough((format, channels, rate, sound) -> {
      count.incrementAndGet();
      sleep(400);
    });
    Thread.sleep(6000);
    assertTrue(count.get() > 5);
    for (Ear it : all) assertTrue("The microphone went out as it was: " + it.loudest(), it.loudest() < 0.005);
    assertTrue("Our own side isn't heard", all[0].count() > 0);
  }

  private static void sleep(int ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      throw new AssertionError(e);
    }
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
