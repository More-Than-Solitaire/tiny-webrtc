package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.Runnable

/** Does what it's given, one after another */
@EngineApi
public interface EngineWorker {
    /** Runs [block] after everything before it; false if this has ended, and then it never runs */
    public fun post(block: Runnable): Boolean

    /** Ends it once it has done what it was given so far */
    public fun end()
}

/** Where the engine tells an app what happens, one call after another. The app brings it, so that its own calls can be among them. */
@EngineApi
public interface EngineThread : EngineWorker {
    /** Runs [block], and returns once that's done: at once if this is called on it, and after everything before it otherwise. If it has ended, nothing runs. */
    public fun call(block: Runnable)

    /** Runs [block] in [delayMs], unless it's [cancel]led before */
    public fun postDelayed(block: Runnable, delayMs: Long)

    /** Takes back [block] from [postDelayed], if it hasn't run yet */
    public fun cancel(block: Runnable)
}

/** The app's main thread, for an engine that tells everything there. Its [EngineThread.end] does nothing. */
@EngineApi
public expect fun mainThread(): EngineThread
