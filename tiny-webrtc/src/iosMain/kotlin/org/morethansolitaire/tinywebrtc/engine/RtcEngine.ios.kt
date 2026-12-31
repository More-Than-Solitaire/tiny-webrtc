package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.CANNOT_ENCRYPT
import org.morethansolitaire.tinywebrtc.PageScripts
import org.morethansolitaire.tinywebrtc.isIosAtLeast
import org.morethansolitaire.tinywebrtc.newScriptPage
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_sync
import platform.darwin.dispatch_time

/** An engine with iOS's WKWebView, which tells [events] what happens on [thread] */
@EngineApi
public fun RtcEngine(events: RtcEngine.Events, thread: EngineThread = mainThread()): RtcEngine = newEngine(events, thread, CANNOT_ENCRYPT)

/** The same, which refuses to encrypt because of [cannotEncrypt], or does if that's null, as in the tests, whose pages run [besides] too */
internal fun newEngine(events: RtcEngine.Events, thread: EngineThread, cannotEncrypt: String?, besides: String = ""): RtcEngine = RtcEngine(
    { newScriptPage() },
    thread,
    events,
    cannotEncrypt,
    "${PageScripts.SHADES}\n${PageScripts.SHARP}\n${PageScripts.TALLER}" +
        if (cannotEncrypt == null) "\n${PageScripts.PULSE}\n$besides" else "",
    // WebKit before that mixes the sizes of a picture up on their way through a script (bug 257803); no simulator in CI is that old
    "const mixesSizes = ${!isIosAtLeast(17, 2)};\n${PageScripts.RULE}",
)

@EngineApi
public actual fun mainThread(): EngineThread = MainThread

/** See [mainThread] */
private object MainThread : EngineThread {
    /** What waits for its time, each with a number of its own; only used on the main thread */
    private val delayed = mutableMapOf<Runnable, Int>()

    /** How often something had to wait; only used on the main thread */
    private var made = 0

    override fun post(block: Runnable): Boolean {
        dispatch_async(dispatch_get_main_queue()) { block.run() }
        return true
    }

    override fun call(block: Runnable) = if (NSThread.isMainThread) {
        block.run()
    } else {
        dispatch_sync(dispatch_get_main_queue()) {
            block.run()
        }
    }

    override fun postDelayed(block: Runnable, delayMs: Long) = call {
        val turn = ++made
        delayed[block] = turn
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, delayMs * 1_000_000), dispatch_get_main_queue()) {
            if (delayed[block] == turn) {
                delayed.remove(block)
                block.run()
            }
        }
    }

    override fun cancel(block: Runnable) = call { delayed.remove(block) }

    override fun end() = Unit
}
