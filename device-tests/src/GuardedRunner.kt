package org.morethansolitaire.tinywebrtc.devices

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner

/** Whether this is an emulator, whose camera and microphone are made up */
val isEmulator: Boolean = Build.HARDWARE in setOf("ranchu", "goldfish")

/**
 * Runs the tests of every app here, but on a real device none of an app that could ever use its camera or microphone, which are somebody's: no test may open them, not even for a moment. It isn't enough if
 * tests skip themselves there, or if the app has no permission yet, as Gradle, adb and the tests themselves can give it one. An app that doesn't declare it can't get it: `-PforPhone` builds those.
 */
class GuardedRunner : AndroidJUnitRunner() {
    override fun onStart() {
        if (!isEmulator) {
            val able = (setOf(context.packageName, targetContext.packageName) + COMPARED).filter(::declaresDevices)
            check(able.isEmpty()) {
                "No test runs: ${able.joinToString()} could get the camera or the microphone of this real device, which are somebody's. " +
                    "Build the test apps with -PforPhone, and install them with adb, not with Gradle. CONTRIBUTING.md says how."
            }
        }
        super.onStart()
    }

    /** Whether [app] is installed and says in its manifest that it uses the camera or the microphone */
    private fun declaresDevices(app: String): Boolean {
        val about =
            try {
                targetContext.packageManager.getPackageInfo(app, PackageManager.GET_PERMISSIONS)
            } catch (_: PackageManager.NameNotFoundException) {
                return false
            }
        return about.requestedPermissions.orEmpty().any { it == Manifest.permission.CAMERA || it == Manifest.permission.RECORD_AUDIO }
    }

    private companion object {
        /** The two apps of compare/, of which the tests of one call the other */
        val COMPARED = setOf("org.webrtc.compare.compat", "org.webrtc.compare.google")
    }
}

/** Gives the app [permission] for its camera or microphone. Only for an emulator's: on a real device, this fails. */
fun allow(permission: String) {
    check(isEmulator) { "No test may get $permission on a real device" }
    // Android before 9 can't do that for the app itself, which has it from the installation
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    InstrumentationRegistry.getInstrumentation().run { uiAutomation.grantRuntimePermission(targetContext.packageName, permission) }
}
