package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [EncryptionConfig] with a page that does nothing by itself */
@OptIn(ExperimentalCoroutinesApi::class, UnreviewedEncryption::class)
class EncryptionTest {
    /** A page that only remembers what it was told */
    private class FakePage : ScriptPage {
        /** What [load] was given; null before */
        var listener: ScriptPageListener? = null

        /** What [load] was given; empty before */
        var html = ""

        /** What [load] was given; null before */
        var setup: PageSetup? = null

        /** Each script run, in order */
        val scripts = mutableListOf<String>()

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            this.html = html
            this.setup = setup
            this.listener = listener
        }

        override fun refusal(device: Device): String? = null

        override fun run(script: String) {
            scripts += script
        }

        override fun close(afterMs: Long) = Unit

        /** Posts what the script would */
        fun posts(type: String, value: String = "") = listener!!.onPosted("$type 0\n$value")
    }

    private val page = FakePage()

    /** Easy to find, in each way it could be written */
    private val secret = "a secret nobody may see"

    /** Has [peer] make its first offer, as far as the page */
    private fun TestScope.offering(peer: PeerConnection) {
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { peer.createOffer() } }
    }

    /** A connection that encrypts, whose page has made an offer */
    private fun TestScope.encrypting(key: EncryptionKey? = EncryptionKey(secret.encodeToByteArray())): PeerConnection {
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig(), video = VideoConfig(), encryption = EncryptionConfig(key)))
        offering(peer)
        page.posts("sdp", "v=0\r\na=candidate:1\r\n")
        page.posts("described")
        page.posts("gathered")
        runCurrent()
        return peer
    }

    /** Fails if [text] has [secret] in it */
    private fun assertHidden(text: String) {
        val bytes = secret.encodeToByteArray()
        for (written in listOf(secret, Base64.encode(bytes), bytes.toHexString(), bytes.joinToString(), bytes.joinToString(","))) {
            assertFalse(written.lowercase() in text.lowercase(), "It has the secret in it: $text")
        }
    }

    @Test
    fun givesThePageTheKeyOnceItRuns() = runTest {
        encrypting()
        assertEquals("setKey(0, 0, '${Base64.encode(secret.encodeToByteArray())}', true)", page.scripts.first())
        // the web view may quote or keep the page itself
        assertHidden(page.html)
    }

    @Test
    fun givesTheFirstKeyBeforeOthers() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig(), encryption = EncryptionConfig(EncryptionKey(ByteArray(16)))))
        peer.setEncryptionKey(EncryptionKey(ByteArray(16), index = 1))
        peer.removeEncryptionKey(0)
        assertEquals(emptyList(), page.scripts)
        offering(peer)
        page.posts("described")
        val zeros = Base64.encode(ByteArray(16))
        assertEquals(listOf("setKey(0, 0, '$zeros', true)", "setKey(0, 1, '$zeros', true)", "removeKey(0, 0)"), page.scripts)
    }

    @Test
    fun onlyAPageThatEncryptsHasTheMeansForIt() = runTest {
        encrypting()
        assertTrue("worker-src blob:" in page.html && "encodedInsertableStreams = true" in page.html && "AES-GCM" in page.html)
        assertEquals(PageSetup.ADDRESS, page.setup!!.address)
        val plain = FakePage()
        offering(PagePeerConnection(plain, PeerConfig(audio = AudioConfig(), video = VideoConfig())))
        assertFalse("worker" in plain.html || "encodedInsertableStreams" in plain.html || "AES-GCM" in plain.html)
        assertNull(plain.setup!!.address)
    }

    @Test
    fun keepsTheSecretToItself() = runTest {
        val key = EncryptionKey(secret.encodeToByteArray(), index = 2)
        val config = PeerConfig(audio = AudioConfig(), encryption = EncryptionConfig(key))
        val peer = PagePeerConnection(page, config)
        val texts = listOf(key, config, config.encryption, peer).map { it.toString() }.toMutableList()
        // what's wrong with a key
        texts += assertFailsWith<IllegalArgumentException> { EncryptionKey(secret.encodeToByteArray(), index = 16) }.toString()
        texts += assertFailsWith<IllegalArgumentException> { EncryptionKey(secret.encodeToByteArray().copyOf(15)) }.toString()
        texts += assertFailsWith<IllegalStateException> { peer.setEncryptionKey(key, isUsed = false) }.stackTraceToString()
        val offer = async { runCatching { peer.createOffer() } }
        runCurrent()
        texts += page.html
        page.posts("described")
        page.posts("failed", "Encrypting failed: its worker did")
        texts += offer.await().exceptionOrNull()!!.stackTraceToString()
        texts += peer.failure!!.stackTraceToString()
        texts.forEach(::assertHidden)
    }

    @Test
    fun aKeyIsACopy() = runTest {
        val bytes = secret.encodeToByteArray()
        val key = EncryptionKey(bytes)
        bytes.fill(0)
        assertEquals(secret, key.secret.decodeToString())
    }

    @Test
    fun aKeyNeedsEnoughBytesAndAnIndex() {
        assertFailsWith<IllegalArgumentException> { EncryptionKey(ByteArray(15)) }
        assertFailsWith<IllegalArgumentException> { EncryptionKey(ByteArray(16), index = -1) }
        assertFailsWith<IllegalArgumentException> { EncryptionKey(ByteArray(16), index = 16) }
        EncryptionKey(ByteArray(16), index = 15)
    }

    /** Has the page do the step under way, which is this [number] */
    private fun does(number: Int) = page.listener!!.onPosted("accepted $number\n")

    @Test
    fun neverTakesAwayTheKeyInUse() = runTest {
        val peer = encrypting()
        val scripts = page.scripts.size
        assertFailsWith<IllegalStateException> { peer.removeEncryptionKey(0) }
        assertFailsWith<IllegalStateException> { peer.setEncryptionKey(EncryptionKey(ByteArray(16), index = 0), isUsed = false) }
        assertEquals(scripts, page.scripts.size)
        val changes =
            backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
                peer.setEncryptionKey(EncryptionKey(ByteArray(16), index = 1), isUsed = false)
                assertFailsWith<IllegalStateException> { peer.removeEncryptionKey(0) }
                peer.setEncryptionKey(EncryptionKey(ByteArray(16), index = 1))
                peer.removeEncryptionKey(0)
            }
        (1..3).forEach {
            does(it)
            runCurrent()
        }
        changes.await()
        assertEquals("removeKey(3, 0)", page.scripts.last())
        assertFailsWith<IllegalStateException> { peer.removeEncryptionKey(1) }
    }

    @Test
    fun aKeyIsChangedOnceThePageSaysSo() = runTest {
        val peer = encrypting()
        val change = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { peer.setEncryptionKey(EncryptionKey(ByteArray(16), index = 1)) }
        }
        runCurrent()
        assertFalse(change.isCompleted)
        does(1)
        assertTrue(change.await().isSuccess)
        // it may never happen
        val removal = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { peer.removeEncryptionKey(0) } }
        page.posts("failed", "Encrypting failed: its worker did")
        assertEquals("Encrypting failed: its worker did", removal.await().exceptionOrNull()?.message)
        assertFailsWith<PeerConnectionException> { peer.setEncryptionKey(EncryptionKey(ByteArray(16), index = 2)) }
    }

    @Test
    fun aConnectionThatDoesNotEncryptTakesNoKeys() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig()))
        assertFailsWith<IllegalStateException> { peer.setEncryptionKey(EncryptionKey(ByteArray(16))) }
        assertFailsWith<IllegalStateException> { peer.removeEncryptionKey(1) }
        assertFailsWith<IllegalArgumentException> { PeerConfig(encryption = EncryptionConfig()) }
    }

    @Test
    fun tellsWhatCanBeDecrypted() = runTest {
        val peer = encrypting()
        page.posts("tracks", "audio\n1\n0\nanna\n2\n1\nben")
        page.posts("tracks", "video\n3\n2\nanna")
        val (anna, ben) = peer.remoteAudios.value
        val video = peer.remoteVideos.value.single()
        assertEquals(listOf(false, false, false), listOf(anna.isDecrypted, ben.isDecrypted, video.isDecrypted).map { it!!.value })
        page.posts("decrypted", "2 4")
        page.posts("decrypted", "3 15")
        // one that's gone by now
        page.posts("decrypted", "9 1")
        assertEquals(listOf(false, true, true), listOf(anna.isDecrypted, ben.isDecrypted, video.isDecrypted).map { it!!.value })
        assertEquals(listOf(null, 4, 15), listOf(anna, ben).map { it.keyIndex!!.value } + video.keyIndex!!.value)
        page.posts("decrypted", "3 ")
        assertEquals(false, video.isDecrypted!!.value)
        assertEquals(15, video.keyIndex!!.value)
        // another key while it can be decrypted all the time
        page.posts("decrypted", "2 5")
        assertEquals(true to 5, ben.isDecrypted!!.value to ben.keyIndex!!.value)
    }

    @Test
    fun aTrackThatIsNotEncryptedSaysNothingAboutIt() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig()))
        offering(peer)
        page.posts("tracks", "audio\n1\n0\nanna")
        assertNull(peer.remoteAudios.value.single().isDecrypted ?: peer.remoteAudios.value.single().keyIndex)
    }

    @Test
    fun failsWhereItMayNotEncrypt() = runTest {
        val webRtc = PageWebRtc(isSupported = true, cannotEncrypt = "Not here") { page }
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig(), encryption = EncryptionConfig(EncryptionKey(ByteArray(16)))))
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertEquals("Not here", assertNotNull(peer.failure).message)
        assertEquals("Not here", assertFailsWith<PeerConnectionException> { peer.createOffer() }.message)
        assertNull(page.listener, "It loaded the page")
        // the others go on as ever
        assertEquals(PeerConnectionState.CONNECTING, webRtc.connect(PeerConfig(audio = AudioConfig())).state.value)
    }
}
