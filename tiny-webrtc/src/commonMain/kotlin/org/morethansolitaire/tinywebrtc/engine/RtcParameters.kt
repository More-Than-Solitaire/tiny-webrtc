package org.morethansolitaire.tinywebrtc.engine

import kotlin.jvm.JvmField

/** Something that can be in the header of each packet, by what both sides agreed on */
@EngineApi
public class RtcExtension internal constructor(
    /** The address that says what it is */
    @JvmField public val uri: String,
    /** Its number in the packets */
    @JvmField public val id: Int,
    /** Whether it's encrypted */
    @JvmField public val isEncrypted: Boolean,
)

/** What both sides agreed on for a transceiver, as the last answer has it */
@EngineApi
public class RtcParameters internal constructor() {
    /** The codecs, the one that's sent first */
    @JvmField public val codecs: MutableList<RtcCodec> = ArrayList()

    /** What's in the headers of the packets */
    @JvmField public val extensions: MutableList<RtcExtension> = ArrayList()

    /** Whether reports about the packets may leave out parts (`rtcp-rsize`) */
    public var hasShortReports: Boolean = false
        internal set

    internal companion object {
        /** The address before that of an extension that's encrypted */
        private const val ENCRYPTED = "urn:ietf:params:rtp-hdrext:encrypt"

        /** What [answer] has for the line [mid]; empty if it's null or has no such line */
        fun of(answer: RtcDescription?, mid: String?): RtcParameters {
            val none = RtcParameters()
            if (answer == null || mid == null) return none
            val all = Reader(answer.sdp)
            var part = ArrayList<String>()
            while (!all.isDone) {
                val line = all.line().removeSuffix("\r")
                if (line.startsWith("m=")) {
                    if ("a=mid:$mid" in part) break
                    part = ArrayList()
                }
                part += line
            }
            return if ("a=mid:$mid" in part) read(part) else none
        }

        /** What the lines of [part] have, the first of which has the codecs' numbers in their order */
        private fun read(part: List<String>): RtcParameters {
            val all = RtcParameters()
            val head = Reader(part[0])
            val kind = head.word().removePrefix("m=")
            // the port and the protocol
            repeat(2) { _ -> head.word() }
            while (!head.isDone) {
                val number = head.word()
                val name = find(part, "a=rtpmap:$number ") ?: continue
                // such as opus/48000/2
                val clock = name.indexOf('/')
                val channels = name.indexOf('/', clock + 1)
                val rate = name.substring(clock + 1, if (channels < 0) name.length else channels)
                val count = if (kind != RtcTrack.AUDIO) {
                    0
                } else if (channels < 0) {
                    1
                } else {
                    name.substring(channels + 1).toInt()
                }
                all.codecs +=
                    RtcCodec(
                        "$kind/${name.substring(0, clock)}",
                        rate.toInt(),
                        count,
                        find(part, "a=fmtp:$number ").orEmpty(),
                        number.toInt(),
                    )
            }
            for (line in part) {
                if (line == "a=rtcp-rsize") all.hasShortReports = true
                if (!line.startsWith(EXTENSION)) continue
                val it = Reader(line.substring(EXTENSION.length))
                // it can have the direction after it
                val id = it.word().takeWhile { one -> one in '0'..'9' }.toInt()
                val uri = it.word()
                all.extensions += if (uri == ENCRYPTED) RtcExtension(it.word(), id, true) else RtcExtension(uri, id, false)
            }
            return all
        }

        /** What an extension starts with */
        private const val EXTENSION = "a=extmap:"

        /** What's after [start] in the line of [part] that has it, or null */
        private fun find(part: List<String>, start: String): String? = part.firstOrNull { it.startsWith(start) }?.substring(start.length)
    }
}
