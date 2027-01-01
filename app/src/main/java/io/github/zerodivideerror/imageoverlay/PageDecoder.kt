package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface

data class PageRequest(
    val selection: ImageSelection,
    val crop: Crop,
    val pages: PageLayout,
)

internal data class CollectionRequest(
    val selection: ImageSelection,
    val collection: ImageCollection,
)

/** Validate all sources before accepting a collection or restoring its saved record. */
internal fun checkCollectionReadable(
    context: Context,
    collection: ImageCollection,
) {
    collection.images.forEach { checkImageReadable(context, it.uri) }
}

/** Read orientation-aware image dimensions through the same bounded checked snapshot. */
internal fun collectionImageSize(
    context: Context,
    uri: String,
): PixelSize =
    withCheckedImage(context, uri) { file, format ->
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)?.recycle()
        ImageInputPolicy.checkDimensions(options.outWidth, options.outHeight)
        // Obtain orientation metadata without allocating the full image. The actual
        // decoder validates the resulting aspect ratio before drawing into the output.
        val orientation =
            try {
                ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (
                _: java.io.IOException,
            ) {
                ExifInterface.ORIENTATION_UNDEFINED
            } catch (_: IllegalArgumentException) {
                ExifInterface.ORIENTATION_UNDEFINED
            }
        val rotated =
            orientation in
                listOf(
                    ExifInterface.ORIENTATION_TRANSPOSE,
                    ExifInterface.ORIENTATION_ROTATE_90,
                    ExifInterface.ORIENTATION_TRANSVERSE,
                    ExifInterface.ORIENTATION_ROTATE_270,
                )
        if (!format.accepts(options.outMimeType)) throw ImageRejectedException()
        if (rotated) PixelSize(options.outHeight, options.outWidth) else PixelSize(options.outWidth, options.outHeight)
    }

/** Render one collection page, decoding a single source or just the intersecting joined regions. */
internal fun loadCollectionPage(
    context: Context,
    request: CollectionRequest,
    maxSide: Int = 2048,
): Bitmap {
    val collection = request.collection
    if (collection.mode == CollectionMode.INDIVIDUAL) {
        val (source, pages) = collection.individualPage()
        return loadPage(context, PageRequest(ImageSelection(source.uri, request.selection.revision), source.crop, pages), maxSide)
    }
    val sizes = collection.images.map { collectionImageSize(context, it.uri) }
    val plan = JoinedPagePlanner.plan(collection, sizes, maxSide)
    val buffer = Bitmap.createBitmap(plan.size.width, plan.size.height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(buffer)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (slice in plan.slices) {
            if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Collection cancelled")
            val expected = sizes[slice.sourceIndex]
            val r = slice.source
            // Source aspect can change between header inspection and decode. Reject
            // inconsistent proportions instead of indexing outside the new bitmap.
            val region =
                decodeRegion(context, collection.images[slice.sourceIndex].uri, maxSide) { w, h ->
                    val sx = w.toDouble() / expected.width
                    val sy = h.toDouble() / expected.height
                    if (kotlin.math.abs(sx - sy) > maxOf(1.0 / expected.width, 1.0 / expected.height) * 2) throw ImageRejectedException()
                    val l = (r.left * sx).toInt().coerceIn(0, w - 1)
                    val t = (r.top * sy).toInt().coerceIn(0, h - 1)
                    val right =
                        kotlin.math
                            .ceil(r.right * sx)
                            .toInt()
                            .coerceIn(l + 1, w)
                    val bottom =
                        kotlin.math
                            .ceil(r.bottom * sy)
                            .toInt()
                            .coerceIn(t + 1, h)
                    intArrayOf(l, t, right, bottom)
                }.bitmap
            try {
                canvas.drawBitmap(region, null, Rect(0, slice.destTop, plan.size.width, slice.destBottom), paint)
            } finally {
                region.recycle()
            }
        }
        return checkedDecodedBitmap(buffer, maxSide)
    } catch (e: Throwable) {
        if (!buffer.isRecycled) buffer.recycle()
        throw e
    }
}

