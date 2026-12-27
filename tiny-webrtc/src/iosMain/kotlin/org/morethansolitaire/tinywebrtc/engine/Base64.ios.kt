package org.morethansolitaire.tinywebrtc.engine

import kotlin.io.encoding.Base64

internal actual fun encodeBase64(bytes: ByteArray): String = Base64.encode(bytes)

internal actual fun decodeBase64(text: String): ByteArray = Base64.decode(text)
