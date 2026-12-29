package org.morethansolitaire.tinywebrtc

import kotlin.io.encoding.Base64

/** What [PeerPage]'s script needs for video, which only the pages of connections with video have */
internal object VideoScript {
    /** What the page calls the video this side sends; that of the other side has a number */
    const val LOCAL = "local"

    /** How often the page looks whether pictures come, in ms */
    const val LOOK_MS = 500

    /** How often it has to see none in a row to say so */
    const val MISSES = 6

    /** The script to run once a page that [show] opened has its web view, in the order they were opened */
    const val FILL = "fill()"

    /**
     * The script that opens a page for the video [name], for which the web view asks the app for another web view; [FILL] shows it there. What the video leaves free has the CSS color [rest], or
     * is transparent if that's null, but black in Chrome 90 to 94. Gives whether it may open one.
     */
    fun show(name: String, scale: VideoScale, rest: String? = null): String {
        val fit =
            when (scale) {
                VideoScale.FIT -> "contain"
                VideoScale.FILL -> "cover"
            }
        return if (rest == null) "show('$name', '$fit')" else "show('$name', '$fit', '$rest')"
    }

    /**
     * The script that sends the camera [config] asks for as step [number], which posts `accepted` or `rejected`, and `camera` whenever its
     * state changes
     */
    fun startCamera(number: Int, config: CameraConfig): String {
        val facing =
            when (config.facing) {
                CameraFacing.FRONT -> "user"
                CameraFacing.BACK -> "environment"
            }
        val sizes = "width: { ideal: ${config.width} }, height: { ideal: ${config.height} }, frameRate: { ideal: ${config.frameRate} }"
        return "startCamera($number, { facingMode: '$facing', $sizes })"
    }

    /**
     * The script that sends the [picture], a JPEG or PNG, as step [number], and posts `accepted` once there's room for the next, `undone` if something
     * else is sent by now, or `rejected`. [series] is the number of the first step of all that belong together.
     */
    fun draw(number: Int, series: Int, picture: ByteArray): String = "drawPicture($number, $series, '${Base64.encode(picture)}')"

    /** The script that ends a [series] of pictures, unless something else is sent by now */
    fun stopPictures(series: Int): String = "stopPictures($series)"

    /** The script that stops sending the camera and lets go of it */
    const val STOP_CAMERA = "stopCamera()"

    /** The script that closes the camera, if it's on, until [RESUME_CAMERA] */
    const val PAUSE_CAMERA = "pauseCamera()"

    /** The script that opens the camera again if it was on */
    const val RESUME_CAMERA = "resumeCamera()"

    /** The size in the [value] of a `video` event, which is the video's name and its width and height if pictures come, or null */
    fun size(value: String): VideoSize? {
        val size = value.substringAfter('\n').split(' ').mapNotNull { it.toIntOrNull() }
        return if (size.size == 2) VideoSize(size[0], size[1]) else null
    }
}
