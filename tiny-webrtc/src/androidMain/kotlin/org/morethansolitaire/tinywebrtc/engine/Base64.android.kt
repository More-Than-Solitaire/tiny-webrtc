package org.morethansolitaire.tinywebrtc.engine

import android.util.Base64

internal actual fun encodeBase64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

internal actual fun decodeBase64(text: String): ByteArray = Base64.decode(text, Base64.DEFAULT)
