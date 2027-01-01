package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Displays the entire source, with an editable crop rectangle in source coordinates. */
class CropPreview(
    context: Context,
) : View(context) {
    private val palette = AppTheme.palette(context)
    var navigationEnabled = false
    var onNavigate: (Int) -> Unit = {}
    var onRemove: () -> Unit = {}
    private var tapCandidate = false
    private val touchSlop =
        android.view.ViewConfiguration
            .get(context)
            .scaledTouchSlop
    var onCropCommitted: (Crop) -> Unit = {}
    var onPagesCommitted: (PageLayout) -> Unit = {}
    var onViewportChanged: (PreviewRegion?) -> Unit = {}
    var onZoomChanged: (Float) -> Unit = {}
    private var transform = PreviewTransform()
    private var tile: DecodedRegion? = null
    private var baseW = 0f
    private var baseH = 0f
    private var multiGesture = false
    private var pinching = false
    private var panSingle = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 1f
    private var pages = PageLayout.even(1)
    private var startPages = pages
    private var activeCut = -1
    private var bitmap: Bitmap? = null
    private var emptySelectionEnabled = false
    private var crop = Crop()
    private var opacity = 1f
    private val image = RectF()
    private val frame = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var handle: CropHandle? = null
    private var startCrop = Crop()
    private var startX = 0f
    private var startY = 0f

    init {
        contentDescription = context.getString(R.string.crop_preview)
        isClickable = true
    }

    /** Bind the image and normalized edits; reset the viewport only when the source bitmap changes. */
    fun setImage(
        source: Bitmap?,
        current: Crop,
        alpha: Float,
        layout: PageLayout = PageLayout.even(1),
        canPick: Boolean = false,
    ) {
        emptySelectionEnabled = canPick && source == null
        contentDescription = context.getString(if (emptySelectionEnabled) R.string.pick_preview else R.string.crop_preview)
        isClickable = emptySelectionEnabled || source != null
        if (bitmap !== source) {
            bitmap = source
            resetZoom()
        }
        crop = current.normalized()
        pages = layout
        opacity = alpha.coerceIn(.1f, 1f)
        invalidate()
    }

    /** Zoom around the preview center and request a sharper tile for the resulting viewport. */
    fun zoomBy(factor: Float) {
        viewportGesture(factor, width / 2f, height / 2f, width / 2f, height / 2f)
        requestVisibleTile()
    }

    /** Restore fit-to-view scale and pan, discard the tile, and notify viewport listeners. */
    fun resetZoom() {
        transform = PreviewTransform()
        tile = null
        onZoomChanged(1f)
        onViewportChanged(null)
        invalidate()
    }

    /** Replace the optional high-resolution region and schedule a redraw. */
    fun setTile(region: DecodedRegion?) {
        tile = region
        invalidate()
    }

    /** Request the visible source region when zoomed in; clear the tile at fit scale. */
    private fun requestVisibleTile() {
        if (transform.zoom <= 1.01f || !layoutImage()) {
            tile = null
            onViewportChanged(null)
            invalidate()
            return
        }
        onViewportChanged(
            PreviewRegion.visible(
                image.left,
                image.top,
                image.width(),
                image.height(),
                width.toFloat(),
                height.toFloat(),
            ),
        )
    }

    /** Apply a scale and pan around the gesture anchor in view coordinates. */
    private fun viewportGesture(
        factor: Float,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
    ) {
        if (!layoutImage()) return
        val pad = dp(18).toFloat()
        transform =
            transform.gesture(
                factor,
                fromX - width / 2f,
                fromY - height / 2f,
                toX - width / 2f,
                toY - height / 2f,
                baseW,
                baseH,
                width - 2 * pad,
                height - 2 * pad,
            )
        onZoomChanged(transform.zoom)
        invalidate()
    }

    /** Calculate fitted image and crop-frame rectangles; return false for unavailable images or insufficient view size. */
    private fun layoutImage(): Boolean {
        val source = bitmap ?: return false
        if (source.isRecycled || width <= dp(36) || height <= dp(36)) return false
        val pad = dp(18).toFloat()
        val scale = min((width - 2 * pad) / source.width, (height - 2 * pad) / source.height)
        baseW = source.width * scale
        baseH = source.height * scale
        transform = transform.constrained(baseW, baseH, width - 2 * pad, height - 2 * pad)
        val w = baseW * transform.zoom
        val h = baseH * transform.zoom
        val cx = width / 2f + transform.x
        val cy = height / 2f + transform.y
        image.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        frame.set(
            image.left + crop.left * w,
            image.top + crop.top * h,
            image.right - crop.right * w,
            image.bottom - crop.bottom * h,
        )
        return !image.isEmpty
    }

    /** Convert density-independent dimensions to physical pixels. */
    private fun dp(n: Int) = context.dp(n)

    /** Draw the source, overlay shading, crop handles, page dividers, and any decoded detail tile. */
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!layoutImage()) {
            paint.color = palette.accent
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = dp(15).toFloat()
            paint.style = Paint.Style.FILL
            canvas.drawText(
                context.getString(if (emptySelectionEnabled) R.string.pick_preview else R.string.preview_unavailable),
                width / 2f,
                height / 2f,
                paint,
            )
            return
        }
        val source = bitmap ?: return
        paint.style = Paint.Style.FILL
        paint.alpha = 255
        canvas.drawBitmap(source, null, image, paint)
        tile?.let { detail ->
            val b = detail.region
            if (!detail.bitmap.isRecycled) {
                canvas.drawBitmap(
                    detail.bitmap,
                    null,
                    RectF(
                        image.left + b.left * image.width(),
                        image.top + b.top * image.height(),
                        image.left + b.right * image.width(),
                        image.top + b.bottom * image.height(),
                    ),
                    paint,
                )
            }
        }
        // Shade the discarded area without modifying the source bitmap.
        paint.color = 0xA8000000.toInt()
        canvas.drawRect(image.left, image.top, image.right, frame.top, paint)
        canvas.drawRect(image.left, frame.bottom, image.right, image.bottom, paint)
        canvas.drawRect(image.left, frame.top, frame.left, frame.bottom, paint)
        canvas.drawRect(frame.right, frame.top, image.right, frame.bottom, paint)
        // Show the current opacity within the retained rectangle against the preview background.
        paint.color = palette.preview
        paint.alpha = ((1f - opacity) * 255).toInt()
        canvas.drawRect(frame, paint)
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3).toFloat()
        paint.color = Color.BLACK
        canvas.drawRect(frame, paint)
        paint.strokeWidth = dp(1).toFloat()
        paint.color = Color.WHITE
        canvas.drawRect(frame, paint)
        paint.strokeWidth = dp(1).toFloat()
        paint.color = 0x66FFFFFF
        for (i in 1..2) {
            val x = frame.left + frame.width() * i / 3f
            val y = frame.top + frame.height() * i / 3f
            canvas.drawLine(x, frame.top, x, frame.bottom, paint)
            if (pages.count == 1) canvas.drawLine(frame.left, y, frame.right, y, paint)
        }
        paint.style = Paint.Style.FILL
        if (pages.count > 1) {
            val edges = listOf(0f) + pages.cuts + 1f
            val (pageTop, pageBottom) = pages.normalizedBounds()
            paint.color = 0x40335E55
            canvas.drawRect(
                frame.left,
                frame.top + frame.height() * pageTop,
                frame.right,
                frame.top + frame.height() * pageBottom,
                paint,
            )
            if (pages.overlapPercent > 0) {
                for (i in pages.cuts.indices) {
                    val (top, bottom) = pages.overlapBand(i)
                    val y1 = frame.top + frame.height() * top
                    val y2 = frame.top + frame.height() * bottom
                    paint.color = 0x80E8B94F.toInt()
                    canvas.drawRect(frame.left, y1, frame.right, y2, paint)
                    paint.color = 0xFFAE7419.toInt()
                    paint.strokeWidth = dp(1).toFloat()
                    canvas.drawLine(frame.left, y1, frame.right, y1, paint)
                    canvas.drawLine(frame.left, y2, frame.right, y2, paint)
                }
            }
            for (cut in pages.cuts) {
                val y = frame.top + frame.height() * cut
                paint.color = Color.WHITE
                paint.strokeWidth = dp(5).toFloat()
                canvas.drawLine(frame.left, y, frame.right, y, paint)
                paint.color = 0xFF007D76.toInt()
                paint.strokeWidth = dp(2).toFloat()
                canvas.drawLine(frame.left, y, frame.right, y, paint)
                val handleX = visibleDividerX()
                canvas.drawCircle(handleX, y, dp(6).toFloat(), paint)
                paint.color = Color.WHITE
                canvas.drawCircle(handleX, y, dp(3).toFloat(), paint)
            }
            paint.textSize = dp(12).toFloat()
            paint.textAlign = Paint.Align.LEFT
            for (i in 0 until pages.count) {
                if (frame.height() * (edges[i + 1] - edges[i]) < dp(15)) continue
                val y = frame.top + frame.height() * (edges[i] + edges[i + 1]) / 2 + dp(4)
                val text = context.getString(R.string.page_marker, i + 1)
                val x = if (frame.right + dp(30) < width) frame.right + dp(8) else frame.left + dp(3)
                paint.color = 0xE6335E55.toInt()
                canvas.drawRoundRect(
                    x - dp(2),
                    y - dp(13),
                    x + paint.measureText(text) + dp(2),
                    y + dp(3),
                    dp(4).toFloat(),
                    dp(4).toFloat(),
                    paint,
                )
                paint.color = Color.WHITE
                canvas.drawText(text, x, y, paint)
            }
        }
        val xs = floatArrayOf(frame.left, frame.centerX(), frame.right)
        val ys = floatArrayOf(frame.top, frame.centerY(), frame.bottom)
        for (x in xs) {
            for (y in ys) {
                if (x == frame.centerX() && y == frame.centerY()) continue
                paint.color = 0xFF263A33.toInt()
                canvas.drawCircle(x, y, dp(7).toFloat(), paint)
                paint.color = Color.WHITE
                canvas.drawCircle(x, y, dp(5).toFloat(), paint)
            }
        }
    }

    /** Return the horizontal midpoint of the visible crop for divider hit testing. */
    private fun visibleDividerX(): Float {
        val l = frame.left.coerceAtLeast(0f)
        val r = frame.right.coerceAtMost(width.toFloat())
        return if (r >= l) (l + r) / 2f else frame.centerX()
    }

    /** Resolve the touched crop edge, corner, or interior using a bounded hit tolerance. */
    private fun pickHandle(
        x: Float,
        y: Float,
    ): CropHandle? {
        val slop = dp(22).toFloat()
        if (x < frame.left - slop || x > frame.right + slop || y < frame.top - slop || y > frame.bottom + slop) return null
        val xSlop = min(slop, frame.width() / 3f)
        val ySlop = min(slop, frame.height() / 3f)
        val left = abs(x - frame.left) <= xSlop || x < frame.left
        val right = abs(x - frame.right) <= xSlop || x > frame.right
        val top = abs(y - frame.top) <= ySlop || y < frame.top
        val bottom = abs(y - frame.bottom) <= ySlop || y > frame.bottom
        return when {
            left && top -> CropHandle.TOP_LEFT
            right && top -> CropHandle.TOP_RIGHT
            left && bottom -> CropHandle.BOTTOM_LEFT
            right && bottom -> CropHandle.BOTTOM_RIGHT
            left -> CropHandle.LEFT
            right -> CropHandle.RIGHT
            top -> CropHandle.TOP
            bottom -> CropHandle.BOTTOM
            frame.contains(x, y) -> CropHandle.MOVE
            else -> null
        }
    }

    /** Handle crop and divider edits, pan and pinch gestures; cancel tentative edits when a multi-touch gesture takes over. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null) return if (emptySelectionEnabled) super.onTouchEvent(event) else false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!layoutImage()) return false
                multiGesture = false
                pinching = false
                panSingle = false
                activeCut = -1
                if (pages.count > 1 && abs(event.x - visibleDividerX()) <= dp(24) && frame.height() > 0f) {
                    val tolerance = min(dp(14).toFloat(), frame.height() / pages.count / 3f)
                    activeCut = pages.cuts.indices
                        .minByOrNull { abs(event.y - (frame.top + frame.height() * pages.cuts[it])) }
                        ?.takeIf { abs(event.y - (frame.top + frame.height() * pages.cuts[it])) <= tolerance } ?: -1
                }
                handle = if (activeCut >= 0) null else pickHandle(event.x, event.y)
                panSingle = handle == null && activeCut < 0 && transform.zoom > 1f
                startCrop = crop
                startPages = pages
                tapCandidate = true
                startX = event.x
                startY = event.y
                lastX = event.x
                lastY = event.y
                if (handle != null || activeCut >= 0 || panSingle) parent?.requestDisallowInterceptTouchEvent(true)
                // Accept the touch even outside the crop: a second pointer may start a pinch.
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // A pinch wins over a tentative one-finger edit. Never commit that edit.
                if (!multiGesture) {
                    crop = startCrop
                    pages = startPages
                }
                multiGesture = true
                handle = null
                activeCut = -1
                panSingle = false
                parent?.requestDisallowInterceptTouchEvent(true)
                pinching = event.pointerCount == 2
                if (pinching) {
                    lastX = (event.getX(0) + event.getX(1)) / 2
                    lastY = (event.getY(0) + event.getY(1)) / 2
                    lastSpan = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1)).coerceAtLeast(1f)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - startX, event.y - startY) > touchSlop) tapCandidate = false
                if (navigationEnabled && !multiGesture && abs(event.x - startX) > touchSlop &&
                    abs(event.x - startX) > abs(event.y - startY) * 1.5f
                ) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (multiGesture) {
                    if (pinching && event.pointerCount == 2) {
                        val x = (event.getX(0) + event.getX(1)) / 2
                        val y = (event.getY(0) + event.getY(1)) / 2
                        val span = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1)).coerceAtLeast(1f)
                        viewportGesture(span / lastSpan, lastX, lastY, x, y)
                        lastX = x
                        lastY = y
                        lastSpan = span
                    }
                    return true
                }
                if (panSingle) {
                    viewportGesture(1f, lastX, lastY, event.x, event.y)
                    lastX = event.x
                    lastY = event.y
                } else if (activeCut >= 0) {
                    pages = startPages.moveCut(activeCut, (event.y - frame.top) / frame.height())
                } else {
                    handle?.let { crop = startCrop.drag(it, (event.x - startX) / image.width(), (event.y - startY) / image.height()) }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                pinching = false
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = event.x - startX
                val dy = event.y - startY
                val released = !multiGesture && event.actionMasked == MotionEvent.ACTION_UP
                val tap = released && tapCandidate && hypot(dx, dy) <= touchSlop
                val remove = tap && startX >= width - dp(48) && startY <= dp(48)
                val delta =
                    if (released && navigationEnabled && !remove) {
                        previewStep(
                            startX / width,
                            dx / resources.displayMetrics.density,
                            dy / resources.displayMetrics.density,
                            tap,
                            transform.zoom <= 1f && activeCut < 0 && (handle == null || (handle == CropHandle.MOVE && startCrop == Crop())),
                        )
                    } else {
                        0
                    }
                if (remove || delta != 0) {
                    crop = startCrop
                    pages = startPages
                } else if (multiGesture || panSingle) {
                    requestVisibleTile()
                } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    crop = startCrop
                    pages = startPages
                } else if (handle != null || activeCut >= 0) {
                    if (activeCut >= 0) onPagesCommitted(pages) else onCropCommitted(crop)
                    performClick()
                }
                handle = null
                activeCut = -1
                multiGesture = false
                pinching = false
                panSingle = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                if (remove) {
                    onRemove()
                } else if (delta != 0) {
                    onNavigate(delta)
                }
                return true
            }

            else -> {
                return true
            }
        }
    }

    /** Dispatch the standard accessibility click callback after a completed gesture. */
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
