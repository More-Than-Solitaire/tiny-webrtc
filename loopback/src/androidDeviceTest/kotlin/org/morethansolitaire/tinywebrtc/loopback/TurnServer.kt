package org.morethansolitaire.tinywebrtc.loopback

import org.morethansolitaire.tinywebrtc.IceServer
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketAddress
import java.net.SocketException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Just enough of a TURN server (RFC 8656) on this device to test with: UDP and IPv4 only, and it lets everyone in and through, unless it [refuses] everyone.
 * It answers after [answersAfterMs], or never if that's null.
 */
class TurnServer(private val refuses: Boolean = false, private val answersAfterMs: Long? = 0) : Closeable {
    /** This device's address in its network, as web views don't use its loopback address */
    private val address: InetAddress =
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }.flatMap { it.inetAddresses.toList() }
            .first { it is Inet4Address && !it.isLoopbackAddress }

    /** Where clients come in */
    private val socket = DatagramSocket(0, address)

    /** Answers late */
    private val later = Executors.newSingleThreadScheduledExecutor()

    /** What each client was given */
    private val allocations = ConcurrentHashMap<SocketAddress, Allocation>()

    /** The server for [org.morethansolitaire.tinywebrtc.PeerConfig] */
    val iceServer = IceServer("turn:${address.hostAddress}:${socket.localPort}?transport=udp", USER, PASSWORD)

    init {
        socket.receiving { from, bytes ->
            if (bytes.size < 4 || answersAfterMs == null) return@receiving
            // only until it's in use
            if (answersAfterMs == 0L ||
                allocations.containsKey(from)
            ) {
                onClient(from, bytes)
            } else {
                later.schedule({ onClient(from, bytes) }, answersAfterMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    /** An address of this server's for [client], whose packets it passes on */
    private inner class Allocation(val client: SocketAddress) {
        /** Where other clients send to */
        val relay = DatagramSocket(0, address)

        /** The addresses [client] gave a short number */
        val channels = ConcurrentHashMap<Int, SocketAddress>()

        init {
            relay.receiving { from, bytes ->
                val channel = channels.entries.firstOrNull { it.value == from }?.key
                val packet =
                    if (channel != null) {
                        ByteBuffer.allocate(4 + bytes.size).putShort(channel.toShort()).putShort(bytes.size.toShort()).put(bytes).array()
                    } else {
                        message(DATA, ByteArray(12), attribute(PEER, xor(from)) + attribute(PAYLOAD, bytes))
                    }
                socket.reply(client, packet)
            }
        }
    }

    /** Does what a client asks with [bytes] */
    private fun onClient(from: SocketAddress, bytes: ByteArray) {
        val buffer = ByteBuffer.wrap(bytes)
        val type = buffer.short.toInt()
        val length = buffer.short.toInt() and 0xffff
        val allocation = allocations[from]
        if (type >= 0x4000) {
            val peer = allocation?.channels?.get(type) ?: return
            return allocation.relay.reply(peer, bytes.copyOfRange(4, 4 + length))
        }
        val transaction = bytes.copyOfRange(8, 20)
        val attributes = attributes(bytes)
        when (type) {
            SEND -> allocation?.relay?.reply(address(attributes.getValue(PEER)), attributes.getValue(PAYLOAD))

            BINDING -> socket.reply(from, message(BINDING or SUCCESS, transaction, attribute(MAPPED, xor(from))))

            else -> {
                if (INTEGRITY !in attributes) {
                    val error = byteArrayOf(0, 0, 4, 1) + "Unauthorized".encodeToByteArray()
                    val wanted =
                        attribute(ERROR, error) + attribute(REALM, REALM_NAME.encodeToByteArray()) +
                            attribute(NONCE, ByteArray(8) { 'n'.code.toByte() })
                    return socket.reply(from, message(type or FAILURE, transaction, wanted))
                }
                if (refuses) {
                    val error = attribute(ERROR, byteArrayOf(0, 0, 4, 3) + "Forbidden".encodeToByteArray())
                    return socket.reply(from, signed(message(type or FAILURE, transaction, error)))
                }
                val lifetime = attribute(LIFETIME, byteArrayOf(0, 0, 2, 88))
                val answer =
                    when (type) {
                        ALLOCATE -> {
                            val given = allocations.getOrPut(from) { Allocation(from) }
                            attribute(RELAYED, xor(given.relay.localSocketAddress)) + attribute(MAPPED, xor(from)) + lifetime
                        }

                        REFRESH -> lifetime

                        BIND -> {
                            val channel = ByteBuffer.wrap(attributes.getValue(CHANNEL)).short.toInt()
                            allocation?.channels?.put(channel, address(attributes.getValue(PEER)))
                            ByteArray(0)
                        }

                        else -> ByteArray(0)
                    }
                socket.reply(from, signed(message(type or SUCCESS, transaction, answer)))
            }
        }
    }

    override fun close() {
        later.shutdownNow()
        socket.close()
        allocations.values.forEach { it.relay.close() }
    }

    private companion object {
        const val USER = "user"
        const val PASSWORD = "password"
        const val REALM_NAME = "loopback"

        /** What every STUN message has in it */
        const val COOKIE = 0x2112A442

        // the types of messages, and what makes one the answer to it
        const val BINDING = 0x0001
        const val ALLOCATE = 0x0003
        const val REFRESH = 0x0004
        const val BIND = 0x0009
        const val SEND = 0x0016
        const val DATA = 0x0017
        const val SUCCESS = 0x0100
        const val FAILURE = 0x0110

        // the types of attributes
        const val INTEGRITY = 0x0008
        const val ERROR = 0x0009
        const val CHANNEL = 0x000C
        const val LIFETIME = 0x000D
        const val PEER = 0x0012
        const val PAYLOAD = 0x0013
        const val REALM = 0x0014
        const val NONCE = 0x0015
        const val RELAYED = 0x0016
        const val MAPPED = 0x0020

        /** Hands every packet and where it's from to [onPacket], until the socket is closed */
        fun DatagramSocket.receiving(onPacket: (SocketAddress, ByteArray) -> Unit) = thread(isDaemon = true) {
            val packet = DatagramPacket(ByteArray(2_048), 2_048)
            try {
                while (true) {
                    packet.length = 2_048
                    receive(packet)
                    onPacket(packet.socketAddress, packet.data.copyOf(packet.length))
                }
            } catch (ex: IOException) {
                // closed; Android can throw a plain one if that happens meanwhile, and one that's thrown on here ends all the tests
                if (ex !is SocketException && !isClosed) throw ex
            }
        }

        /** Sends [bytes] to [to], unless the socket is closed; they can get lost, as anything on a network can */
        fun DatagramSocket.reply(to: SocketAddress, bytes: ByteArray) {
            try {
                send(DatagramPacket(bytes, bytes.size, to))
            } catch (_: IOException) {
                // Android now and then refuses a single packet (EPERM), and one that's thrown on here ends all the tests. If none got through, the test would fail by itself.
            }
        }

        /** A STUN message */
        fun message(type: Int, transaction: ByteArray, attributes: ByteArray): ByteArray = ByteBuffer.allocate(20 + attributes.size)
            .putShort(type.toShort()).putShort(attributes.size.toShort()).putInt(COOKIE).put(transaction).put(attributes).array()

        /** An attribute of a STUN message, filled up to four bytes */
        fun attribute(type: Int, value: ByteArray): ByteArray = ByteBuffer.allocate(4 + (value.size + 3) / 4 * 4)
            .putShort(type.toShort()).putShort(value.size.toShort()).put(value).array()

        /** The attributes of a STUN message by their type, the first of each */
        fun attributes(message: ByteArray): Map<Int, ByteArray> = buildMap {
            var at = 20
            while (at + 4 <= message.size) {
                val header = ByteBuffer.wrap(message, at, 4)
                val type = header.short.toInt() and 0xffff
                val length = header.short.toInt() and 0xffff
                if (type !in this) put(type, message.copyOfRange(at + 4, at + 4 + length))
                at += 4 + (length + 3) / 4 * 4
            }
        }

        /** [message] with the proof that this server knows the password */
        fun signed(message: ByteArray): ByteArray {
            val key = MessageDigest.getInstance("MD5").digest("$USER:$REALM_NAME:$PASSWORD".encodeToByteArray())
            // the length counts the proof already
            ByteBuffer.wrap(message).putShort(2, (message.size - 20 + 24).toShort())
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key, "HmacSHA1")) }
            return message + attribute(INTEGRITY, mac.doFinal(message))
        }

        /** An IPv4 address the way STUN writes it */
        fun xor(address: SocketAddress): ByteArray = with(address as InetSocketAddress) {
            ByteBuffer.allocate(8).putShort(1).putShort((port xor (COOKIE ushr 16)).toShort())
                .putInt(ByteBuffer.wrap(this.address.address).int xor COOKIE).array()
        }

        /** What [xor] made */
        fun address(value: ByteArray): SocketAddress {
            val buffer = ByteBuffer.wrap(value, 2, 6)
            val port = (buffer.short.toInt() and 0xffff) xor (COOKIE ushr 16)
            return InetSocketAddress(InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(buffer.int xor COOKIE).array()), port)
        }
    }
}
