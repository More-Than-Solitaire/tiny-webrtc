package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.Device
import org.morethansolitaire.tinywebrtc.PageScripts
import org.morethansolitaire.tinywebrtc.PageSetup
import org.morethansolitaire.tinywebrtc.PeerPage
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.ScriptPageListener
import kotlin.jvm.JvmStatic

/**
 * The engine's page, which nobody sees: it has all connections of a factory, and the tracks that any of them can send. It loads in [page] at once. Any
 * thread may call this, and [shared] and the connections hear on [thread] what happens.
 */
internal class FactoryPage(
    /** Where it loads; on the platforms whose pages can open others, it's a `VideoWindow.Opener` */
    val page: ScriptPage,
    private val thread: EngineThread,
    private val shared: Shared,
) : ScriptPageListener {
    /** What hears of a connection in the page */
    interface Connection {
        /** The page posted [value] of the kind [type], about the channel, step or question [key], or 0 if it's about none */
        fun onPosted(type: String, key: Int, value: String)

        /** The page is gone because of [reason], and with it the connection; nothing comes from it any more */
        fun onGone(reason: String)
    }

    /** What hears of what no single connection has: the microphone, cameras, views and codecs */
    interface Shared {
        /** [page] posted [value] of the kind [type], about the track, source or view [key], or 0 if it's about none */
        fun onPosted(page: FactoryPage, type: String, key: Int, value: String)

        /** The view [key] has a picture; called on the page's thread, before [onPosted] is with the same, as the engine's may be waiting for that picture */
        fun onShown(key: Int)

        /** [page] is gone because of [reason], which the connections hear after this */
        fun onGone(page: FactoryPage, reason: String)

        /** [page] ended, as [endAfterLast] asked for */
        fun onEnded(page: FactoryPage)
    }

    /** Guards everything below */
    private val lock = Lock()

    /** What waits for the page to be there, or null once it is */
    private var waiting: ArrayList<Runnable>? = ArrayList()

    /** The connections in the page, by their numbers */
    private val connections = LinkedHashMap<Int, Connection>()

    /** How many connections there were */
    private var made = 0

    /** Whether the page goes once its last connection does */
    private var isEnding = false

    /** Whether the page is gone */
    private var isGone = false

    init {
        // the microphone and the camera are only opened once the app wants them, and only if it may
        page.load(HTML, PageSetup(plays = true, microphone = true, camera = true, opens = true), this)
    }

    /** Whether the page is still there */
    val isAlive: Boolean get() = lock.hold { !isGone }

    /** Why the app can't let the page have [device], or null if it can */
    fun refusal(device: Device): String? = page.refusal(device)

    /** Runs [block] once the page is there, after those before it, or never if it's gone. It mustn't wait for anything. */
    fun whenThere(block: Runnable) {
        lock.hold {
            if (isGone) return
            waiting?.add(block) ?: block.run()
        }
    }

    /** Runs [script] in the page, after those before it, once it's there */
    fun run(script: String) = whenThere { page.run(script) }

    /** Adds the connection that [make] makes, given the number the page knows it by, and returns it, or null if the page is gone. [make] mustn't use this. */
    fun <C : Connection> add(make: (Int) -> C): C? = lock.hold {
        if (isGone) return null
        make(++made).also { connections[made] = it }
    }

    /** Lets go of the connection [number], which has ended in the page */
    fun remove(number: Int) {
        run("forget($number)")
        val isLast =
            lock.hold {
                connections.remove(number)
                isEnding && connections.isEmpty()
            }
        if (isLast) end()
    }

    /** Ends the page and the thread once the last connection is gone */
    fun endAfterLast() {
        val isLast =
            lock.hold {
                isEnding = true
                connections.isEmpty()
            }
        if (isLast) end()
    }

    /** Ends the page and the thread */
    private fun end() {
        page.close(0)
        // after all that the page said, in case it couldn't say that the microphone is closed
        thread.post { shared.onEnded(this) }
        thread.end()
    }

    override fun onPosted(text: String) {
        if (text == READY) {
            lock.hold {
                waiting?.forEach { it.run() }
                waiting = null
            }
            return
        }
        if (text.startsWith(SHOWN)) shared.onShown(Reader(text.substring(SHOWN.length)).number())
        thread.post { hand(text) }
    }

    /** Hands [text] to whom it's for: its first line has the number of the connection, or 0 for what's shared, what happened, and what it's about */
    private fun hand(text: String) {
        val it = Reader(text)
        val number = it.number()
        val type = it.word()
        val key = it.number()
        if (number == 0) return shared.onPosted(this, type, key, it.rest())
        val connection = lock.hold { connections[number] }
        connection?.onPosted(type, key, it.rest())
    }

    override fun onGone(reason: String) {
        thread.post {
            val all =
                lock.hold {
                    isGone = true
                    ArrayList(connections.values)
                }
            shared.onGone(this, reason)
            all.forEach { it.onGone(reason) }
        }
    }

    companion object {
        /** What the page posts once it runs scripts */
        private const val READY = "ready"

        /** What the page posts once a view has a picture, before the view's number */
        private const val SHOWN = "0 shown "

        /** What its scripts post with: Android gives a page an object for that, and iOS a handler */
        private const val BRIDGE =
            "const bridge = window.${PeerPage.BRIDGE_NAME} || " +
                "{ post: (text) => webkit.messageHandlers.${PeerPage.BRIDGE_NAME}.postMessage(text) };"

        /**
         * The page: it can load nothing but the app's own pictures, which are part of the script that has them, and the only scripts are this library's
         * own, one of which is made in the page (taps.js)
         */
        private const val HTML =
            "<!doctype html>\n<meta http-equiv=\"Content-Security-Policy\" " +
                "content=\"default-src 'none'; script-src 'unsafe-inline' blob:; img-src data:; media-src blob:\">\n" +
                "<script>\n$BRIDGE\n${PageScripts.FACTORY}\n${PageScripts.PLAYING}\n${PageScripts.TRACKS}\n" +
                "${PageScripts.CAMERAS}\nfunction make(number) {\n" +
                "${PageScripts.CHANNELS}\n${PageScripts.CLOCKS}\n${PageScripts.SENDERS}\n${PageScripts.LINES}\n${PageScripts.CONNECTION}\n}\nbridge.post('$READY');\n</script>"

        /** [text] as a part of a script that can't be anything but a text */
        @JvmStatic
        fun quote(text: String): String = PeerPage.quote(text)

        /** [texts] as a list in a script */
        fun quote(texts: List<String>): String {
            val it = StringBuilder("[")
            for (text in texts) it.append(quote(text)).append(", ")
            return it.append("]").toString()
        }
    }
}
