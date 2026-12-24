package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [SendAudioTests] in the device's WebView. A phone's microphone is only opened, as there can be people around it. */
class SendAudioTest {
    /** The tests, with the library under test */
    private val tests =
        SendAudioTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), canBeSilent = webViewVersion() < 80)

    @Before
    fun allowTheMicrophone() = with(InstrumentationRegistry.getInstrumentation()) {
        // Android before 9 has it from the installation
        if (Build.VERSION.SDK_INT >= 28) uiAutomation.grantRuntimePermission(targetContext.packageName, Manifest.permission.RECORD_AUDIO)
    }

    @Test
    fun opensTheMicrophone() = runBlocking { tests.opensTheMicrophone() }

    @Test
    fun isRefusedIfNobodyListens() {
        assumeWebView(72, "takes audio nobody asked for, so the other side can't tell")
        runBlocking { tests.isRefusedIfNobodyListens() }
    }

    @Test
    fun stopsIfNobodyListens() {
        assumeEmulator()
        assumeWebView(72, "takes audio nobody asked for, so the other side can't tell")
        runBlocking { tests.stopsIfNobodyListens() }
    }

    @Test
    fun sendsTheMicrophone() {
        assumeEmulator()
        inWebPage { tests.sendsTheMicrophone(it) }
    }

    @Test
    fun isHeardInALineOfItsOwn() {
        assumeEmulator()
        inWebPage { tests.isHeardInALineOfItsOwn(it) }
    }

    @Test
    fun keepsTheAddressWithOnlyTurnServers() {
        assumeEmulator()
        inWebPage { tests.keepsTheAddressWithOnlyTurnServers(it) }
    }

    /** Skips the test on a real device */
    private fun assumeEmulator() = assumeTrue("It's a real device", Build.HARDWARE in setOf("ranchu", "goldfish"))
}
