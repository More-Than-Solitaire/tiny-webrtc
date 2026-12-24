package org.morethansolitaire.tinywebrtc

/** Whether a [PeerConnection] sends the camera */
public enum class CameraState {
    /** It isn't in use: it wasn't started, or was stopped, by the app or by the system */
    OFF,

    /** It's sent */
    ON,

    /** It's closed while the app isn't on screen, as both systems want it; it goes [ON] by itself */
    PAUSED,
}

/** Which camera [PeerConnection.startCamera] opens, and how; the device takes what comes closest */
public class CameraConfig(
    /** Where the camera looks */
    public val facing: CameraFacing = CameraFacing.FRONT,
    /** The longer side of its picture, in pixels */
    public val width: Int = 1280,
    /** The shorter side of its picture, in pixels */
    public val height: Int = 720,
    /** How many pictures it takes a second */
    public val frameRate: Int = 30,
) {
    init {
        require(width > 0 && height > 0 && frameRate > 0) { "width, height and frameRate must be over 0" }
    }
}

/** Where a camera looks */
public enum class CameraFacing {
    /** At whoever holds the device */
    FRONT,

    /** Away from them */
    BACK,
}
