package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// For Kotlin, on top of what Java can call as well. If one of these is cancelled, the connection does the step all the same.

/** Makes an offer; see [RtcConnection.offer]. Throws a [PeerConnectionException] if that fails. */
@EngineApi
public suspend fun RtcConnection.createOffer(restartsIce: Boolean = false, audio: Boolean? = null, video: Boolean? = null): RtcDescription =
    suspendCancellableCoroutine { offer(restartsIce, audio, video, Awaited(it)) }!!

/** Makes an answer to the other side's offer. Throws a [PeerConnectionException] if that fails. */
@EngineApi
public suspend fun RtcConnection.createAnswer(): RtcDescription = suspendCancellableCoroutine { answer(Awaited(it)) }!!

/** Sets this side's description, or whichever is due if it's null; see [RtcConnection.setLocal]. Throws a [PeerConnectionException] if that fails. */
@EngineApi
public suspend fun RtcConnection.setLocalDescription(description: RtcDescription? = null) {
    suspendCancellableCoroutine { setLocal(description, Awaited(it)) }
}

/** Sets the other side's description. Throws a [PeerConnectionException] if that fails. */
@EngineApi
public suspend fun RtcConnection.setRemoteDescription(description: RtcDescription) {
    suspendCancellableCoroutine { setRemote(description, Awaited(it)) }
}

/** Adds a candidate of the other side. Throws a [PeerConnectionException] if that fails, such as before there's a description of that side. */
@EngineApi
public suspend fun RtcConnection.addIceCandidate(candidate: RtcCandidate) {
    suspendCancellableCoroutine { addCandidate(candidate, Awaited(it)) }
}

/** The stats, as a list in JSON of what the web's `getStats()` has; empty if the page is gone */
@EngineApi
public suspend fun RtcConnection.stats(): String = suspendCancellableCoroutine { waits ->
    askStats(RtcConnection.Report { waits.resume(it) })
}

/** Goes on with what [waits] for a step */
private class Awaited(private val waits: CancellableContinuation<RtcDescription?>) : RtcConnection.Done {
    override fun onDone(made: RtcDescription?) = waits.resume(made)

    override fun onFailed(reason: String) = waits.resumeWithException(PeerConnectionException(reason))
}
