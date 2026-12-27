package org.webrtc;

import androidx.annotation.Nullable;
import java.util.regex.Pattern;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.webrtc.PeerConnection.IceServer;
import org.webrtc.PeerConnection.RTCConfiguration;

/** Turns Google's {@link RTCConfiguration} into the web's */
final class ConnectionSettings {
  /** What the address of an ICE server looks like, as far as every web view agrees */
  private static final Pattern SERVER = Pattern.compile("(?i)(stun|turn)s?:[^\\s?]+(\\?.*)?");

  /** Not for objects */
  private ConnectionSettings() {}

  /**
   * The web's {@code RTCConfiguration} for {@code from} as a part of a script, or null if WebRTC wouldn't take its ICE servers.
   *
   * @throws UnsupportedOperationException if it asks for something that isn't possible here and the app would rely on
   */
  @Nullable
  static String script(RTCConfiguration from) {
    refuse(from);
    ignore(from);
    StringBuilder script = new StringBuilder("{ iceServers: [");
    if (from.iceServers != null) {
      for (IceServer server : from.iceServers) {
        String it = script(server);
        if (it == null) return null;
        script.append(it).append(", ");
      }
    }
    script.append("], iceTransportPolicy: '").append(from.iceTransportsType == PeerConnection.IceTransportsType.RELAY ? "relay" : "all");
    return script.append("', bundlePolicy: '").append(bundlePolicy(from.bundlePolicy)).append("', iceCandidatePoolSize: ")
        .append(Math.max(0, Math.min(255, from.iceCandidatePoolSize))).append(" }").toString();
  }

  /** The web's {@code RTCIceServer} for {@code server}, or null if WebRTC wouldn't take it */
  @Nullable
  private static String script(IceServer server) {
    StringBuilder urls = new StringBuilder();
    boolean relays = false;
    for (String url : server.urls) {
      if (!SERVER.matcher(url).matches()) {
        Logging.e("tiny-webrtc", "Not the address of an ICE server: " + url);
        return null;
      }
      boolean relay = url.regionMatches(true, 0, "turn", 0, 4);
      relays |= relay;
      // Google's library skips what's after the ? of a STUN server, which web views don't allow
      urls.append(FactoryPage.quote(relay || url.indexOf('?') < 0 ? url : url.substring(0, url.indexOf('?')))).append(", ");
    }
    if (relays && (server.username.isEmpty() || server.password.isEmpty())) {
      Logging.e("tiny-webrtc", "A TURN server needs a username and a password");
      return null;
    }
    String login = relays ? ", username: " + FactoryPage.quote(server.username) + ", credential: " + FactoryPage.quote(server.password) : "";
    return "{ urls: [" + urls + "]" + login + " }";
  }

  /** The web's name for {@code policy} */
  private static String bundlePolicy(PeerConnection.BundlePolicy policy) {
    switch (policy) {
      case MAXBUNDLE: return "max-bundle";
      case MAXCOMPAT: return "max-compat";
      default: return "balanced";
    }
  }

  /** Throws for what would break the app without a word if it were ignored */
  private static void refuse(RTCConfiguration it) {
    if (it.iceTransportsType == PeerConnection.IceTransportsType.NONE || it.iceTransportsType == PeerConnection.IceTransportsType.NOHOST) {
      throw Unavailable.refuse("IceTransportsType." + it.iceTransportsType, "a web view would give away the device's addresses all the same");
    }
    if (it.sdpSemantics == PeerConnection.SdpSemantics.PLAN_B) {
      throw Unavailable.refuse("SdpSemantics.PLAN_B", "web views don't have it since 2021, so use UNIFIED_PLAN");
    }
    if (it.certificate != null) throw Unavailable.refuse("RTCConfiguration.certificate", "a web view only uses certificates it made itself");
    if (it.turnCustomizer != null) throw Unavailable.refuse("RTCConfiguration.turnCustomizer", "it's native code");
    if (it.cryptoOptions != null && it.cryptoOptions.getSFrame().getRequireFrameEncryption()) {
      throw Unavailable.refuse("FrameEncryptor", "it's native code, and without one, audio and video would only be encrypted on their way, as always with WebRTC");
    }
  }

