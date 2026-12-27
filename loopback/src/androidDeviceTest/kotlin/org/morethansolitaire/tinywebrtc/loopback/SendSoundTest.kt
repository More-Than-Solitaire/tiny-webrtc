package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** [SendSoundTests] in the device's WebView, which plays nothing. The microphone is only used on emulators, where it's made up. */
class SendSoundTest {
    /** Opens the screen that the app leaves */
    @get:Rule
    val screens = Screens()

    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The tests, with the library under test */
    private val tests = SendSoundTests(TinyWebRtc(instrumentation.targetContext))

    @Test
    fun sendsSoundAtAnyRate() = inWebPage { tests.sendsSoundAtAnyRate(it) }

    @Test
    fun sendsDialTones() = inWebPage { tests.sendsDialTones(it) }

    @Test
    fun sendsDialTonesOfTheRightLength() = inWebPage { tests.sendsDialTonesOfTheRightLength(it) }

    @Test
    fun sendsDialTonesAfterAPause() = inWebPage { tests.sendsDialTonesAfterAPause(it) }

    @Test
    fun sendsDialTonesBesideSound() = inWebPage { tests.sendsDialTonesBesideSound(it) }

    @Test
    fun refusesDialTonesWithoutAnOutput() = inWebPage { tests.refusesDialTonesWithoutAnOutput(it) }

    @Test
    fun waitsForASoundOutput() = inWebPage { tests.waitsForASoundOutput(it) }

    @Test
    fun sendsWithTheCodecItLikes() = inWebPage { tests.sendsWithTheCodecItLikes(it) }

    @Test
    fun goesOnInTheBackground() {
        screens.activity()
        inWebPage { tests.goesOnInTheBackground(it, leave = { screens.leave() }) }
    }

    @Test
    fun goesOnBesideTheMicrophone() {
        assumeTrue("It's a real device", Build.HARDWARE in setOf("ranchu", "goldfish"))
        // Android before 9 has it from the installation
        if (Build.VERSION.SDK_INT >= 28) {
            instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.RECORD_AUDIO)
        }
        inWebPage { tests.goesOnBesideTheMicrophone(it) }
    }

    @Test
    fun goesWithPictures() {
        val bytes = ByteArrayOutputStream()
        Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, bytes)
        inWebPage { page -> tests.goesWithPictures(page, isOneStream = webViewVersion() >= 76) { bytes.toByteArray() } }
    }

    /**
     * The example of docs/sharing-the-screen.md with a tone of this app, on an emulator, as a phone's sound is somebody's: it's heard if another app is left out, also
     * beside the screen, and not if this one is
     */
    @Test
    fun sharesTheSoundOfTheScreen() {
        assumeTrue("It's somebody's screen", Build.HARDWARE in setOf("ranchu", "goldfish"))
        assumeTrue("It's there from Android 10 on", Build.VERSION.SDK_INT >= 29)
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("appops set ${context.packageName} PROJECT_MEDIA allow"),
        ).use { it.readBytes() }
        val screen = screens.activity()
        val player = playingATone()
        try {
            inWebPage { page ->
                val projection = projection(screen)
                tests.shares(
                    page,
                    start = { peer, isHeard ->
                        // the first app's, which plays nothing
                        if (isHeard) shareSound(peer, projection, notOf = Process.FIRST_APPLICATION_UID) else shareSound(peer, projection)
                    },
                    // as the user does from the status bar
                    end = { projection.stop() },
                )
            }
        } finally {
            player.release()
            context.stopService(Intent(context, ShareService::class.java))
        }
    }

    /** Plays a tone at 1000 Hz aloud, as another app would a video */
    private fun playingATone(): AudioTrack {
        val tone = ShortArray(48_000) { (sin(2 * PI * 1000 * it / 48_000) * 9_830).toInt().toShort() }
        val format = AudioFormat.Builder().setEncoding(
            AudioFormat.ENCODING_PCM_16BIT,
        ).setSampleRate(48_000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(format.build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(2 * tone.size)
            .build()
            .apply {
                write(tone, 0, tone.size)
                setLoopPoints(0, tone.size, -1)
                play()
            }
    }

    @Test
    fun hasBitsForMusic() {
        assumeWebView(80, "doesn't say how much of what it sends gets lost")
        inWebPage { tests.hasBitsForMusic(it) }
    }

    @Test
    fun refusesWhatIsNoSound() = inWebPage { tests.refusesWhatIsNoSound(it) }

    @Test
    fun endsWithTheConnection() = inWebPage { tests.endsWithTheConnection(it) }

    @Test
    fun endsBeforeTheLastMessage() = inWebPage { tests.endsBeforeTheLastMessage(it) }

    @Test
    fun isRefusedIfNobodyListens() {
        assumeWebView(72, "takes audio nobody asked for, so the other side can't tell")
        runBlocking { tests.isRefusedIfNobodyListens() }
    }
}
