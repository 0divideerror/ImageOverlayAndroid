package io.github.zerodivideerror.imageoverlay

import kotlin.math.roundToInt

/** Vertical page boundaries relative to the selected crop, not the scaled preview. */
@ConsistentCopyVisibility
data class PageLayout private constructor(
    val cuts: List<Float>,
    val index: Int,
    val overlapPercent: Int,
) {
    val count: Int get() = cuts.size + 1

    /** Return a copy with the active page index clamped to the existing page range. */
    fun withIndex(next: Int): PageLayout = copy(index = next.coerceIn(0, count - 1))

    /** Return a copy with the shared-band percentage clamped to the supported range. */
    fun withOverlap(percent: Int): PageLayout = copy(overlapPercent = percent.coerceIn(0, MAX_OVERLAP))

    /** Shared band around a boundary, measured relative to the shorter adjacent page. */
    fun overlapBand(cut: Int): Pair<Float, Float> {
        val center = cuts[cut]
        val left = (cuts.getOrNull(cut - 1) ?: 0f)
        val right = (cuts.getOrNull(cut + 1) ?: 1f)
        val half = minOf(center - left, right - center) * overlapPercent / 200f
        return (center - half) to (center + half)
    }

    /** Return the active page's normalized vertical interval including adjacent overlap bands. */
    fun normalizedBounds(): Pair<Float, Float> =
        (if (index == 0) 0f else overlapBand(index - 1).first) to
            (if (index == count - 1) 1f else overlapBand(index).second)

    /** Move a valid divider within its neighbors and minimum spacing; ignore invalid positions. */
    fun moveCut(
        cut: Int,
        position: Float,
    ): PageLayout {
        if (cut !in cuts.indices || !position.isFinite()) return this
        val low = (cuts.getOrNull(cut - 1) ?: 0f) + MIN_GAP
        val high = maxOf(low, (cuts.getOrNull(cut + 1) ?: 1f) - MIN_GAP)
        return copy(cuts = cuts.toMutableList().apply { set(cut, position.coerceIn(low, high)) }.toList())
    }

    /** Convert the active page within the crop to a nonempty pixel rectangle with consistent rounded overlap. */
    fun bounds(
        crop: Crop,
        width: Int,
        height: Int,
    ): IntArray {
        val b = crop.bounds(width, height)
        val h = b[3] - b[1]
        // Images/crops smaller than the requested page count still yield valid, nonempty regions.
        val edges = mutableListOf(0)
        cuts.forEachIndexed { i, fraction ->
            val ideal = (h * fraction.toDouble()).roundToInt()
            val edge =
                if (h >= count) {
                    ideal.coerceIn(edges.last() + 1, h - (count - i - 1))
                } else {
                    ideal.coerceIn(edges.last(), h)
                }
            edges.add(edge)
        }
        edges.add(h)
        // Calculate each shared band once from the rounded pixel edges. The two
        // neighbouring pages use opposite ends of exactly the same band.

        /** Calculate the rounded shared-band height from the shorter of two neighboring pixel pages. */
        fun sharedPixels(boundary: Int): Int {
            val shorter = minOf(edges[boundary] - edges[boundary - 1], edges[boundary + 1] - edges[boundary])
            return (shorter.toDouble() * overlapPercent / 100.0).roundToInt()
        }
        val extraTop = if (index > 0) sharedPixels(index) / 2 else 0
        val extraBottom = if (index < count - 1) sharedPixels(index + 1).let { it - it / 2 } else 0
        val top = (edges[index] - extraTop).coerceIn(0, h - 1)
        val bottom = (edges[index + 1] + extraBottom).coerceIn(top + 1, h)
        return intArrayOf(b[0], b[1] + top, b[2], b[1] + bottom)
    }

    /** Serialize the normalized divider positions as comma-separated values. */
    fun encode(): String = cuts.joinToString(",")

    companion object {
        const val MAX_PAGES = 16
        const val MAX_OVERLAP = 50
        private const val MIN_GAP = .015f

        /** Create a one-to-maximum-page layout of equal heights with the first page selected and no overlap. */
        fun even(count: Int): PageLayout {
            val n = count.coerceIn(1, MAX_PAGES)
            return PageLayout((1 until n).map { it.toFloat() / n }, 0, 0)
        }

        /** Parse and validate persisted boundaries, index, and overlap; fall back to an unsplit layout for invalid boundaries. */
        fun decode(
            encoded: String,
            index: Int,
            overlapPercent: Int = 0,
        ): PageLayout {
            if (encoded.isBlank()) return even(1).withOverlap(overlapPercent)
            val values = encoded.split(",").mapNotNull { it.toFloatOrNull() }
            if (values.size != encoded.split(",").size || values.size >= MAX_PAGES ||
                values.any { !it.isFinite() || it < MIN_GAP || it > 1f - MIN_GAP } ||
                values.zipWithNext().any { (a, b) -> b - a < MIN_GAP - .00001f }
            ) {
                return even(1)
            }
            return PageLayout(values, index.coerceIn(0, values.size), overlapPercent.coerceIn(0, MAX_OVERLAP))
        }
    }
}
