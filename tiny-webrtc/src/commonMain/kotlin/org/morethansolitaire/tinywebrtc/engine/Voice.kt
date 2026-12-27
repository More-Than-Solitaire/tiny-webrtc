package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.PageScripts

/** Has [changer] change the microphone's sound on [worker] before it's sent; an engine only has one if its app wants that, so that others don't get the code */
internal class Voice(private val engine: RtcEngine, private val changer: RtcEngine.SoundChanger, private val worker: EngineWorker) {
    /** Whether the app was told that [changer] threw; only used on [worker] */
    private var hasFailed = false

    /** Has [page] send nothing of a microphone but what comes back from here; before it opens one */
    fun start(page: FactoryPage) {
        // by itself, so that no microphone is sent at all if the web view can't run the script
        page.run("sentOf = null")
        page.run(PageScripts.VOICE)
    }

    /** Follows [page], which posted [value] of the kind [type]; false if it's about something else. On the engine's thread. */
    fun onPosted(page: FactoryPage, type: String, value: String): Boolean {
        when (type) {
            "voice" -> worker.post { change(page, Reader(value)) }
            "voiceless" -> engine.tellProblem("The microphone's sound can't be changed, so silence is sent: $value", isError = true)
            else -> return false
        }
        return true
    }

    /** Gives [page] back the block that [it] has, changed, or nothing if that failed, which is silence there; on [worker] */
    private fun change(page: FactoryPage, it: Reader) {
        val microphone = it.number()
        val number = it.word()
        val rate = it.number()
        val data = it.rest()
        // it's silence while the app has it muted, and the app gets that, as a filter counts on every block
        val sound = if (data.isEmpty()) ByteArray(rate / 50 * 2) else decodeBase64(data)
        var changed = ""
        try {
            changer.change(sound, rate)
            changed = encodeBase64(sound)
        } catch (
            // whatever it is, the sound as it was mustn't go out, and the next block may be fine
            @Suppress("TooGenericExceptionCaught") e: Throwable,
        ) {
            if (!hasFailed) {
                engine.tellProblem(
                    "The app's code to change the microphone's sound failed, so silence is sent meanwhile: $e",
                    isError = true,
                )
            }
            hasFailed = true
        }
        page.run("giveVoice($microphone, $number, ${FactoryPage.quote(changed)})")
    }

    /** Nothing is changed any more */
    fun end() = worker.end()
}
