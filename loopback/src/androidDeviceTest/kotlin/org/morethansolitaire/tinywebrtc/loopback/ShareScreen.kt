package org.morethansolitaire.tinywebrtc.loopback

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.PeerConnection
import java.io.ByteArrayOutputStream

// The next two are the example in README.md, as it's there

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

/** Asks the user whether the app may see the screen; [answer] is the result code and data */
class AskActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(android.media.projection.MediaProjectionManager::class.java)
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
