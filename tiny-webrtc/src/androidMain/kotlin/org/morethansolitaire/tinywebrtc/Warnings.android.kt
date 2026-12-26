package org.morethansolitaire.tinywebrtc

import android.util.Log

internal actual fun logWarning(text: String) {
    Log.w("tiny-webrtc", text)
}
