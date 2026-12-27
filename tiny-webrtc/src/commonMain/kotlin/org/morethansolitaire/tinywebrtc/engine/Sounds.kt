package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.PageScripts

/** Has the page give the sound of tracks as samples while somebody listens; an engine only has one once somebody did, so that apps without it don't get it */
internal class Sounds(private val engine: RtcEngine) {
    /** Guards everything below */
    private val lock = Lock()

    /** Who listens, by what the page calls the sound */
    private val listeners = HashMap<String, List<RtcTrack.SampleListener>>()

    /** The page that has the scripts for it */
    private var page: FactoryPage? = null

    /** Has [listener] get the sound [name], which is in [page], or in the next one if that's null */
    fun add(name: String, page: FactoryPage?, listener: RtcTrack.SampleListener) = lock.hold {
        val before = listeners[name]
        listeners[name] = if (before == null) listOf(listener) else before + listener
        if (before == null && page != null) start(name, page)
    }

    /** Has [listener] get no more of the sound [name] */
    fun remove(name: String, listener: RtcTrack.SampleListener) {
        lock.hold {
            val left = (listeners[name] ?: return) - listener
            if (left.isEmpty()) end(name) else listeners[name] = left
        }
    }

    /** Ends the sound [name] for all, as its track is over */
    fun end(name: String) {
        lock.hold { if (listeners.remove(name) != null) page?.run("unlisten(${FactoryPage.quote(name)})") }
    }

    /** The sound [name] is in [page] from now on, as the one before is gone */
    fun follow(name: String, page: FactoryPage) = lock.hold { if (name in listeners) start(name, page) }

    /** Has [page] give the sound [name]; needs the lock */
    private fun start(name: String, page: FactoryPage) {
        if (this.page !== page) {
            this.page = page
            page.run("${PageScripts.HEARING}\n${PageScripts.OUTPUTS}\n${PageScripts.TAPS}")
        }
        page.run("listen(${FactoryPage.quote(name)})")
    }

    /** Follows the page, which posted [value] of the kind [type]; false if it's about something else. On the engine's thread. */
    fun onPosted(type: String, value: String): Boolean {
        val it = Reader(value)
        when (type) {
            "samples" -> {
                val name = it.word()
                val all = lock.hold { listeners[name] } ?: return true
                val number = it.word().toLong()
                val rate = it.number()
                val data = decodeBase64(it.word())
                // One that was removed by now may have closed its file. Its last call can't be waited for with a lock, as the app may wait for this thread.
                for (one in all) if (lock.hold { listeners[name]?.contains(one) } == true) one.onSamples(data, rate, number)
            }

            "unheard" -> {
                lock.hold { listeners.remove(it.word()) }
                engine.tellProblem("A track gives no samples: ${it.rest()}", isError = true)
            }

            // what it's about comes first, for whoever wants to say it once
            "warn" -> {
                it.line()
                engine.tellProblem(it.rest(), isError = false)
            }

            else -> return false
        }
        return true
    }

    companion object {
        /** What the page calls the sound of the microphone, whichever track has it open */
        const val MICROPHONE = "0/0"
    }
}
