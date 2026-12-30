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

import android.os.ParcelFileDescriptor;
import androidx.annotation.IntDef;
import androidx.annotation.Nullable;
import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcCandidate;
import org.morethansolitaire.tinywebrtc.engine.RtcChannel;
import org.morethansolitaire.tinywebrtc.engine.RtcChannelConfig;
import org.morethansolitaire.tinywebrtc.engine.RtcConfig;
import org.morethansolitaire.tinywebrtc.engine.RtcConnection;
import org.morethansolitaire.tinywebrtc.engine.RtcDescription;
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver;

/**
 * A connection to another device, with the API of Google's library and the WebRTC of the system's web view. What the app reads, such as
 * {@link #signalingState()}, is what the web view said last; what it does happens in order.
 */
public class PeerConnection {
  /** Tracks PeerConnectionInterface::IceGatheringState */
  public enum IceGatheringState {
    NEW,
    GATHERING,
    COMPLETE;
  }

  /** Tracks PeerConnectionInterface::IceConnectionState */
  public enum IceConnectionState {
    NEW,
    CHECKING,
    CONNECTED,
    COMPLETED,
    FAILED,
    DISCONNECTED,
    CLOSED;
  }

  /** Tracks PeerConnectionInterface::PeerConnectionState */
  public enum PeerConnectionState {
    NEW,
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
    FAILED,
    CLOSED;
  }

  /** Tracks PeerConnectionInterface::TlsCertPolicy */
  public enum TlsCertPolicy {
    TLS_CERT_POLICY_SECURE,
    TLS_CERT_POLICY_INSECURE_NO_CHECK,
  }

  /** Tracks PeerConnectionInterface::SignalingState */
  public enum SignalingState {
    STABLE,
    HAVE_LOCAL_OFFER,
    HAVE_LOCAL_PRANSWER,
    HAVE_REMOTE_OFFER,
    HAVE_REMOTE_PRANSWER,
    CLOSED;
  }

  /** Java version of PeerConnectionObserver. */
  public static interface Observer {
    /** Triggered when the SignalingState changes. */
    void onSignalingChange(SignalingState newState);

    /** Triggered when the IceConnectionState changes. */
    void onIceConnectionChange(IceConnectionState newState);

    /* Triggered when the standard-compliant state transition of IceConnectionState happens. */
    default void onStandardizedIceConnectionChange(IceConnectionState newState) {}

    /** Triggered when the PeerConnectionState changes. */
    default void onConnectionChange(PeerConnectionState newState) {}

    /** Triggered when the ICE connection receiving status changes. */
    void onIceConnectionReceivingChange(boolean receiving);

    /** Triggered when the IceGatheringState changes. */
    void onIceGatheringChange(IceGatheringState newState);

    /** Triggered when a new ICE candidate has been found. */
    void onIceCandidate(IceCandidate candidate);

    /** Triggered when gathering of an ICE candidate failed. */
    default void onIceCandidateError(IceCandidateErrorEvent event) {}

    /** Triggered when some ICE candidates have been removed. */
    void onIceCandidatesRemoved(IceCandidate[] candidates);

    /** Triggered when the ICE candidate pair is changed. */
    default void onSelectedCandidatePairChanged(CandidatePairChangeEvent event) {}

    /** Triggered when media is received on a new stream from remote peer. */
    default void onAddStream(MediaStream stream) {}

    /** Triggered when a remote peer close a stream. */
    default void onRemoveStream(MediaStream stream) {}

    /** Triggered when a remote peer opens a DataChannel. */
    void onDataChannel(DataChannel dataChannel);

    /** Triggered when renegotiation is necessary. */
    void onRenegotiationNeeded();

    /**
     * Triggered when a new track is signaled by the remote peer, as a result of
     * setRemoteDescription.
     */
    default void onAddTrack(RtpReceiver receiver, MediaStream[] mediaStreams){};

    /**
     * Triggered when a previously added remote track is removed by the remote
     * peer, as a result of setRemoteDescription.
     */
    default void onRemoveTrack(RtpReceiver receiver){};

    /**
     * Triggered when the signaling from SetRemoteDescription indicates that a transceiver
     * will be receiving media from a remote endpoint. This is only called if UNIFIED_PLAN
     * semantics are specified. The transceiver will be disposed automatically.
     */
    default void onTrack(RtpTransceiver transceiver){};
  }

  /** Java version of PeerConnectionInterface.IceServer. */
  public static class IceServer {
    // List of URIs associated with this server. Valid formats are described
    // in RFC7064 and RFC7065, and more may be added in the future. The "host"
    // part of the URI may contain either an IP address or a hostname.
    @Deprecated public final String uri;
    public final List<String> urls;
    public final String username;
    public final String password;
    public final TlsCertPolicy tlsCertPolicy;

    // If the URIs in `urls` only contain IP addresses, this field can be used
    // to indicate the hostname, which may be necessary for TLS (using the SNI
    // extension). If `urls` itself contains the hostname, this isn't
    // necessary.
    public final String hostname;