  /** Logs what does nothing here, if it was set to something else than it is at first */
  private static void ignore(RTCConfiguration it) {
    RTCConfiguration usual = new RTCConfiguration(it.iceServers);
    if (it.continualGatheringPolicy != usual.continualGatheringPolicy) {
      Unavailable.ignore("ContinualGatheringPolicy.GATHER_CONTINUALLY", "after a change of the network, the connection needs an ICE restart");
    }
    if (it.rtcpMuxPolicy != usual.rtcpMuxPolicy) Unavailable.ignore("RtcpMuxPolicy.NEGOTIATE", "RTCP always shares the port of RTP");
    if (it.tcpCandidatePolicy != usual.tcpCandidatePolicy) Unavailable.ignore("TcpCandidatePolicy.DISABLED", "it may offer TCP candidates");
    if (it.candidateNetworkPolicy != usual.candidateNetworkPolicy) {
      Unavailable.ignore("CandidateNetworkPolicy.LOW_COST", "it may use a network that costs money");
    }
    if (it.portAllocatorMinPort != 0 || it.portAllocatorMaxPort != 0 || it.portAllocatorFlags != 0) {
      Unavailable.ignore("RTCConfiguration.portAllocator…", "it uses any port");
    }
    if (it.cryptoOptions != null) Unavailable.ignore("CryptoOptions.Srtp", "the web view chooses the encryption");
    boolean tuned = it.audioJitterBufferMaxPackets != usual.audioJitterBufferMaxPackets
        || it.audioJitterBufferFastAccelerate != usual.audioJitterBufferFastAccelerate
        || it.iceConnectionReceivingTimeout != usual.iceConnectionReceivingTimeout
        || it.iceBackupCandidatePairPingInterval != usual.iceBackupCandidatePairPingInterval
        || it.keyType != usual.keyType || it.pruneTurnPorts || it.turnPortPrunePolicy != usual.turnPortPrunePolicy
        || it.presumeWritableWhenFullyRelayed || it.surfaceIceCandidatesOnIceTransportTypeChanged
        || it.iceCheckIntervalStrongConnectivityMs != null || it.iceCheckIntervalWeakConnectivityMs != null
        || it.iceCheckMinInterval != null || it.iceUnwritableTimeMs != null || it.iceUnwritableMinChecks != null
        || it.stunCandidateKeepaliveIntervalMs != null || it.stableWritableConnectionPingIntervalMs != null
        || it.disableIPv6OnWifi || it.maxIPv6Networks != usual.maxIPv6Networks || it.enableDscp
        || it.enableCpuOveruseDetection != usual.enableCpuOveruseDetection || it.suspendBelowMinBitrate
        || it.screencastMinBitrate != null || it.networkPreference != usual.networkPreference
        || it.turnLoggingId != null || it.offerExtmapAllowMixed != usual.offerExtmapAllowMixed;
    if (tuned) Unavailable.ignore("Some of the RTCConfiguration, such as intervals, limits and preferences", "the web view has its own");
    if (it.iceServers == null) return;
    for (IceServer server : it.iceServers) {
      if (server.tlsCertPolicy != PeerConnection.TlsCertPolicy.TLS_CERT_POLICY_SECURE) {
        Unavailable.ignore("TLS_CERT_POLICY_INSECURE_NO_CHECK", "a TURN server needs a certificate that the web view trusts");
      }
      if (!server.hostname.isEmpty() || server.tlsAlpnProtocols != null || server.tlsEllipticCurves != null) {
        Unavailable.ignore("IceServer's hostname, tlsAlpnProtocols and tlsEllipticCurves", "the web view goes by the address alone");
      }
    }
  }
}
