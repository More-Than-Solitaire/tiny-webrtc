package org.morethansolitaire.tinywebrtc.engine

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** That an engine refuses to encrypt below iOS 26.0, naming the floor and the version, and encrypts at or above it — whatever the simulator's own iOS is */
class EngineEncryptionFloorTest {
    @Test
    fun refusesBelow26() {
        for ((major, minor) in listOf(18L to 5L, 25L to 9L)) {
            val refused = assertNotNull(engineCannotEncryptOn(major, minor), "iOS $major.$minor")
            assertTrue("26.0" in refused, refused)
            assertTrue("$major.$minor" in refused, refused)
        }
    }

    @Test
    fun encryptsFrom26() {
        for ((major, minor) in listOf(26L to 0L, 26L to 1L, 27L to 0L)) {
            assertNull(engineCannotEncryptOn(major, minor), "iOS $major.$minor")
        }
    }
}
