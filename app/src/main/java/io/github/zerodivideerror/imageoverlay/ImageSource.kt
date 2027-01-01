package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.locks.ReentrantLock

private val imageDecodeLock = ReentrantLock()
private const val SNAPSHOT_PREFIX = "imageoverlay-input-"

/** Accept SAF content URIs; permit only private synthetic files in debuggable builds. */
internal fun checkedImageUri(
    context: Context,
    source: String,
): Uri {
    val uri = Uri.parse(source)
    if (uri.scheme == "content" && !uri.authority.isNullOrBlank()) return uri
    if (uri.scheme == "file" && (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
        uri.authority.isNullOrEmpty()
    ) {
        val path = uri.path ?: throw ImageRejectedException()
        val file = File(path).canonicalFile
        if (file.path.startsWith(context.filesDir.canonicalPath + File.separator)) {
            if (!file.isFile) throw FileNotFoundException("Image no longer available")
            return Uri.fromFile(file)
        }
    }
    throw ImageRejectedException()
}

/**
 * Take a bounded private snapshot before any native decoder sees the input.
 * Header checks and all decoders operate on the exact same bytes, even if an external provider changes its data.
 * The snapshot is transient, allocated under the app cache directory and deleted on all normal/error exits.
 */
internal fun <T> withCheckedImage(
    context: Context,
    source: String,
    action: (File, ImageFormat) -> T,
): T {
    val uri = checkedImageUri(context, source)
    imageDecodeLock.lockInterruptibly()
    try {
        // At most one snapshot exists in this process; clean up a previous process death.
        context.cacheDir.listFiles()?.filter { it.name.startsWith(SNAPSHOT_PREFIX) }?.forEach {
            if (!it.delete() && it.exists()) throw ImageRejectedException()
        }
        val snapshot = File.createTempFile(SNAPSHOT_PREFIX, ".tmp", context.cacheDir)
        try {
            val afd =
                context.contentResolver.openAssetFileDescriptor(uri, "r")
                    ?: throw FileNotFoundException("Image no longer available")
            val format =
                afd.use { descriptor ->
                    ImageInputPolicy.checkLength(descriptor.length)
                    descriptor.createInputStream().use { input ->
                        snapshot.outputStream().use { output -> ImageInputPolicy.copy(input, output) }
                    }
                }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(snapshot.absolutePath, options)?.recycle()
            ImageInputPolicy.checkDimensions(options.outWidth, options.outHeight)
            if (!format.accepts(options.outMimeType)) throw ImageRejectedException()
            return action(snapshot, format)
        } finally {
            snapshot.delete()
        }
    } finally {
        imageDecodeLock.unlock()
    }
}

/** Recheck dimensions and format at ImageDecoder's header callback, before pixel allocation. */
internal fun configureImageDecoder(
    decoder: ImageDecoder,
    info: ImageDecoder.ImageInfo,
    format: ImageFormat,
    maxSide: Int,
): PixelSize {
    ImageInputPolicy.checkDimensions(info.size.width, info.size.height)
    if (!format.accepts(info.mimeType) || maxSide !in 1..ImageInputPolicy.MAX_DECODED_SIDE) {
        throw ImageRejectedException()
    }
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
    decoder.setOnPartialImageListener { false }
    val size = decodeSize(info.size.width, info.size.height, maxSide)
    if (size.width != info.size.width || size.height != info.size.height) {
        decoder.setTargetSize(size.width, size.height)
    }
    return size
}

/** Return a bounded bitmap or recycle it before rejecting an unexpected decoder output. */
internal fun checkedDecodedBitmap(
    bitmap: Bitmap,
    maxSide: Int,
): Bitmap {
    if (bitmap.width !in 1..maxSide || bitmap.height !in 1..maxSide ||
        bitmap.allocationByteCount.toLong() > maxSide.toLong() * maxSide * 8
    ) {
        bitmap.recycle()
        throw ImageRejectedException()
    }
    return bitmap
}
