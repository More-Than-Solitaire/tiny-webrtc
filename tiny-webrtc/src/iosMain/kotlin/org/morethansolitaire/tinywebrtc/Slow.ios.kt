package org.morethansolitaire.tinywebrtc

import platform.Foundation.NSLog

// the first argument of NSLog is a format
internal actual fun logWarning(text: String) = NSLog("tiny-webrtc: " + text.replace("%", "%%"))
