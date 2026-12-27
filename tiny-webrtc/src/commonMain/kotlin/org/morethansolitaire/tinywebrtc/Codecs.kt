package org.morethansolitaire.tinywebrtc

/** A format for video. H.265 isn't here, as an iPhone that sends it never got a whole picture across in tests. */
public enum class VideoCodec {
    /** The one that every web view can send and show, and that a web view uses if nobody asks for another */
    VP8,

    /** Needs less than [VP8] for the same picture, and more work; every web view can send and show it too */
    VP9,

    /** What most devices have a chip for, which saves battery; web views of 2018 and 2019 don't have it */
    H264,

    /** Needs the least, and the most work; many web views can show it, and few can send it */
    AV1,
}

/** A format for sound */
public enum class AudioCodec {
    /** The one that fits everything, and that a web view uses if nobody asks for another */
    OPUS,

    /** Sounds a little better than a telephone, and takes 64 kbit/s */
    G722,

    /** What telephones use in North America and Japan, with 64 kbit/s */
    PCMU,

    /** What they use in the rest of the world, with 64 kbit/s */
    PCMA,
}

/** What a device's web view can do with audio and video, as it says itself; an encoder it has can still turn out to give no picture */
public class MediaSupport(
    /** What it can send video with */
    public val sentVideo: Set<VideoCodec>,
    /** What it can show, which is often more */
    public val receivedVideo: Set<VideoCodec>,
    /** What it can send and play sound with */
    public val audio: Set<AudioCodec>,
    /** Whether it can send one video in several sizes, as [VideoConfig.layers] says */
    public val layers: Boolean,
)
