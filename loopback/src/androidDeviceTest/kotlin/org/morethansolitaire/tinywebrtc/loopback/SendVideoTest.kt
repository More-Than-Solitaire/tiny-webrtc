package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.devices.allow

/** [SendVideoTests] in the device's WebView. Only for emulators, as a phone's is in someone's room. */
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
        assumeEmulator()
        assumeCamera()
        allow(Manifest.permission.CAMERA)
    }

    @Test
    fun opensTheCamera() = runBlocking {
        screens.activity()
        tests.opensTheCamera()
    }

    @Test
    fun sendsTheCamera() = runBlocking {
        screens.activity()
        tests.sendsTheCamera()
    }

    @Test
    fun isSeenInALineOfItsOwn() {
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
        screens.activity()
        tests.stopsACameraNobodyTakes()
    }

    @Test
    fun goesOnWhileTheScreenIsMadeAgain() = runBlocking {
        val screen = screens.activity()
        tests.goesOnWhile { screens.onMain { screen.recreate() } }
    }

    @Test
    fun pausesTheCameraWhileTheAppIsNotOnScreen() = runBlocking {
        val screen = screens.activity()
        tests.pausesTheCamera(leave = { screens.leave() }, comeBack = { screens.comeBack(screen) })
    }
}
