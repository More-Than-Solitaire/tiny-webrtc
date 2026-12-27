package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.PeerConnection
import java.io.ByteArrayOutputStream

// The next three are the examples in docs/sharing-the-screen.md, as they're there

/** Sends what's on the screen, until it's cancelled, the user ends it or the connection closes */
fun CoroutineScope.shareScreen(peer: PeerConnection, projection: MediaProjection, width: Int, height: Int, densityDpi: Int): Job {
    val main = Handler(Looper.getMainLooper())
    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    val changes = Channel<Unit>(Channel.CONFLATED)
    reader.setOnImageAvailableListener({ changes.trySend(Unit) }, main)
    lateinit var sharing: Job
    val callback =
        object : MediaProjection.Callback() {
            // the user can end it at any time
            override fun onStop() = sharing.cancel()
        }
    // from Android 14 on, the next line throws without this
    projection.registerCallback(callback, main)
    val display = projection.createVirtualDisplay("call", width, height, densityDpi, 0, reader.surface, null, null)
    sharing =
        launch(Dispatchers.Default) {
            try {
                peer.sendPictures {
                    var jpeg: ByteArray? = null
                    while (jpeg == null) {
                        changes.receive() // nothing comes while nothing on the screen moves
                        jpeg = reader.acquireLatestImage()?.use(::toJpeg)
                    }
                    jpeg
                }
            } finally {
                display?.release()
                reader.close()
                projection.stop()
            }
        }
    return sharing
}

/** An [image] of an [ImageReader] as a JPEG */
fun toJpeg(image: Image): ByteArray {
    val plane = image.planes[0]
    val row = plane.rowStride / plane.pixelStride // can be longer than the picture is wide
    val all = Bitmap.createBitmap(row, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
    val bytes = ByteArrayOutputStream()
    Bitmap.createBitmap(all, 0, 0, image.width, image.height).compress(Bitmap.CompressFormat.JPEG, 80, bytes)
    return bytes.toByteArray()
}

/** Sends the sound other apps play, but not that of the app with the uid [notOf], until it's cancelled or the connection closes; from Android 10 on */
@RequiresApi(29)
@SuppressLint("MissingPermission")
fun CoroutineScope.shareSound(peer: PeerConnection, projection: MediaProjection, notOf: Int = Process.myUid()): Job = launch {
    val sounds =
        AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(notOf) // your own app, which plays the others' voices, and they would hear them again
            .build()
    val format =
        AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(48_000)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
    val recorder = AudioRecord.Builder().setAudioPlaybackCaptureConfig(sounds).setAudioFormat(format).build()
    val blocks = Channel<ShortArray>(5, BufferOverflow.DROP_OLDEST) // what waits longer would make all the rest late
    val reading =
        launch(Dispatchers.IO) {
            recorder.startRecording()
            while (isActive) {
                val block = ShortArray(960) // 20 ms
                if (recorder.read(block, 0, block.size) < 0) break
                blocks.trySend(block)
            }
        }
    // also if the recorder fails; without blocks, sendSound ends too
    reading.invokeOnCompletion {
        recorder.release()
        blocks.cancel()
    }
    val callback =
        object : MediaProjection.Callback() {
            // the user can end it at any time, and there would be silence from then on
            override fun onStop() = reading.cancel()
        }
    projection.registerCallback(callback, Handler(Looper.getMainLooper()))
    try {
        peer.sendSound { blocks.receive() }
    } finally {
        reading.cancel()
    }
}

/** What the user lets the app see, asked on [screen], with the service Android wants meanwhile; an emulator that's told before doesn't ask */
suspend fun projection(screen: Activity): MediaProjection {
    AskActivity.answer = CompletableDeferred()
    screen.startActivity(Intent(screen, AskActivity::class.java))
    val (code, data) = within("the user's answer") { AskActivity.answer.await() }
    ShareService.started = CompletableDeferred()
    screen.startForegroundService(Intent(screen, ShareService::class.java))
    within("the service") { ShareService.started.await() }
    val manager = screen.getSystemService(MediaProjectionManager::class.java)
    return checkNotNull(data?.let { manager.getMediaProjection(code, it) }) { "Android refused" }
}

/** Asks the user whether the app may see the screen; [answer] is the result code and data */
class AskActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(manager.createScreenCaptureIntent(), 1)
    }

    @Deprecated("There's no other way without androidx")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        answer.complete(resultCode to data)
        finish()
    }

    companion object {
        /** Completes once the user answered */
        var answer = CompletableDeferred<Pair<Int, Intent?>>()
    }
}

/** The foreground service Android wants while an app sees the screen */
class ShareService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("call", "Call", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, "call").setSmallIcon(android.R.drawable.ic_menu_share).build()
        startForeground(1, notification)
        started.complete(Unit)
        return START_NOT_STICKY
    }

    companion object {
        /** Completes once it runs in the foreground */
        var started = CompletableDeferred<Unit>()
    }
}
