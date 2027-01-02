package org.morethansolitaire.tinywebrtc.engine

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.PageScripts
import org.morethansolitaire.tinywebrtc.isIosAtLeast
import org.morethansolitaire.tinywebrtc.newScriptPage
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_sync
import platform.darwin.dispatch_time

/** An engine with iOS's WKWebView, which tells [events] what happens on [thread]. On an iOS that can't encrypt (see [engineCannotEncryptOn]), its `connect(encrypts = true)` refuses; on others it encrypts. */
@EngineApi
public fun RtcEngine(events: RtcEngine.Events, thread: EngineThread = mainThread()): RtcEngine {
    val cannotEncrypt = iosVersion().let { (major, minor) -> engineCannotEncryptOn(major, minor) }
    return RtcEngine(
        { newScriptPage() },
        thread,
        events,
        cannotEncrypt,
        "${PageScripts.SHADES}\n${PageScripts.SHARP}\n${PageScripts.TALLER}" +
            if (cannotEncrypt == null) "\n${PageScripts.PULSE}" else "",
        // WebKit before that mixes the sizes of a picture up on their way through a script (bug 257803); no simulator in CI is that old
        "const mixesSizes = ${!isIosAtLeast(17, 2)};\n${PageScripts.RULE}",
    )
}

/** The oldest iOS an engine encrypts audio and video on, its major to its minor version. What holds them back goes by what that iOS's web view does, and the rule was written for iOS 26's WebKit, so nothing older may. Tried in the 26.0, 26.1, 26.2, 26.4 and 26.5 simulators, never on a real iPhone. */
private val OLDEST_TO_ENCRYPT = 26L to 0L

/** This device's iOS version, its major to its minor */
@OptIn(ExperimentalForeignApi::class)
private fun iosVersion(): Pair<Long, Long> = NSProcessInfo.processInfo.operatingSystemVersion.useContents { majorVersion to minorVersion }

/** Why an engine can't encrypt on an iOS of [major].[minor], naming the floor [OLDEST_TO_ENCRYPT] and the version, or null if it can. The version is passed so a test can try any. */
internal fun engineCannotEncryptOn(major: Long, minor: Long): String? {
    val (floorMajor, floorMinor) = OLDEST_TO_ENCRYPT
    return if (major < floorMajor || (major == floorMajor && minor < floorMinor)) {
        "Encrypting audio and video takes iOS $floorMajor.$floorMinor or later, but this is iOS $major.$minor"
    } else {
        null
    }
}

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
