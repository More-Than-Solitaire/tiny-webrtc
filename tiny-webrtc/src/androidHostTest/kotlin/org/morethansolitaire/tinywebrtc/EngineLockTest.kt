package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.EngineThread
import org.morethansolitaire.tinywebrtc.engine.OwnPicture
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tests that the engine holds no lock while it calls the app, which could wait for another thread of its own there */
class EngineLockTest {
    /** A page that does nothing */
    private class FakePage : ScriptPage {
        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) = listener.onPosted("ready")

        override fun refusal(device: Device): String? = null

        override fun run(script: String) = Unit

        override fun close(afterMs: Long) = Unit
    }

    /** A thread that never comes to anything, so that each picture waits until something takes its place */
    private object Busy : EngineThread {
        override fun post(block: Runnable): Boolean = true

        override fun call(block: Runnable) = block.run()

        override fun postDelayed(block: Runnable, delayMs: Long) = Unit

        override fun cancel(block: Runnable) = Unit

        override fun end() = Unit
    }

    /** An engine that tells nobody anything */
    private val engine =
        RtcEngine(
            { FakePage() },
            Busy,
            object : RtcEngine.Events {
                override fun onMicrophone(isOpen: Boolean) = Unit

                override fun onMicrophoneRefused(reason: String) = Unit

                override fun onMicrophoneLost(reason: String) = Unit

                override fun onShown(number: Int, width: Int, height: Int) = Unit

                override fun onCodecs() = Unit

                override fun onProblem(text: String, isError: Boolean) = Unit
            },
        )

    /** Where the pictures come from */
    private val source: RtcVideoSource = engine.source()

    /** Whether another thread could use the source while each picture was released */
    private val wasFree = mutableListOf<Boolean>()

    /** A picture that waits for another thread while it's released, as an app's own may */
    private inner class Picture : OwnPicture {
        override val rotation = 0

        override fun jpeg(): String? = null

        override fun release() {
            val other =
                thread(isDaemon = true) {
                    source.limit(1, 1, 1)
                    source.isDrawing
                }
            other.join(2_000)
            wasFree += !other.isAlive
        }
    }

    @Test
    fun aPictureIsReleasedWithNothingLocked() {
        // the second takes the place of the first
        repeat(2) { source.draw(Picture(), Busy) }
        source.draws(false)
        // too late
        source.draw(Picture(), Busy)
        source.draws(true)
        source.draw(Picture(), Busy)
        val camera =
            object : RtcVideoSource.CameraListener {
                override fun onOpen(start: Int) = Unit

                override fun onFrames(start: Int) = Unit

                override fun onRefused(start: Int, reason: String) = Unit

                override fun onLost(start: Int, reason: String) = Unit

                override fun onClosed() = Unit
            }
        source.start("0", isFront = false, 1, 1, 1, camera)
        assertEquals(List(4) { true }, wasFree)
    }
}
