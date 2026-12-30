package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_time
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_UP
import platform.posix.INET_ADDRSTRLEN
import platform.posix.QOS_CLASS_USER_INITIATED
import platform.posix.SOCK_DGRAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_RCVTIMEO
import platform.posix.bind
import platform.posix.getsockname
import platform.posix.recvfrom
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.timeval
import kotlin.concurrent.Volatile

/** A [Network] in this app */
@OptIn(ExperimentalForeignApi::class)
internal class PosixNetwork : Network {
    /** This device's address in its network, as web views don't use its loopback address: a `sockaddr_in` without a port */
    private val own: ByteArray = ownAddress()

    /** Where the answering side reaches the offering side */
    private val offering = End()

    /** Where the offering side reaches the answering side */
    private val answering = End()

    override val address: String = own.usePinned { bytes ->
        memScoped {
            val text = allocArray<ByteVar>(INET_ADDRSTRLEN)
            inet_ntop(AF_INET, bytes.addressOf(0).reinterpret<sockaddr_in>().pointed.sin_addr.ptr, text, INET_ADDRSTRLEN.convert())
            text.toKString()
        }
    }
    override val offeringPort: Int get() = offering.port
    override val answeringPort: Int get() = answering.port

    override val line = Line()

    /** Who the packets are for that say so, each as a `sockaddr_in` */
    private val routes = IceRoutes<ByteArray>()

    /** Whether [close] was called */
    @Volatile private var isClosed = false

    init {
        pass(from = offering, to = answering)
        pass(from = answering, to = offering)
    }

    override fun close() {
        isClosed = true
    }

    /** One of the two sockets */
    private inner class End {
        val socket = socket(AF_INET, SOCK_DGRAM, 0)

        /** The port it has, from the two bytes of a `sockaddr_in` */
        val port: Int

        /** Who sends to it, as a `sockaddr_in`, or null before anyone did */
        @Volatile var client: ByteArray? = null

        init {
            val bound = own.usePinned { bind(socket, it.addressOf(0).reinterpret(), own.size.convert()) }
            check(bound == 0) { "Couldn't make a socket" }
            port =
                memScoped {
                    val name = alloc<sockaddr_in>()
                    val size = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in>().convert() }
                    getsockname(socket, name.ptr.reinterpret(), size.ptr)
                    // closing it doesn't end a call that waits for packets, so that looks now and then
                    val wait = alloc<timeval>().apply { tv_usec = 200_000 }
                    setsockopt(socket, SOL_SOCKET, SO_RCVTIMEO, wait.ptr, sizeOf<timeval>().convert())
                    val bytes = name.ptr.readBytes(4)
                    (bytes[2].toInt() and 0xff shl 8) or (bytes[3].toInt() and 0xff)
                }
        }
    }

    /** Hands what arrives at [from] to the client of [to], as if it came from there, until it's closed */
    private fun pass(from: End, to: End) = dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED.convert(), 0u)) {
        memScoped {
            val packet = allocArray<ByteVar>(PACKET)
            val sender = alloc<sockaddr_in>()
            val size = alloc<socklen_tVar>()
            while (!isClosed) {
                size.value = sizeOf<sockaddr_in>().convert()
                val length = recvfrom(from.socket, packet, PACKET.convert(), 0, sender.ptr.reinterpret(), size.ptr)
                if (length < 0) continue
                val source = sender.ptr.readBytes(sizeOf<sockaddr_in>().toInt())
                from.client = source
                val bytes = packet.readBytes(length.toInt())
                val client = routes.target(bytes, bytes.size, source) ?: to.client
                line.watch?.let { watch -> bytes.rtpHeader(bytes.size)?.let(watch) }
                val delay = line.take(bytes, bytes.size, isOffering = from === answering)
                if (client == null || delay == null) continue
                if (delay == 0) {
                    client.usePinned {
                        sendto(to.socket, packet, length.convert(), 0, it.addressOf(0).reinterpret(), client.size.convert())
                    }
                } else {
                    val copy = packet.readBytes(length.toInt())
                    dispatch_after(
                        dispatch_time(DISPATCH_TIME_NOW, delay * NSEC_PER_MSEC.toLong()),
                        dispatch_get_global_queue(QOS_CLASS_USER_INITIATED.convert(), 0u),
                    ) {
                        copy.usePinned { bytes ->
                            client.usePinned {
                                sendto(
                                    to.socket,
                                    bytes.addressOf(0),
                                    copy.size.convert(),
                                    0,
                                    it.addressOf(0).reinterpret(),
                                    client.size.convert(),
                                )
                            }
                        }
                    }
                }
            }
        }
        platform.posix.close(from.socket)
    }

    private companion object {
        /** More bytes than a packet of WebRTC has */
        const val PACKET = 2_048

        /** The first IPv4 address of this device that isn't its loopback address */
        fun ownAddress(): ByteArray = memScoped {
            val first = alloc<CPointerVar<ifaddrs>>()
            check(getifaddrs(first.ptr) == 0) { "Couldn't look for addresses" }
            try {
                generateSequence(first.value) { it.pointed.ifa_next }.map { it.pointed }
                    .filter { it.ifa_flags.toInt() and IFF_UP != 0 && it.ifa_flags.toInt() and IFF_LOOPBACK == 0 }
                    .mapNotNull { it.ifa_addr }.first { it.pointed.sa_family.toInt() == AF_INET }
                    .readBytes(sizeOf<sockaddr_in>().toInt())
            } finally {
                freeifaddrs(first.value)
            }
        }
    }
}
