# Sharing the screen

How an Android app shares its phone's screen and sound with [tiny-webrtc](../README.md). The connection needs `VideoConfig(pictures = true)`, and for the sound `AudioConfig(sound = true)`. It
[hasn't been tried](../README.md#not-tried-yet) with a real phone's screen yet.

## The screen

The app asks the user and runs a foreground service, as [Android's guide](https://developer.android.com/media/grow/media-projection) says. What it then gets goes to `sendPictures`,
also while another app is on the screen:

```kotlin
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

fun toJpeg(image: Image): ByteArray {
    val plane = image.planes[0]
    val row = plane.rowStride / plane.pixelStride // can be longer than the picture is wide
    val all = Bitmap.createBitmap(row, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
    val bytes = ByteArrayOutputStream()
    Bitmap.createBitmap(all, 0, 0, image.width, image.height).compress(Bitmap.CompressFormat.JPEG, 80, bytes)
    return bytes.toByteArray()
}
```

Call it on the main thread. When the phone is turned, the display keeps its size, and what's on it gets smaller, with bars, unless the app resizes the display and
gives it a reader of the new size.

## Its sound

It goes beside the screen, from Android 10 on, with the permission `RECORD_AUDIO` and `AudioConfig(sound = true)`. Android only gives what apps play as media, games or
nothing special, not calls, and an app can forbid it:

```kotlin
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
```

If this phone also plays that sound aloud, a microphone that's on may pick it up, and the others would hear it twice. The web view's echo cancellation probably
doesn't know it, as it's another app's, which hasn't been tried. So use headphones, or stop the microphone meanwhile.

## On iOS

On iOS an app can only send its own screen and sound, as the system stops the web view while another app is in front. To send the screen and the camera at once, use a
connection for each.
