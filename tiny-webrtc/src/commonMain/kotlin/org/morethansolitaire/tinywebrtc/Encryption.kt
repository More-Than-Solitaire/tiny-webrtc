package org.morethansolitaire.tinywebrtc

/** Marks what encrypts audio and video between the devices, which nobody independent has reviewed yet: say so to those who rely on it. Java shows no warning for it. */
@RequiresOptIn("Nobody independent has reviewed this encryption yet, so don't promise anyone that it's secure.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.CONSTRUCTOR, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class UnreviewedEncryption

/**
 * Has a [PeerConnection] encrypt the audio and video it sends, so that a server in between can't hear or see them, and play only
 * what it can decrypt, which doesn't say who sent it: a server can still repeat frames, or pass one person's off as another's. It has LiveKit's format, and everybody in the call needs the same keys. Web views before Chrome 109 can't do it, and nor can iOS yet:
 * there the connection closes with a [PeerConnection.failure]. Data channels aren't covered.
 */
public class EncryptionConfig
@UnreviewedEncryption
constructor(
    /** What it encrypts with at first, or null to send and play nothing until [PeerConnection.setEncryptionKey] */
    internal val key: EncryptionKey? = null,
)

/**
 * A key for audio and video, made from a [secret], which the app hands out; this library never sends it to anyone or writes it to a log, and keeps it in memory for as
 * long as this lives. A secret may be used for some 4 billion frames in all calls and on all devices together: a month of 16 people talking and filming through a
 * server, or two and a half days if they all connect to each other. Each connection fails after a sixteenth of them.
 * @throws IllegalArgumentException if the secret is too short or there's no such index
 */
public class EncryptionKey
@UnreviewedEncryption
constructor(
    secret: ByteArray,
    /**
     * Its number, from 0 to 15, by which the other side finds it: while keys change, or if everyone sends with a key of their own. Each needs its own secret, as
     * a server can change the number of a frame, which goes unnoticed if both have the same.
     */
    public val index: Int = 0,
) {
    /** At least 16 bytes, which have to be random; a copy, so that the app can overwrite its own */
    internal val secret: ByteArray = secret.copyOf()

    init {
        require(secret.size >= MIN_BYTES) { "A secret needs at least $MIN_BYTES random bytes, and this one has ${secret.size}" }
        require(index in 0..MAX_INDEX) { "index must be from 0 to $MAX_INDEX, and it's $index" }
    }

    internal companion object {
        /** The fewest bytes a secret can have, as many as the key made from it */
        const val MIN_BYTES = 16

        /** The highest [index], as in LiveKit */
        const val MAX_INDEX = 15
    }
}
