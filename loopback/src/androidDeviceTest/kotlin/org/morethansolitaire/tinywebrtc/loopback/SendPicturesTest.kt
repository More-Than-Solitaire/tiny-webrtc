package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.devices.allow
import org.morethansolitaire.tinywebrtc.devices.allowTheScreen
import org.morethansolitaire.tinywebrtc.devices.isEmulator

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

    /** What docs/sharing-the-screen.md does with a picture of the screen, with something drawn instead, also where the rows are longer than the picture is wide */
    @Test
    fun sendsWhatAnImageReaderGets() = inWebPage { page ->
        for (width in listOf(300, 498, 1080)) {
            val reader = ImageReader.newInstance(width, 200, PixelFormat.RGBA_8888, 2)
            val changes = Channel<Unit>(Channel.CONFLATED)
            reader.setOnImageAvailableListener({ changes.trySend(Unit) }, Handler(Looper.getMainLooper()))
            // the emulators of Android 12 leave some of a hardware canvas out, without any web view
            val isTorn = isEmulator && Build.VERSION.SDK_INT in 31..32
            reader.surface.run { if (isTorn) lockCanvas(null) else lockHardwareCanvas() }.let { canvas ->
                draw(canvas, width, 200)
                reader.surface.unlockCanvasAndPost(canvas)
            }
            within("the picture") { changes.receive() }
            val jpeg =
                reader.acquireLatestImage().use { image ->
                    val row = image.planes[0].run { rowStride / pixelStride }
                    println("Rows of $row for a width of $width")
                    toJpeg(image)
                }
            tests.sends(page, "${width}x200 ${VideoPage.CORNERS}") { jpeg.also { delay(50) } }
            reader.close()
        }
    }

    /** The whole example of docs/sharing-the-screen.md, with the emulator's own screen */
    @Test
    fun sharesTheScreen() {
        assumeEmulator()
        val context = instrumentation.targetContext
        allowTheScreen()
        val screen = screens.activity()
        val shown =
            object : View(screen) {
                override fun onDraw(canvas: Canvas) = draw(canvas, width, height)
            }
        inWebPage { page ->
            screens.onMain { screen.root.addView(shown, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
            val projection = projection(screen)
            val metrics = context.resources.displayMetrics
            // even, and about what an emulator shows
            val (width, height) = metrics.widthPixels / 2 * 2 to metrics.heightPixels / 2 * 2
            screens.tellingWhatCovers("sharesTheScreen") {
                tests.shares(
                    page,
                    "${width}x$height ${VideoPage.CORNERS}",
                    start = { peer -> screens.onMain { shareScreen(peer, projection, width, height, metrics.densityDpi) } },
                    // as the user does from the status bar
                    end = { projection.stop() },
                )
            }
        }
        context.stopService(Intent(context, ShareService::class.java))
    }

    /** Draws the corners of [VideoPage] */
    private fun draw(canvas: Canvas, width: Int, height: Int) =
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE).forEachIndexed { i, color ->
            val (x, y) = i % 2 * width / 2f to i / 2 * height / 2f
            canvas.drawRect(x, y, x + width / 2f, y + height / 2f, Paint().apply { this.color = color })
        }

    @Test
    fun leavesNoPictureBehind() = inWebPage { tests.leavesNoPictureBehind(it) }

    @Test
    fun leavesNoPictureBehindOnABadNetwork() = inWebPage { tests.leavesNoPictureBehindOnABadNetwork(it, ::UdpNetwork) }

    @Test
    fun leavesNobodyBehind() {
        assumeEmulator()
        assumeCamera()
        allow(Manifest.permission.CAMERA)
        val screen = screens.activity()
        inWebPage { tests.leavesNobodyBehind(it, leave = { screens.leave() }, comeBack = { screens.comeBack(screen) }) }
    }

    @Test
    fun givesWayToTheCameraAndTakesItBack() {
        assumeEmulator()
        assumeCamera()
        allow(Manifest.permission.CAMERA)
        screens.activity()
        inWebPage { tests.givesWayToTheCameraAndTakesItBack(it) }
    }
}
