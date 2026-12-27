package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.engine.EngineThread
import org.morethansolitaire.tinywebrtc.engine.FactoryPage
import org.morethansolitaire.tinywebrtc.engine.RtcCandidate
import org.morethansolitaire.tinywebrtc.engine.RtcChannel
import org.morethansolitaire.tinywebrtc.engine.RtcChannelConfig
import org.morethansolitaire.tinywebrtc.engine.RtcChannelState
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcDescription
import org.morethansolitaire.tinywebrtc.engine.RtcDirection
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcServer
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests of a connection of the engine and its channels, with the test posting as the page's script does */
class RtcConnectionTest {
    /** Whatever the app was told since the last [told], in order */
    private val events = mutableListOf<String>()

    /** The scripts since the last [ran] */
    private val scripts = mutableListOf<String>()

    /** What the engine's thread still has to do */
    private val waiting = mutableListOf<Runnable>()

    /** What it has to do later */
    private val delayed = mutableListOf<Runnable>()

    /** All pages there were */
    private val pages = mutableListOf<FakePage>()

    /** The engine's thread, which runs only when [run] is called, and where the test itself is */
    private val thread =
        object : EngineThread {
            override fun post(block: Runnable): Boolean = waiting.add(block)

            override fun call(block: Runnable) = block.run()

            override fun postDelayed(block: Runnable, delayMs: Long) {
                assertEquals(30_000, delayMs)
                delayed += block
            }

            override fun cancel(block: Runnable) {
                delayed -= block
            }

            override fun end() {
                events += "thread ended"
            }
        }

    /** A page that takes note of its scripts */
    private inner class FakePage : ScriptPage {
        /** What [load] was given */
        lateinit var listener: ScriptPageListener

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            this.listener = listener
            listener.onPosted("ready")
        }

        override fun refusal(device: Device): String? = null

        override fun run(script: String) {
            scripts += script
        }

