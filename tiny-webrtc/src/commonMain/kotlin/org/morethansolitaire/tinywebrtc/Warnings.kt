package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** Tells whoever develops the app, in the device's log, what a connection does otherwise than asked, or slowly. One of these is for one connection. */
internal class Warnings {
    /** What was warned of already */
    private val features = MutableStateFlow(emptySet<String>())

    /** Logs [text], unless this did for the same [feature] before; it mustn't have anything in it that only the users should know */
    fun once(feature: String, text: String) {
        if (feature !in features.getAndUpdate { it + feature }) logWarning(text)
    }
}

/** Writes [text] into the log of the device, as this library's */
internal expect fun logWarning(text: String)
