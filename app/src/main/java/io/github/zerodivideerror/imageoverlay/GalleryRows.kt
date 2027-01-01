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

/** Own the thumbnails and drag gesture for one immutable management dialog snapshot. */
internal class GalleryRows(
    private val host: Activity,
    private val scroll: ScrollView,
    private val body: LinearLayout,
    private val collection: ImageCollection,
    private val select: (Int) -> Unit,
    private val remove: (Int) -> Unit,
    private val move: (Int, Int) -> Unit,
) {
    private val rows = mutableListOf<LinearLayout>()
    private val modes = mutableListOf<(Boolean) -> Unit>()
    private val thumbs = mutableListOf<ImageView>()
    private val closed = AtomicBoolean()
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(ImageCollection.MAX_IMAGES))
    private var source = -1
    private var target = -1
    private var pointerY = 0
    private val autoScroll = Runnable { track() }

    /** Allow scrolling in either mode. Only the handle captures touch while sorting. */
    fun attach(
        sorting: Boolean,
        onModeChange: (Boolean) -> Unit,
    ) {
        val hint =
            TextView(host).apply {
                setText(if (sorting) R.string.sort_images else R.string.sort_hint)
                gravity = android.view.Gravity.CENTER
                visibility = if (collection.images.size > 1) View.VISIBLE else View.GONE
            }
        body.addView(hint, -1, host.dp(48))
        var active = sorting

        /** Enter once without triggering selection or deletion on release. */
        fun beginSorting(): Boolean {
            if (active || collection.images.size < 2) return false
            active = true
            hint.setText(R.string.sort_images)
            modes.forEach { it(true) }
            onModeChange(true)
            return true
        }
        collection.images.forEachIndexed { i, image ->
            val row = LinearLayout(host).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            rows.add(row)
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
                    setOnClickListener { select(i) }
                }
            row.addView(label, LinearLayout.LayoutParams(0, host.dp(60), 1f))
            val trash =
                ImageButton(host).apply {
                    contentDescription = host.getString(R.string.remove_image_number, i + 1)
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(0xFF9D3D39.toInt())
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { remove(i) }
                }
            val handle = dragHandle(i)
            row.addView(trash, host.dp(48), host.dp(48))
            row.addView(handle, host.dp(48), host.dp(48))

            /** Hide destructive controls during reordering. */
            fun showMode(enabled: Boolean) {
                trash.visibility = if (enabled) View.GONE else View.VISIBLE
                handle.visibility = if (enabled) View.VISIBLE else View.GONE
                label.isEnabled = !enabled
                thumb.isEnabled = !enabled
            }
            thumb.setOnClickListener { if (!active) select(i) }
            if (collection.images.size > 1) {
                row.setOnLongClickListener { beginSorting() }
                thumb.setOnLongClickListener { beginSorting() }
                label.setOnLongClickListener { beginSorting() }
            }
            showMode(sorting)
            modes.add(::showMode)
        }
        highlight()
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
    private fun dragHandle(index: Int) =
        ImageButton(host).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setImageResource(R.drawable.ic_drag)
            setColorFilter(0xFF335E55.toInt())
            contentDescription = host.getString(R.string.drag_image, index + 1)
            accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    /** Provide only moves that stay within the collection. */
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: android.view.accessibility.AccessibilityNodeInfo,
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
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
                        when (action) {
                            R.id.move_up -> move(index, index - 1)
                            R.id.move_down -> move(index, index + 1)
                            else -> return super.performAccessibilityAction(host, action, args)
                        }
                        return true
                    }
                }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        scroll.requestDisallowInterceptTouchEvent(true)
                        source = index
                        target = index
                        highlight()
                    }

                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        if (source == index) {
                            val location = IntArray(2)
                            scroll.getLocationOnScreen(location)
                            pointerY = event.rawY.toInt() - location[1]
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

    /** Follow the finger in viewport coordinates, including while the list scrolls underneath it. */
    private fun track() {
        scroll.removeCallbacks(autoScroll)
        if (source < 0) return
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
        target = rows.indexOfFirst { it.bottom > pointerY + scroll.scrollY }.let { if (it < 0) rows.lastIndex else it }
        highlight()
    }

    /** Highlight the candidate drop position without modifying the stored order. */
    private fun highlight() {
        rows.forEachIndexed { index, row ->
            row.setBackgroundColor(
                when (index) {
                    target -> 0xFFB1DCCD.toInt()
                    collection.editIndex -> 0xFFE6F1ED.toInt()
                    else -> Color.TRANSPARENT
                },
            )
        }
    }

    /** Commit exactly once on release. Cancellation never calls the state owner. */
    private fun finishDrag(commit: Boolean) {
        scroll.removeCallbacks(autoScroll)
        scroll.requestDisallowInterceptTouchEvent(false)
        val from = source
        val to = target
        source = -1
        target = -1
        highlight()
        if (commit && from >= 0 && from != to && !closed.get()) move(from, to)
    }

    /** Drop image references and pending work on every exit path. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        finishDrag(false)
        worker.shutdownNow()
        thumbs.forEach { it.setImageDrawable(null) }
        thumbs.clear()
    }
}
