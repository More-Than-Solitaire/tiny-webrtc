package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** Warns the app's developer in the device's log about what works but is slow; one for each connection */
internal class Slow {
    /** What it has warned about */
    private val told = MutableStateFlow(emptySet<String>())

    /** Says that [feature] is slow, [why], and what to use [instead], once for each feature */
    fun warn(feature: String, why: String, instead: String) {
        if (feature !in told.getAndUpdate { it + feature }) logWarning("$feature: $why $instead")
    }
}

/** Writes [text] into the device's log, as a warning of tiny-webrtc */
internal expect fun logWarning(text: String)
