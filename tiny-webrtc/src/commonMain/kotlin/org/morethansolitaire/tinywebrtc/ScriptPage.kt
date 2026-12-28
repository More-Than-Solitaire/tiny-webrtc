package org.morethansolitaire.tinywebrtc

import kotlin.jvm.JvmOverloads

/** What happens in a [ScriptPage]; called on any thread, one call at a time */
internal interface ScriptPageListener {
    /** The page's script posted [text] */
    fun onPosted(text: String)

    /** The page couldn't be made, or the system ended it, because of [reason]; nothing comes from it any more */
    fun onGone(reason: String)
}

/** What a [ScriptPage] may do; without any of it, it's a page without an address that can only run its script */
internal class PageSetup @JvmOverloads constructor(
    /** Whether it can play sound without a tap by the user */
    val plays: Boolean = false,
    /** Whether it may open the microphone; web views only let a page with an address do that */
    val microphone: Boolean = false,
    /** Whether it may open the camera, which takes an address too */
    val camera: Boolean = false,
    /** Whether it can open other pages, which show videos */
    val opens: Boolean = false,
    /** Whether it encrypts, which web views only let a page with an address do */
    val encrypts: Boolean = false,
    /** Whether it gives the app samples, which takes an address too */
    val listens: Boolean = false,
) {
    /** The page's address, or null for none */
    val address: String? get() = if (microphone || camera || encrypts || listens) ADDRESS else null

    companion object {
        /** An address nobody can own, as names in `.invalid` never lead anywhere */
        const val ADDRESS = "https://tiny-webrtc.invalid/"
    }
}

/** What records sound or pictures */
internal enum class Device { MICROPHONE, CAMERA }

/** A web page nobody sees, in the system's web view, whose script this library talks to. Any thread may call it. */
internal interface ScriptPage {
    /** Whether it copies the pictures of videos for the app, which takes a worker */
    val copiesPictures: Boolean get() = false

    /** The scripts that this system's web view needs in the page for a connection with [config] besides, or an empty text */
    fun more(config: PeerConfig): String = ""

    /** Loads [html], which can't load anything else and may do what [setup] says, and reports to [listener] until [close] */
    fun load(html: String, setup: PageSetup, listener: ScriptPageListener)

    /** Why the app can't let a page use [device], or null if it can; Android has to be asked before the page is */
    fun refusal(device: Device): String?

    /** Runs [script] in the page, after those before it */
    fun run(script: String)

    /** Has all of the app's pages that are silent for want of a sound output try again at the same time, as web views before Chrome 92 need it; iOS has no such pages */
    fun playSilent() {}

    /** Ends the page in [afterMs], which is how long what it runs has to finish; a later call replaces the time of one before it */
    fun close(afterMs: Long)
}
