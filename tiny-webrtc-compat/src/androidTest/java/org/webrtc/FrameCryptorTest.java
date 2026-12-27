package org.webrtc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** What a key provider and its cryptors do without a call; those are tried in compare/, beside Stream's library */
public class FrameCryptorTest {
  private PeerConnectionFactory factory;

  @Before
  public void setUp() {
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(InstrumentationRegistry.getInstrumentation().getTargetContext()).createInitializationOptions());
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
  }

  @After
  public void tearDown() {
    factory.dispose();
    // the next tests don't encrypt
    FrameCryptorFactory.isAskedFor = false;
  }

  private static FrameCryptorKeyProvider keys() {
    return FrameCryptorFactory.createFrameCryptorKeyProvider(true, new byte[] {1, 2, 3}, 0, new byte[0], -1, 16, false);
  }

  private PeerConnection connection() {
    PeerConnection it = factory.createPeerConnection(new ArrayList<>(), new Nobody());
    assertNotNull(it);
    return it;
  }

  @Test
  public void anOldWebViewIsRefusedAndNothingIsShut() {
    assumeTrue(WebViewVersion.get() < 109);
    assertThrows(UnsupportedOperationException.class, FrameCryptorTest::keys);
    assertEquals(false, FrameCryptorFactory.isAskedFor);
  }

  @Test
  public void aConnectionFromBeforeTheKeysTakesNoCryptor() {
    assumeTrue(WebViewVersion.get() >= 109);
    PeerConnection before = connection();
    RtpSender sender = before.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).getSender();
    FrameCryptorKeyProvider keys = keys();
    assertThrows(IllegalStateException.class, () -> FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, keys));
    before.dispose();
  }

  /** People come and go in a long call, and each new key goes to all that are there */
  @Test
  public void cryptorsOfThoseWhoLeftAreForgotten() {
    assumeTrue(WebViewVersion.get() >= 109);
    FrameCryptorKeyProvider keys = keys();
    List<PeerConnection> connections = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      PeerConnection it = connection();
      connections.add(it);
      RtpTransceiver line = it.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO);
      FrameCryptorFactory.createFrameCryptorForRtpSender(factory, line.getSender(), "me", FrameCryptorAlgorithm.AES_GCM, keys);
      FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, line.getReceiver(), "them", FrameCryptorAlgorithm.AES_GCM, keys);
    }
    assertEquals(6, keys.cryptors().size());
    connections.remove(0).dispose();
    assertEquals(4, keys.cryptors().size());
    // another one for the same sender takes the place of the first
    RtpSender sender = connections.get(0).getSenders().get(0);
    FrameCryptorFactory.createFrameCryptorForRtpSender(factory, sender, "me", FrameCryptorAlgorithm.AES_GCM, keys);
    assertEquals(4, keys.cryptors().size());
    for (PeerConnection it : connections) it.dispose();
    assertTrue(keys.cryptors().isEmpty());
    assertTrue(keys.setSharedKey(0, new byte[] {4}));
  }

  /** Doesn't listen */
  private static class Nobody implements PeerConnection.Observer {
    @Override public void onSignalingChange(PeerConnection.SignalingState now) {}
    @Override public void onIceConnectionChange(PeerConnection.IceConnectionState now) {}
    @Override public void onIceConnectionReceivingChange(boolean is) {}
    @Override public void onIceGatheringChange(PeerConnection.IceGatheringState now) {}
    @Override public void onIceCandidate(IceCandidate it) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] them) {}
    @Override public void onDataChannel(DataChannel it) {}
    @Override public void onRenegotiationNeeded() {}
  }
}
