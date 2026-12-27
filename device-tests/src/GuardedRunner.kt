package org.morethansolitaire.tinywebrtc.devices

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner

/** Whether this is an emulator, whose camera and microphone are made up */
val isEmulator: Boolean = Build.HARDWARE in setOf("ranchu", "goldfish")

/**
 * Runs the tests of every app here, but on a real device none of an app that could ever use its camera or microphone or share its screen, which are somebody's: no test may do that, not even for a moment. It
 * isn't enough if tests skip themselves there, or if the app has no permission yet, as Gradle, adb and the tests themselves can give it one. An app that doesn't declare it can't get it: `-PforPhone` builds those.
 */
class GuardedRunner : AndroidJUnitRunner() {
    override fun onStart() {
        if (!isEmulator) {
            val able = (setOf(context.packageName, targetContext.packageName) + COMPARED).filter(::declaresDevices)
            check(able.isEmpty()) {
                "No test runs: ${able.joinToString()} could get the camera, the microphone or the screen of this real device, " +
                    "which are somebody's. Build the test apps with -PforPhone, and install them with adb, not with Gradle. CONTRIBUTING.md says how."
            }
        }
        super.onStart()
    }

    /** Whether [app] is installed and says in its manifest that it uses the camera or the microphone, or shares the screen */
    private fun declaresDevices(app: String): Boolean {
        val about =
            try {
                targetContext.packageManager.getPackageInfo(app, PackageManager.GET_PERMISSIONS)
            } catch (_: PackageManager.NameNotFoundException) {
                return false
            }
        return about.requestedPermissions.orEmpty().any(DEVICES::contains)
    }

    private companion object {
        /** The two apps of compare/, of which the tests of one call the other */
        val COMPARED = setOf("org.webrtc.compare.compat", "org.webrtc.compare.google")

        /** What an app has to declare for the camera, the microphone, and from Android 14 on the screen */
        val DEVICES =
            setOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION")
    }
}

/** Gives the app [permission] for its camera or microphone. Only for an emulator's: on a real device, this fails. */
fun allow(permission: String) {
    check(isEmulator) { "No test may get $permission on a real device" }
    // Android before 9 can't do that for the app itself, which has it from the installation
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    InstrumentationRegistry.getInstrumentation().run { uiAutomation.grantRuntimePermission(targetContext.packageName, permission) }
}

/** Lets the app share the screen without Android asking anybody. Only for an emulator's: on a real device, this fails. */
fun allowTheScreen() {
    check(isEmulator) { "No test may share the screen of a real device" }
    InstrumentationRegistry.getInstrumentation().run {
        val said = uiAutomation.executeShellCommand("appops set ${targetContext.packageName} PROJECT_MEDIA allow")
        ParcelFileDescriptor.AutoCloseInputStream(said).use { it.readBytes() }
    }
}

/** A picture of the whole screen, or null if Android has none. Only for an emulator's: on a real device, this fails, and PixelCopy has the test's own window. */
fun pictureOfTheScreen(): Bitmap? {
    check(isEmulator) { "No test may take a picture of a real device's screen" }
    return InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
}
