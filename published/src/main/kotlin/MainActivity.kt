package org.morethansolitaire.tinywebrtc.published

import android.app.Activity
import android.os.Bundle
import android.util.Log
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer

/** Connects two sides with the API of Google's library as soon as it opens, and logs `published: hello` once a message came through and back */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(this).createInitializationOptions())
        val factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        val asking = Side(factory) { _, message -> Log.i(TAG, "${Charsets.UTF_8.decode(message.data)}") }
        val answering = Side(factory) { channel, message -> channel.send(message) }
        val channel = asking.connection.createDataChannel("hello", DataChannel.Init())
        channel.registerObserver(asking.Messages(channel, first = "hello"))
        asking.offerTo(answering)
    }

    /** One side, which hands each message to [onMessage] */
    private class Side(factory: PeerConnectionFactory, private val onMessage: (DataChannel, DataChannel.Buffer) -> Unit) :
        PeerConnection.Observer {
        val connection: PeerConnection = factory.createPeerConnection(PeerConnection.RTCConfiguration(emptyList()), this)!!

        /** The other side, once it knows this one's description */
        private var other: Side? = null

        /** The candidates from before that */
        private val early = mutableListOf<IceCandidate>()

        /** Has both sides exchange an offer and an answer, and then their candidates */
        fun offerTo(there: Side) = make(connection::createOffer) { offer ->
            set({ connection.setLocalDescription(it, offer) }) {
                set({ there.connection.setRemoteDescription(it, offer) }) {
                    make(there.connection::createAnswer) { answer ->
                        set({ there.connection.setLocalDescription(it, answer) }) {
                            set({ connection.setRemoteDescription(it, answer) }) {
                                trickleTo(there)
                                there.trickleTo(this)
                            }
                        }
                    }
                }
            }
        }

        /** Gives [there] every candidate, also the later ones */
        private fun trickleTo(there: Side) {
            other = there
            early.forEach(there.connection::addIceCandidate)
        }

        override fun onIceCandidate(candidate: IceCandidate) {
            val there = other
            if (there == null) early += candidate else there.connection.addIceCandidate(candidate)
        }

        override fun onDataChannel(dataChannel: DataChannel) = dataChannel.registerObserver(Messages(dataChannel, first = null))

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            Log.i(TAG, "$newState")
        }

        override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) = Unit

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit

        override fun onRenegotiationNeeded() = Unit

        /** Sends [first] as soon as [channel] opens, unless it's null */
        inner class Messages(private val channel: DataChannel, private val first: String?) : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit

            override fun onStateChange() {
                if (first == null || channel.state() != DataChannel.State.OPEN) return
                channel.send(DataChannel.Buffer(ByteBuffer.wrap(first.toByteArray()), false))
            }

            override fun onMessage(buffer: DataChannel.Buffer) = onMessage(channel, buffer)
        }
    }

    private companion object {
        /** What the log says for this app */
        const val TAG = "published"

        /** Runs [create], and [then] with the description it makes */
        fun make(create: (SdpObserver, MediaConstraints) -> Unit, then: (SessionDescription) -> Unit) =
            create(Outcome(then), MediaConstraints())

        /** Runs [change], and [then] once the description is set */
        fun set(change: (SdpObserver) -> Unit, then: () -> Unit) = change(Outcome { then() })
    }

    /** Goes on with [then] if it went well, and logs why it didn't */
    private class Outcome(private val then: (SessionDescription) -> Unit) : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = then(sdp)

        override fun onSetSuccess() = then(NONE)

        override fun onCreateFailure(error: String) = fail(error)

        override fun onSetFailure(error: String) = fail(error)

        /** Logs [error] */
        private fun fail(error: String) {
            Log.e(TAG, error)
        }

        private companion object {
            /** What there is once a description is set */
            val NONE = SessionDescription(SessionDescription.Type.ROLLBACK, "")
        }
    }
}
