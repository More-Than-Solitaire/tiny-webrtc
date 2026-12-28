package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.CANNOT_ENCRYPT
import org.morethansolitaire.tinywebrtc.PageScripts
import org.morethansolitaire.tinywebrtc.newScriptPage
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_sync
import platform.darwin.dispatch_time

/** An engine with iOS's WKWebView, which tells [events] what happens on [thread]. It has no cameras and no pictures of the app's own yet: those are in `TinyWebRtc`. */
@EngineApi
public fun RtcEngine(events: RtcEngine.Events, thread: EngineThread = mainThread()): RtcEngine = RtcEngine(
    { newScriptPage() },
    thread,
    events,
    "The engine has no cameras and no pictures of the app's own on iOS yet, so use TinyWebRtc for them",
    CANNOT_ENCRYPT,
    PageScripts.SHADES,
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