        override fun close(afterMs: Long) = Unit
    }

    /** The engine under test */
    private val engine =
        RtcEngine(
            { FakePage().also { pages += it } },
            thread,
            object : RtcEngine.Events {
                override fun onMicrophone(isOpen: Boolean) = Unit

                override fun onMicrophoneRefused(reason: String) = Unit

                override fun onMicrophoneLost(reason: String) = Unit

                override fun onShown(number: Int, width: Int, height: Int) = Unit

                override fun onCodecs() = Unit

                override fun onProblem(text: String, isError: Boolean) {
                    events += "log: $text"
                }
            },
        )

    /** Takes note of what a connection tells; [channel] is the last one of the other side */
    private inner class Told : RtcConnection.Events {
        /** The other side's last channel */
        var channel: RtcChannel? = null

        /** What the app does when it hears of a signaling state */
        var onSignaling: (String) -> Unit = {}

        override fun onSignaling(state: String) {
            events += "signaling $state"
            onSignaling.invoke(state)
        }

        override fun onIce(state: String) {
            events += "ice $state"
        }

        override fun onState(state: String) {
            events += "state $state"
        }

        override fun onGathering(state: String) {
            events += "gathering $state"
        }

        override fun onCandidate(candidate: RtcCandidate) {
            events += "candidate ${candidate.line}/${candidate.mid}/${candidate.url}/${candidate.sdp}"
        }

        override fun onUnreachable(address: String, port: Int, code: Int, url: String, reason: String) {
            events += "unreachable $address/$port/$code/$url/$reason"
        }

        override fun onNeeded() {
            events += "needed"
        }

        override fun onChannel(channel: RtcChannel) {
            this.channel = channel
            events += "channel ${channel.label} ${channel.id}"
        }

        override fun onTransceivers(added: List<RtcTransceiver>, removed: List<RtcTransceiver>) {
            events += "lines +${added.size} -${removed.size}"
        }
    }

    /** What the connection under test told */
    private val app = Told()

    /** The connection under test, the first of its page */
    private val connection = engine.connect().also { it.start(config(), rollsBack = false, app) }.also { scripts.clear() }

    /** Settings without a server */
    private fun config() = RtcConfig(emptyList(), relaysOnly = false, "balanced", 0)

    /** Takes note of how the step [name] went */
    private fun step(name: String) = object : RtcConnection.Done {
        override fun onDone(made: RtcDescription?) {
            events += "$name done ${made?.type} ${made?.sdp}"
        }

        override fun onFailed(reason: String) {
            events += "$name failed: $reason"
        }
    }

    /** Takes note of what happens in the channel [name] */
    private fun listener(name: String) = object : RtcChannel.Listener {
        override fun onState(state: RtcChannelState) {
            events += "$name $state"
        }

        override fun onSent(bytes: Long) {
            events += "$name sent $bytes"
        }

        override fun onMessage(data: ByteArray, isText: Boolean) {
            events += "$name got ${if (isText) data.decodeToString() else data.toList()}"
        }
    }

    /** A channel like the usual one */
    private fun channel(label: String = "a", id: Int? = null) = RtcChannelConfig(label, isOrdered = true, null, null, "", id)

    /** Has the page say [type] of the connection, about [key] */
    private fun posts(type: String, value: String = "", key: Int = 0) = pages.last().listener.onPosted("1 $type $key\n$value")

    /** Runs what the engine's thread has to do, and returns what the app was told since the last call */
    private fun told(): List<String> {
        while (waiting.isNotEmpty()) waiting.removeAt(0).run()
        return events.toList().also { events.clear() }
    }

    /** The scripts since the last call */
    private fun ran(): List<String> = scripts.toList().also { scripts.clear() }

    @Test
    fun itStartsInThePageWithItsSettings() {
        val servers =
            listOf(
                RtcServer(listOf("stun:one", "stun:two"), null, null),
                RtcServer(listOf("turn:three"), "me", "it's secret"),
            )
        engine.connect().start(RtcConfig(servers, relaysOnly = true, "max-bundle", 3), rollsBack = true, Told())
        val (one, two, three) = listOf("stun:one", "stun:two", "turn:three").map(FactoryPage::quote)
        val login = "username: ${FactoryPage.quote("me")}, credential: ${FactoryPage.quote("it's secret")}"
        assertEquals(
            listOf(
                "begin(2, { iceServers: [{ urls: [$one, $two, ] }, { urls: [$three, ], $login }, ], " +
                    "iceTransportPolicy: 'relay', bundlePolicy: 'max-bundle', iceCandidatePoolSize: 3 }, true)",
            ),
            ran(),
        )
    }

    @Test
    fun whatIsToldIsTrueAlready() {
        assertEquals(
            listOf("stable", "new", "new", "new"),
            listOf(connection.signaling, connection.ice, connection.state, connection.gathering),
        )
        posts("local", "offer\nv=0\nx")
        app.onSignaling = { events += "local ${connection.local?.type} ${connection.local?.sdp}, now ${connection.signaling}" }
        posts("signaling", "have-local-offer")
        posts("ice", "checking")
        posts("connection", "connecting")
        posts("gathering", "gathering")
        posts("candidate", "\n0\nstun:one\ncandidate:1 udp")
        posts("candidate", "1\n\n\ncandidate:2")
        posts("unreachable", "10.0.0.1\n5000\n701\nturn:x\nno way\nthere")
        posts("needed")
        posts("lines", "")
        assertEquals(
            listOf(
                "signaling have-local-offer",
                "local offer v=0\nx, now have-local-offer",
                "ice checking",
                "state connecting",
                "gathering gathering",
                "candidate 0/0/stun:one/candidate:1 udp",
                "candidate 1///candidate:2",
                "unreachable 10.0.0.1/5000/701/turn:x/no way\nthere",
                "needed",
                "lines +0 -0",
            ),
            told(),
        )
        assertEquals("checking connecting gathering", "${connection.ice} ${connection.state} ${connection.gathering}")
        // an offer that was taken back
        posts("local")
        told()
        assertNull(connection.local)
        posts("nonsense")
        assertFailsWith<IllegalStateException> { told() }
    }

    @Test
    fun stepsAreDoneAsThePageSays() {
        connection.offer(restartsIce = true, audio = true, video = null, step("offer"))
        connection.offer(restartsIce = false, audio = null, video = false, step("other"))
        connection.answer(step("answer"))
        connection.setLocal(null, step("local"))
        connection.setLocal(RtcDescription("offer", "v"), step("own"))
        assertFalse(connection.hasRemote)
        connection.setRemote(RtcDescription("rollback", ""), step("back"))
        assertFalse(connection.hasRemote)
        connection.setRemote(RtcDescription("answer", "w"), step("remote"))
        assertTrue(connection.hasRemote)
        connection.addCandidate(RtcCandidate("c", null, 2, ""), step("candidate"))
        val (offer, rollback, answer) = listOf("offer", "rollback", "answer").map(FactoryPage::quote)
        assertEquals(
            listOf(
                "offer({ iceRestart: true, offerToReceiveAudio: true })",
                "offer({ iceRestart: false, offerToReceiveVideo: false })",
                "answer()",
                "setLocal(null)",
                "setLocal({ type: $offer, sdp: ${FactoryPage.quote("v")} })",
                "setRemote({ type: $rollback, sdp: ${FactoryPage.quote("")} })",
                "setRemote({ type: $answer, sdp: ${FactoryPage.quote("w")} })",
                "addCandidate({ candidate: ${FactoryPage.quote("c")}, sdpMid: null, sdpMLineIndex: 2 })",
            ).mapIndexed { i, script -> "at(1).step(${i + 1}, () => at(1).$script)" },
            ran(),
        )
        posts("done", "offer\nv=0\n", 1)
        posts("undone", "Error: no", 2)
        posts("done", "", 4)
        // nobody waits for it any more
        posts("undone", "late", 1)
        assertEquals(listOf("offer done offer v=0\n", "other failed: Error: no", "local done null null"), told())
    }

    @Test
    fun whatNobodyWaitsForIsInTheLogIfItFails() {
        connection.addCandidate(RtcCandidate("c", "0", 0, ""), null)
        connection.configure(config())
        posts("undone", "Error: bad", 1)
        posts("undone", "Error: worse", 2)
        assertEquals(listOf("log: A candidate was refused: Error: bad", "log: The configuration wasn't changed: Error: worse"), told())
    }

    @Test
    fun closingTellsEverythingAtOnceAndNothingAfter() {
        val channel = connection.openChannel(channel())!!
        channel.listen(listener("a"))
        connection.offer(false, null, null, step("offer"))
        told()
        ran()
        connection.close()
        assertEquals(listOf("at(1).close()"), ran())
        val all =
            listOf("a CLOSING", "a CLOSED", "offer failed: The connection was closed", "ice closed", "state closed", "signaling closed")
        assertEquals(all, told())
        assertEquals(listOf("closed", "closed", "closed"), listOf(connection.signaling, connection.ice, connection.state))
        connection.close()
        posts("ice", "disconnected")
        posts("needed")
        posts("text", "late", 1)
        assertEquals(emptyList(), told())
        connection.offer(false, null, null, step("late"))
        assertNull(connection.openChannel(channel()))
        assertEquals(listOf("late failed: The connection is closed"), told())
        ran()
        connection.restartIce()
        connection.setPlayout(false)
        connection.setRecording(false)
        assertEquals(emptyList(), ran())
        assertFailsWith<IllegalStateException> {
            connection.lines.add(RtcTrack.AUDIO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
        }
    }

    @Test
    fun aStepWhoseChangeWasToldIsDoneThoughTheAppClosesRightThen() {
        connection.setLocal(null, step("local"))
        connection.answer(step("answer"))
        app.onSignaling = { if (it == "stable") connection.close() }
        posts("signaling", "stable", 1)
        assertEquals(
            listOf(
                "signaling stable",
                "local done null null",
                "answer failed: The connection was closed",
                "ice closed",
                "state closed",
                "signaling closed",
            ),
            told(),
        )
    }

    @Test
    fun aClosedConnectionLingersWhileSomethingGoesOut() {
        connection.close()
        assertEquals(1, delayed.size)
        val first = delayed.single()
        posts("sending")
        told()
        assertEquals(listOf(first), delayed)
        ran()
        delayed.removeAt(0).run()
        assertEquals(listOf("at(1).cut()"), ran())
        // the page says that too, a moment later
        posts("shut")
        posts("sending")
        told()
        assertEquals(emptyList(), delayed)
        connection.release { events += "last" }
        assertEquals(listOf("last"), told())
        assertEquals(listOf("forget(1)"), ran())
    }

    @Test
    fun aReleasedConnectionStaysInThePageUntilItHasEnded() {
        connection.release { events += "last" }
        assertEquals(listOf("ice closed", "state closed", "signaling closed", "last"), told())
        assertTrue(connection.isClosed && connection.isReleased)
        connection.release { events += "again" }
        engine.close()
        assertEquals(listOf("at(1).close()"), ran())
        assertEquals(emptyList(), told())
        posts("shut")
        assertEquals("thread ended", told().last())
        assertEquals(emptyList(), delayed)
    }

    @Test
    fun aPageThatDiesUnderAReleasedConnectionLetsTheThreadEnd() {
        connection.release {}
        engine.close()
        told()
        pages.last().listener.onGone("It died")
        assertContains(told(), "thread ended")
        assertEquals(emptyList(), delayed)
    }

    @Test
    fun aConnectionThatFailsTellsWhyAndIsLeftToTheAppToClose() {
        val channel = connection.openChannel(channel(id = 5))!!
        channel.listen(listener("a"))
        connection.answer(step("answer"))
        told()
        ran()
        posts("failed", "Error: broken")
        val all =
            listOf(
                "log: The connection failed: Error: broken",
                "a CLOSING",
                "a CLOSED",
                "answer failed: Error: broken",
                "ice failed",
                "state failed",
            )
        assertEquals(all, told())
        assertEquals(listOf("at(1).cut()"), ran())
        posts("failed", "again")
        posts("needed")
        connection.answer(step("late"))
        val late = connection.openChannel(channel(id = 5))!!
        late.listen(listener("late"))
        assertEquals(listOf("late failed: Error: broken", "late CLOSING", "late CLOSED"), told())
        assertFalse(connection.isClosed)
        connection.close()
        assertEquals(listOf("ice closed", "state closed", "signaling closed"), told())
    }

    @Test
    fun aLostPageAnswersEverybody() {
        connection.answer(step("answer"))
        connection.askStats { events += "stats $it" }
        told()
        pages.last().listener.onGone("It died")
        connection.askStats { events += "late $it" }
        assertEquals(
            listOf("log: The connection failed: It died", "answer failed: It died", "ice failed", "state failed", "stats []", "late []"),
            told(),
        )
        // the next one is in a page of its own
        assertNotSame(connection.page, engine.connect().page)
    }

    @Test
    fun aPageThatDiesBeforeTheStartFailsTheConnectionAllTheSame() {
        val early = engine.connect()
        pages.last().listener.onGone("It died")
        told()
        early.start(config(), rollsBack = false, app)
        assertEquals(listOf("log: The connection failed: It died", "ice failed", "state failed"), told())
        assertEquals("failed", early.state)
    }

    @Test
    fun statsGoToWhoAskedAlsoAfterClosingButNotAfterTheEnd() {
        val sender = connection.lines.addTrack(engine.microphone("mic"), emptyList())
        told()
        ran()
        connection.askStats { events += "all $it" }
        connection.askStats(sender) { events += "sender $it" }
        connection.askStats(sender.transceiver) { events += "line $it" }
        connection.askStats(sender.track!!) { events += "track $it" }
        connection.askStats(engine.microphone("other")) { events += "other $it" }
        val asked =
            listOf("tellStats(1)", "tellLineStats(2, 1, true)", "tellLineStats(3, 1, false)", "tellLineStats(4, 1, true)", "tellStats(5)")
        assertEquals(asked.map { "at(1).$it" }, ran())
        posts("stats", "[2]", 2)
        posts("stats", "[2]", 2)
        connection.close()
        posts("stats", "[1]", 1)
        assertEquals(listOf("ice closed", "state closed", "signaling closed", "sender [2]", "all [1]"), told())
        connection.release {}
        posts("stats", "[3]", 3)
        assertEquals(emptyList(), told())
    }

    @Test
    fun aChannelOpensAsTheAppWantsAndOnlyIfThereCanBeOne() {
        val config = RtcChannelConfig("it's", isOrdered = false, 70_000, null, "p", 7)
        assertNotNull(connection.openChannel(config))
        assertNull(connection.openChannel(config), "The id is in use")
        assertNotNull(connection.openChannel(RtcChannelConfig("b", isOrdered = true, null, 5, "", null)))
        val none = FactoryPage.quote("")
        assertEquals(
            listOf(
                "at(1).openChannel(1, ${FactoryPage.quote("it's")}, " +
                    "{ ordered: false, protocol: ${FactoryPage.quote("p")}, maxRetransmits: 65535, negotiated: true, id: 7 })",
                "at(1).openChannel(2, ${FactoryPage.quote("b")}, { ordered: true, protocol: $none, maxPacketLifeTime: 5 })",
            ),
            ran(),
        )
        for (it in listOf(
            RtcChannelConfig("a", isOrdered = true, 1, 1, "", null),
            RtcChannelConfig("a", isOrdered = true, -1, null, "", null),
            RtcChannelConfig("a", isOrdered = true, null, -1, "", null),
            RtcChannelConfig("a", isOrdered = true, null, null, "", 1024),
            RtcChannelConfig("a", isOrdered = true, null, null, "", -1),
            RtcChannelConfig("a".repeat(65_524), isOrdered = true, null, null, "b", null),
            RtcChannelConfig("a", isOrdered = true, null, null, "b".repeat(65_536), 8),
        )) {
            assertNull(connection.openChannel(it))
        }
        assertEquals(emptyList(), ran())
        // once the first is gone, its id is free again
        posts("closed", key = 1)
        told()
        assertNotNull(connection.openChannel(config))
        // the longest ones there can be
        assertNotNull(connection.openChannel(RtcChannelConfig("a".repeat(65_523), isOrdered = true, null, null, "b", null)))
        assertNotNull(connection.openChannel(RtcChannelConfig("a".repeat(65_535), isOrdered = true, null, null, "b".repeat(65_535), 8)))
    }

    @Test
    fun aChannelSendsWhatItCanAndCountsIt() {
        val channel = connection.openChannel(channel())!!
        channel.listen(listener("a"))
        assertFalse(channel.send("early"))
        assertEquals(-1, channel.id)
        ran()
        posts("id", "3", 1)
        posts("open", "10", 1)
        assertEquals(listOf("a OPEN"), told())
        assertEquals(3, channel.id)
        assertTrue(channel.send("h\u00e9"))
        assertTrue(channel.send(byteArrayOf(1, 2, -1)))
        assertEquals(listOf("at(1).send(1, ${FactoryPage.quote("h\u00e9")}, 3)", "at(1).sendBytes(1, 'AQL/', 3)"), ran())
        assertEquals(6, channel.bufferedAmount)
        posts("sent", "4", 1)
        posts("sent", "4", 1)
        assertEquals(listOf("a sent 4"), told())
        assertEquals(2, channel.bufferedAmount)
        assertFalse(channel.send("eleven more"))
        assertEquals(listOf("log: A message wasn't sent, as it has 11 bytes, and the most the other side takes is 10"), told())
        assertTrue(channel.send(""))
        posts("losesEmpty")
        told()
        assertFalse(channel.send(""))
        assertEquals(listOf("log: A message wasn't sent, as this old web view would lose a message with nothing in it"), told())
        posts("closing", key = 1)
        told()
        assertFalse(channel.send("a"), "The other side takes nothing more")
        assertEquals(RtcChannelState.OPEN, channel.state)
        posts("closed", key = 1)
        assertEquals(listOf("a CLOSING", "a CLOSED"), told())
        assertEquals(0, channel.bufferedAmount)
    }

    @Test
    fun aChannelTakesNoMoreThanTheNetworkCanHave() {
        val channel = connection.openChannel(channel())!!
        posts("open", "Infinity", 1)
        told()
        val half = ByteArray(8 * 1024 * 1024)
        assertTrue(channel.send(half) && channel.send(half))
        assertFalse(channel.send("a"))
        posts("sent", "1", 1)
        told()
        assertTrue(channel.send("a"))
        assertFalse(channel.send("a"))
    }

    @Test
    fun messagesOfTheOtherSidesChannelWaitForAListener() {
        posts("id", "4", -1)
        posts("channel", "true\n\n\n3\na\nbprotocol\n", -1)
        posts("open", "100", -1)
        posts("text", "one\n1", -1)
        posts("bytes", "AQL/", -1)
        assertEquals(listOf("channel a\nb 4"), told())
        val channel = app.channel!!
        channel.listen(listener("a"))
        assertEquals(listOf("a got one\n1", "a got [1, 2, -1]"), told())
        posts("text", "", -1)
        channel.listen(null)
        assertEquals(emptyList(), told())
        channel.listen(listener("b"))
        assertEquals(listOf("b got "), told())
        channel.close()
        posts("text", "late", -1)
        assertEquals(listOf("b CLOSING"), told())
        assertContains(ran(), "at(1).closeChannel(-1)")
        posts("refused", "Error: x", -1)
        assertEquals(listOf("log: A channel was closed: Error: x", "b CLOSED"), told())
    }

    @Test
    fun aChannelNobodyListensToIsClosedBeforeItsMessagesFillTheMemory() {
        val channel = connection.openChannel(channel())!!
        posts("open", "Infinity", 1)
        val half = "a".repeat(8 * 1024 * 1024)
        posts("text", half, 1)
        posts("text", half, 1)
        assertEquals(emptyList(), told())
        assertEquals(RtcChannelState.OPEN, channel.state)
        posts("text", "a", 1)
        assertEquals(listOf("log: A channel was closed, as 16 MB of messages wait and nobody listens"), told())
        assertEquals(RtcChannelState.CLOSING, channel.state)
    }

    @Test
    fun aReleasedChannelTellsNothingMore() {
        val channel = connection.openChannel(channel())!!
        channel.listen(listener("a"))
        posts("open", "10", 1)
        told()
        ran()
        channel.release()
        posts("text", "late", 1)
        channel.close()
        posts("closed", key = 1)
        assertEquals(emptyList(), told())
        assertEquals(emptyList(), ran())
        assertEquals(RtcChannelState.CLOSED, channel.state)
    }

    @Test
    fun aChannelThatWasClosedBeforeItOpensNeverSaysThatItIsOpen() {
        val channel = connection.openChannel(channel())!!
        channel.listen(listener("a"))
        channel.close()
        channel.close()
        posts("open", "10", 1)
        posts("closed", key = 1)
        assertEquals(listOf("a CLOSING", "a CLOSED"), told())
        assertEquals(1, ran().count { it == "at(1).closeChannel(1)" })
    }
}