    // List of protocols to be used in the TLS ALPN extension.
    public final List<String> tlsAlpnProtocols;

    // List of elliptic curves to be used in the TLS elliptic curves extension.
    // Only curve names supported by OpenSSL should be used (eg. "P-256","X25519").
    public final List<String> tlsEllipticCurves;

    /** Convenience constructor for STUN servers. */
    @Deprecated
    public IceServer(String uri) {
      this(uri, "", "");
    }

    @Deprecated
    public IceServer(String uri, String username, String password) {
      this(uri, username, password, TlsCertPolicy.TLS_CERT_POLICY_SECURE);
    }

    @Deprecated
    public IceServer(String uri, String username, String password, TlsCertPolicy tlsCertPolicy) {
      this(uri, username, password, tlsCertPolicy, "");
    }

    @Deprecated
    public IceServer(String uri, String username, String password, TlsCertPolicy tlsCertPolicy,
        String hostname) {
      this(uri, Collections.singletonList(uri), username, password, tlsCertPolicy, hostname, null,
          null);
    }

    private IceServer(String uri, List<String> urls, String username, String password,
        TlsCertPolicy tlsCertPolicy, String hostname, List<String> tlsAlpnProtocols,
        List<String> tlsEllipticCurves) {
      if (uri == null || urls == null || urls.isEmpty()) {
        throw new IllegalArgumentException("uri == null || urls == null || urls.isEmpty()");
      }
      for (String it : urls) {
        if (it == null) {
          throw new IllegalArgumentException("urls element is null: " + urls);
        }
      }
      if (username == null) {
        throw new IllegalArgumentException("username == null");
      }
      if (password == null) {
        throw new IllegalArgumentException("password == null");
      }
      if (hostname == null) {
        throw new IllegalArgumentException("hostname == null");
      }
      this.uri = uri;
      this.urls = urls;
      this.username = username;
      this.password = password;
      this.tlsCertPolicy = tlsCertPolicy;
      this.hostname = hostname;
      this.tlsAlpnProtocols = tlsAlpnProtocols;
      this.tlsEllipticCurves = tlsEllipticCurves;
    }

    @Override
    public String toString() {
      return urls + " [" + username + ":" + password + "] [" + tlsCertPolicy + "] [" + hostname
          + "] [" + tlsAlpnProtocols + "] [" + tlsEllipticCurves + "]";
    }

    @Override
    public boolean equals(@Nullable Object obj) {
      if (obj == null) {
        return false;
      }
      if (obj == this) {
        return true;
      }
      if (!(obj instanceof IceServer)) {
        return false;
      }
      IceServer other = (IceServer) obj;
      return (uri.equals(other.uri) && urls.equals(other.urls) && username.equals(other.username)
          && password.equals(other.password) && tlsCertPolicy.equals(other.tlsCertPolicy)
          && hostname.equals(other.hostname) && tlsAlpnProtocols.equals(other.tlsAlpnProtocols)
          && tlsEllipticCurves.equals(other.tlsEllipticCurves));
    }

    @Override
    public int hashCode() {
      Object[] values = {uri, urls, username, password, tlsCertPolicy, hostname, tlsAlpnProtocols,
          tlsEllipticCurves};
      return Arrays.hashCode(values);
    }

    public static Builder builder(String uri) {
      return new Builder(Collections.singletonList(uri));
    }

    public static Builder builder(List<String> urls) {
      return new Builder(urls);
    }

    public static class Builder {
      @Nullable private final List<String> urls;
      private String username = "";
      private String password = "";
      private TlsCertPolicy tlsCertPolicy = TlsCertPolicy.TLS_CERT_POLICY_SECURE;
      private String hostname = "";
      private List<String> tlsAlpnProtocols;
      private List<String> tlsEllipticCurves;

      private Builder(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
          throw new IllegalArgumentException("urls == null || urls.isEmpty(): " + urls);
        }
        this.urls = urls;
      }

      public Builder setUsername(String username) {
        this.username = username;
        return this;
      }

      public Builder setPassword(String password) {
        this.password = password;
        return this;
      }

      public Builder setTlsCertPolicy(TlsCertPolicy tlsCertPolicy) {
        this.tlsCertPolicy = tlsCertPolicy;
        return this;
      }

      public Builder setHostname(String hostname) {
        this.hostname = hostname;
        return this;
      }

      public Builder setTlsAlpnProtocols(List<String> tlsAlpnProtocols) {
        this.tlsAlpnProtocols = tlsAlpnProtocols;
        return this;
      }

      public Builder setTlsEllipticCurves(List<String> tlsEllipticCurves) {
        this.tlsEllipticCurves = tlsEllipticCurves;
        return this;
      }

