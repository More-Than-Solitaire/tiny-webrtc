@file:JvmName("Engines")

package org.morethansolitaire.tinywebrtc.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.newScriptPage
import java.util.concurrent.CountDownLatch

/** An engine with the device's WebView, which tells [events] what happens on [thread]; any [context] does, since only its application is kept */
@EngineApi
public fun RtcEngine(context: Context, events: RtcEngine.Events, thread: EngineThread = mainThread()): RtcEngine {
    val app = context.applicationContext
    return RtcEngine({ newScriptPage(app) }, thread, events)
}

@EngineApi
public actual fun mainThread(): EngineThread = MainThread

/** See [mainThread] */
private object MainThread : EngineThread {
    /** Puts something on it */
    private val handler = Handler(Looper.getMainLooper())

    override fun post(block: Runnable): Boolean = handler.post(block)

    override fun call(block: Runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) return block.run()
        val done = CountDownLatch(1)
        post {
            block.run()
            done.countDown()
        }
        done.await()
    }

    override fun postDelayed(block: Runnable, delayMs: Long) {
        handler.postDelayed(block, delayMs)
    }

    override fun cancel(block: Runnable) = handler.removeCallbacks(block)

    override fun end() = Unit
}
