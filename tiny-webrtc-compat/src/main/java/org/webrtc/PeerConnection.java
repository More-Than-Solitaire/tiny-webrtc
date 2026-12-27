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
import android.util.Base64;
import androidx.annotation.IntDef;
import androidx.annotation.Nullable;
import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.morethansolitaire.tinywebrtc.engine.Engine;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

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

  /** How long a closed connection goes on without anything going out, in ms, as something may still wait for the network */
  private static final long LINGER_MS = 30_000;

  /** The highest id a channel can have, as many as Google's library has */
  private static final int HIGHEST_ID = 1023;

  /** The most bytes a channel's label and its protocol have together, as old web views lose the channel with more */
  private static final int LONGEST_LABEL = 65_535;

  /** The highest number of an SDP's line, time and retransmits, which are 16-bit numbers */
  private static final int HIGHEST_SHORT = 65_535;

  /** How a step went */
  private interface Step {
    /** It's done, with the description it made or an empty text */
    void done(String value);

    /** It failed, because of {@code reason} */
    void failed(String reason);
  }

  /** Calls the observers */
  final WebRtcThread thread;

  /** Has the connection */
  private final FactoryPage page;

  /** What the page calls it */
  private final int number;

  /** What the app wants to be told */
  private final Observer observer;

  /** What the connection was made with, which {@link #setConfiguration} can't change all of */
  private final BundlePolicy bundlePolicy;

  /** Who sends and receives sound and pictures */
  private final Lines lines;

  /** The channels there are, by what the page calls them */
  private final Map<Integer, DataChannel> channels = new ConcurrentHashMap<>();

  /** The ids of the channels that aren't announced; guarded by this */
  private final Set<Integer> agreedIds = new HashSet<>();

  /** The steps under way, by their numbers, in order; guarded by itself */
  private final Map<Integer, Step> steps = new TreeMap<>();

  /** Who asked for stats, by the number of the question; guarded by itself */
  private final Map<Integer, RTCStatsCollectorCallback> questions = new TreeMap<>();

  /** How many channels, steps and questions there were */
  private final AtomicInteger made = new AtomicInteger();

  /** The id of the other side's next channel, which the page tells first; only used on the factory's thread */
  private int nextId = -1;

  /** Each description, or null while there's none */
  private volatile SessionDescription local, remote;

  /** What the app was told last, or {@code CLOSED} as soon as it closes the connection; written while holding this */
  private volatile SignalingState signaling = SignalingState.STABLE;

  /** See {@link #signaling} */
  private volatile IceConnectionState ice = IceConnectionState.NEW;

  /** See {@link #signaling} */
  private volatile PeerConnectionState state = PeerConnectionState.NEW;

  /** What the app was told last */
  private volatile IceGatheringState gathering = IceGatheringState.NEW;

  /** Whether the app ever set the other side's description, so that candidates can follow */
  private volatile boolean hasRemote;

  /** Whether the web view loses messages with nothing in them, which is known before a channel opens */
  volatile boolean losesEmpty;

  /** Whether the app closed the connection; written while holding this */
  private volatile boolean closed;

  /** Whether {@link #dispose()} was called; written while holding this */
  private volatile boolean disposed;

  /** Why the page has no connection, or null if it has one; only used on the factory's thread */
  private String broken;

  /** The step whose description took effect last, though it may not have been told yet that it's done; only used on the factory's thread */
  private int effective;

  /** Whether the connection has ended in the page; only used on the factory's thread */
  private boolean shut;

  /** Ends a closed connection though something may still wait; one object, so that it can be put off */
  private final Runnable giveUp = this::giveUp;

  /** Throws an {@link UnsupportedOperationException}, as only native code can make {@code factory} */
  public PeerConnection(NativePeerConnectionFactory factory) {
    throw Unavailable.refuse("NativePeerConnectionFactory", "it's native code");
  }

  /** A connection that {@code page} knows of, but hasn't made yet */
  private PeerConnection(FactoryPage page, WebRtcThread thread, Engine engine, Codecs codecs, RTCConfiguration config, Observer observer) {
    this.page = page;
    this.thread = thread;
    this.observer = observer;
    bundlePolicy = config.bundlePolicy;
    number = page.add(new FactoryPage.Connection() {
      @Override
      public void onPosted(String type, int key, String value) {
        PeerConnection.this.onPosted(type, key, value);
      }

      @Override
      public void onGone(String reason) {
        shut = true;
        fail(reason);
        answerAll();
      }
    });
    lines = new Lines(this, page, engine, codecs);
  }

  /** A new connection in {@code page}, with {@code settings} from {@link ConnectionSettings#script}, or null if the page is gone */
  @Nullable
  static PeerConnection create(FactoryPage page, WebRtcThread thread, Engine engine, Codecs codecs, RTCConfiguration config, String settings, Observer observer) {
    PeerConnection it = new PeerConnection(page, thread, engine, codecs, config, observer);
    if (it.number == 0) return null;
    page.run("begin(" + it.number + ", " + settings + ", " + config.enableImplicitRollback + ")");
    return it;
  }

  /** What the page calls it */
  int number() {
    return number;
  }

  /** The page it's in, for tests */
  FactoryPage page() {
    return page;
  }

  /** Runs {@code script} on the connection in the page, after everything before it */
  void run(String script) {
    page.run("at(" + number + ")." + script);
  }

  /** Has the page do {@code script} once everything before it is done, and tells {@code step} how it went */
  private void step(String script, Step step) {
    int id = made.incrementAndGet();
    synchronized (steps) {
      steps.put(id, step);
    }
    run("step(" + id + ", () => at(" + number + ")." + script + ")");
    // it may have broken or closed before it could see this step
    thread.post(() -> {
      if (broken != null) end(id, broken); else if (closed) end(id, "The connection is closed");
    });
  }

  /** Tells the step {@code id} that it failed, if it doesn't know yet how it went */
  private void end(int id, String reason) {
    Step it;
    synchronized (steps) {
      it = steps.remove(id);
    }
    if (it != null) it.failed(reason);
  }

  /** Tells every step that doesn't know yet how it went that it failed */
  private void endAll(String reason) {
    List<Integer> all;
    synchronized (steps) {
      all = new ArrayList<>(steps.keySet());
    }
    for (int id : all) {
      if (id != effective) {
        end(id, reason);
        continue;
      }
      // the app only heard of the change, and closed the connection for that
      Step it;
      synchronized (steps) {
        it = steps.remove(id);
      }
      if (it != null) it.done("");
    }
  }

  /** Follows the page; on the factory's thread */
  private void onPosted(String type, int key, String value) {
    switch (type) {
      case "shut":
        ended();
        return;
      case "sending":
        if (closed && !shut) lingerOn();
        return;
      case "stats":
        answer(key, WebStats.report(value));
        return;
      default:
        // the app knows how a closed connection is, or one that failed, and expects to hear nothing more of it
        if (!closed && broken == null) onEvent(type, key, value);
    }
  }

  /** Follows the page while the connection is open; on the factory's thread */
  private void onEvent(String type, int key, String value) {
    DataChannel channel = channels.get(key);
    switch (type) {
      case "local":
        local = description(value);
        break;
      case "remote":
        remote = description(value);
        break;
      case "signaling": {
        SignalingState now = SignalingState.valueOf(constant(value));
        effective = key;
        synchronized (this) {
          if (closed) return;
          signaling = now;
        }
        observer.onSignalingChange(now);
        break;
      }
      case "losesEmpty":
        losesEmpty = true;
        break;
      case "ice":
        changeIce(IceConnectionState.valueOf(constant(value)));
        break;
      case "connection":
        change(PeerConnectionState.valueOf(constant(value)));
        break;
      case "gathering":
        gathering = IceGatheringState.valueOf(constant(value));
        observer.onIceGatheringChange(gathering);
        break;
      case "candidate": {
        String[] it = value.split("\n", 4);
        int line = it[0].isEmpty() ? 0 : Integer.parseInt(it[0]);
        observer.onIceCandidate(new IceCandidate(it[1], line, it[3], it[2], AdapterType.UNKNOWN));
        break;
      }
      case "unreachable": {
        String[] it = value.split("\n", 5);
        observer.onIceCandidateError(new IceCandidateErrorEvent(it[0], Integer.parseInt(it[1]), it[3], Integer.parseInt(it[2]), it[4]));
        break;
      }
      case "needed":
        observer.onRenegotiationNeeded();
        break;
      case "id":
        if (channel == null) nextId = Integer.parseInt(value); else channel.identify(Integer.parseInt(value));
        break;
      case "channel": {
        // ordered, both limits, the label's length, and then the label and the protocol, which can have any character in them
        String[] it = value.split("\n", 5);
        DataChannel arrived = new DataChannel(this, key, it[4].substring(0, Integer.parseInt(it[3])), -1);
        arrived.identify(nextId);
        channels.put(key, arrived);
        observer.onDataChannel(arrived);
        break;
      }
      case "lines":
        lines.follow(value, observer);
        break;
      case "sender":
        lines.moved(Integer.parseInt(value.split(" ")[0]), key, value.endsWith("true"));
        break;
      case "parameters":
        Logging.e(TAG, "The parameters of a sender weren't set: " + value);
        break;
      case "preferences":
        Logging.e(TAG, "The codecs of a line weren't chosen: " + value);
        break;
      case "tones":
        lines.waits(key, value);
        break;
      case "arrives":
        lines.arrives(key, value.equals("first"));
        break;
      case "open":
        // a script writes Infinity for no limit
        if (channel != null) channel.open(value.equals("Infinity") ? Long.MAX_VALUE : Long.parseLong(value));
        break;
      case "sent":
        if (channel != null) channel.sent(Long.parseLong(value));
        break;
      case "text":
        if (channel != null) channel.received(value.getBytes(StandardCharsets.UTF_8), false);
        break;
      case "bytes":
        if (channel != null) channel.received(Base64.decode(value, Base64.DEFAULT), true);
        break;
      case "closing":
        if (channel != null) channel.closingThere();
        break;
      case "refused":
        Logging.e(TAG, "A channel was closed: " + value);
        // falls through
      case "closed":
        channels.remove(key);
        if (channel != null) channel.closed();
        break;
      case "done": {
        Step step;
        synchronized (steps) {
          step = steps.remove(key);
        }
        if (step != null) step.done(value);
        break;
      }
      case "undone":
        end(key, value);
        break;
      case "failed":
        fail(value);
        break;
      default:
        throw new IllegalStateException(type);
    }
  }

  /** The name of a constant for the web's {@code value} */
  private static String constant(String value) {
    return value.replace('-', '_').toUpperCase(Locale.ROOT);
  }

  /** The description in {@code value}, whose first line is its type, or null if there's none */
  @Nullable
  private static SessionDescription description(String value) {
    int line = value.indexOf('\n');
    if (line < 0) return null;
    return new SessionDescription(SessionDescription.Type.fromCanonicalForm(value.substring(0, line)), value.substring(line + 1));
  }

  /** {@code it} as a part of a script */
  private static String script(SessionDescription it) {
    return "{ type: '" + it.type.canonicalForm() + "', sdp: " + FactoryPage.quote(it.description) + " }";
  }

  /** Makes the state of ICE {@code now}, and tells the app; on the factory's thread */
  private void changeIce(IceConnectionState now) {
    synchronized (this) {
      if (closed && now != IceConnectionState.CLOSED) return;
      ice = now;
    }
    observer.onIceConnectionChange(now);
    observer.onStandardizedIceConnectionChange(now);
  }

  /** Makes the state of the connection {@code now}, and tells the app; on the factory's thread */
  private void change(PeerConnectionState now) {
    synchronized (this) {
      if (closed && now != PeerConnectionState.CLOSED) return;
      state = now;
    }
    observer.onConnectionChange(now);
  }

  /** Ends what there is of the connection because of {@code reason}, and leaves it to the app to close it; on the factory's thread */
  private void fail(String reason) {
    if (broken != null) return;
    broken = reason;
    Logging.e(TAG, "The connection failed: " + reason);
    // so that the other side doesn't go on sending
    run("cut()");
    if (closed) return;
    lines.end();
    endChannels();
    endAll(reason);
    changeIce(IceConnectionState.FAILED);
    change(PeerConnectionState.FAILED);
  }

  /** Tells every channel that it has ended; on the factory's thread */
  private void endChannels() {
    List<DataChannel> all = new ArrayList<>(channels.values());
    channels.clear();
    for (DataChannel it : all) it.closed();
  }

  /** Takes {@code id} back from a channel that has ended */
  synchronized void release(int id) {
    agreedIds.remove(id);
  }

  /** This side's description with the candidates found so far, or null before there's one */
  public SessionDescription getLocalDescription() {
    return disposed ? null : local;
  }

  /** The other side's description with its candidates, or null before there's one */
  public SessionDescription getRemoteDescription() {
    return disposed ? null : remote;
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
    boolean limitsBoth = init.maxRetransmits >= 0 && init.maxRetransmitTimeMs >= 0;
    boolean isTooLong = label.getBytes(StandardCharsets.UTF_8).length + init.protocol.getBytes(StandardCharsets.UTF_8).length > LONGEST_LABEL;
    if (limitsBoth || isTooLong || init.maxRetransmits < -1 || init.maxRetransmitTimeMs < -1) return null;
    if (init.negotiated && (init.id < 0 || init.id > HIGHEST_ID)) return null;
    synchronized (this) {
      if (closed || (init.negotiated && !agreedIds.add(init.id))) return null;
    }
    if (!init.negotiated && init.id >= 0) Unavailable.ignore("DataChannel.Init.id without negotiated", "the web view chooses the id");
    int key = made.incrementAndGet();
    DataChannel channel = new DataChannel(this, key, label, init.negotiated ? init.id : -1);
    channels.put(key, channel);
    StringBuilder options = new StringBuilder("{ ordered: " + init.ordered + ", protocol: " + FactoryPage.quote(init.protocol));
    if (init.maxRetransmits >= 0) options.append(", maxRetransmits: ").append(Math.min(init.maxRetransmits, HIGHEST_SHORT));
    if (init.maxRetransmitTimeMs >= 0) options.append(", maxPacketLifeTime: ").append(Math.min(init.maxRetransmitTimeMs, HIGHEST_SHORT));
    if (init.negotiated) options.append(", negotiated: true, id: ").append(init.id);
    run("openChannel(" + key + ", " + FactoryPage.quote(label) + ", " + options + " })");
    // it may have broken or closed before it could see this channel
    thread.post(() -> {
      if (broken != null || closed) endChannels();
    });
    return channel;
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
    return !sender.handle.isDisposed() && lines.removeTrack(sender.its);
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
    if (disposed) throw new IllegalStateException("PeerConnection has been disposed.");
  }

  /** Turns all that this connection plays on or off; Google removed it since */
  public void setAudioPlayout(boolean playout) {
    if (!closed) run("setPlayout(" + playout + ")");
  }

  /** Turns all that this connection records on or off; Google removed it since */
  public void setAudioRecording(boolean recording) {
    if (!closed) run("setRecording(" + recording + ")");
  }

  /** Makes an offer, for {@link #setLocalDescription} and the other side; of {@code constraints}, IceRestart, OfferToReceiveAudio and OfferToReceiveVideo count */
  public void createOffer(SdpObserver observer, MediaConstraints constraints) {
    ignoreOthers(constraints);
    StringBuilder receives = new StringBuilder();
    for (String it : new String[] {"Audio", "Video"}) {
      String wanted = value(constraints, "OfferToReceive" + it);
      // left out, only what this side sends and has lines for counts, and that's not the same as false
      if (wanted != null) receives.append(", offerToReceive").append(it).append(": ").append(wanted.equals("true"));
    }
    create("offer({ iceRestart: " + "true".equals(value(constraints, "IceRestart")) + receives + " })", observer);
  }

  /** Makes an answer to the other side's offer, for {@link #setLocalDescription} and the other side; it takes audio and video, as with Google's library */
  public void createAnswer(SdpObserver observer, MediaConstraints constraints) {
    ignoreOthers(constraints);
    create("answer()", observer);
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

  /** Has the page make a description with {@code script}, and tells {@code to} */
  private void create(String script, SdpObserver to) {
    if (disposed) return;
    step(script, new Step() {
      @Override
      public void done(String value) {
        to.onCreateSuccess(description(value));
      }

      @Override
      public void failed(String reason) {
        to.onCreateFailure(reason);
      }
    });
  }

  /** Has the page set a description with {@code script}, and tells {@code to} */
  private void set(String script, SdpObserver to) {
    if (disposed) return;
    step(script, new Step() {
      @Override
      public void done(String value) {
        to.onSetSuccess();
      }

      @Override
      public void failed(String reason) {
        to.onSetFailure(reason);
      }
    });
  }

  /** Makes an offer or an answer, whichever is due, and sets it as this side's description */
  public void setLocalDescription(SdpObserver observer) {
    set("setLocal(null)", observer);
  }

  /** Sets this side's description, and starts looking for candidates */
  public void setLocalDescription(SdpObserver observer, SessionDescription sdp) {
    set("setLocal(" + script(sdp) + ")", observer);
  }

  /** Sets the other side's description */
  public void setRemoteDescription(SdpObserver observer, SessionDescription sdp) {
    if (sdp.type != SessionDescription.Type.ROLLBACK) hasRemote = true;
    set("setRemote(" + script(sdp) + ")", observer);
  }

  /** Has the next offer look for new candidates, and calls {@link Observer#onRenegotiationNeeded} */
  public void restartIce() {
    if (!closed) run("restart()");
  }

  /**
   * Changes the ICE servers and which candidates count; false if the connection is closed, or {@code config} changes what can't be. If the web view
   * refuses it later, that's only logged.
   *
   * @throws UnsupportedOperationException for what {@link PeerConnectionFactory#createPeerConnection} throws one for
   */
  public boolean setConfiguration(RTCConfiguration config) {
    if (closed) return false;
    String settings = ConnectionSettings.script(config);
    if (settings == null || config.bundlePolicy != bundlePolicy) return false;
    log("configure(" + settings + ")", "The configuration wasn't changed: ");
    return true;
  }

  /** Has the page do {@code script}, and logs {@code problem} and the reason if that fails */
  private void log(String script, String problem) {
    step(script, new Step() {
      @Override
      public void done(String value) {}

      @Override
      public void failed(String reason) {
        Logging.e(TAG, problem + reason);
      }
    });
  }

  /** The script that adds {@code it} */
  private static String script(IceCandidate it) {
    return "addCandidate({ candidate: " + FactoryPage.quote(it.sdp) + ", sdpMid: " + (it.sdpMid == null ? "null" : FactoryPage.quote(it.sdpMid))
        + ", sdpMLineIndex: " + Math.max(0, Math.min(HIGHEST_SHORT, it.sdpMLineIndex)) + " })";
  }

  /**
   * Adds a candidate of the other side; false if the connection is closed or knows no description of that side. If the web view refuses it
   * later, that's only logged; {@link #addIceCandidate(IceCandidate, AddIceObserver)} tells the app.
   */
  public boolean addIceCandidate(IceCandidate candidate) {
    if (closed || !hasRemote) return false;
    log(script(candidate), "A candidate was refused: ");
    return true;
  }

  /** Adds a candidate of the other side, and tells {@code observer} */
  public void addIceCandidate(IceCandidate candidate, AddIceObserver observer) {
    if (disposed) return;
    step(script(candidate), new Step() {
      @Override
      public void done(String value) {
        observer.onAddSuccess();
      }

      @Override
      public void failed(String reason) {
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
    if (disposed) return false;
    Unavailable.ignore("The old getStats", "it has the same stats as the new one, and none of the old names that start with goog");
    if (track != null && track.handle.isDisposed()) return false;
    RTCStatsCollectorCallback to = report -> observer.onComplete(WebStats.old(report));
    int id = question(to);
    if (track == null || !lines.askStats(id, track.its)) run("tellStats(" + id + ")");
    return true;
  }

  /** Asks for the stats, which are how it was before if the connection is closed */
  public void getStats(RTCStatsCollectorCallback callback) {
    if (disposed) return;
    run("tellStats(" + question(callback) + ")");
  }

  /** Asks for the stats of what {@code sender} sends; none if the connection is closed */
  public void getStats(RtpSender sender, RTCStatsCollectorCallback callback) {
    if (disposed) return;
    sender.handle.check();
    lines.askStats(question(callback), sender.its);
  }

  /** Asks for the stats of what {@code receiver} receives; none if the connection is closed */
  public void getStats(RtpReceiver receiver, RTCStatsCollectorCallback callback) {
    if (disposed) return;
    receiver.handle.check();
    lines.askStats(question(callback), receiver.its);
  }

  /** The number of a question that {@code callback} gets the answer to */
  private int question(RTCStatsCollectorCallback callback) {
    int id = made.incrementAndGet();
    synchronized (questions) {
      questions.put(id, callback);
    }
    // the page may have ended before it could see this question
    thread.post(() -> {
      if (!page.isAlive()) answer(id, WebStats.report("[]"));
    });
    return id;
  }

  /** Gives {@code report} to who asked the question {@code id}, unless they have it; on the factory's thread */
  private void answer(int id, RTCStatsReport report) {
    RTCStatsCollectorCallback it;
    synchronized (questions) {
      it = questions.remove(id);
    }
    if (it != null && !disposed) it.onStatsDelivered(report);
  }

  /** Gives an empty report to everybody who still waits for one; on the factory's thread */
  private void answerAll() {
    List<Integer> all;
    synchronized (questions) {
      all = new ArrayList<>(questions.keySet());
    }
    for (int id : all) answer(id, WebStats.report("[]"));
  }

  /** Does nothing, as a web view finds out by itself what the network can take; false if the limits, in bits a second, make no sense */
  public boolean setBitrate(Integer min, Integer current, Integer max) {
    Unavailable.ignore("setBitrate", "the web view finds out by itself what the network can take");
    int least = min == null ? 0 : min;
    int most = max == null ? Integer.MAX_VALUE : max;
    return !closed && least >= 0 && least <= most && (current == null || (current >= least && current <= most));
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
    return signaling;
  }

  /** How ICE is doing */
  public IceConnectionState iceConnectionState() {
    return ice;
  }

  /** How the connection is doing */
  public PeerConnectionState connectionState() {
    return state;
  }

  /** Whether it looks for candidates */
  public IceGatheringState iceGatheringState() {
    return disposed ? IceGatheringState.COMPLETE : gathering;
  }

  /**
   * Closes the connection and its channels. The app is told before this returns, unless it's on the factory's thread already. What was sent still
   * goes out, for as long as the other side takes it.
   */
  public void close() {
    synchronized (this) {
      if (closed) return;
      closed = true;
      signaling = SignalingState.CLOSED;
      ice = IceConnectionState.CLOSED;
      state = PeerConnectionState.CLOSED;
    }
    run("close()");
    lines.end();
    thread.call(() -> {
      endChannels();
      endAll("The connection was closed");
      changeIce(IceConnectionState.CLOSED);
      change(PeerConnectionState.CLOSED);
      observer.onSignalingChange(SignalingState.CLOSED);
      if (!shut) lingerOn();
    });
  }

  /** Gives a closed connection {@link #LINGER_MS} more; on the factory's thread */
  private void lingerOn() {
    thread.cancel(giveUp);
    thread.postDelayed(giveUp, LINGER_MS);
  }

  /** Ends the connection in the page, where nothing goes out any more; on the factory's thread */
  private void giveUp() {
    if (shut) return;
    run("cut()");
    ended();
  }

  /** Takes note that the connection has ended in the page; on the factory's thread */
  private void ended() {
    if (shut) return;
    shut = true;
    thread.cancel(giveUp);
    if (disposed) page.remove(number);
  }

  /** Closes the connection and lets go of it: nothing can be done with it any more */
  public void dispose() {
    close();
    synchronized (this) {
      if (disposed) return;
      disposed = true;
    }
    thread.call(() -> {
      lines.dispose();
      if (shut) page.remove(number);
    });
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
