package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** The audio and video of a [PagePeerConnection] with [page], which posts what happens to them and may [encrypt][encrypts] them; [hasEnded] says whether the connection has */
internal class PageMedia(private val page: ScriptPage, private val encrypts: Boolean, private val hasEnded: () -> Boolean) {
    /** What the other side's audio is now, in the order it came; one that takes over the line of another also takes its place */
    val remoteAudios = MutableStateFlow(emptyList<AudioTrack>())

    /** The same for its video */
    val remoteVideos = MutableStateFlow(emptyList<VideoTrack>())

    /** The first of [remoteVideos], or null if there's none */
    val remoteVideo = MutableStateFlow<VideoTrack?>(null)

    /** This side's camera, or null while it's off */
    val localVideo = MutableStateFlow<VideoTrack?>(null)

    /** Whether the camera is sent */
    val camera = MutableStateFlow(CameraState.OFF)

    /** Whether the microphone is sent */
    val microphone = MutableStateFlow(MicrophoneState.OFF)

    /** What the log says about it */
    private val warnings = Warnings()

    /** Tells a track which key it can be decrypted with, from the [value] of a `decrypted` event: its number, and the key's index or nothing */
    private fun decrypted(value: String) {
        val (name, key) = value.split(' ')
        val index = key.toIntOrNull()
        val audio = remoteAudios.value.find { it.name == name }
        val video = remoteVideos.value.find { it.name == name }
        // first, so that whoever hears that it can be decrypted finds the key
        if (index != null) (audio?.usedKey ?: video?.usedKey)?.value = index
        (audio?.decrypted ?: video?.decrypted)?.value = index != null
    }

    /** What a new track says about being decrypted, or null if nothing is encrypted */
    private fun undecrypted(): MutableStateFlow<Boolean>? = if (encrypts) MutableStateFlow(false) else null

    /** What a new track says about its key, or null if nothing is encrypted */
    private fun noKey(): MutableStateFlow<Int?>? = if (encrypts) MutableStateFlow(null) else null

    /** Follows the page, which posted [event] */
    fun onPosted(event: PeerPage.Event) {
        when (event.type) {
            "tracks" -> tracks(event.value)
            "video" -> resized(event.value)
            "camera" -> camera(CameraState.valueOf(event.value))
            "microphone" -> microphone.value = MicrophoneState.valueOf(event.value)
            "warn" -> warnings.once(event.value.substringBefore('\n'), event.value.substringAfter('\n'))
        }
        if (encrypts && event.type == "decrypted") decrypted(event.value)
        // it may have ended before it could see this
        if (hasEnded()) end()
    }

    /** How each of [remoteAudios] is doing, in that order, from the [lines] of a `stats` event about them: `audio`, the number, the level and whether it plays */
    fun audioStats(lines: List<String>): Map<AudioTrack, AudioStats> {
        val all = lines.filter { it.startsWith("audio ") }.map { it.split(' ') }.associateBy { it[1] }
        return remoteAudios.value.mapNotNull { track ->
            all[track.name]?.let { (_, _, level, isPlaying) -> track to AudioStats(level.toDoubleOrNull() ?: 0.0, isPlaying.toBoolean()) }
        }.toMap()
    }

    /** What this side sends video with, from the [lines] of a `stats` event about that, `codec`, the kind and the name, or null if it's none of these */
    fun videoCodec(lines: List<String>): VideoCodec? = VideoCodec.entries.find { "codec VIDEO ${it.name}" in lines }

    /** The same for audio */
    fun audioCodec(lines: List<String>): AudioCodec? = AudioCodec.entries.find { "codec AUDIO ${it.name}" in lines }

    /** Ends everything for good, which the page needn't be told */
    fun end() {
        video(emptyList())
        remoteAudios.value = emptyList()
        if (camera.value != CameraState.OFF) camera(CameraState.OFF)
        microphone.value = MicrophoneState.OFF
    }

    /** Follows what the other side sends, from the [value] of a `tracks` event: the kind, and then the number, mid and stream id of each */
    private fun tracks(value: String) {
        val parts = value.split('\n')
        // not chunked(), which adds 7 KB to an app
        val starts = 1 until parts.size step 3
        if (parts[0] == "audio") {
            val before = remoteAudios.value
            remoteAudios.value =
                starts.map { i ->
                    before.find { it.name == parts[i] }
                        ?: AudioTrack(page, parts[i], parts[i + 1], parts[i + 2].ifEmpty { null }, undecrypted(), noKey())
                }
        } else {
            val before = remoteVideos.value
            video(
                starts.map { i ->
                    before.find { it.name == parts[i] }
                        ?: VideoTrack(page, parts[i], parts[i + 1], parts[i + 2].ifEmpty { null }, undecrypted(), noKey())
                },
            )
        }
    }

    /** Makes [now] the other side's video, and ends what isn't in it any more */
    private fun video(now: List<VideoTrack>) {
        val before = remoteVideos.getAndUpdate { now }
        remoteVideo.value = now.firstOrNull()
        before.forEach { if (it !in now) it.resized(null) }
    }

    /** Follows the size of either side's video, from the [value] of a `video` event */
    private fun resized(value: String) {
        val name = value.substringBefore('\n')
        val track = if (name == VideoScript.LOCAL) localVideo.value else remoteVideos.value.find { it.name == name }
        track?.resized(VideoScript.size(value))
    }

    /** Follows the camera, which is [state] now */
    private fun camera(state: CameraState) {
        if (state == CameraState.OFF) {
            localVideo.getAndUpdate { null }?.resized(null)
        } else if (localVideo.value == null) {
            localVideo.value = VideoTrack(page, VideoScript.LOCAL)
        }
        camera.value = state
    }
}
