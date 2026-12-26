package org.webrtc;

import static org.junit.Assert.assertTrue;

import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/** What tiny-webrtc-compat's README says of Google's library: it takes frames after their capturer stopped */
public class LateFrameTest {
  @Test
  public void aFrameAfterTheCapturerStoppedGoesOn() throws Exception {
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).createInitializationOptions());
    PeerConnectionFactory factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
    VideoSource source = factory.createVideoSource(false);
    VideoTrack track = factory.createVideoTrack("late", source);
    CountDownLatch seen = new CountDownLatch(1);
    // a sink gets what an encoder does
    track.addSink(it -> seen.countDown());
    CapturerObserver to = source.getCapturerObserver();
    to.onCapturerStarted(true);
    to.onCapturerStopped();
    VideoFrame frame = new VideoFrame(JavaI420Buffer.allocate(64, 64), 0, System.nanoTime());
    to.onFrameCaptured(frame);
    frame.release();
    assertTrue(seen.await(10, TimeUnit.SECONDS));
    track.dispose();
    source.dispose();
    factory.dispose();
  }
}
