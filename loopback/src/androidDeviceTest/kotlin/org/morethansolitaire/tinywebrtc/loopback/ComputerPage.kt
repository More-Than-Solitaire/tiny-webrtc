package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.morethansolitaire.tinywebrtc.Device
import org.morethansolitaire.tinywebrtc.PageSetup
import org.morethansolitaire.tinywebrtc.PeerPage
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.ScriptPageListener
import java.io.IOException
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** The library's page in the Chrome of the computer an emulator is on, by way of `servers/pages.mjs` there */
internal class ComputerPage : ScriptPage {
    /** Does everything, one after another */
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "computer page").apply { isDaemon = true } }

    /** The way to the page, or null before it's loaded; only used on [worker] */
    private var socket: Socket? = null

    /** What ends the page, once [close] was called; only used on [worker] */
    private var ending: ScheduledFuture<*>? = null

    /** Whether the page is over, so nothing it still says counts */
    @Volatile private var isOver = false

    override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) = later {
        try {
            val to = Socket(COMPUTER, PORT).also { socket = it }
            write(JSONObject().put("html", html).put("address", setup.address).put("bridge", PeerPage.BRIDGE_NAME))
            Thread { read(to, listener) }.apply { isDaemon = true }.start()
        } catch (ex: IOException) {
            listener.onGone("The computer has no pages: $ex")
        }
    }

    /** Hands on what the page posts until it's over */
    private fun read(from: Socket, listener: ScriptPageListener) {
        try {
            from.getInputStream().bufferedReader().forEachLine { line ->
                val it = JSONObject(line)
                if (isOver) return@forEachLine
                if (it.has("posted")) listener.onPosted(it.getString("posted")) else listener.onGone(it.getString("gone"))
            }
        } catch (ex: IOException) {
            if (!isOver) listener.onGone("The computer's page is gone: $ex")
        }
    }

    override fun refusal(device: Device): String? = null

    override fun run(script: String) = later { write(JSONObject().put("run", script)) }

    override fun close(afterMs: Long) = later {
        ending?.cancel(false)
        ending =
            worker.schedule({
                isOver = true
                socket?.close()
                worker.shutdown()
            }, afterMs, TimeUnit.MILLISECONDS)
    }

    /** Sends the computer a line */
    private fun write(it: JSONObject) {
        try {
            socket?.getOutputStream()?.write("$it\n".encodeToByteArray())
        } catch (_: IOException) {
            // what reads from it says so
        }
    }

    /** Runs [block] after what came before, unless the page is over */
    private fun later(block: () -> Unit) {
        if (!worker.isShutdown) runCatching { worker.execute(block) }
    }
}

/** The way emulators have to their computer */
private const val COMPUTER = "10.0.2.2"

/** Where `servers/pages.mjs` waits */
private const val PORT = 8_101

/** Runs [block] with an empty page in the computer's Chrome, without anything of the library in it */
internal suspend fun <T> inComputerPage(block: suspend (WebPage) -> T): T = Socket(COMPUTER, PORT).use { socket ->
    val lines = socket.getInputStream().bufferedReader()
    val out = socket.getOutputStream()
    var number = 0
    // each script has to get its own answer
    val turns = Mutex()
    out.write("${JSONObject().put("html", "<!doctype html>").put("bridge", "unused")}\n".encodeToByteArray())
    val page =
        object : WebPage {
            override suspend fun run(script: String): String = turns.withLock { withContext(Dispatchers.IO) { ask(script) } }

            /** What [script] ends with; one at a time */
            private fun ask(script: String): String {
                out.write("${JSONObject().put("run", script).put("number", ++number)}\n".encodeToByteArray())
                val it = JSONObject(lines.readLine() ?: error("The computer's page is gone"))
                check(it.has("result")) { "The computer's page: $it" }
                return it.getString("result")
            }
        }
    block(page)
}
