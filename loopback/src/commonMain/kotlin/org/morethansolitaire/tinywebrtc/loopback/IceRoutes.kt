package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tells a [Network] which port of a side a packet is for, where [C] is an address and port. After an ICE restart, a side sends from its old
 * and its new port in turns. If all of it went to the one that sent last, a link would seem to be gone though the network is fine.
 */
internal class IceRoutes<C : Any> {
    /** Who sent each ICE check, by its id */
    private val asked = MutableStateFlow(emptyMap<String, C>())

    /** Who sends with each username fragment, which a port has for as long as it's there */
    private val fragments = MutableStateFlow(emptyMap<String, C>())

    /** Who the ICE check, or the answer to one, in the first [length] bytes of [packet] from [sender] is for; null if it doesn't say, or isn't one */
    fun target(packet: ByteArray, length: Int, sender: C): C? {
        if (length < HEADER || number(packet, 4) != COOKIE) return null
        val id = packet.copyOfRange(4, HEADER).toHexString()
        if (number(packet, 0) != CHECK) return asked.value[id]
        asked.update { it + (id to sender) }
        val (theirs, own) = username(packet, length)?.split(':')?.takeIf { it.size == 2 } ?: return null
        fragments.update { it + (own to sender) }
        return fragments.value[theirs]
    }

    /** The username in an ICE check, which has the fragment of the side it's for and that of its sender; null if there's none */
    private fun username(packet: ByteArray, length: Int): String? {
        var at = HEADER
        while (at + 4 <= length) {
            val size = number(packet, at + 2)
            if (number(packet, at) == USERNAME && at + 4 + size <= length) return packet.decodeToString(at + 4, at + 4 + size)
            // each starts at a multiple of 4 bytes
            at += 4 + (size + 3) / 4 * 4
        }
        return null
    }

    /** The two bytes [at] as a number */
    private fun number(packet: ByteArray, at: Int): Int = (packet[at].toInt() and 0xff shl 8) or (packet[at + 1].toInt() and 0xff)

    private companion object {
        /** How many bytes come before a check's attributes */
        const val HEADER = 20

        /** The type of an ICE check */
        const val CHECK = 1

        /** The type of the attribute with the username */
        const val USERNAME = 6

        /** What the bytes from the fifth on start with in checks and answers, and in nothing else WebRTC sends */
        const val COOKIE = 0x2112
    }
}
