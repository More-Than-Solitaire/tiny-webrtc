package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.Volatile

/** What the other side of a [PeerConnection] sends of one voice or another sound, which plays by itself */
public class AudioTrack internal constructor(
    /** The page it's in */
    private val page: ScriptPage,
    /** What the page calls it */
    internal val name: String,
    /** The `mid` of its line in the SDP, by which some servers say whose it is */
    public val mid: String,
    /** The id of its stream in the other side's SDP, which other servers make from whose it is, or null if it has none */
    public val streamId: String?,
    /** Backs [isDecrypted] */
    internal val decrypted: MutableStateFlow<Boolean>? = null,
    /** Backs [keyIndex] */
    internal val usedKey: MutableStateFlow<Int?>? = null,
) {
    /** Whether this side can decrypt it, which starts with false, or null if the connection doesn't [encrypt][PeerConfig.encryption]; what it can't decrypt isn't played */
    @UnreviewedEncryption
    public val isDecrypted: StateFlow<Boolean>? = decrypted?.asStateFlow()

    /**
     * The [index][EncryptionKey.index] of the key it was last decrypted with, which starts with null, or null if the connection doesn't [encrypt][PeerConfig.encryption].
     * If everybody has a secret of their own, this tells whose it was, which [streamId] and [mid] don't: those come from the server.
     */
    @UnreviewedEncryption
    public val keyIndex: StateFlow<Int?>? = usedKey?.asStateFlow()

    /**
     * How loud it's played, from 0, which mutes it, to 1; [PeerConnection.volume] is on top of that. On iOS anything above 0 is like 1.
     * @throws IllegalArgumentException when it's set to anything else
     */
    @Volatile public var volume: Double = 1.0
        set(value) {
            require(value in 0.0..1.0) { "volume must be from 0 to 1, and it's $value" }
            field = value
            page.run(PeerPage.volume(name, value))
        }
}
