package org.morethansolitaire.tinywebrtc

/** 20 ms of sound, as [AudioTrack.samples] and [PeerConnection.microphoneSamples] give it */
public class AudioBlock(
    /** Counts the blocks of a flow from 0. If one is missing, the app was too slow for it, as the flow keeps only the last 5 seconds. */
    public val number: Long,
    /** How many samples a second there are, which is up to the device: mostly 48,000, or 44,100 */
    public val sampleRate: Int,
    /** The samples of one channel, 16 bits each */
    public val samples: ShortArray,
)
