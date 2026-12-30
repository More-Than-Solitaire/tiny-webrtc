package org.morethansolitaire.tinywebrtc.loopback

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A [Network] in this app */
class UdpNetwork : Network {
    /** This device's address in its network, as web views don't use its loopback address */
    private val own: InetAddress =
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }.flatMap { it.inetAddresses.toList() }
            .first { it is Inet4Address && !it.isLoopbackAddress }

    /** Where the answering side reaches the offering side */
    private val offering = End()

    /** Where the offering side reaches the answering side */
    private val answering = End()

    override val address: String get() = own.hostAddress.orEmpty()
    override val offeringPort: Int get() = offering.socket.localPort
    override val answeringPort: Int get() = answering.socket.localPort

    override val line = Line()

    /** Sends what takes a while */
    private val later = Executors.newSingleThreadScheduledExecutor()

    /** Who the packets are for that say so */
    private val routes = IceRoutes<SocketAddress>()

    init {
        pass(from = offering, to = answering)
        pass(from = answering, to = offering)
    }

    override fun close() {
        later.shutdownNow()
        offering.socket.close()
        answering.socket.close()
    }

    /** One of the two sockets */
    private inner class End {
        val socket = DatagramSocket(0, own)

        /** Who sends to it, or null before anyone did */
        @Volatile var client: SocketAddress? = null
    }

    /** Hands what arrives at [from] to the client of [to], as if it came from there, until it's closed */
    private fun pass(from: End, to: End) = thread(isDaemon = true) {
        val packet = DatagramPacket(ByteArray(2_048), 2_048)
        while (!from.socket.isClosed) {
            try {
                packet.length = 2_048
                from.socket.receive(packet)
                from.client = packet.socketAddress
                val client = routes.target(packet.data, packet.length, packet.socketAddress) ?: to.client
                line.watch?.let { watch -> packet.data.rtpHeader(packet.length)?.let(watch) }
                val delay = line.take(packet.data, packet.length, isOffering = from === answering)
                if (client == null || delay == null) continue
                if (delay == 0) {
                    to.socket.send(DatagramPacket(packet.data, packet.length, client))
                } else {
                    val copy = DatagramPacket(packet.data.copyOf(packet.length), packet.length, client)
                    later.schedule({ runCatching { to.socket.send(copy) } }, delay.toLong(), TimeUnit.MILLISECONDS)
                }
            } catch (_: IOException) {
                // it was closed, or the client is gone
            } catch (_: RejectedExecutionException) {
                // it was closed
            }
        }
    }
}
