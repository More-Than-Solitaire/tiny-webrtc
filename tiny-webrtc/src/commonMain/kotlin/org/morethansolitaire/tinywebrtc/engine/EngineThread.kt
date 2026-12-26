package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.Runnable

/** Where the engine tells an app what happens, one call after another. The app brings it, so that its own calls can be among them. */
internal interface EngineThread {
    /** Runs [block] after everything before it; false if this has ended, and then it never runs */
    fun post(block: Runnable): Boolean

    /** Ends it once it has done what it was given so far */
    fun end()
}
