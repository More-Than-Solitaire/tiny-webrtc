package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [SendVideoTests] in the device's WebView. A phone's camera is only opened, as it's in someone's room. */
class SendVideoTest {
    /** For each test, as a camera that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The app's screens */
    @get:Rule
    val screens = Screens()

    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The tests, with the library under test */
    private val tests = SendVideoTests(TinyWebRtc(instrumentation.targetContext))

    @Before
    fun allowTheCamera() {
        assumeCamera()
        // Android before 9 has it from the installation
        if (Build.VERSION.SDK_INT < 28) return
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
    }

    @Test
    fun opensTheCamera() = runBlocking {
        screens.activity()
        tests.opensTheCamera()
    }

    @Test
    fun sendsTheCamera() = runBlocking {
        assumeEmulator()
        screens.activity()
        tests.sendsTheCamera()
    }

    @Test
    fun isSeenInALineOfItsOwn() {
        assumeEmulator()
        screens.activity()
        inWebPage { tests.isSeenInALineOfItsOwn(it) }
    }

    @Test
    fun refusesACameraNobodyTakes() = runBlocking {
        screens.activity()
        tests.refusesACameraNobodyTakes()
    }

    @Test
    fun stopsACameraNobodyTakes() = runBlocking {
        assumeEmulator()
        screens.activity()
        tests.stopsACameraNobodyTakes()
    }

    @Test
    fun pausesTheCameraWhileTheAppIsNotOnScreen() = runBlocking {
        assumeEmulator()
        val screen = screens.activity()
        tests.pausesTheCamera(
            leave = { press("HOME") },
            comeBack = {
                // the same screen again, as a tap on the app's icon does
                val back = Intent(screen, VideoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                screens.onMain { screen.startActivity(back) }
            },
        )
    }

    /** Presses the device's [key] */
    private fun press(key: String) {
        val output = instrumentation.uiAutomation.executeShellCommand("input keyevent $key")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    /** Skips the test on a real device */
    private fun assumeEmulator() = assumeTrue("It's a real device", Build.HARDWARE in setOf("ranchu", "goldfish"))
}
