package org.morethansolitaire.tinywebrtc

/** What happens in a [ScriptPage]; called on any thread, one call at a time */
internal interface ScriptPageListener {
    /** The page's script posted [text] */
    fun onPosted(text: String)

    /** The page couldn't be made, or the system ended it, because of [reason]; nothing comes from it any more */
    fun onGone(reason: String)
}

/** A web page nobody sees, in the system's web view, whose script this library talks to. Any thread may call it. */
internal interface ScriptPage {
    /** Loads [html], which can't load anything else, and reports to [listener] until [close] */
    fun load(html: String, listener: ScriptPageListener)

    /** Runs [script] in the page, after those before it */
    fun run(script: String)

    /** Ends the page, a moment later so what was run last can finish; does nothing the second time */
    fun close()

    companion object {
        /** How long a page has to say goodbye to the other side before it ends, in ms; longer than `shut` in [PeerPage] waits */
        const val CLOSE_DELAY_MS = 500L
    }
}
