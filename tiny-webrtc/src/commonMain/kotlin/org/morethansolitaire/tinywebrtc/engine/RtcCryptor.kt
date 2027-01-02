package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.PageScripts
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField

/** How an [RtcCryptor] goes about it; both sides need the same [salt] */
@EngineApi
public class RtcCryptorRules(
    /** What keys are derived from their material with */
    @JvmField public val salt: ByteArray,
    /** How many keys further the other side may have gone by itself, each made from the one before; 0 if it doesn't */
    @JvmField public val ratchetWindow: Int = 0,
    /** After how many frames in a row that a key doesn't fit it's given up until there's another one, or below 0 for never */
    @JvmField public val failureTolerance: Int = -1,
    /** What a frame ends with that isn't encrypted and is played all the same, such as silence that a server puts in, or empty for none. Any server that knows it can have anything played. */
    @JvmField public val trailer: ByteArray = ByteArray(0),
    /** Whether nothing is sent and played while it's switched off, instead of everything as it is */
    @JvmField public val dropsWhenOff: Boolean = false,
)

/**
 * Encrypts what a sender sends, or decrypts what a transceiver receives, in the format of LiveKit. Nobody has reviewed it yet. A new one lets nothing through until [turn] was called. Any
 * thread may call this.
 */
@EngineApi
public class RtcCryptor internal constructor(private val page: FactoryPage, internal val number: Int) {
    /** Hears how it goes; called on the engine's thread */
    public interface Listener {
        /**
         * It's something else now: `OK`, `MISSINGKEY`, `ENCRYPTIONFAILED`, `DECRYPTIONFAILED`, `KEYRATCHETED` or `INTERNALERROR`. After each [turn] it's told anew, so `OK` says that from now on
         * nothing goes out that isn't encrypted.
         */
        public fun onState(state: String)

        /** The other side went on to a key that's [steps] further than the one with the [index] that this side had, and that's used from now on */
        public fun onRatcheted(index: Int, steps: Int) {}
    }

    /** Who hears how it goes, or null */
    @Volatile
    public var listener: Listener? = null

    /** Whether its line or connection is over, or has another one, so that nothing goes through it any more */
    @Volatile
    public var isOver: Boolean = false
        internal set

    /**
     * Encrypts or decrypts from now on if it [isOn], and otherwise sends and plays everything as it is, unless its rules say to drop that. Switched on after it was off, what's on its way to the web
     * view still goes out as it is, for some ms, until [Listener.onState] says `OK`.
     */
    public fun turn(isOn: Boolean): Unit = run("turnCryptor($number, $isOn)")

    /** Takes [material] as the key [index], from 0 to 255, in place of the one before */
    public fun setKey(index: Int, material: ByteArray): Unit = run("setCryptorKey($number, $index, '${encodeBase64(material)}')")

    /** Encrypts with the key [index] from now on; what's received says itself which one it needs */
    public fun use(index: Int): Unit = run("setCryptorIndex($number, $index)")

    /** Has the page forget it */
    internal fun drop(): Unit = page.run("dropCryptor($number)")

    /** Takes [trailer] as that of its rules */
    public fun setTrailer(trailer: ByteArray): Unit = run("setCryptorTrailer($number, '${encodeBase64(trailer)}')")

    /** Has the page do [script], unless this is over, as nobody needs a key any more then */
    private fun run(script: String) {
        if (!isOver) page.run(script)
    }

    internal companion object {
        /** One for a line of [page] that's over already */
        fun over(page: FactoryPage): RtcCryptor = RtcCryptor(page, 0).also { it.isOver = true }
    }
}

/** The cryptors of [engine]; an engine only has these once its app asked for encryption, so that others don't get the code */
internal class Cryptors(
    private val engine: RtcEngine,
    /** What this system's web view needs besides, to hold back what isn't encrypted, or nothing */
    private val more: String,
) {
    /** Guards the three below */
    private val lock = Lock()

    /** How many there ever were, as each has a number of its own */
    private var made = 0

    /** Those that something goes through, by their numbers */
    private val all = HashMap<Int, RtcCryptor>()

    /** The page that's there, and the numbers of its connections that encrypt; those of one that's gone are over */
    private var page: FactoryPage? = null
    private val sealed = HashSet<Int>()

    /** Has [page], which is a new one or has no connection that encrypts yet, get what does it */
    fun start(page: FactoryPage) {
        // by itself, so that nothing is played as it is also if the other can't start its worker; what this system needs besides goes below it, and needs the worker
        if (more.isEmpty()) page.run(PageScripts.COVERS)
        page.run("${PageScripts.CRYPTOR}\n${PageScripts.CRYPTORS}")
        if (more.isNotEmpty()) {
            page.run(more)
            // never as a part of a longer text, which would put it into each app twice
            page.run(PageScripts.COVERS)
        }
    }

    /** Has [page] send and play nothing of its [connection] but what goes through cryptors, before that begins. It's by itself, so that it counts also if the web view can't run the script above. */
    fun seal(page: FactoryPage, connection: Int) {
        lock.hold {
            if (this.page !== page) sealed.clear()
            this.page = page
            sealed += connection
        }
        page.run("sealed.add($connection)")
    }

    /** A cryptor for what the line [key] of the [connection] of [page] sends, or receives */
    fun add(page: FactoryPage, connection: Int, key: Int, sends: Boolean, rules: RtcCryptorRules): RtcCryptor {
        val (number, cryptor) =
            lock.hold {
                check(this.page === page && connection in sealed) {
                    "The connection was made without encryption, so its web view sends and plays past what encrypts."
                }
                val number = ++made
                number to RtcCryptor(page, number).also { all[number] = it }
            }
        page.run(
            "addCryptor($number, $connection, $key, $sends, { salt: bytesOf('${encodeBase64(
                rules.salt,
            )}'), window: ${rules.ratchetWindow}, " +
                "tolerance: ${rules.failureTolerance}, trailer: Array.from(bytesOf('${encodeBase64(
                    rules.trailer,
                )}')), drops: ${rules.dropsWhenOff} })",
        )
        return cryptor
    }

    /** Nothing goes through [it] any more, so nobody has to know it */
    fun end(it: RtcCryptor) {
        it.isOver = true
        lock.hold { all.remove(it.number) }
        it.drop()
    }

    /** Follows the cryptor [number], or all if it's 0, of which the page posted [value]; on the engine's thread */
    fun onPosted(number: Int, value: String) {
        val it = Reader(value)
        when (it.word()) {
            "state" -> tell(number, it.rest())

            "ratcheted" -> {
                val index = it.number()
                val steps = it.number()
                lock.hold { all[number] }?.listener?.onRatcheted(index, steps)
            }

            else -> {
                engine.tellProblem("Encrypting failed, so nothing is sent and played: ${it.rest()}", isError = true)
                if (number > 0) tell(number, FAILED) else for (one in lock.hold { ArrayList(all.keys) }) tell(one, FAILED)
            }
        }
    }

    private fun tell(number: Int, state: String) {
        lock.hold { all[number] }?.listener?.onState(state)
    }

    private companion object {
        /** What a cryptor is that can't go on */
        const val FAILED = "INTERNALERROR"
    }
}
