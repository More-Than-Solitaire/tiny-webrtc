package org.morethansolitaire.tinywebrtc

/**
 * One way to reach a side of the connection, or the news that there are no more. It has what a browser's `RTCIceCandidateInit` has, so
 * a web page can use it as it is. Nothing is checked before [PeerConnection.addCandidate].
 */
public class IceCandidate(
    /** The `candidate:` line of the SDP, or empty if there are no more */
    public val candidate: String,
    /** The `a=mid` of the part of the SDP it belongs to, or null to go by [sdpMLineIndex] */
    public val sdpMid: String? = null,
    /** Which part of the SDP it belongs to, from 0, or null to go by [sdpMid]; a candidate needs one of them */
    public val sdpMLineIndex: Int? = null,
    /** The `a=ice-ufrag` of the description it belongs to, or null for the current one */
    public val usernameFragment: String? = null,
)