data class DecodedRegion(
    val bitmap: Bitmap,
    val region: PreviewRegion,
)

/**
 * Decode only the current page from the original whenever the format supports region decoding.
 * @param request snapshot of the source selection, crop and page layout.
 * @param maxSide upper bound for either decoded pixel dimension.
 * @return software bitmap owned by the caller.
 */
fun loadPage(
    context: Context,
    request: PageRequest,
    maxSide: Int = 2048,
): Bitmap = decodeRegion(context, request.selection.uri, maxSide) { w, h -> request.pages.bounds(request.crop, w, h) }.bitmap

/** Decode the requested normalized viewport region at a bounded preview resolution. */
fun loadPreviewRegion(
    context: Context,
    selection: ImageSelection,
    region: PreviewRegion,
): DecodedRegion = decodeRegion(context, selection.uri, 1536) { w, h -> region.bounds(w, h) }

/** Prefer sampled region decoding; fall back to bounded, orientation-aware ImageDecoder cropping for unsupported or rotated sources. */
@Suppress("DEPRECATION")
private fun decodeRegion(
    context: Context,
    sourceUri: String,
    maxSide: Int,
    bounds: (Int, Int) -> IntArray,
): DecodedRegion =
    withCheckedImage(context, sourceUri) { file, format ->
        // The region decoder and EXIF parser only receive the checked snapshot.
        // ImageDecoder handles orientation and formats without region decoding.
        val regionCapable = format == ImageFormat.JPEG || format == ImageFormat.PNG || format == ImageFormat.WEBP
        val orientation =
            if (regionCapable) {
                try {
                    ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                } catch (e: java.io.IOException) {
                    ExifInterface.ORIENTATION_UNDEFINED
                }
            } else {
                ExifInterface.ORIENTATION_UNDEFINED
            }
        if (regionCapable && (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED)) {
            val region =
                try {
                    val reader = BitmapRegionDecoder.newInstance(file.absolutePath, false)
                    if (reader == null) {
                        null
                    } else {
                        try {
                            ImageInputPolicy.checkDimensions(reader.width, reader.height)
                            val b = bounds(reader.width, reader.height)
                            val sample = regionSample(b[2] - b[0], b[3] - b[1], maxSide)
                            val decoded =
                                reader.decodeRegion(
                                    Rect(b[0], b[1], b[2], b[3]),
                                    BitmapFactory.Options().apply {
                                        inSampleSize = sample
                                        inPreferredConfig = Bitmap.Config.ARGB_8888
                                    },
                                )
                            decoded?.let {
                                DecodedRegion(
                                    checkedDecodedBitmap(it, maxSide),
                                    PreviewRegion.fromBounds(b, reader.width, reader.height),
                                )
                            }
                        } finally {
                            reader.recycle()
                        }
                    }
                } catch (
                    e: ImageRejectedException,
                ) {
                    throw e
                } catch (
                    e: java.io.IOException,
                ) {
                    null
                } catch (
                    e: IllegalArgumentException,
                ) {
                    null
                } catch (e: RuntimeException) {
                    if (e is SecurityException) throw e else null
                }
            if (region != null) return@withCheckedImage region
        }
        var decodedBounds = PreviewRegion(0f, 0f, 1f, 1f)
        val decoded =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val size = configureImageDecoder(decoder, info, format, maxSide)
                val b = bounds(size.width, size.height)
                decodedBounds = PreviewRegion.fromBounds(b, size.width, size.height)
                decoder.setCrop(Rect(b[0], b[1], b[2], b[3]))
            }
        DecodedRegion(checkedDecodedBitmap(decoded, maxSide), decodedBounds)
    }

/** Return a power-of-two sample factor whose rounded-up dimensions fit the maximum side. */
fun regionSample(
    width: Int,
    height: Int,
    maxSide: Int,
): Int {
    require(width > 0 && height > 0 && maxSide > 0)
    val largest = maxOf(width, height).toLong()
    var sample = 1
    // Use a power of two, rounding the resulting region up to bound either axis.
    while ((largest + sample - 1) / sample > maxSide && sample < (1 shl 30)) sample *= 2
    return sample
}
