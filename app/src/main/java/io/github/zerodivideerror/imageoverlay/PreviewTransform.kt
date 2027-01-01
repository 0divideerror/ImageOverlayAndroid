package io.github.zerodivideerror.imageoverlay

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Viewport coordinates are centered on the preview. A zoom never changes the
 * underlying normalized crop or page boundaries.
 */
data class PreviewTransform(
    val zoom: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
) {
    /** Clamp the viewport offset so panning cannot expose areas past the scaled image edges. */
    fun constrained(
        baseW: Float,
        baseH: Float,
        viewW: Float,
        viewH: Float,
    ): PreviewTransform {
        val maxX = ((baseW * zoom - viewW) / 2).coerceAtLeast(0f)
        val maxY = ((baseH * zoom - viewH) / 2).coerceAtLeast(0f)
        return copy(x = x.coerceIn(-maxX, maxX), y = y.coerceIn(-maxY, maxY))
    }

    /** Scale around the gesture anchor and translate within the available viewport; ignore invalid scale factors. */
    fun gesture(
        factor: Float,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        baseW: Float,
        baseH: Float,
        viewW: Float,
        viewH: Float,
    ): PreviewTransform {
        if (!factor.isFinite() || factor <= 0f) return this
        val next = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val ratio = next / zoom
        return PreviewTransform(next, toX - (fromX - x) * ratio, toY - (fromY - y) * ratio)
            .constrained(baseW, baseH, viewW, viewH)
    }

    companion object {
        const val MAX_ZOOM = 32f
    }
}

data class PreviewRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    /** Convert this normalized viewport region into a positive pixel rectangle using outward rounding. */
    fun bounds(
        w: Int,
        h: Int,
    ): IntArray {
        require(w > 0 && h > 0)
        val l = floor(left.toDouble() * w).toInt().coerceIn(0, w - 1)
        val t = floor(top.toDouble() * h).toInt().coerceIn(0, h - 1)
        val r = ceil(right.toDouble() * w).toInt().coerceIn(l + 1, w)
        val b = ceil(bottom.toDouble() * h).toInt().coerceIn(t + 1, h)
        return intArrayOf(l, t, r, b)
    }

    companion object {
        /** Normalize a source-pixel rectangle using the original image dimensions. */
        fun fromBounds(
            b: IntArray,
            w: Int,
            h: Int,
        ): PreviewRegion = PreviewRegion(b[0].toFloat() / w, b[1].toFloat() / h, b[2].toFloat() / w, b[3].toFloat() / h)

        /** Compute the visible normalized source region with twelve percent overscan to reduce blur during panning. */
        fun visible(
            imageLeft: Float,
            imageTop: Float,
            imageW: Float,
            imageH: Float,
            viewW: Float,
            viewH: Float,
        ): PreviewRegion {
            // Overscan reduces visible blur when the user starts the next pan.
            val marginX = viewW * .12f
            val marginY = viewH * .12f
            return PreviewRegion(
                ((-marginX - imageLeft) / imageW).coerceIn(0f, 1f),
                ((-marginY - imageTop) / imageH).coerceIn(0f, 1f),
                ((viewW + marginX - imageLeft) / imageW).coerceIn(0f, 1f),
                ((viewH + marginY - imageTop) / imageH).coerceIn(0f, 1f),
            )
        }
    }
}

/** Map edge taps and decisive horizontal swipes in dp to at most one source change. */
internal fun previewStep(
    fraction: Float,
    dx: Float,
    dy: Float,
    tap: Boolean,
    canSwipe: Boolean,
): Int =
    when {
        tap && fraction <= .25f -> -1
        tap && fraction >= .75f -> 1
        tap || !canSwipe || kotlin.math.abs(dx) < 48f || kotlin.math.abs(dx) <= kotlin.math.abs(dy) * 1.5f -> 0
        dx < 0 -> 1
        else -> -1
    }
