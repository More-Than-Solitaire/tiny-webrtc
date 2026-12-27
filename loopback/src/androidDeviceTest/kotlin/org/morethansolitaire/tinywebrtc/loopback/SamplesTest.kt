package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [SamplesTests] in the device's WebView, which plays nothing. The microphone is only used on emulators, where it's made up. */
class SamplesTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The tests, with the library under test */
    private val tests = SamplesTests(TinyWebRtc(instrumentation.targetContext))

    @Test
    fun givesWhatTheOtherSideSends() = runBlocking { tests.givesWhatTheOtherSideSends() }

    @Test
    fun givesThemInTime() = runBlocking { tests.givesThemInTime() }

    @Test
    fun waitsForASoundOutput() = inWebPage { tests.waitsForASoundOutput(it) }

    @Test
    fun endsWithTheConnection() = runBlocking { tests.endsWithTheConnection() }

    @Test
    fun givesOnlyWhatItCanDecrypt() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.givesOnlyWhatItCanDecrypt() }
    }

    @Test
    fun hasToBeAskedFor() = runBlocking { tests.hasToBeAskedFor() }

    @Test
    fun givesTheMicrophone() {
        assumeEmulator()
        // Android before 9 has it from the installation
        if (Build.VERSION.SDK_INT >= 28) {
            instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.RECORD_AUDIO)
        }
        runBlocking { tests.givesTheMicrophone() }
    }
}
