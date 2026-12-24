package org.morethansolitaire.tinywebrtc.loopback

import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamTests] of ICE candidates that are handed over one by one. Each throws if it fails. */
class UpstreamTrickleTests(private val webRtc: TinyWebRtc) {
    /**
     * WPT RTCPeerConnection-addIceCandidate-connectionSetup.html: "Candidates are added at PC1; connection should work" and "Candidates
     * are added at PC2; connection should work", where the other side gets none
     */
    @Throws(Exception::class)
    suspend fun candidatesOfOneSideAreEnough() = listOf(true, false).forEach { atOffering ->
        webRtc.unconnected { offering, answering ->
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            if (atOffering) offering.take(answering.allCandidates()) else answering.take(offering.allCandidates())
            answering.checkConnected(offering)
        }
    }

    /**
     * WPT RTCPeerConnection-iceGatheringState.html: "iceGatheringState should eventually become complete after setLocalDescription",
     * RTCPeerConnection-canTrickleIceCandidates.html: "... with a=ice-options:trickle", and RTCIceCandidate-constructor.html: "with valid
     * candidate string and sdpMid", for the candidates a web view makes
     */
    @Throws(Exception::class)
    suspend fun candidatesSayWhereTheyBelong() = webRtc.unconnected { offering, answering ->
        val offer = offering.createOffer()
        val answer = answering.acceptOffer(offer)
        for ((sdp, side) in listOf(offer to offering, answer to answering)) {
            check("a=ice-options:trickle" in sdp) { "It doesn't say that it trickles: $sdp" }
            val all = side.allCandidates()
            check(all.size > 1) { "There are no candidates" }
            all.forEach {
                check(it.isLast || it.candidate.startsWith("candidate:")) { "Not a candidate: ${it.candidate}" }
                check("a=mid:${it.sdpMid}\r\n" in sdp) { "${it.sdpMid} isn't in $sdp" }
                check(it.sdpMLineIndex == 0) { "It's in part ${it.sdpMLineIndex}" }
                check(it.usernameFragment == null || "a=ice-ufrag:${it.usernameFragment}\r\n" in sdp) {
                    "${it.usernameFragment} isn't in $sdp"
                }
            }
        }
    }

    /**
     * WPT RTCPeerConnection-addIceCandidate.html: "addIceCandidate({"candidate":"","sdpMid":null,"sdpMLineIndex":null}) works",
     * "addIceCandidate({usernameFragment: usernameFragment1, sdpMid: sdpMid1}) should work", "addIceCandidate({usernameFragment:
     * usernameFragment2, sdpMLineIndex: 1}) should work" and "addIceCandidate({}) in stable should work"
     */
    @Throws(Exception::class)
    suspend fun takesTheEndOfTheCandidates() = webRtc.unconnected { offering, answering ->
        val answer = answering.acceptOffer(offering.createOffer())
        val all = offering.allCandidates()
        answering.take(all)
        val last = all.last()
        answering.take(
            listOf(
                IceCandidate(""),
                IceCandidate("", sdpMid = last.sdpMid, usernameFragment = last.usernameFragment),
                IceCandidate("", sdpMLineIndex = 0, usernameFragment = last.usernameFragment),
            ),
        )
        offering.acceptAnswer(answer)
        answering.checkConnected(offering)
        answering.take(listOf(IceCandidate("")))
        check(answering.state.value == PeerConnectionState.OPEN) { "It closed: ${answering.failure}" }
    }

    /**
     * WPT RTCPeerConnection-addIceCandidate.html: "Add candidate with only valid sdpMid should succeed", "... only valid sdpMLineIndex
     * ...", "... with null usernameFragment ..." and "Invalid sdpMLineIndex should be ignored if valid sdpMid is provided"
     */
    @Throws(Exception::class)
    suspend fun takesCandidatesThatSayLess() {
        val ways =
            mapOf<String, (IceCandidate) -> IceCandidate>(
                "sdpMid" to { IceCandidate(it.candidate, sdpMid = it.sdpMid) },
                "sdpMLineIndex" to { IceCandidate(it.candidate, sdpMLineIndex = it.sdpMLineIndex) },
                "both" to { IceCandidate(it.candidate, it.sdpMid, it.sdpMLineIndex) },
                "a wrong sdpMLineIndex" to { IceCandidate(it.candidate, it.sdpMid, sdpMLineIndex = 2) },
            )
        ways.forEach { (name, change) ->
            webRtc.unconnected { offering, answering ->
                val answer = answering.acceptOffer(offering.createOffer())
                val taken = runCatching { answering.take(offering.allCandidates().map(change)) }
                check(taken.isSuccess) { "It refused a candidate with $name: ${taken.exceptionOrNull()}" }
                offering.acceptAnswer(answer)
                answering.checkConnected(offering)
            }
        }
    }

    /**
     * WPT RTCPeerConnection-addIceCandidate.html: "Add candidate with both sdpMid and sdpMLineIndex manually set to null should reject with
     * TypeError", "Add candidate with invalid sdpMid should reject with OperationError", "... invalid sdpMLineIndex ...", "... invalid
     * usernameFragment ..." and "... invalid candidate string ...", none of which may end the connection
     */
    @Throws(Exception::class)
    suspend fun refusesBadCandidates() = webRtc.unconnected { offering, answering ->
        val offer = offering.createOffer()
        val all = offering.allCandidates()
        val good = all.first()
        val bad =
            mapOf(
                "neither" to IceCandidate(good.candidate),
                "sdpMid" to IceCandidate(good.candidate, sdpMid = "invalid", sdpMLineIndex = 0),
                "sdpMLineIndex" to IceCandidate(good.candidate, sdpMLineIndex = 2),
                "candidate" to IceCandidate("(Invalid) candidate \r\n string", good.sdpMid, good.sdpMLineIndex),
            )
        // one that waits for the description is refused just the same
        val early = bad.mapValues { answering.addCandidate(it.value) }
        // this one may belong to a description that's still to come, so it's only refused once there can't be one
        val unknown = answering.addCandidate(IceCandidate(good.candidate, good.sdpMid, good.sdpMLineIndex, usernameFragment = "invalid"))
        val answer = answering.acceptOffer(offer)
        val late = bad.mapValues { answering.addCandidate(it.value) }
        for (steps in listOf(early, late)) {
            val taken = steps.filterValues { runCatching { failure { it.await() } }.isFailure }.keys
            check(taken.isEmpty()) { "It took $taken" }
        }
        answering.take(all)
        offering.acceptAnswer(answer)
        answering.checkConnected(offering)
        check(!unknown.isCompleted) { "It took a candidate of another description" }
        answering.close()
        failure { unknown.await() }
    }

    /** WPT RTCPeerConnection-addIceCandidate.html: "addIceCandidate after close should reject with InvalidStateError" */
    @Throws(Exception::class)
    suspend fun refusesCandidatesAfterClosing() = webRtc.unconnected { offering, answering ->
        answering.acceptOffer(offering.createOffer())
        val candidate = offering.allCandidates().first()
        answering.close()
        failure { answering.addCandidate(candidate).await() }
        check(answering.failure == null) { "Closing is not a failure: ${answering.failure}" }
    }
}
