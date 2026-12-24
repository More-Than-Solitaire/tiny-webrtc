package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.channels.Channel
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import java.io.ByteArrayOutputStream

/** [SendPicturesTests] in the device's WebView */
class SendPicturesTest {
    /** For each test, as a page that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The app's screens */
    @get:Rule
    val screens = Screens()

    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The tests, with the library under test */
    private val tests = SendPicturesTests(TinyWebRtc(instrumentation.targetContext))

    @Test
    fun sendsPicturesOfAnySize() = inWebPage { tests.sendsPicturesOfAnySize(it) }

    @Test
    fun goesOnInTheBackground() {
        screens.activity()
        inWebPage { tests.goesOnInTheBackground(it, leave = { screens.leave() }) }
    }

    @Test
    fun refusesWhatIsNoPicture() = inWebPage { tests.refusesWhatIsNoPicture(it) }

    @Test
    fun endsWithTheConnection() = inWebPage { tests.endsWithTheConnection(it) }

    @Test
    fun endsBeforeTheLastMessage() = inWebPage { tests.endsBeforeTheLastMessage(it) }

    @Test
    fun isRefusedIfNobodyLooks() {
        assumeWebView(72, "takes video nobody asked for, so the other side can't tell")
        inWebPage { tests.isRefusedIfNobodyLooks(it) }
    }

    /** What README.md says to do with a screen, with something drawn instead */
    @Test
    fun sendsWhatAnImageReaderGets() = inWebPage { page ->
        val reader = ImageReader.newInstance(300, 200, PixelFormat.RGBA_8888, 2)
        val changes = Channel<Unit>(Channel.CONFLATED)
        reader.setOnImageAvailableListener({ changes.trySend(Unit) }, Handler(Looper.getMainLooper()))
        reader.surface.lockHardwareCanvas().let { canvas ->
            listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE).forEachIndexed { i, color ->
                val (x, y) = i % 2 * 150f to i / 2 * 100f
                canvas.drawRect(x, y, x + 150, y + 100, Paint().apply { this.color = color })
            }
            reader.surface.unlockCanvasAndPost(canvas)
        }
        tests.sends(page, "300x200 ${VideoPage.CORNERS}") {
            var jpeg: ByteArray? = null
            while (jpeg == null) {
                changes.receive()
                jpeg = reader.acquireLatestImage()?.use(::toJpeg)
            }
            jpeg
        }
        reader.close()
    }

    /** An [image] of an [ImageReader] as a JPEG */
    private fun toJpeg(image: Image): ByteArray {
        val plane = image.planes[0]
        val row = plane.rowStride / plane.pixelStride
        val all = Bitmap.createBitmap(row, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
        val bytes = ByteArrayOutputStream()
        Bitmap.createBitmap(all, 0, 0, image.width, image.height).compress(Bitmap.CompressFormat.JPEG, 80, bytes)
        return bytes.toByteArray()
    }

    @Test
    fun givesWayToTheCameraAndTakesItBack() {
        assumeTrue("It's a real device", Build.HARDWARE in setOf("ranchu", "goldfish"))
        assumeCamera()
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
        screens.activity()
        inWebPage { tests.givesWayToTheCameraAndTakesItBack(it) }
    }
}
