package org.webrtc.compare;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.appspot.apprtc.AppRTCClient.SignalingParameters;
import org.appspot.apprtc.PeerConnectionClient;
import org.junit.Before;
import org.junit.Test;
import org.webrtc.Camera2Enumerator;
import org.webrtc.EglBase;
import org.webrtc.IceCandidate;
import org.webrtc.MadeUp;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RTCStatsReport;
import org.webrtc.SessionDescription;
import org.webrtc.VideoCapturer;
import org.webrtc.VideoFrame;
import org.webrtc.VideoSink;

/** A call between two of {@link PeerConnectionClient}, the heart of Google's own sample app AppRTC, whose files are unchanged */
public class SampleTest {
  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

  /** One side of the call, which does with the client what AppRTC's CallActivity does */
  private class Side implements PeerConnectionClient.PeerConnectionEvents, VideoSink {
    final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    final EglBase egl = EglBase.create();
    final PeerConnectionClient client;
    private final boolean isFirst;
    private final List<IceCandidate> early = new ArrayList<>();
    private Side other;
    private int frames;

    Side(boolean isFirst) throws Exception {
      this.isFirst = isFirst;
      client = new PeerConnectionClient(context, egl, new PeerConnectionClient.PeerConnectionParameters(true, false, false, 640, 480, 20, 1700, "VP8", true, false, 0, "OPUS",
          false, false, false, false, false, false, false, false, false,
          new PeerConnectionClient.DataChannelParameters(true, -1, -1, "", false, -1)), this);
      client.createPeerConnectionFactory(new PeerConnectionFactory.Options());
      Field factory = PeerConnectionClient.class.getDeclaredField("factory");
      factory.setAccessible(true);
      for (int i = 0; i < 100 && factory.get(client) == null; i++) Thread.sleep(50);
      MadeUp.devices((PeerConnectionFactory) factory.get(client));
    }

    void start() {
      Camera2Enumerator all = new Camera2Enumerator(context);
      VideoCapturer camera = all.createCapturer(all.getDeviceNames()[0], null);
      client.createPeerConnection(frame -> {}, this, camera, new SignalingParameters(Collections.emptyList(), isFirst, "", "", "", null, null));
    }

    /** Has the candidates go to the other side from now on, as it has the description they belong to */
    private synchronized void trickle() {
      if (early.isEmpty() && isReady) return;
      isReady = true;
      for (IceCandidate it : early) other.client.addRemoteIceCandidate(it);
      early.clear();
    }

    private boolean isReady;

    @Override
    public void onLocalDescription(SessionDescription sdp) {
      other.client.setRemoteDescription(sdp);
      if (isFirst) other.client.createAnswer();
      trickle();
    }

    @Override
    public synchronized void onIceCandidate(IceCandidate candidate) {
      if (isReady) other.client.addRemoteIceCandidate(candidate); else early.add(candidate);
    }

    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onIceConnected() {}
    @Override public void onIceDisconnected() {}
    @Override public void onConnected() { events.add("connected"); }
    @Override public void onDisconnected() {}
    @Override public void onPeerConnectionClosed() { events.add("closed"); }
    @Override public void onPeerConnectionStatsReady(RTCStatsReport report) {}
    @Override public void onPeerConnectionError(String description) { events.add("error " + description); }

    @Override
    public void onFrame(VideoFrame frame) {
      if (++frames == 20) events.add("sees " + frame.getRotatedWidth() * 3 / frame.getRotatedHeight() + ":3");
    }

    void expect(String... wanted) throws Exception {
      List<String> missing = new ArrayList<>(java.util.Arrays.asList(wanted));
      while (!missing.isEmpty()) {
        String it = events.poll(PATIENCE_S, TimeUnit.SECONDS);
        assertNotNull("No " + missing + " for " + PATIENCE_S + " s", it);
        assertTrue(it + " instead of " + missing, missing.remove(it));
      }
    }
  }

  @Before
  public void setUp() {
    MadeUp.assumeNothingReal();
    assumeTrue("There's no camera", new Camera2Enumerator(context).getDeviceNames().length > 0);
  }

  @Test
  public void googlesSampleCallsItself() throws Exception {
    Side first = new Side(true), second = new Side(false);
    first.other = second;
    second.other = first;
    first.start();
    second.start();
    first.client.createOffer();
    first.expect("connected", "sees 4:3");
    second.expect("connected", "sees 4:3");
    first.client.setVideoMaxBitrate(300);
    first.client.setAudioEnabled(false);
    first.client.stopVideoSource();
    first.client.startVideoSource();
    first.client.switchCamera();
    first.client.close();
    second.client.close();
    first.expect("closed");
    second.expect("closed");
    assertEquals(0, first.events.size() + second.events.size());
  }
}
