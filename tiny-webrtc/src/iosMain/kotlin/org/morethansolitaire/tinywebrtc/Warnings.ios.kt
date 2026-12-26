package org.morethansolitaire.tinywebrtc

import platform.Foundation.NSLog

// what the text has isn't a format, in which a % would read memory that isn't there
internal actual fun logWarning(text: String) = NSLog("%@", "tiny-webrtc: $text")
