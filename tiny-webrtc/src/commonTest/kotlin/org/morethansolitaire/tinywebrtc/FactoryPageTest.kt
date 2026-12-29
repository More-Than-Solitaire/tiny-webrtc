package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.engine.EngineThread
import org.morethansolitaire.tinywebrtc.engine.FactoryPage
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests of the engine's page, with the test posting as the page's script does, and running what's for the app's thread */
class FactoryPageTest {
    /** Whatever happened, in order */
    private val events = mutableListOf<String>()

    /** What waits for the app's thread */
    private val waiting = mutableListOf<Runnable>()

    /** An app's thread that runs only when [run] is called */
    private val thread =
        object : EngineThread {
            override fun post(block: Runnable): Boolean = waiting.add(block)

            override fun call(block: Runnable) = block.run()

            override fun postDelayed(block: Runnable, delayMs: Long) = Unit

            override fun cancel(block: Runnable) = Unit

            override fun end() {
                waiting += Runnable { events += "thread ended" }
            }
        }

    /** A page whose script is the test */
    private inner class FakePage : ScriptPage {
        /** What [load] was given */
        lateinit var listener: ScriptPageListener

        /** What [load] was given */
        var html = ""

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            this.html = html
            this.listener = listener
        }

        override fun refusal(device: Device): String? = null

        override fun run(script: String) {
            events += "run $script"
        }

        override fun close(afterMs: Long) {
            events += "close $afterMs"
        }
    }

    /** What has the page under test */
    private val fake = FakePage()

    /** The page under test */
    private val page =
        FactoryPage(
            fake,
            thread,
            object : FactoryPage.Shared {
                override fun onPosted(page: FactoryPage, type: String, key: Int, value: String) {
                    events += "shared $type $key [$value]"
                }

                override fun onShown(key: Int) {
                    events += "shown $key at once"
                }

                override fun onGone(page: FactoryPage, reason: String) {
                    events += "shared gone: $reason, alive: ${page.isAlive}"
                }

                override fun onEnded(page: FactoryPage) {
                    events += "shared ended"
                }
            },
        )

    /** A connection that the events call [name] */
    private fun connection(name: String) = object : FactoryPage.Connection {
        override fun onPosted(type: String, key: Int, value: String) {
            events += "$name $type $key [$value]"
        }

        override fun onGone(reason: String) {
            events += "$name gone: $reason"
        }
    }

    /** Runs what waits for the app's thread, and returns what happened since the last time */
    private fun run(): List<String> {
        while (waiting.isNotEmpty()) waiting.removeAt(0).run()
        return events.toList().also { events.clear() }
    }

    @Test
    fun scriptsWaitForThePageInTheirOrder() {
        page.run("a")
        page.whenThere { events += "there" }
        page.run("b")
        assertEquals(emptyList(), run())
        fake.listener.onPosted("ready")
        page.run("c")
        assertEquals(listOf("run a", "there", "run b", "run c"), run())
    }

    @Test
    fun everybodyHearsWhatIsForThemOnTheAppsThread() {
        page.add { connection("one").also { _ -> events += "one is $it" } }
        page.add { connection("two").also { _ -> events += "two is $it" } }
        assertEquals(listOf("one is 1", "two is 2"), run())
        fake.listener.onPosted("2 text -1\nhello 1 2\n\nthere")
        fake.listener.onPosted("0 recording 0\ntrue")
        fake.listener.onPosted("1 shut 0\n")
        // one that's gone, or never was
        fake.listener.onPosted("7 text 1\nhello")
        assertEquals(emptyList(), events)
        assertEquals(listOf("two text -1 [hello 1 2\n\nthere]", "shared recording 0 [true]", "one shut 0 []"), run())
    }

    @Test
    fun aLostPageRunsNothingMoreAndTellsEverybody() {
        fake.listener.onPosted("ready")
        page.add { connection("one") }
        page.add { connection("two") }
        assertTrue(page.isAlive)
        fake.listener.onGone("The WebView crashed")
        assertEquals(
            listOf("shared gone: The WebView crashed, alive: false", "one gone: The WebView crashed", "two gone: The WebView crashed"),
            run(),
        )
        assertFalse(page.isAlive)
        page.run("a")
        assertNull(page.add { connection("three") })
        assertEquals(emptyList(), run())
    }

    @Test
    fun endsOnceTheLastConnectionIsGone() {
        fake.listener.onPosted("ready")
        page.add { connection("one") }
        page.endAfterLast()
        assertEquals(emptyList(), run())
        page.remove(1)
        assertEquals(listOf("run forget(1)", "close 0", "shared ended", "thread ended"), run())
    }

    @Test
    fun endsAtOnceWithoutAConnection() {
        page.endAfterLast()
        assertEquals(listOf("close 0", "shared ended", "thread ended"), run())
    }

    @Test
    fun loadsNothingButItsOwnScript() {
        assertContains(fake.html, "default-src 'none'; script-src 'unsafe-inline' blob:; img-src data:")
        assertContains(fake.html, "bridge.post('ready')")
        // Android's object, which iOS doesn't have, so the name alone would be an error there
        assertContains(
            fake.html,
            "const bridge = window.TinyWebRtcBridge || { post: (text) => webkit.messageHandlers.TinyWebRtcBridge.postMessage(text) };",
        )
    }
}
