package org.morethansolitaire.tinywebrtc.engine

import java.util.UUID

internal actual fun newId(): String = UUID.randomUUID().toString()
