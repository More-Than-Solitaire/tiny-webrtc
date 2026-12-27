package org.morethansolitaire.tinywebrtc.engine

// Kotlin's own brings more than 1 KB into an app that has it nowhere else, and Android has one

/** [bytes] as Base64, without line breaks */
internal expect fun encodeBase64(bytes: ByteArray): String

/** The bytes in [text], which is Base64 */
internal expect fun decodeBase64(text: String): ByteArray
