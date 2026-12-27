package org.morethansolitaire.tinywebrtc.engine

internal actual class Lock

internal actual inline fun <T> Lock.hold(block: () -> T): T = synchronized(this, block)
