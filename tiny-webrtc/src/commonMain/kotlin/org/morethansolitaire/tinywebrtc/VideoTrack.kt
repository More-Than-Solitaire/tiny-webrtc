package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A moving picture of a [PeerConnection], for a `VideoView`; several can show it at once, and it goes on if none does */
public class VideoTrack internal constructor(
    /** The page it's in */
    internal val page: ScriptPage,
    /** What the page calls it */
    internal val name: String,
    /** The `mid` of its line in the SDP, by which some servers say whose video it is; empty for this side's camera */
    public val mid: String = "",
    /** The id of its stream in the other side's SDP, which other servers make from whose video it is, or null if it has none */
    public val streamId: String? = null,
    /** Backs [isDecrypted] */
    internal val decrypted: MutableStateFlow<Boolean>? = null,
    /** Backs [keyIndex] */
    internal val usedKey: MutableStateFlow<Int?>? = null,
) {
    /** Whether this side can decrypt it, which starts with false, or null if the connection doesn't [encrypt][PeerConfig.encryption]; what it can't decrypt isn't shown */
    @UnreviewedEncryption
    public val isDecrypted: StateFlow<Boolean>? = decrypted?.asStateFlow()

    /**
     * The [index][EncryptionKey.index] of the key it was last decrypted with, which starts with null, or null if the connection doesn't [encrypt][PeerConfig.encryption].
     * If everybody has a secret of their own, this tells whose it was, which [streamId] and [mid] don't: those come from the server.
     */
    @UnreviewedEncryption
    public val keyIndex: StateFlow<Int?>? = usedKey?.asStateFlow()

    /** Backs [size] */
    private val _size = MutableStateFlow<VideoSize?>(null)

    /** How large its pictures are, or null while none come: before the first, and once there was none for some 3 seconds */
    public val size: StateFlow<VideoSize?> = _size.asStateFlow()

    /** Whether it's over for good */
    internal val hasEnded = MutableStateFlow(false)

    /** Ends it for good */
    internal fun end() {
        resized(null)
        hasEnded.value = true
    }

    /** Changes [size] */
    internal fun resized(size: VideoSize?) {
        _size.value = size
    }
}

/** The size of a picture the right way up */
public data class VideoSize(
    /** In pixels */
    public val width: Int,
    /** In pixels */
    public val height: Int,
)

/** How a picture that has another shape than its view is shown in it; it's never distorted */
public enum class VideoScale {
    /** All of it, with room left over on two sides */
    FIT,

    /** Large enough to leave no room, so two of its sides are cut off */
    FILL,
}
