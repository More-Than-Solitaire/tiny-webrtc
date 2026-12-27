package org.morethansolitaire.tinywebrtc.engine

import platform.Foundation.NSUUID

internal actual fun newId(): String = NSUUID().UUIDString.lowercase()