      public IceServer createIceServer() {
        return new IceServer(urls.get(0), urls, username, password, tlsCertPolicy, hostname,
            tlsAlpnProtocols, tlsEllipticCurves);
      }
    }
  }

  /** Java version of PeerConnectionInterface.IceTransportsType */
  public enum IceTransportsType { NONE, RELAY, NOHOST, ALL }

  /** Java version of PeerConnectionInterface.BundlePolicy */
  public enum BundlePolicy { BALANCED, MAXBUNDLE, MAXCOMPAT }

  /** Java version of PeerConnectionInterface.RtcpMuxPolicy */
  public enum RtcpMuxPolicy { NEGOTIATE, REQUIRE }

  /** Java version of PeerConnectionInterface.TcpCandidatePolicy */
  public enum TcpCandidatePolicy { ENABLED, DISABLED }

  /** Java version of PeerConnectionInterface.CandidateNetworkPolicy */
  public enum CandidateNetworkPolicy { ALL, LOW_COST }

  // Keep in sync with webrtc/rtc_base/network_constants.h.
  public enum AdapterType {
    UNKNOWN(0),
    ETHERNET(1 << 0),
    WIFI(1 << 1),
    CELLULAR(1 << 2),
    VPN(1 << 3),
    LOOPBACK(1 << 4),
    ADAPTER_TYPE_ANY(1 << 5),
    CELLULAR_2G(1 << 6),
    CELLULAR_3G(1 << 7),
    CELLULAR_4G(1 << 8),
    CELLULAR_5G(1 << 9);

    public final Integer bitMask;
    private AdapterType(Integer bitMask) {
      this.bitMask = bitMask;
    }
  }

  /** Java version of webrtc::KeyType */
  public enum KeyType { RSA, ECDSA }

  /** Java version of PeerConnectionInterface.ContinualGatheringPolicy */
  public enum ContinualGatheringPolicy { GATHER_ONCE, GATHER_CONTINUALLY }

  /** Java version of webrtc::PortPrunePolicy */
  public enum PortPrunePolicy {
    NO_PRUNE, // Do not prune turn port.
    PRUNE_BASED_ON_PRIORITY, // Prune turn port based the priority on the same network
    KEEP_FIRST_READY // Keep the first ready port and prune the rest on the same network.
  }

  /**
   * Java version of webrtc::SdpSemantics.
   *
   * Configure the SDP semantics used by this PeerConnection. By default, this
   * is UNIFIED_PLAN which is compliant to the WebRTC 1.0 specification. It is
   * possible to overrwite this to the deprecated PLAN_B SDP format, but note
   * that PLAN_B will be deleted at some future date, see
   * https://crbug.com/webrtc/13528.
   *
   * UNIFIED_PLAN will cause PeerConnection to create offers and answers with
   * multiple m= sections where each m= section maps to one RtpSender and one
   * RtpReceiver (an RtpTransceiver), either both audio or both video. This
   * will also cause PeerConnection to ignore all but the first a=ssrc lines
   * that form a Plan B stream.
   *
   * PLAN_B will cause PeerConnection to create offers and answers with at most
   * one audio and one video m= section with multiple RtpSenders and
   * RtpReceivers specified as multiple a=ssrc lines within the section. This
   * will also cause PeerConnection to ignore all but the first m= section of
   * the same media type.
   */
  public enum SdpSemantics {
    // TODO(https://crbug.com/webrtc/13528): Remove support for PLAN_B.
    @Deprecated PLAN_B,
    UNIFIED_PLAN
  }

  // Keep in sync with webrtc/p2p/base/port_allocator.h
  @IntDef(
      flag = true,
      value = {PORTALLOCATOR_ENABLE_ANY_ADDRESS_PORTS})
  @Retention(RetentionPolicy.SOURCE)
  public @interface PortAllocatorFlags {}

  public static final int PORTALLOCATOR_ENABLE_ANY_ADDRESS_PORTS = 0x8000;

  /** Java version of PeerConnectionInterface.RTCConfiguration */
  // TODO(qingsi): Resolve the naming inconsistency of fields with/without units.
  public static class RTCConfiguration {
    public IceTransportsType iceTransportsType;
    public List<IceServer> iceServers;
    public BundlePolicy bundlePolicy;
    @Nullable public RtcCertificatePem certificate;
    public RtcpMuxPolicy rtcpMuxPolicy;
    public TcpCandidatePolicy tcpCandidatePolicy;
    public CandidateNetworkPolicy candidateNetworkPolicy;
    public int audioJitterBufferMaxPackets;
    public boolean audioJitterBufferFastAccelerate;
    public int iceConnectionReceivingTimeout;
    public int iceBackupCandidatePairPingInterval;
    public KeyType keyType;
    public ContinualGatheringPolicy continualGatheringPolicy;
    public int iceCandidatePoolSize;
    @Deprecated // by the turnPortPrunePolicy. See bugs.webrtc.org/11026
    public boolean pruneTurnPorts;
    public PortPrunePolicy turnPortPrunePolicy;
    public boolean presumeWritableWhenFullyRelayed;
    public boolean surfaceIceCandidatesOnIceTransportTypeChanged;
    // The following fields define intervals in milliseconds at which ICE
    // connectivity checks are sent.
    //
    // We consider ICE is "strongly connected" for an agent when there is at
    // least one candidate pair that currently succeeds in connectivity check
    // from its direction i.e. sending a ping and receives a ping response, AND
    // all candidate pairs have sent a minimum number of pings for connectivity
    // (this number is implementation-specific). Otherwise, ICE is considered in
    // "weak connectivity".
    //
    // Note that the above notion of strong and weak connectivity is not defined
    // in RFC 5245, and they apply to our current ICE implementation only.
    //
    // 1) iceCheckIntervalStrongConnectivityMs defines the interval applied to
    // ALL candidate pairs when ICE is strongly connected,
    // 2) iceCheckIntervalWeakConnectivityMs defines the counterpart for ALL
    // pairs when ICE is weakly connected, and
    // 3) iceCheckMinInterval defines the minimal interval (equivalently the
    // maximum rate) that overrides the above two intervals when either of them
    // is less.
    @Nullable public Integer iceCheckIntervalStrongConnectivityMs;
    @Nullable public Integer iceCheckIntervalWeakConnectivityMs;
    @Nullable public Integer iceCheckMinInterval;
    // The time period in milliseconds for which a candidate pair must wait for response to
    // connectivitiy checks before it becomes unwritable.
    @Nullable public Integer iceUnwritableTimeMs;
    // The minimum number of connectivity checks that a candidate pair must sent without receiving
    // response before it becomes unwritable.
    @Nullable public Integer iceUnwritableMinChecks;
    // The interval in milliseconds at which STUN candidates will resend STUN binding requests
    // to keep NAT bindings open.
    // The default value in the implementation is used if this field is null.
    @Nullable public Integer stunCandidateKeepaliveIntervalMs;
    // The interval in milliseconds of pings sent when the connection is stable and writable.
    // The default value in the implementation is used if this field is null.
    @Nullable public Integer stableWritableConnectionPingIntervalMs;
    public boolean disableIPv6OnWifi;
    // By default, PeerConnection will use a limited number of IPv6 network
    // interfaces, in order to avoid too many ICE candidate pairs being created
    // and delaying ICE completion.
    //
    // Can be set to Integer.MAX_VALUE to effectively disable the limit.
    public int maxIPv6Networks;

    // These values will be overridden by MediaStream constraints if deprecated constraints-based
    // create peerconnection interface is used.
    public boolean enableDscp;
    public boolean enableCpuOveruseDetection;
    public boolean suspendBelowMinBitrate;
    @Nullable public Integer screencastMinBitrate;
    // Use "Unknown" to represent no preference of adapter types, not the
    // preference of adapters of unknown types.
    public AdapterType networkPreference;
    public SdpSemantics sdpSemantics;

    // This is an optional wrapper for the C++ webrtc::TurnCustomizer.
    @Nullable public TurnCustomizer turnCustomizer;

    /**
     * Defines advanced optional cryptographic settings related to SRTP and
     * frame encryption for native WebRTC. Setting this will overwrite any
     * options set through the PeerConnectionFactory (which is deprecated).
     */
    @Nullable public CryptoOptions cryptoOptions;

    /**
     * An optional string that if set will be attached to the
     * TURN_ALLOCATE_REQUEST which can be used to correlate client
     * logs with backend logs
     */
    @Nullable public String turnLoggingId;

    /**
     * Allow implicit rollback of local description when remote description
     * conflicts with local description.
     * See: https://w3c.github.io/webrtc-pc/#dom-peerconnection-setremotedescription
     */
    public boolean enableImplicitRollback;

    /**
     * Control if "a=extmap-allow-mixed" is included in the offer.
     * See: https://www.chromestatus.com/feature/6269234631933952
     */
    public boolean offerExtmapAllowMixed;

    /** Limit ports used for connections. */
    public int portAllocatorMinPort;
    public int portAllocatorMaxPort;

    /** Control port allocation, including what kinds of ports are allocated. */
    @PortAllocatorFlags public int portAllocatorFlags;

    /** Does nothing; Google removed it since */
    public boolean activeResetSrtpParams;

    /** Does nothing: the web view uses any port. Google has a flag of {@link #portAllocatorFlags} for it since. */
    public boolean enableIceGatheringOnAnyAddressPorts;

    // TODO(deadbeef): Instead of duplicating the defaults here, we should do
    // something to pick up the defaults from C++. The Objective-C equivalent
    // of RTCConfiguration does that.
    public RTCConfiguration(List<IceServer> iceServers) {
      iceTransportsType = IceTransportsType.ALL;
      bundlePolicy = BundlePolicy.BALANCED;
      rtcpMuxPolicy = RtcpMuxPolicy.REQUIRE;
      tcpCandidatePolicy = TcpCandidatePolicy.ENABLED;
      candidateNetworkPolicy = CandidateNetworkPolicy.ALL;
      this.iceServers = iceServers;
      audioJitterBufferMaxPackets = 200;
      audioJitterBufferFastAccelerate = false;
      iceConnectionReceivingTimeout = -1;
      iceBackupCandidatePairPingInterval = -1;
      keyType = KeyType.ECDSA;
      continualGatheringPolicy = ContinualGatheringPolicy.GATHER_ONCE;
      iceCandidatePoolSize = 0;
      pruneTurnPorts = false;
      turnPortPrunePolicy = PortPrunePolicy.NO_PRUNE;
      presumeWritableWhenFullyRelayed = false;
      surfaceIceCandidatesOnIceTransportTypeChanged = false;
      iceCheckIntervalStrongConnectivityMs = null;
      iceCheckIntervalWeakConnectivityMs = null;
      iceCheckMinInterval = null;
      iceUnwritableTimeMs = null;
      iceUnwritableMinChecks = null;
      stunCandidateKeepaliveIntervalMs = null;
      stableWritableConnectionPingIntervalMs = null;
      disableIPv6OnWifi = false;
      maxIPv6Networks = 5;
      enableDscp = false;
      enableCpuOveruseDetection = true;
      suspendBelowMinBitrate = false;
      screencastMinBitrate = null;
      networkPreference = AdapterType.UNKNOWN;
      sdpSemantics = SdpSemantics.UNIFIED_PLAN;
      cryptoOptions = null;
      turnLoggingId = null;
      enableImplicitRollback = false;
      offerExtmapAllowMixed = true;
      portAllocatorMinPort = 0;
      portAllocatorMaxPort = 0;
      portAllocatorFlags = 0;
    }
  }

  /** What the log says for a connection */
  private static final String TAG = "PeerConnection";

  /** The highest number of an SDP's line, which is a 16-bit number */
  private static final int HIGHEST_SHORT = 65_535;

  /** The connection itself */
  private final RtcConnection its;

  /** Calls the observers */
  private final WebRtcThread thread;

  /** What the app wants to be told */
  private final Observer observer;

  /** What the connection was made with, which {@link #setConfiguration} can't change all of */
  private final BundlePolicy bundlePolicy;

  /** Who sends and receives sound and pictures */
  private final Lines lines;

  /** Throws an {@link UnsupportedOperationException}, as only native code can make {@code factory} */
  public PeerConnection(NativePeerConnectionFactory factory) {
    throw Unavailable.refuse("NativePeerConnectionFactory", "it's native code");
  }

  /** The connection {@code its}, which this starts with {@code settings} from {@link ConnectionSettings#of} */
  PeerConnection(RtcConnection its, WebRtcThread thread, Codecs codecs, RTCConfiguration config, RtcConfig settings, Observer observer) {
    this.its = its;
    this.thread = thread;
    this.observer = observer;
    bundlePolicy = config.bundlePolicy;
    lines = new Lines(its, codecs, observer);
    its.start(settings, config.enableImplicitRollback, new Events());
  }

  /** Tells the observer what happens, in Google's words */
  private final class Events implements RtcConnection.Events {
    @Override
    public void onSignaling(String state) {
      observer.onSignalingChange(SignalingState.valueOf(constant(state)));
    }

    @Override
    public void onIce(String state) {
      IceConnectionState now = IceConnectionState.valueOf(constant(state));
      observer.onIceConnectionChange(now);
      observer.onStandardizedIceConnectionChange(now);
    }

    @Override
    public void onState(String state) {
      observer.onConnectionChange(PeerConnectionState.valueOf(constant(state)));
    }

    @Override
    public void onGathering(String state) {
      observer.onIceGatheringChange(IceGatheringState.valueOf(constant(state)));
    }

    @Override
    public void onCandidate(RtcCandidate it) {
      observer.onIceCandidate(new IceCandidate(it.mid, it.line, it.sdp, it.url, AdapterType.UNKNOWN));
    }

    @Override
    public void onUnreachable(String address, int port, int code, String url, String reason) {
      observer.onIceCandidateError(new IceCandidateErrorEvent(address, port, url, code, reason));
    }

    @Override
    public void onNeeded() {
      observer.onRenegotiationNeeded();
    }

    @Override
    public void onChannel(RtcChannel channel) {
      observer.onDataChannel(new DataChannel(channel, thread));
    }

    @Override
    public void onTransceivers(List<RtcTransceiver> added, List<RtcTransceiver> removed) {
      lines.tell(added, removed);
    }
  }

  /** The page it's in, for tests */
  FactoryPage page() {
    return its.page();
  }

  /** The name of a constant for the web's {@code value} */
  private static String constant(String value) {
    return value.replace('-', '_').toUpperCase(Locale.ROOT);
  }

  /** Google's class for {@code it}; null for null */
  @Nullable
  private static SessionDescription of(@Nullable RtcDescription it) {
    return it == null ? null : new SessionDescription(SessionDescription.Type.fromCanonicalForm(it.type), it.sdp);
  }

  /** The other way round */
  private static RtcDescription of(SessionDescription it) {
    return new RtcDescription(it.type.canonicalForm(), it.description);
  }

  /** This side's description with the candidates found so far, or null before there's one */
  public SessionDescription getLocalDescription() {
    return its.isReleased() ? null : of(its.getLocal());
  }

  /** The other side's description with its candidates, or null before there's one */
  public SessionDescription getRemoteDescription() {
    return its.isReleased() ? null : of(its.getRemote());
  }

  /** Throws an {@link UnsupportedOperationException} */
  public RtcCertificatePem getCertificate() {
    throw RtcCertificatePem.refusal();
  }

  /**
   * Opens a channel; null if the connection is closed or {@code init} makes no sense, such as an id that's in use. The id only counts if it's
   * negotiated; otherwise WebRTC chooses one.
   */
  public DataChannel createDataChannel(String label, DataChannel.Init init) {
    if (init.maxRetransmits < -1 || init.maxRetransmitTimeMs < -1 || (init.negotiated && init.id < 0)) return null;
    Integer id = init.negotiated ? init.id : null, times = init.maxRetransmits < 0 ? null : init.maxRetransmits;
    Integer timeMs = init.maxRetransmitTimeMs < 0 ? null : init.maxRetransmitTimeMs;
    RtcChannel channel = its.openChannel(new RtcChannelConfig(label, init.ordered, times, timeMs, init.protocol, id));
    if (channel == null) return null;
    if (!init.negotiated && init.id >= 0) Unavailable.ignore("DataChannel.Init.id without negotiated", "the web view chooses the id");
    return new DataChannel(channel, thread);
  }

  /**
   * Sends {@code track} in no stream; see {@link #addTrack(MediaStreamTrack, List)}
   */
  public RtpSender addTrack(MediaStreamTrack track) {
    return addTrack(track, Collections.emptyList());
  }

  /**
   * Sends {@code track}, once there's an offer and an answer with it. The other side sees it in the streams with these ids.
   *
   * @throws IllegalStateException if the connection is closed, or the track is over, sent here already or the other side's
   */
  public RtpSender addTrack(MediaStreamTrack track, List<String> streamIds) {
    if (track == null) throw new NullPointerException("No MediaStreamTrack specified in addTrack.");
    checkDisposed();
    track.handle.check();
    return lines.addTrack(track.its, streamIds);
  }

  /** Stops sending what {@code sender} sends, which stays among the senders; false if it isn't one of this connection, or that's closed */
  public boolean removeTrack(RtpSender sender) {
    if (sender == null) throw new NullPointerException("No RtpSender specified for removeTrack.");
    checkDisposed();
    return !sender.handle.isDisposed() && its.removeTrack(sender.its);
  }

  /** Adds a line that sends {@code track} and receives; see {@link #addTransceiver(MediaStreamTrack, RtpTransceiver.RtpTransceiverInit)} */
  public RtpTransceiver addTransceiver(MediaStreamTrack track) {
    return addTransceiver(track, new RtpTransceiver.RtpTransceiverInit());
  }

  /**
   * Adds a line for {@code track}, as {@code init} says, or to send and receive if it's null.
   *
   * @throws IllegalStateException if the connection is closed, or the track is over or the other side's
   */
  public RtpTransceiver addTransceiver(MediaStreamTrack track, @Nullable RtpTransceiver.RtpTransceiverInit init) {
    if (track == null) throw new NullPointerException("No MediaStreamTrack specified for addTransceiver.");
    checkDisposed();
    track.handle.check();
    return lines.addTransceiver(track.its.kind, track.its, init == null ? new RtpTransceiver.RtpTransceiverInit() : init);
  }

  /** Adds a line for {@code mediaType} to send and receive; see {@link #addTransceiver(MediaStreamTrack.MediaType, RtpTransceiver.RtpTransceiverInit)} */
  public RtpTransceiver addTransceiver(MediaStreamTrack.MediaType mediaType) {
    return addTransceiver(mediaType, new RtpTransceiver.RtpTransceiverInit());
  }

  /**
   * Adds a line without a track, as {@code init} says, or to send and receive if it's null.
   *
   * @throws IllegalStateException if the connection is closed
   */
  public RtpTransceiver addTransceiver(MediaStreamTrack.MediaType mediaType, @Nullable RtpTransceiver.RtpTransceiverInit init) {
    if (mediaType == null) throw new NullPointerException("No MediaType specified for addTransceiver.");
    checkDisposed();
    String kind = mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO ? MediaStreamTrack.AUDIO_TRACK_KIND : MediaStreamTrack.VIDEO_TRACK_KIND;
    return lines.addTransceiver(kind, null, init == null ? new RtpTransceiver.RtpTransceiverInit() : init);
  }

  /** All senders. Those that an earlier call gave are disposed by this. */
  public List<RtpSender> getSenders() {
    checkDisposed();
    return lines.getSenders();
  }

  /** All receivers. Those that an earlier call gave are disposed by this. */
  public List<RtpReceiver> getReceivers() {
    checkDisposed();
    return lines.getReceivers();
  }

  /** All lines. Those that an earlier call gave are disposed by this. */
  public List<RtpTransceiver> getTransceivers() {
    checkDisposed();
    return lines.getTransceivers();
  }

  /** Throws an {@link IllegalStateException} if the app gave this up */
  private void checkDisposed() {
    if (its.isReleased()) throw new IllegalStateException("PeerConnection has been disposed.");
  }

  /** Turns all that this connection plays on or off; Google removed it since */
  public void setAudioPlayout(boolean playout) {
    its.setPlayout(playout);
  }

  /** Turns all that this connection records on or off; Google removed it since */
  public void setAudioRecording(boolean recording) {
    its.setRecording(recording);
  }

  /** Makes an offer, for {@link #setLocalDescription} and the other side; of {@code constraints}, IceRestart, OfferToReceiveAudio and OfferToReceiveVideo count */
  public void createOffer(SdpObserver observer, MediaConstraints constraints) {
    ignoreOthers(constraints);
    if (its.isReleased()) return;
    boolean restarts = "true".equals(value(constraints, "IceRestart"));
    its.offer(restarts, truth(value(constraints, "OfferToReceiveAudio")), truth(value(constraints, "OfferToReceiveVideo")), created(observer));
  }

  /** Whether {@code text} says true, or null if it's null: left out, only what this side sends and has lines for counts, and that's not the same as false */
  @Nullable
  private static Boolean truth(@Nullable String text) {
    return text == null ? null : text.equals("true");
  }

  /** Makes an answer to the other side's offer, for {@link #setLocalDescription} and the other side; it takes audio and video, as with Google's library */
  public void createAnswer(SdpObserver observer, MediaConstraints constraints) {
    ignoreOthers(constraints);
    if (!its.isReleased()) its.answer(created(observer));
  }

  /** What {@code constraints} say for {@code key}, or null for nothing */
  @Nullable
  private static String value(@Nullable MediaConstraints constraints, String key) {
    if (constraints == null) return null;
    for (MediaConstraints.KeyValuePair it : constraints.mandatory) if (it.getKey().equals(key)) return it.getValue();
    for (MediaConstraints.KeyValuePair it : constraints.optional) if (it.getKey().equals(key)) return it.getValue();
    return null;
  }

  /** Logs what does nothing in {@code constraints}, unless it's only turned off */
  private static void ignoreOthers(@Nullable MediaConstraints constraints) {
    if (constraints == null) return;
    List<MediaConstraints.KeyValuePair> all = new ArrayList<>(constraints.mandatory);
    all.addAll(constraints.optional);
    for (MediaConstraints.KeyValuePair it : all) {
      if (it.getKey().equals("IceRestart") || it.getKey().startsWith("OfferToReceive") || it.getValue().equals("false")) continue;
      Unavailable.ignore("MediaConstraints for an offer or answer, except IceRestart, OfferToReceiveAudio and OfferToReceiveVideo", "the web view has its own");
    }
  }

  /** Tells {@code to} of a description that's made */
  private static RtcConnection.Done created(SdpObserver to) {
    return new RtcConnection.Done() {
      @Override
      public void onDone(@Nullable RtcDescription made) {
        to.onCreateSuccess(of(made));
      }

      @Override
      public void onFailed(String reason) {
        to.onCreateFailure(reason);
      }
    };
  }

  /** Tells {@code to} of a description that's set */
  private static RtcConnection.Done set(SdpObserver to) {
    return new RtcConnection.Done() {
      @Override
      public void onDone(@Nullable RtcDescription made) {
        to.onSetSuccess();
      }

      @Override
      public void onFailed(String reason) {
        to.onSetFailure(reason);
      }
    };
  }

  /** Makes an offer or an answer, whichever is due, and sets it as this side's description */
  public void setLocalDescription(SdpObserver observer) {
    if (!its.isReleased()) its.setLocal(null, set(observer));
  }

  /** Sets this side's description, and starts looking for candidates */
  public void setLocalDescription(SdpObserver observer, SessionDescription sdp) {
    if (!its.isReleased()) its.setLocal(of(sdp), set(observer));
  }

  /**
   * Sets the other side's description. While there's a key provider, a connection can't take back its offer: if both sides offer at once and the other one ignores this side's, nothing can be agreed any
   * more. So have only one side make offers, or connect anew.
   */
  public void setRemoteDescription(SdpObserver observer, SessionDescription sdp) {
    if (!its.isReleased()) its.setRemote(of(sdp), set(observer));
  }

  /** Has the next offer look for new candidates, and calls {@link Observer#onRenegotiationNeeded} */
  public void restartIce() {
    its.restartIce();
  }

  /**
   * Changes the ICE servers and which candidates count; false if the connection is closed, or {@code config} changes what can't be. If the web view
   * refuses it later, that's only logged.
   *
   * @throws UnsupportedOperationException for what {@link PeerConnectionFactory#createPeerConnection} throws one for
   */
  public boolean setConfiguration(RTCConfiguration config) {
    if (its.isClosed()) return false;
    RtcConfig settings = ConnectionSettings.of(config);
    if (settings == null || config.bundlePolicy != bundlePolicy) return false;
    its.configure(settings);
    return true;
  }

  /** The engine's class for {@code it} */
  private static RtcCandidate of(IceCandidate it) {
    return new RtcCandidate(it.sdp, it.sdpMid, Math.max(0, Math.min(HIGHEST_SHORT, it.sdpMLineIndex)), "");
  }

  /**
   * Adds a candidate of the other side; false if the connection is closed or knows no description of that side. If the web view refuses it
   * later, that's only logged; {@link #addIceCandidate(IceCandidate, AddIceObserver)} tells the app.
   */
  public boolean addIceCandidate(IceCandidate candidate) {
    if (its.isClosed() || !its.getHasRemote()) return false;
    its.addCandidate(of(candidate), null);
    return true;
  }

  /** Adds a candidate of the other side, and tells {@code observer} */
  public void addIceCandidate(IceCandidate candidate, AddIceObserver observer) {
    if (its.isReleased()) return;
    its.addCandidate(of(candidate), new RtcConnection.Done() {
      @Override
      public void onDone(@Nullable RtcDescription made) {
        observer.onAddSuccess();
      }

      @Override
      public void onFailed(String reason) {
        observer.onAddFailure(reason);
      }
    });
  }

  /** Does nothing, and returns false: a web view can't take candidates back, which only saves it some tries */
  public boolean removeIceCandidates(final IceCandidate[] candidates) {
    Unavailable.ignore("removeIceCandidates", "it goes on trying them");
    return false;
  }

  /** Asks for the stats as the web has them today, by their standard names and as texts; false if the connection is disposed */
  @Deprecated
  public boolean getStats(StatsObserver observer, @Nullable MediaStreamTrack track) {
    if (its.isReleased()) return false;
    Unavailable.ignore("The old getStats", "it has the same stats as the new one, and none of the old names that start with goog");
    if (track != null && track.handle.isDisposed()) return false;
    RtcConnection.Report to = json -> observer.onComplete(WebStats.old(WebStats.report(json)));
    if (track == null) its.askStats(to); else its.askStats(track.its, to);
    return true;
  }

  /** Asks for the stats, which are how it was before if the connection is closed */
  public void getStats(RTCStatsCollectorCallback callback) {
    if (!its.isReleased()) its.askStats(to(callback));
  }

  /** Asks for the stats of what {@code sender} sends; none if the connection is closed */
  public void getStats(RtpSender sender, RTCStatsCollectorCallback callback) {
    if (its.isReleased()) return;
    sender.handle.check();
    its.askStats(sender.its, to(callback));
  }

  /** Asks for the stats of what {@code receiver} receives; none if the connection is closed */
  public void getStats(RtpReceiver receiver, RTCStatsCollectorCallback callback) {
    if (its.isReleased()) return;
    receiver.handle.check();
    its.askStats(receiver.its, to(callback));
  }

  /** Gives {@code callback} the stats with Google's types */
  private static RtcConnection.Report to(RTCStatsCollectorCallback callback) {
    return json -> callback.onStatsDelivered(WebStats.report(json));
  }

  /** Does nothing, as a web view finds out by itself what the network can take; false if the limits, in bits a second, make no sense */
  public boolean setBitrate(Integer min, Integer current, Integer max) {
    Unavailable.ignore("setBitrate", "the web view finds out by itself what the network can take");
    int least = min == null ? 0 : min;
    int most = max == null ? Integer.MAX_VALUE : max;
    return !its.isClosed() && least >= 0 && least <= most && (current == null || (current >= least && current <= most));
  }

  /** Closes the file and returns false: a web view keeps its log to itself */
  public boolean startRtcEventLog(int file_descriptor, int max_size_bytes) {
    Unavailable.ignore("startRtcEventLog", "there's no log");
    closeFile(file_descriptor);
    return false;
  }

  /** Closes the file {@code descriptor}, which is this library's once the app hands it over */
  static void closeFile(int descriptor) {
    try {
      ParcelFileDescriptor.adoptFd(descriptor).close();
    } catch (IOException e) {
      Logging.w(TAG, "The file wasn't closed", e);
    }
  }

  /** Does nothing, as there's no log */
  public void stopRtcEventLog() {}

  /** Where the two sides are with their offers and answers */
  public SignalingState signalingState() {
    return SignalingState.valueOf(constant(its.getSignaling()));
  }

  /** How ICE is doing */
  public IceConnectionState iceConnectionState() {
    return IceConnectionState.valueOf(constant(its.getIce()));
  }

  /** How the connection is doing */
  public PeerConnectionState connectionState() {
    return PeerConnectionState.valueOf(constant(its.getState()));
  }

  /** Whether it looks for candidates */
  public IceGatheringState iceGatheringState() {
    return its.isReleased() ? IceGatheringState.COMPLETE : IceGatheringState.valueOf(constant(its.getGathering()));
  }

  /**
   * Closes the connection and its channels. The app is told before this returns, unless it's on the factory's thread already. What was sent still
   * goes out, for as long as the other side takes it.
   */
  public void close() {
    its.close();
  }

  /** Closes the connection and lets go of it: nothing can be done with it any more */
  public void dispose() {
    its.release(lines::dispose);
  }

  /** Throws an {@link UnsupportedOperationException} */
  public long getNativePeerConnection() {
    throw Unavailable.refuse("getNativePeerConnection", "there's no native code");
  }

  /** Throws an {@link UnsupportedOperationException} */
  public static long createNativePeerConnectionObserver(Observer observer) {
    throw Unavailable.refuse("createNativePeerConnectionObserver", "there's no native code");
  }
}
