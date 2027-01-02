package io.github.zerodivideerror.imageoverlay

import kotlin.math.roundToInt

/** Exclusive pixel rectangle independent of Android graphics APIs. */
internal data class SourceRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Read only this portion of one source, drawing it into the final page's destination band. */
internal data class JoinedSlice(
    val sourceIndex: Int,
    val source: SourceRect,
    val destTop: Int,
    val destBottom: Int,
)

internal data class JoinedPagePlan(
    val size: PixelSize,
    val slices: List<JoinedSlice>,
)

/**
 * Virtual strip layout, not a bitmap. All cropped sources share a logical width;
 * divide the logical height into pages before any pixel allocation.
 */
internal object JoinedPagePlanner {
    private const val LOGICAL_WIDTH = 1024

    private data class Band(
        val index: Int,
        val crop: SourceRect,
        val start: Int,
        val end: Int,
    )

    /**
     * Calculate a bounded output and gap-free destination bands for the current joined page.
     * Input dimensions must be orientation-correct and validated again at actual decode.
     * Subpixel bands can vanish when sampling a very long strip into one output page.
     */
    fun plan(
        collection: ImageCollection,
        sizes: List<PixelSize>,
        maxSide: Int = 2048,
    ): JoinedPagePlan {
        require(collection.mode == CollectionMode.JOINED && sizes.size == collection.images.size)
        require(maxSide in 1..ImageInputPolicy.MAX_DECODED_SIDE)
        var total = 0
        val bands =
            sizes.mapIndexed { i, size ->
                ImageInputPolicy.checkDimensions(size.width, size.height)
                val b = collection.images[i].crop.bounds(size.width, size.height)
                val crop = SourceRect(b[0], b[1], b[2], b[3])
                val height = ((LOGICAL_WIDTH.toLong() * crop.height + crop.width - 1) / crop.width).toInt().coerceAtLeast(1)
                val band = Band(i, crop, total, total + height)
                total = band.end
                band
            }
        val page = collection.joinedPages.withIndex(collection.pageIndex).bounds(Crop(), LOGICAL_WIDTH, total)
        val top = page[1]
        val bottom = page[3]
        val height = bottom - top
        val output = decodeSize(LOGICAL_WIDTH, height, maxSide)

        /** Map a shared virtual edge to a single destination edge to avoid seams. */
        fun dest(y: Int): Int = ((y - top).toDouble() * output.height / height).roundToInt().coerceIn(0, output.height)
        val slices =
            bands.mapNotNull { band ->
                val start = maxOf(top, band.start)
                val end = minOf(bottom, band.end)
                if (start >= end) return@mapNotNull null
                val destTop = dest(start)
                val destBottom = dest(end)
                if (destTop == destBottom) return@mapNotNull null
                val span = (band.end - band.start).toLong()
                val source = band.crop
                val sourceTop = source.top + ((start - band.start).toLong() * source.height / span).toInt()
                val sourceBottom = source.top + (((end - band.start).toLong() * source.height + span - 1) / span).toInt()
                JoinedSlice(band.index, SourceRect(source.left, sourceTop, source.right, sourceBottom), destTop, destBottom)
            }
        return JoinedPagePlan(output, slices)
    }
}
