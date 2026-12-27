package org.morethansolitaire.tinywebrtc.loopback

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import kotlinx.coroutines.delay

/** What's in [image]: its size, and the colors at its corners as in [VideoPage.CORNERS], or `-` for black */
internal class Picture(image: Image) {
    /** When it was drawn, in ns */
    val time = image.timestamp

    /** What it says, as an [Image] is over soon */
    private val text =
        "${image.width}x${image.height} " + listOf(.2 to .25, .8 to .25, .2 to .75, .8 to .75).joinToString("") { (x, y) ->
            val plane = image.planes[0]
            val at = (image.height * y).toInt() * plane.rowStride + (image.width * x).toInt() * plane.pixelStride
            val (r, g, b) = List(3) { plane.buffer.get(at + it).toInt() and 255 > 150 }
            when {
                r && g && b -> "w"
                r && !g && !b -> "r"
                !r && g && !b -> "g"
                !r && !g && b -> "b"
                r || g || b -> "?"
                else -> "-"
            }
        }

    override fun toString() = text
}

/** A surface of the app's own, and what's drawn on it */
internal class Surfaces(width: Int, height: Int) : AutoCloseable {
    /** What has it */
    val reader: ImageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)

    /** The next picture that's drawn */
    suspend fun next(): String {
        while (true) reader.acquireNextImage()?.use { return Picture(it).toString() } ?: delay(5)
    }

    /** Whether the next picture has the video in the middle half, and black at the sides; false if there's none yet */
    fun isInTheMiddle(): Boolean = reader.acquireNextImage()?.use {
        val plane = it.planes[0]
        val row =
            List(8) { i ->
                plane.buffer.getInt(it.height / 4 * plane.rowStride + it.width * (2 * i + 1) / 16 * plane.pixelStride) and
                    0xffffff !=
                    0
            }
        row == listOf(false, false, true, true, true, true, false, false)
    } == true

    /** Throws away what's there */
    fun empty() {
        while (true) reader.acquireNextImage()?.close() ?: return
    }

    override fun close() = reader.close()
}
