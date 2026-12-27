package org.morethansolitaire.tinywebrtc.engine

/** Lets one thread at a time do something, with [hold] */
internal expect class Lock()

/**
 * What [block] returns, which runs while no other thread holds this; the one that does can do it again. It mustn't call the app, which could wait for a
 * thread that waits for this.
 */
internal expect inline fun <T> Lock.hold(block: () -> T): T
