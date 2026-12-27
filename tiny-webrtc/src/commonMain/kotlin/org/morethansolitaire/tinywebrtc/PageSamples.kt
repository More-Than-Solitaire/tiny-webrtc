package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlin.io.encoding.Base64

/** The sound of a connection as samples, which its page gives while somebody collects them; [run] runs a script in the page */
internal class PageSamples(private val run: (String) -> Unit) {
    /** What the page's blocks go into, by the number of who listens, or null once the connection has ended */
    private val listeners = MutableStateFlow<Map<Int, Channel<AudioBlock>>?>(emptyMap())

    /** The number of the last one who listened */
    private val numbers = MutableStateFlow(0)

    /** The sound of the track that the page calls [name], or of the microphone if that's null, until it ends */
    fun of(name: String?): Flow<AudioBlock> = flow {
        val number = numbers.updateAndGet { it + 1 }
        val blocks = Channel<AudioBlock>(WAITING, BufferOverflow.DROP_OLDEST)
        if (listeners.updateAndGet { it?.plus(number to blocks) } == null) return@flow
        try {
            run(PeerPage.listen(number, name))
            for (block in blocks) emit(block)
        } finally {
            listeners.update { it?.minus(number) }
            run(PeerPage.stopListening(number))
        }
    }

    /** Follows the page, which posted [event]: a block, or that the sound is over, with the reason if it can't be had */
    fun onPosted(event: PeerPage.Event) {
        val blocks = listeners.value?.get(event.channel) ?: return
        if (event.type == "heard") {
            blocks.trySend(block(event.value))
        } else {
            blocks.close(if (event.value.isEmpty()) null else PeerConnectionException(event.value))
        }
    }

    /** Ends the sound of all, as the connection has */
    fun end() {
        listeners.getAndUpdate { null }?.values?.forEach { it.close() }
    }

    /** The block in the [value] of a `heard` event: its number, the samples a second, and the samples in base64, the lower byte first */
    private fun block(value: String): AudioBlock {
        val (number, rate, data) = value.split(' ')
        val bytes = Base64.decode(data)
        return AudioBlock(
            number.toLong(),
            rate.toInt(),
            ShortArray(bytes.size / 2) { (bytes[it * 2].toInt() and 255 or (bytes[it * 2 + 1].toInt() shl 8)).toShort() },
        )
    }

    companion object {
        /** Why there are none in a connection that wasn't asked for them */
        const val MISSING = "Samples need PeerConfig(audio = AudioConfig(samples = true))"

        /** How many blocks wait for the app, which are 5 seconds */
        private const val WAITING = 250
    }
}
