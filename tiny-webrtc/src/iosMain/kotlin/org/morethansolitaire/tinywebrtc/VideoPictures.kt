package org.morethansolitaire.tinywebrtc

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreImage.CIImage
import platform.CoreVideo.CVBufferSetAttachment
import platform.CoreVideo.CVPixelBufferCreate
import platform.CoreVideo.CVPixelBufferGetBaseAddressOfPlane
import platform.CoreVideo.CVPixelBufferGetBytesPerRowOfPlane
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRefVar
import platform.CoreVideo.CVPixelBufferRelease
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVAttachmentMode_ShouldPropagate
import platform.CoreVideo.kCVImageBufferYCbCrMatrixKey
import platform.CoreVideo.kCVImageBufferYCbCrMatrix_ITU_R_601_4
import platform.CoreVideo.kCVImageBufferYCbCrMatrix_ITU_R_709_2
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarFullRange
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/**
 * The video's pictures while they're collected, until it ends, the right way up and each as large as the video is then. What comes while the collector is busy is left out but for the newest.
 * From iOS 18 on, a picture that needn't be turned has a `pixelBuffer`, with the pixels as they were decoded; before that, they're JPEGs, and fewer. Each is copied out of the web view, which costs
 * much more than showing the video in a [VideoView].
 */
public val VideoTrack.frames: Flow<CIImage>
    get() = flow {
        val copies = Copies("VideoTrack.frames", "VideoView")
        copies.follow(page as VideoWindow.Opener, name)
        copies.use {
            coroutineScope {
                val ending = launch {
                    hasEnded.first { it }
                    copies.end()
                }
                copies.giveTo(this@flow)
                ending.cancel()
            }
        }
    }

/** The pictures of one video that a page copies for an app, which asked for them with [what] and could show them with a [view] instead. Any thread may call this. */
internal class Copies(private val what: String, private val view: String) : AutoCloseable {
    /** The newest one that the app didn't have yet */
    private val pictures = Channel<CIImage>(Channel.CONFLATED)

    /** The page that copies, and what it calls that, or null before [follow] and after [close] */
    private val from = MutableStateFlow<Pair<VideoWindow.Opener, Int>?>(null)

    /** Whether [close] was called */
    private val isClosed = MutableStateFlow(false)

    /** Has [page] copy the video that it calls [name], in place of the one before */
    fun follow(page: VideoWindow.Opener, name: String) {
        page.warnings.once(
            "frames",
            "$what: Each picture is copied out of the web view, which takes more than half a processor core " +
                "for a video of 1280x720. If it's only to be shown, use a $view.",
        )
        val number = page.copyPictures(name) { copy -> picture(copy)?.let(pictures::trySend) }
        from.getAndUpdate { page to number }?.stop()
        // the app can have gone before the page was there
        if (isClosed.value) close()
    }

    /** Gives [collector] each picture until [end] */
    suspend fun giveTo(collector: FlowCollector<CIImage>) {
        for (picture in pictures) {
            // the next one is there by the time the app is done with this one
            from.value?.let { (page, number) -> page.run("copies.next($number)") }
            collector.emit(picture)
        }
    }

    /** There are no more pictures */
    fun end() {
        pictures.close()
    }

    /** Has nothing copied any more */
    override fun close() {
        isClosed.value = true
        from.getAndUpdate { null }?.stop()
    }

    /** Has a page stop copying */
    private fun Pair<VideoWindow.Opener, Int>.stop() = first.stopCopying(second)
}

/**
 * The picture in [copy], which the page made: a JPEG after a line end, or width, height, by how many degrees it's to be turned, whether its colors have the full range and are those of BT.709, and where each
 * of its two planes begins and how long its rows are, and then the bytes. Null if it can't be read.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun picture(copy: String): CIImage? {
    val data = NSData.create(base64EncodedString = copy.substringAfter('\n'), options = 0u) ?: return null
    val about = copy.substringBefore('\n').split(' ').mapNotNull { it.toIntOrNull() }
    if (about.size < 9) return CIImage.imageWithData(data)
    val (width, height, turn, isFull, isBt709) = about
    val from = data.bytes?.reinterpret<ByteVar>() ?: return null
    return memScoped {
        val format = if (isFull == 1) kCVPixelFormatType_420YpCbCr8BiPlanarFullRange else kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        // without this, Metal can't use it
        val options = CFBridgingRetain(mapOf("IOSurfaceProperties" to emptyMap<Any?, Any?>()))
        val made = alloc<CVPixelBufferRefVar>()
        CVPixelBufferCreate(
            null,
            width.convert(),
            height.convert(),
            format,
            options?.reinterpret<cnames.structs.__CFDictionary>() as CFDictionaryRef?,
            made.ptr,
        )
        options?.let { CFRelease(it) }
        val buffer = made.value ?: return null
        CVPixelBufferLockBaseAddress(buffer, 0u)
        for (plane in 0..1) {
            val (offset, stride) = about.drop(5 + plane * 2)
            val to = CVPixelBufferGetBaseAddressOfPlane(buffer, plane.convert())?.reinterpret<ByteVar>()
            val row = CVPixelBufferGetBytesPerRowOfPlane(buffer, plane.convert()).toInt()
            // the second has a pair for each four pixels
            val (rows, length) = if (plane == 0) height to width else (height + 1) / 2 to (width + 1) / 2 * 2
            for (y in 0 until rows) memcpy(to + y * row, from + (offset + y * stride), length.convert())
        }
        CVPixelBufferUnlockBaseAddress(buffer, 0u)
        val matrix = if (isBt709 == 1) kCVImageBufferYCbCrMatrix_ITU_R_709_2 else kCVImageBufferYCbCrMatrix_ITU_R_601_4
        CVBufferSetAttachment(buffer, kCVImageBufferYCbCrMatrixKey, matrix, kCVAttachmentMode_ShouldPropagate)
        val image = CIImage.imageWithCVPixelBuffer(buffer)
        CVPixelBufferRelease(buffer)
        // as EXIF numbers them
        val orientation = mapOf(90 to 6, 180 to 3, 270 to 8)[turn]
        if (orientation == null) image else image.imageByApplyingOrientation(orientation)
    }
}
