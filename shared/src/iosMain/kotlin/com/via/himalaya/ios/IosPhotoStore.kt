package com.via.himalaya.ios

import com.via.himalaya.domain.PhotoStore
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shrinks the photos of places users add, and keeps them in the app's Documents
 * until they have been sent - the iOS twin of Android's AndroidPhotoStore.
 *
 * [prepare]'s source is a file path: Swift writes the camera's or the picker's
 * image to the temporary folder and passes that. The temporary file is removed
 * once the copy exists.
 *
 * The path handed back is relative to Documents ("custom_poi_photos/<id>.jpg"):
 * iOS may move the app's folder when the app is updated, and a place still
 * waiting to upload must find its photo afterwards.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosPhotoStore : PhotoStore {

    private companion object {
        const val DIRECTORY = "custom_poi_photos"

        /** As Android: plenty to read a campsite from, a fraction of a 12 MP original. */
        const val MAX_EDGE_PX = 1600.0

        /** A shrunk photo should land well under this; the server's ceiling is 2 MB. */
        const val TARGET_BYTES = 1_000_000uL

        /** Tried in order until the picture fits. */
        val QUALITY_STEPS = doubleArrayOf(0.85, 0.75, 0.65, 0.55)
    }

    override suspend fun prepare(sourceUri: String, id: String): String? = withContext(Dispatchers.IO) {
        val sourcePath = sourceUri.removePrefix("file://")
        try {
            val image = UIImage.imageWithContentsOfFile(sourcePath) ?: return@withContext null
            val jpeg = encode(redraw(image)) ?: return@withContext null

            NSFileManager.defaultManager.createDirectoryAtPath(
                absolute(DIRECTORY), withIntermediateDirectories = true, attributes = null, error = null
            )
            val target = "$DIRECTORY/$id.jpg"
            if (!jpeg.writeToFile(absolute(target), atomically = true)) return@withContext null

            if (sourcePath.startsWith(NSTemporaryDirectory())) {
                NSFileManager.defaultManager.removeItemAtPath(sourcePath, error = null)
            }
            target
        } catch (e: Exception) {
            println("IosPhotoStore: could not prepare the photo: ${e.message}")
            null
        }
    }

    override suspend fun read(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val data = NSData.dataWithContentsOfFile(absolute(path)) ?: return@withContext null
        val size = data.length.toInt()
        if (size == 0) return@withContext ByteArray(0)
        ByteArray(size).also { bytes ->
            bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        }
    }

    override suspend fun delete(path: String) {
        withContext(Dispatchers.IO) {
            NSFileManager.defaultManager.removeItemAtPath(absolute(path), error = null)
        }
    }

    /**
     * Draws the picture afresh at no more than [MAX_EDGE_PX] on its long side.
     * Drawing applies the photo's orientation, so it comes out upright, and the
     * result is pixels only: no EXIF, so no camera model and no GPS position.
     * Scale 1, so the size is in pixels, not in screen points.
     */
    private fun redraw(image: UIImage): UIImage {
        val (width, height) = image.size.useContents { width to height }
        val scale = image.scale
        val pixelW = width * scale
        val pixelH = height * scale
        val factor = minOf(1.0, MAX_EDGE_PX / max(pixelW, pixelH))
        val outW = (pixelW * factor).roundToInt().coerceAtLeast(1).toDouble()
        val outH = (pixelH * factor).roundToInt().coerceAtLeast(1).toDouble()

        val format = UIGraphicsImageRendererFormat.defaultFormat().apply {
            this.scale = 1.0
            opaque = true
        }
        val renderer = UIGraphicsImageRenderer(size = CGSizeMake(outW, outH), format = format)
        return renderer.imageWithActions { _ ->
            image.drawInRect(CGRectMake(0.0, 0.0, outW, outH))
        }
    }

    private fun encode(image: UIImage): NSData? {
        var last: NSData? = null
        for (quality in QUALITY_STEPS) {
            val data = UIImageJPEGRepresentation(image, quality) ?: return null
            last = data
            if (data.length <= TARGET_BYTES) break
        }
        return last
    }

    /** A path from [prepare] in today's Documents; an absolute one is taken as it is. */
    private fun absolute(path: String): String =
        if (path.startsWith("/")) path else documentsDirectory() + "/" + path

    private fun documentsDirectory(): String =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
}
