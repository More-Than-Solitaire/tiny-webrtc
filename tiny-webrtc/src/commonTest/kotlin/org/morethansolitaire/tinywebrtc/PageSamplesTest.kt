package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** [PageSamples] with a page that does nothing by itself */
@OptIn(ExperimentalCoroutinesApi::class)
class PageSamplesTest {
    /** Each script run, in order */
    private val scripts = mutableListOf<String>()

    private val samples = PageSamples { scripts += it }

    /** Posts what the page would, for the one who listens as [listener] */
    private fun posts(type: String, listener: Int, value: String = "") = samples.onPosted(PeerPage.Event(type, listener, value))

    /** What the page says of the block [number] with these [samples] */
    private fun block(number: Int, vararg samples: Int) =
        "$number 48000 " + Base64.encode(ByteArray(samples.size * 2) { (samples[it / 2] shr it % 2 * 8).toByte() })

    /** Collects all of a flow from now on */
    private fun <T> TestScope.all(flow: Flow<T>) = async(start = CoroutineStart.UNDISPATCHED) { runCatching { flow.toList() } }

    @Test
    fun blocksGoToWhoAskedForThem() = runTest {
        val (voice, microphone) = all(samples.of("5")) to all(samples.of(null))
        assertEquals(listOf("listen(1, 5)", "listen(2, null)"), scripts)
        posts("heard", 1, block(0, 1, -1, 32767, -32768, 255, 256))
        posts("heard", 2, block(0, 7))
        posts("heard", 1, block(1))
        // somebody who left meanwhile
        posts("heard", 3, block(0, 8))
        testScheduler.advanceUntilIdle()
        posts("unheard", 1)
        samples.end()
        val (first, second) = voice.await().getOrThrow()
        assertContentEquals(shortArrayOf(1, -1, 32767, -32768, 255, 256), first.samples)
        assertEquals(listOf(0L to 48_000, 1L to 48_000), listOf(first, second).map { it.number to it.sampleRate })
        assertContentEquals(shortArrayOf(7), microphone.await().getOrThrow().single().samples)
        assertEquals(setOf("stopListening(1)", "stopListening(2)"), scripts.drop(2).toSet())
    }

    @Test
    fun whoIsTooSlowMissesTheOldestAndCanTell() = runTest {
        val flow = samples.of("5")
        val got = mutableListOf<Long>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { got += it.number } }
        repeat(300) { posts("heard", 1, block(it, it)) }
        testScheduler.advanceUntilIdle()
        // it may have taken the first before it was too slow
        assertEquals((50L until 300L).toList(), got.filter { it > 0 })
        listening.cancelAndJoin()
        assertEquals("stopListening(1)", scripts.last())
    }

    @Test
    fun aWebViewThatCannotSaysWhy() = runTest {
        val flow = all(samples.of("5"))
        posts("unheard", 1, "That takes Chrome 66")
        assertEquals("That takes Chrome 66", assertFailsWith<PeerConnectionException> { flow.await().getOrThrow() }.message)
    }

    @Test
    fun nobodyListensToAConnectionThatIsOver() = runTest {
        samples.end()
        assertEquals(emptyList(), samples.of("5").toList())
        assertEquals(emptyList(), scripts)
    }
}
