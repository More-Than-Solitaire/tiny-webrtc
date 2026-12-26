package org.morethansolitaire.tinywebrtc

import platform.Foundation.NSLog

// NSLog takes it for a format, in which a % would read an argument that isn't there; Kotlin would hand one over as a C string, which %@ can't read
internal actual fun logWarning(text: String) = NSLog("tiny-webrtc: $text".replace("%", "%%"))
