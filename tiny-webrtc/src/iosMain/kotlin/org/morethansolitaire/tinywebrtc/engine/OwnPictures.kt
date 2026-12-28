package org.morethansolitaire.tinywebrtc.engine

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.autoreleasepool
import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.logWarning
import platform.CoreFoundation.CFRetain
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGRectIsEmpty
import platform.CoreGraphics.CGRectIsInfinite
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.CoreImage.CIContext
import platform.CoreImage.CIImage
import platform.CoreImage.JPEGRepresentationOfImage
import platform.Foundation.CFBridgingRelease
import platform.Foundation.base64EncodedStringWithOptions
import platform.ImageIO.kCGImageDestinationLossyCompressionQuality
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create

/**
 * An [image] of the app's own for [RtcVideoSource.draw], which still has to be turned to the right by [rotation] degrees: 0, 90, 180 or 270. It's sent as a JPEG, up to 16 megapixels.
 * @throws IllegalArgumentException if the image has no end, such as one of a single color that wasn't cropped, or nothing in it
 */
@OptIn(ExperimentalForeignApi::class)
@EngineApi
public fun OwnPicture(image: CIImage, rotation: Int = 0): OwnPicture {
    require(!CGRectIsInfinite(image.extent) && !CGRectIsEmpty(image.extent)) { "The image has no size" }
    require(rotation in 0..270 && rotation % 90 == 0) { "rotation must be 0, 90, 180 or 270, and it's $rotation" }
    return Jpeg(image, rotation)
}

/** A worker for [RtcVideoSource.draw] with a queue of its own; one is enough for all sources, and [EngineWorker.end] ends it */
@EngineApi
public fun EngineWorker(): EngineWorker = Queue()

/** How good the pictures are, up to 1; writing is clear with this */
private const val QUALITY = 0.85

/** What makes JPEGs, which costs much to make itself */
private val context by lazy { CIContext() }

/** See [OwnPicture] */
private class Jpeg(image: CIImage, override val rotation: Int) : OwnPicture {
    /** The image, which can hold one of the few buffers that a camera has, or null after [release] */
    private var image: CIImage? = image

    @OptIn(ExperimentalForeignApi::class)
    override fun jpeg(): String? {
        val image = image ?: return null
        val quality = CFBridgingRelease(CFRetain(kCGImageDestinationLossyCompressionQuality))
        val colors = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
        val data = context.JPEGRepresentationOfImage(image, colors, mapOf(quality to QUALITY))
        CGColorSpaceRelease(colors)
        if (data == null) logWarning("iOS made no JPEG of a picture of the app's own, so it isn't sent")
        return data?.base64EncodedStringWithOptions(0u)
    }

    override fun release() {
        image = null
    }
}

/** See [EngineWorker] */
@OptIn(BetaInteropApi::class)
private class Queue : EngineWorker {
    /** Runs one block after another */
    private val queue = dispatch_queue_create("tiny-webrtc.pictures", null)

    /** Guards [hasEnded] */
    private val lock = Lock()

    /** Whether [end] was called */
    private var hasEnded = false

    override fun post(block: Runnable): Boolean = lock.hold {
        // a picture takes much memory, which would stay until the queue has nothing to do
        if (!hasEnded) dispatch_async(queue) { autoreleasepool { block.run() } }
        !hasEnded
    }

    override fun end(): Unit = lock.hold { hasEnded = true }
}
