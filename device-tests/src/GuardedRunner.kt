package org.morethansolitaire.tinywebrtc.devices

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner

/** What a real device's camera and microphone would show and hear is somebody's, so no test may open them, not even for a moment */
private val DEVICES = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

/** Whether this is an emulator, whose camera and microphone are made up */
val isEmulator: Boolean = Build.HARDWARE in setOf("ranchu", "goldfish")

/**
 * Runs the tests of every app here, but none on a real device while one of the apps in the run may use its camera or microphone. A test that skips itself there isn't enough: one that forgets it would open
 * them. Gradle's connected tests give an app all its permissions when they install it, so they can't be used with a real device.
 */
class GuardedRunner : AndroidJUnitRunner() {
    override fun onStart() {
        refuse("No test runs")
        super.onStart()
    }

    // a test could have given it to itself
    override fun finish(resultCode: Int, results: Bundle?) {
        refuse("A test got them while they ran")
        super.finish(resultCode, results)
    }

    /** Ends the run with a failure that begins with [what], if this is a real device and there's something to refuse */
    private fun refuse(what: String) {
        if (isEmulator) return
        val granted =
            setOf(context.packageName, targetContext.packageName).flatMap { app ->
                DEVICES
                    .filter { targetContext.packageManager.checkPermission(it, app) == PackageManager.PERMISSION_GRANTED }
                    .map { "$app has $it" }
            }
        check(granted.isEmpty()) {
            "$what: ${granted.joinToString()}. This is a real device, whose camera and microphone are somebody's. Uninstall the app, " +
                "install it again with `adb install -t` and without -g, and start the tests with `adb shell am instrument`; never with " +
                "Gradle. CONTRIBUTING.md says how."
        }
    }
}

/** Gives the app [permission] for its camera or microphone. Only for an emulator's: on a real device, this fails. */
fun allow(permission: String) {
    check(isEmulator) { "No test may get $permission on a real device" }
    // Android before 9 can't do that for the app itself, which has it from the installation
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    InstrumentationRegistry.getInstrumentation().run { uiAutomation.grantRuntimePermission(targetContext.packageName, permission) }
}
