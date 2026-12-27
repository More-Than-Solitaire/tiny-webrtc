package org.morethansolitaire.tinywebrtc.engine

import kotlin.jvm.JvmField

/** A STUN or TURN server */
internal class RtcServer(
    /** Its addresses, such as `stun:stun.example.com:3478` */
    @JvmField val urls: List<String>,
    /** The user of a TURN server, or null for STUN */
    @JvmField val username: String?,
    /** The password of a TURN server, or null for STUN */
    @JvmField val password: String?,
)

/** How a connection finds its way to the other side */
internal class RtcConfig(
    /** The servers that help with it */
    @JvmField val servers: List<RtcServer>,
    /** Whether everything goes through a TURN server, so that the other side never sees this device's address */
    @JvmField val relaysOnly: Boolean,
    /** Whether audio, video and data share a way if the other side doesn't: `balanced`, `max-bundle` or `max-compat` */
    @JvmField val bundlePolicy: String,
    /** How many candidates are looked for before there's a description, from 0 to 255 */
    @JvmField val poolSize: Int,
) {
    /** This as a part of a script */
    fun script(): String {
        val it = StringBuilder("{ iceServers: [")
        for (server in servers) {
            it.append("{ urls: ").append(FactoryPage.quote(server.urls))
            if (server.username != null) it.append(", username: ").append(FactoryPage.quote(server.username))
            if (server.password != null) it.append(", credential: ").append(FactoryPage.quote(server.password))
            it.append(" }, ")
        }
        it.append("], iceTransportPolicy: '").append(if (relaysOnly) "relay" else "all")
        return it.append(
            "', bundlePolicy: '",
        ).append(bundlePolicy).append("', iceCandidatePoolSize: ").append(poolSize).append(" }").toString()
    }
}

/** An offer, an answer, a provisional one, or what takes an offer back */
internal class RtcDescription(
    /** `offer`, `answer`, `pranswer` or `rollback` */
    @JvmField val type: String,
    /** What it says; empty for a `rollback` */
    @JvmField val sdp: String,
) {
    /** This as a part of a script */
    fun script(): String = "{ type: ${FactoryPage.quote(type)}, sdp: ${FactoryPage.quote(sdp)} }"
}

/** An address by which one side may be reached */
internal class RtcCandidate(
    /** The candidate itself, without `a=` before it */
    @JvmField val sdp: String,
    /** What both sides call the part of the description it belongs to, or null if that isn't known */
    @JvmField val mid: String?,
    /** Which part of the description that is, from 0 on; [mid] counts more */
    @JvmField val line: Int,
    /** The server that found it, or empty if it's none or the web view doesn't say; only for this side's own */
    @JvmField val url: String,
) {
    /** This as a part of a script */
    fun script(): String {
        val mid = if (mid == null) null else FactoryPage.quote(mid)
        return "{ candidate: ${FactoryPage.quote(sdp)}, sdpMid: $mid, sdpMLineIndex: $line }"
    }
}

/** What a channel is like, from the start on */
internal class RtcChannelConfig(
    /** Its name, which the other side sees; several can have the same */
    @JvmField val label: String,
    /** Whether messages arrive in the order they were sent */
    @JvmField val isOrdered: Boolean,
    /** How often a message is sent again if it gets lost, or null for no limit */
    @JvmField val maxRetransmits: Int?,
    /** For how long a message is sent again if it gets lost, in ms, or null for no limit; only one of both limits can be set */
    @JvmField val maxLifetimeMs: Int?,
    /** What the app calls the kind of messages; the other side sees it */
    @JvmField val protocol: String,
    /** Its id if both sides open it with the same one, from 0 to 1023, or null if this one announces it */
    @JvmField val id: Int?,
) {
    /** Whether there can be such a channel */
    val isPossible: Boolean
        get() {
            if (maxRetransmits != null && maxLifetimeMs != null) return false
            if ((maxRetransmits ?: 0) < 0 || (maxLifetimeMs ?: 0) < 0 || (id ?: 0) !in 0..HIGHEST_ID) return false
            val name = label.encodeToByteArray().size
            val kind = protocol.encodeToByteArray().size
            // with an id, neither is sent
            return if (id == null) name + kind <= MOST_ANNOUNCED else maxOf(name, kind) <= HIGHEST_SHORT
        }

    /** This without its label, as a part of a script */
    fun script(): String {
        val it = StringBuilder("{ ordered: ").append(isOrdered).append(", protocol: ").append(FactoryPage.quote(protocol))
        if (maxRetransmits != null) it.append(", maxRetransmits: ").append(minOf(maxRetransmits, HIGHEST_SHORT))
        if (maxLifetimeMs != null) it.append(", maxPacketLifeTime: ").append(minOf(maxLifetimeMs, HIGHEST_SHORT))
        if (id != null) it.append(", negotiated: true, id: ").append(id)
        return it.append(" }").toString()
    }

    private companion object {
        /** The highest id a channel can have */
        const val HIGHEST_ID = 1023

        /**
         * The most bytes a label and its protocol have together. They're announced in one message with 12 bytes before them, and the other side never hears of a channel if that
         * has more than it takes, which is 64 KB in old web views.
         */
        const val MOST_ANNOUNCED = 65_524

        /** The most that WebRTC takes for each limit, and the most bytes for a label or a protocol, as these are 16-bit numbers */
        const val HIGHEST_SHORT = 65_535
    }
}
