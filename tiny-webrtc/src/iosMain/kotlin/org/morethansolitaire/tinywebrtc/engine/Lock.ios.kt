package org.morethansolitaire.tinywebrtc.engine

import platform.Foundation.NSRecursiveLock

internal actual class Lock {
    /** The system's own */
    val lock = NSRecursiveLock()
}

internal actual inline fun <T> Lock.hold(block: () -> T): T {
    lock.lock()
    try {
        return block()
    } finally {
        lock.unlock()
    }
}
