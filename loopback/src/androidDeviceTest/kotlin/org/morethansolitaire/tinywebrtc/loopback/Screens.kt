package org.morethansolitaire.tinywebrtc.loopback

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.junit.rules.ExternalResource
import org.morethansolitaire.tinywebrtc.devices.pictureOfTheScreen
import java.io.File

/** The screens of a test, which close after it, and what's to be seen on them; it takes Android 8 to see that */
class Screens : ExternalResource() {
    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The app the screens are in */
    private val context = instrumentation.targetContext

    /** The screens there are */
    private val activities = mutableListOf<Activity>()

    override fun after() = activities.forEach { it.finish() }

    /** A new screen, which closes after the test */
    fun activity(): VideoActivity = open(VideoActivity::class.java)

    /** A new screen for Compose, which closes after the test */
    fun composeActivity(): ComposeActivity = open(ComposeActivity::class.java)

    /** A new screen of this [type], which closes after the test */
    private fun <T : Activity> open(type: Class<T>): T {
        val intent = Intent(context, type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        return type.cast(instrumentation.startActivitySync(intent))!!.also { activities += it }
    }

    /** Leaves the app, as the home button does */
    fun leave() {
        shell("input keyevent HOME")
    }

    /** What [command] prints in the device's shell */
    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
            it.readBytes().decodeToString()
        }

    /**
     * Does [block], and if that fails, says which window had the focus, as another app's dialog can cover a test's screen, and keeps a picture of the screen
     * with the reports. Only for emulators, whose screen is nobody's.
     */
    suspend fun <T> tellingWhatCovers(name: String, block: suspend () -> T): T = try {
        block()
    } catch (ex: Exception) {
        val focus = shell("dumpsys window").lines().filter { "mCurrentFocus" in it }.joinToString { it.trim() }
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { folder ->
            val file = File(folder, "$name.png")
            pictureOfTheScreen()?.let { screen ->
                file.outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        throw IllegalStateException("${ex.message}; on the screen: $focus", ex)
    }

    /** Comes back to [screen], as a tap on the app's icon does */
    suspend fun comeBack(screen: Activity) = onMain {
        screen.startActivity(Intent(screen, screen.javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    /** What [block] returns on the main thread */
    suspend fun <T> onMain(block: () -> T): T {
        val done = CompletableDeferred<T>()
        Handler(context.mainLooper).post { done.complete(block()) }
        return done.await()
    }

    /** Fails unless the screen gets to show a picture with these [corners], of which only the last may be white, or if it shows white before, but for a frame in Chrome 90 to 94 */
    suspend fun assertNeverWhite(activity: Activity, corners: String) {
        val seen = mutableListOf<String>()
        while (seen.lastOrNull() != corners && seen.size < 1000) seen += seen(activity, BOX)
        println("The view showed ${seen.groupingBy { it }.eachCount()}")
        // Chrome 91 can still paint one before the page's color counts: in 2 of 50 views, and for much longer in 20 of 50 without that color
        val most = if (webViewVersion() in 90..94) 1 else 0
        check(seen.last() == corners && seen.count { 'w' in it.take(3) } <= most) { "The screen showed $seen" }
    }

    /** Fails unless the screen gets to show a picture with these [corners] in [box] */
    suspend fun assertShows(activity: Activity, corners: String, box: FrameLayout.LayoutParams = BOX) {
        var seen = ""
        repeat(100) {
            seen = seen(activity, box)
            if (seen == corners) return
            delay(100)
        }
        throw AssertionError("The screen shows $seen instead of $corners")
    }

    /** The colors on the screen at the corners of [box], as in [VideoPage.CORNERS] */
    suspend fun seen(activity: Activity, box: FrameLayout.LayoutParams): String {
        val at = IntArray(2)
        val bitmap = Bitmap.createBitmap(box.width, box.height, Bitmap.Config.ARGB_8888)
        val thread = HandlerThread("copy").apply { start() }
        val copied = CompletableDeferred<Int>()
        onMain { activity.findViewById<View>(android.R.id.content).getLocationInWindow(at) }
        val from = Rect(at[0] + box.leftMargin, at[1] + box.topMargin, 0, 0)
        from.right = from.left + box.width
        from.bottom = from.top + box.height
        try {
            PixelCopy.request(activity.window, from, bitmap, { copied.complete(it) }, Handler(thread.looper))
        } catch (ex: IllegalArgumentException) {
            // right after the app is back, its window has no picture yet
            copied.complete(PixelCopy.ERROR_SOURCE_NO_DATA)
        }
        val result = copied.await()
        thread.quit()
        if (result != PixelCopy.SUCCESS) return "nothing ($result)"
        return listOf(.2 to .25, .8 to .25, .2 to .75, .8 to .75).joinToString("") { (x, y) ->
            val color = bitmap.getPixel((box.width * x).toInt(), (box.height * y).toInt())
            val (r, g, b) = listOf(Color.red(color), Color.green(color), Color.blue(color)).map { it > 150 }
            when {
                r && g && b -> "w"
                r && !g && !b -> "r"
                g && !r && !b -> "g"
                b && !r && !g -> "b"
                else -> "?"
            }
        }
    }

    companion object {
        /** Where a video goes, in pixels: below a phone's status bar, and with room for another below it on an emulator's small screen */
        val BOX = FrameLayout.LayoutParams(160, 120).apply { topMargin = 200 }

        /** What a green view shows beside its picture, as in [VideoPage.CORNERS]: its background, but Chrome 90 to 94 have black there */
        val ROOM get() = if (webViewVersion() in 90..94) "????" else "gggg"
    }
}
