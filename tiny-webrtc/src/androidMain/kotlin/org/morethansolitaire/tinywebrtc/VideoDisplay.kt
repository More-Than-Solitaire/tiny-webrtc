package org.morethansolitaire.tinywebrtc

import android.app.Presentation
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager.LayoutParams
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * Draws a video on a [surface] of [width] by [height] pixels, with a black rest if it has another shape. [script] has the page of [opener] show the video in one it opens, whose web view
 * is on a display that nobody sees. The surface gets nothing before the video's first picture. If it's that of a [reader], this has its listener, and calls [onPicture] when there's a
 * new picture of the video in it. If Android doesn't let it, [onRefused] is told why, and nothing comes. If it [isTold] with [hasPicture] once the page shows the video's first picture,
 * nothing of a single color comes before that. Otherwise that counts as the video after a second. Only for the main thread.
 */
internal class VideoDisplay
@JvmOverloads
constructor(
    private val opener: VideoWindow.Opener,
    private val script: String,
    private val surface: Surface,
    private val width: Int,
    private val height: Int,
    private val reader: ImageReader? = null,
    private val onPicture: () -> Unit = {},
    private val onRefused: (String) -> Unit = { logWarning(it) },
    private val isTold: Boolean = false,
) {
    /** The main thread */
    private val main = Handler(Looper.getMainLooper())

    /** The display while there's one */
    private var display: VirtualDisplay? = null

    /** The window on it */
    private var window: Presentation? = null

    /** What the window has in it: the mark first, until [begin] */
    private var host: FrameLayout? = null

    /** The page in that, once it's there */
    private var page: VideoWindow? = null

    /** What to look at the pictures with until there's one of the video, or null from then on */
    private var first: ImageReader? = null

    /** Whether [hasPicture] was called */
    private var isShown = false

    /** How many pictures of one single color there were since then */
    private var plain = 0

    /** How often Android refused the window */
    private var failures = 0

    /** Whether [close] was called */
    private var isClosed = false

    init {
        open()
    }

    /** Opens the display, and the page once that draws */
    private fun open() {
        val first = reader ?: ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        this.first = first
        // Before the display is there, and the same one for as long as that is: Android only tells of a picture if the one before was taken, so after one that's missed, none would come any more.
        first.setOnImageAvailableListener({ if (this.first == null) onPicture() else look(first) }, main)
        first.acquireLatestImage()?.close()
        val manager = opener.context.getSystemService(DisplayManager::class.java)
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        val display = manager.createVirtualDisplay("tiny-webrtc", width, height, DENSITY, first.surface, flags).also { display = it }
        val window = Presentation(opener.context, display.display).also { window = it }
        window.window!!.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.window!!.addFlags(
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_HARDWARE_ACCELERATED or
                LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        // Android can take it away, as before Android 11 if the display changes
        window.setOnDismissListener {
            end()
            open()
        }
        val host =
            object : FrameLayout(window.context) {
                // a web view that plays a video asks for the screen to stay on, which would be the device's
                override fun recomputeViewAttributes(child: View) = Unit

                // the page is gone, and nobody wants to see the black that would be left
                override fun onViewRemoved(child: View) {
                    if (child is WebView) end()
                }
            }
        this.host = host
        host.addView(
            View(host.context).apply {
                setBackgroundColor(Color.BLACK or MARK)
            },
            FrameLayout.LayoutParams(MARK_SIZE, MARK_SIZE, Gravity.CENTER),
        )
        window.setContentView(host)
        try {
            window.show()
        } catch (ex: RuntimeException) {
            // Android 10 now and then does that, with a SecurityException about a wake lock, and not any more a moment later
            end()
            if (failures++ == MOST_FAILURES) return onRefused("There are no pictures, as Android refuses the display: $ex")
            main.postDelayed({ if (!isClosed) open() }, AGAIN_MS)
            return
        }
        // a phone may show other colors, such as inverted ones, and then the mark isn't found
        main.postDelayed({ if (this.window === window) openPage() }, WAIT_MS)
    }

    /** Has the page show the video, unless it does already */
    private fun openPage() {
        val host = host ?: return
        if (page == null) page = VideoWindow(host, host.context).also { opener.open(it, script) }
    }

    /** The page says that the video has its first picture, so one of a single color can be it, but not at once, as it may not be drawn yet */
    fun hasPicture() {
        if (isShown) return
        isShown = true
        // the one that's there may be all that comes, as of a video that stands still
        first?.let { main.postDelayed({ begin(it) }, WAIT_MS) }
    }

    /** Looks at the newest picture in [first]: has the page opened once the mark is there, and begins once the video covers it */
    private fun look(first: ImageReader) {
        val colors = first.acquireLatestImage()?.use(::colors) ?: return
        when {
            colors.last() == MARK -> openPage()

            page == null -> Unit

            // The web view draws one of a single color before the video's first picture, mostly in black, but it may be the video too.
            // Android 12's can still be white after the page told of a picture, so white only counts after a while.
            colors.any { it != colors[0] } || (isShown && colors[0] != WHITE && ++plain > 1) -> begin(first)

            isShown || !isTold -> main.postDelayed({ begin(first) }, WAIT_MS)
        }
    }

    /** Has the pictures go where they belong from now on, unless they do already or [first] is of a display that's gone */
    private fun begin(first: ImageReader) {
        if (this.first !== first || page == null) return
        this.first = null
        if (first !== reader) {
            display?.surface = surface
            first.close()
        }
        // has it drawn again, as the picture that was looked at is gone
        host?.removeViewAt(0)
    }

    /** Colors from all over [image], and the last from the middle, where the mark is */
    private fun colors(image: Image): List<Int> {
        val plane = image.planes[0]

        // how opaque it is, blue, green and red, from the highest byte on
        fun at(x: Int, y: Int) = plane.buffer.getInt(y * plane.rowStride + x * plane.pixelStride) and 0xffffff
        return List(100) { at(image.width * (it % 10) / 10, image.height * (it / 10) / 10) } + at(image.width / 2, image.height / 2)
    }

    /** Ends it. Nothing is drawn any more then, and another one can have the surface at once, but what isn't one of these only some 20 ms later. */
    fun close() {
        isClosed = true
        end()
    }

    /** Ends what [open] made */
    private fun end() {
        val page = page
        val window = window
        val display = display
        val first = first
        // first, as closing the page comes back here
        this.page = null
        host = null
        this.window = null
        this.display = null
        this.first = null
        isShown = false
        plain = 0
        window?.setOnDismissListener(null)
        display?.release()
        page?.close()
        window?.dismiss()
        reader?.setOnImageAvailableListener(null, null)
        if (first !== reader) first?.close()
    }

    private companion object {
        /** How often to try again after Android refused the window */
        const val MOST_FAILURES = 20

        /** After how long, in ms */
        const val AGAIN_MS = 100L

        /** Dots per inch, with which a pixel is one for the page too */
        const val DENSITY = 160

        /** What's in the middle until the video covers it: a color that no video has all the time, with as much red as blue */
        const val MARK = 0xfe01fe

        /** What a web view can show before its page draws */
        const val WHITE = 0xffffff

        /** How wide and high that is, in pixels */
        const val MARK_SIZE = 4

        /** How long to wait for that, and for a picture that has more than one color, in ms */
        const val WAIT_MS = 1_000L
    }
}
