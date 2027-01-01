package io.github.zerodivideerror.imageoverlay

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Own the thumbnails and drag gesture for one management dialog, retaining the same thumbnail views across moves. */
internal class GalleryRows(
    private val host: Activity,
    private val scroll: ScrollView,
    private val body: LinearLayout,
    private var collection: ImageCollection,
    private val select: (Int) -> Unit,
    private val remove: (Int) -> Unit,
    private val move: (ImageCollection, Int, Int) -> Boolean,
) {
    private val rows = mutableListOf<LinearLayout>()
    private val modes = mutableListOf<(Boolean) -> Unit>()
    private val thumbs = mutableListOf<ImageView>()
    private val closed = AtomicBoolean()
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(ImageCollection.MAX_IMAGES))
    private var source = -1
    private var target = -1
    private var pointerY = 0f
    private var grabOffset = 0f
    private val location = IntArray(2)
    private val destinations = mutableMapOf<LinearLayout, Int>()
    private val renumber = mutableListOf<() -> Unit>()
    private val easing = android.view.animation.DecelerateInterpolator(1.5f)
    private val autoScroll = Runnable { track() }

    /** Allow scrolling in either mode. Only the handle captures touch while sorting. */
    fun attach(onSorting: () -> Unit) {
        val hint =
            TextView(host).apply {
                setText(R.string.sort_hint)
                gravity = android.view.Gravity.CENTER
                visibility = if (collection.images.size > 1) View.VISIBLE else View.GONE
            }
        body.addView(hint, -1, host.dp(48))
        var active = false

        /** Enter once without triggering selection or deletion on release. */
        fun beginSorting(): Boolean {
            if (active || collection.images.size < 2) return false
            active = true
            hint.setText(R.string.sort_images)
            modes.forEach { it(true) }
            onSorting()
            return true
        }
        collection.images.forEachIndexed { i, image ->
            val row = LinearLayout(host).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            rows.add(row)
            destinations[row] = i
            body.addView(row, -1, host.dp(64))
            val thumb =
                ImageView(host).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_menu_gallery)
                    contentDescription = host.getString(R.string.image_thumbnail, i + 1)
                }
            row.addView(thumb, host.dp(48), host.dp(52))
            thumbs.add(thumb)
            thumbnail(thumb, image.uri)
            val name =
                android.net.Uri
                    .parse(image.uri)
                    .lastPathSegment
                    .orEmpty()
                    .substringAfterLast('/')
                    .takeLast(32)
            val label =
                Button(host).apply {
                    text = host.getString(R.string.collection_item, i + 1, name)
                    isAllCaps = false
                    textSize = 14f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setBackgroundColor(Color.TRANSPARENT)
                    setTextColor(0xFF183D33.toInt())
                    setOnClickListener { select(rows.indexOf(row)) }
                }
            row.addView(label, LinearLayout.LayoutParams(0, host.dp(60), 1f))
            val trash =
                ImageButton(host).apply {
                    contentDescription = host.getString(R.string.remove_image_number, i + 1)
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(0xFF9D3D39.toInt())
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { remove(rows.indexOf(row)) }
                }
            val handle = dragHandle(row)
            renumber.add {
                val number = rows.indexOf(row) + 1
                label.text = host.getString(R.string.collection_item, number, name)
                thumb.contentDescription = host.getString(R.string.image_thumbnail, number)
                handle.contentDescription = host.getString(R.string.drag_image, number)
                trash.contentDescription = host.getString(R.string.remove_image_number, number)
            }
            row.addView(trash, host.dp(48), host.dp(48))
            row.addView(handle, host.dp(48), host.dp(48))

            /** Hide destructive controls during reordering. */
            fun showMode(enabled: Boolean) {
                trash.visibility = if (enabled) View.GONE else View.VISIBLE
                handle.visibility = if (enabled) View.VISIBLE else View.GONE
                label.isEnabled = !enabled
                thumb.isEnabled = !enabled
            }
            thumb.setOnClickListener { if (!active) select(rows.indexOf(row)) }
            if (collection.images.size > 1) {
                row.setOnLongClickListener { beginSorting() }
                thumb.setOnLongClickListener { beginSorting() }
                label.setOnLongClickListener { beginSorting() }
            }
            showMode(false)
            modes.add(::showMode)
        }
        rows[collection.editIndex].setBackgroundColor(0xFFE6F1ED.toInt())
    }

    /** One bounded decode per row. A dismissed dialog never receives or retains a late bitmap. */
    private fun thumbnail(
        view: ImageView,
        uri: String,
    ) {
        val context = host.applicationContext
        val reference = WeakReference(view)
        val dismissed = closed
        val main = Handler(Looper.getMainLooper())
        worker.execute {
            val bitmap = runCatching { loadImage(context, uri, 160) }.getOrNull() ?: return@execute
            main.post {
                val image = reference.get()
                if (dismissed.get() || image == null) bitmap.recycle() else image.setImageBitmap(bitmap)
            }
        }
    }

    /** Expose discrete accessibility moves as alternatives to dragging. */
    @SuppressLint("ClickableViewAccessibility")
    private fun dragHandle(row: LinearLayout) =
        ImageButton(host).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setImageResource(R.drawable.ic_drag)
            setColorFilter(0xFF335E55.toInt())
            accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    /** Provide only moves that stay within the collection. */
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: android.view.accessibility.AccessibilityNodeInfo,
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        val index = rows.indexOf(row)
                        if (index >
                            0
                        ) {
                            info.addAction(
                                android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                    R.id.move_up,
                                    host.context.getString(
                                        R.string.move_image_up,
                                        index + 1,
                                    ),
                                ),
                            )
                        }
                        if (index <
                            collection.images.lastIndex
                        ) {
                            info.addAction(
                                android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                    R.id.move_down,
                                    host.context.getString(
                                        R.string.move_image_down,
                                        index + 1,
                                    ),
                                ),
                            )
                        }
                    }

                    /** Apply the same move as a completed drag. */
                    override fun performAccessibilityAction(
                        host: View,
                        action: Int,
                        args: android.os.Bundle?,
                    ): Boolean {
                        val index = rows.indexOf(row)
                        val to =
                            when (action) {
                                R.id.move_up -> index - 1
                                R.id.move_down -> index + 1
                                else -> return super.performAccessibilityAction(host, action, args)
                            }
                        if (source >= 0 || !commitMove(index, to)) return false
                        settle(row)
                        return true
                    }
                }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (closed.get() || source >= 0 || row.height == 0) return@setOnTouchListener false
                        scroll.requestDisallowInterceptTouchEvent(true)
                        source = rows.indexOf(row)
                        target = source
                        row.animate().cancel()
                        scroll.getLocationOnScreen(location)
                        pointerY = event.rawY - location[1]
                        grabOffset = pointerY + scroll.scrollY - row.y
                        row.setBackgroundColor(0xFFF3FFF9.toInt())
                        row.elevation = host.dp(8).toFloat()
                        row
                            .animate()
                            .scaleX(1.025f)
                            .scaleY(1.025f)
                            .setDuration(110)
                            .setInterpolator(easing)
                            .start()
                    }

                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        if (rows.getOrNull(source) === row) {
                            scroll.getLocationOnScreen(location)
                            pointerY = event.rawY - location[1]
                            track()
                            if (event.actionMasked == MotionEvent.ACTION_UP) finishDrag(true)
                        }
                    }

                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                        finishDrag(false)
                    }
                }
                true
            }
        }

    /** Resolve positions against fixed slots, independent of animated sibling coordinates. */
    private fun slotY(index: Int): Float = (body.getChildAt(1).top + index * rows.first().height).toFloat()

    /** Keep the original grip under the pointer as the viewport scrolls. Only siblings ease into place. */
    private fun track() {
        scroll.removeCallbacks(autoScroll)
        val row = rows.getOrNull(source) ?: return
        val edge = host.dp(36)
        val direction =
            when {
                pointerY < edge -> -1
                pointerY > scroll.height - edge -> 1
                else -> 0
            }
        if (direction != 0 && scroll.canScrollVertically(direction)) {
            scroll.scrollBy(0, direction * host.dp(5))
            scroll.postOnAnimation(autoScroll)
        }
        row.y = (pointerY + scroll.scrollY - grabOffset).coerceIn(slotY(0), slotY(rows.lastIndex))
        val next = dragSlot((row.y - slotY(0)) / row.height, target, rows.lastIndex)
        if (next == target) return
        rows.forEachIndexed { index, sibling ->
            val slot = displacedSlot(index, source, next)
            if (index != source && slot != displacedSlot(index, source, target)) {
                animateRow(sibling, slot, 180)
            }
        }
        target = next
    }

    /** Animate from the current visual position, including when direction changes mid-transition. */
    private fun animateRow(
        row: LinearLayout,
        slot: Int,
        duration: Long,
    ) {
        destinations[row] = slot
        row.animate().cancel()
        row
            .animate()
            .y(slotY(slot))
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(duration)
            .setInterpolator(easing)
            .withEndAction {
                row.elevation = 0f
                row.setBackgroundColor(if (rows.indexOf(row) == collection.editIndex) 0xFFE6F1ED.toInt() else Color.TRANSPARENT)
            }.start()
    }

    /** A failed or stale write leaves the original view order and numbering intact. */
    private fun commitMove(
        from: Int,
        to: Int,
    ): Boolean {
        if (closed.get() || from !in rows.indices || to !in rows.indices || from == to || !move(collection, from, to)) return false
        collection = collection.move(from, to)
        rows.add(to, rows.removeAt(from))
        renumber.forEach { it() }
        return true
    }

    /** Close the gap on cancellation or land in the committed slot without recreating the dialog. */
    private fun settle(lifted: LinearLayout) {
        rows.forEachIndexed { index, row ->
            if (row === lifted || destinations[row] != index) {
                animateRow(row, index, if (row === lifted) 130 else 180)
            }
        }
    }

    /** Commit exactly once on release. Cancellation never calls the state owner. */
    private fun finishDrag(commit: Boolean) {
        scroll.removeCallbacks(autoScroll)
        scroll.requestDisallowInterceptTouchEvent(false)
        val row = rows.getOrNull(source) ?: return
        val from = source
        source = -1
        if (closed.get()) return
        if (commit) commitMove(from, target)
        target = -1
        settle(row)
    }

    /** Drop image references and pending work on every exit path. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        finishDrag(false)
        rows.forEach { it.animate().cancel() }
        worker.shutdownNow()
        thumbs.forEach { it.setImageDrawable(null) }
        thumbs.clear()
    }
}
