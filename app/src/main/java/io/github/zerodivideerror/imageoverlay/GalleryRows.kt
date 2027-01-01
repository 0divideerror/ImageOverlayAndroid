package io.github.zerodivideerror.imageoverlay

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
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
import kotlin.math.hypot

/** Own the thumbnails and drag gesture for one management dialog, retaining the same thumbnail views across moves. */
internal class GalleryRows(
    private val host: Activity,
    private val scroll: ScrollView,
    private val body: LinearLayout,
    private var collection: ImageCollection,
    private val select: (ImageCollection, Int) -> Unit,
    private val remove: (ImageCollection, Int) -> Boolean,
    private val move: (ImageCollection, Int, Int) -> Boolean,
) {
    private val palette = AppTheme.palette(host)
    private val main = Handler(Looper.getMainLooper())
    private var pendingHold: Runnable? = null
    private val rows = mutableListOf<LinearLayout>()
    private val modes = mutableMapOf<LinearLayout, (Boolean) -> Unit>()
    private val thumbs = mutableMapOf<LinearLayout, ImageView>()
    private var pendingLayout: ViewTreeObserver.OnPreDrawListener? = null
    private val closed = AtomicBoolean()
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(ImageCollection.MAX_IMAGES))
    private var source = -1
    private var target = -1
    private var pointerY = 0f
    private var grabOffset = 0f
    private val location = IntArray(2)
    private val destinations = mutableMapOf<LinearLayout, Int>()
    private val renumber = mutableMapOf<LinearLayout, () -> Unit>()
    private val easing = android.view.animation.DecelerateInterpolator(1.5f)
    private val autoScroll = Runnable { track() }

    private var active = false
    private lateinit var hint: TextView
    private var onModeChange: (Boolean) -> Unit = {}

    /** Enter once without triggering selection or deletion on release. */
    private fun beginSorting(): Boolean {
        if (active || closed.get() || collection.images.size < 2) return false
        active = true
        hint.setText(R.string.sort_images)
        modes.values.forEach { it(true) }
        onModeChange(true)
        return true
    }

    /** Restore normal controls without closing the dialog, including after an accessible move. */
    private fun endSorting() {
        if (!active || closed.get()) return
        active = false
        hint.setText(R.string.sort_hint)
        modes.values.forEach { it(false) }
        onModeChange(false)
    }

    /** Return to normal mode when Done is pressed during an accessibility-initiated sort. */
    fun exitSorting(): Boolean {
        if (!active) return false
        finishDrag(false)
        endSorting()
        return true
    }

    /** Keep normal scrolling and let the full card capture touch once sorting begins. */
    fun attach(onModeChange: (Boolean) -> Unit) {
        this.onModeChange = onModeChange
        hint =
            TextView(host).apply {
                setText(R.string.sort_hint)
                gravity = android.view.Gravity.CENTER
                visibility = if (collection.images.size > 1) View.VISIBLE else View.GONE
            }
        body.addView(hint, -1, host.dp(48))
        body.clipChildren = false
        body.clipToPadding = false
        collection.images.forEachIndexed { i, image ->
            val row =
                object : LinearLayout(host) {
                    /** Own the whole gesture, except a tap on the normal-mode remove button. */
                    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                        if (pendingLayout != null) return true
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            val trash = getChildAt(2)
                            removeGesture = !active && trash.visibility == View.VISIBLE && event.x >= trash.left && event.x < trash.right
                        }
                        if (removeGesture) return super.dispatchTouchEvent(event)
                        return touchCard(this, event)
                    }

                    private var removeGesture = false
                }.apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(host.dp(8), 0, host.dp(4), 0)
                    setOnClickListener { if (!active) select(collection, rows.indexOf(this)) }
                    isLongClickable = collection.images.size > 1
                }
            rows.add(row)
            destinations[row] = i
            body.addView(
                row,
                LinearLayout.LayoutParams(-1, host.dp(64)).apply { bottomMargin = host.dp(8) },
            )
            val thumb =
                ImageView(host).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_menu_gallery)
                }
            row.addView(thumb, host.dp(48), host.dp(52))
            thumbs[row] = thumb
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
                    isAllCaps = false
                    textSize = 14f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setBackgroundColor(Color.TRANSPARENT)
                    setTextColor(palette.ink)
                    setOnClickListener { if (!active) select(collection, rows.indexOf(row)) }
                }
            row.addView(label, LinearLayout.LayoutParams(0, host.dp(60), 1f))
            val trash =
                ImageButton(host).apply {
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(palette.danger)
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { if (!active) removeCard(row) }
                }
            val handle = dragHandle(row)
            renumber[row] = {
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
            thumb.setOnClickListener { if (!active) select(collection, rows.indexOf(row)) }
            if (collection.images.size > 1) {
                row.setOnLongClickListener { beginSorting() }
                thumb.setOnLongClickListener { beginSorting() }
                label.setOnLongClickListener { beginSorting() }
            }
            showMode(false)
            modes[row] = ::showMode
        }
        renumber.values.forEach { it() }
        rows.forEach { styleCard(it) }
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
                if (dismissed.get() || image == null || image.tag == false) bitmap.recycle() else image.setImageBitmap(bitmap)
            }
        }
    }

    /** Expose discrete accessibility moves as alternatives to dragging. */
    private fun dragHandle(row: LinearLayout) =
        ImageButton(host).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setImageResource(R.drawable.ic_drag)
            setColorFilter(palette.accent)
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
                        endSorting()
                        return true
                    }
                }
        }

    /** Draw a visible outline, with stronger feedback for the edited or lifted card. */
    private fun styleCard(
        row: LinearLayout,
        lifted: Boolean = false,
    ) {
        val selected = rows.indexOf(row) == collection.editIndex
        row.isSelected = selected
        row.background =
            GradientDrawable().apply {
                cornerRadius = host.dp(12).toFloat()
                setColor(
                    if (lifted) {
                        palette.lifted
                    } else if (selected) {
                        palette.selected
                    } else {
                        palette.card
                    },
                )
                setStroke(host.dp(if (lifted || selected) 3 else 1), if (lifted || selected) palette.accent else palette.outline)
            }
    }

    private var pressX = 0f
    private var pressY = 0f
    private var tapCandidate = false

    /** Cancel the pending hold so moving, scrolling or dismissing cannot lift a stale card. */
    private fun cancelHold() {
        pendingHold?.let(main::removeCallbacks)
        pendingHold = null
    }

    /** Retain the same pointer stream when a long press transitions into an active drag. */
    @SuppressLint("ClickableViewAccessibility")
    private fun touchCard(
        row: LinearLayout,
        event: MotionEvent,
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelHold()
                pressX = event.rawX
                pressY = event.rawY
                tapCandidate = true
                if (active) {
                    startDrag(row, pressY)
                } else if (collection.images.size > 1) {
                    val hold =
                        Runnable {
                            pendingHold = null
                            if (!closed.get() && tapCandidate && beginSorting()) {
                                row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                startDrag(row, pressY)
                            }
                        }
                    pendingHold = hold
                    main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }

            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (rows.getOrNull(source) === row) {
                    scroll.getLocationOnScreen(location)
                    pointerY = event.rawY - location[1]
                    track()
                    if (event.actionMasked == MotionEvent.ACTION_UP) finishDrag(true)
                } else {
                    if (hypot(event.rawX - pressX, event.rawY - pressY) > ViewConfiguration.get(host).scaledTouchSlop) {
                        tapCandidate = false
                        cancelHold()
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        cancelHold()
                        if (tapCandidate && !active) row.performClick()
                    }
                }
            }

            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                tapCandidate = false
                cancelHold()
                finishDrag(false)
            }
        }
        return true
    }

    /** Lift the existing card under the pointer and preserve the point at which it was grabbed. */
    private fun startDrag(
        row: LinearLayout,
        rawY: Float,
    ) {
        if (closed.get() || source >= 0 || row.height == 0) return
        scroll.requestDisallowInterceptTouchEvent(true)
        source = rows.indexOf(row)
        target = source
        row.animate().cancel()
        scroll.getLocationOnScreen(location)
        pointerY = rawY - location[1]
        grabOffset = pointerY + scroll.scrollY - row.y
        styleCard(row, lifted = true)
        row.elevation = host.dp(8).toFloat()
        row
            .animate()
            .scaleX(1.025f)
            .scaleY(1.025f)
            .setDuration(110)
            .setInterpolator(easing)
            .start()
    }

    /** Resolve positions against fixed slots, including the margin between cards. */
    private fun pitch(): Int = rows.first().height + (rows.first().layoutParams as LinearLayout.LayoutParams).bottomMargin

    /** A slot is independent of any animation or current visual position. */
    private fun slotY(index: Int): Float = (body.getChildAt(1).top + index * pitch()).toFloat()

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
        val next = dragSlot((row.y - slotY(0)) / pitch(), target, rows.lastIndex)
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
                styleCard(row)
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
        renumber.values.forEach { it() }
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
        endSorting()
    }

    /** Remove only the requested view after persistence succeeds; surviving thumbnails are never reloaded. */
    private fun removeCard(row: LinearLayout) {
        if (closed.get() || pendingLayout != null || active) return
        val index = rows.indexOf(row)
        if (index !in rows.indices || !remove(collection, index)) return
        val next = collection.remove(index) ?: return // Last image closes the management dialog.
        collection = next
        val before = rows.associateWith { it.y - scroll.scrollY }
        rows.forEach { it.animate().cancel() }
        thumbs.remove(row)?.let {
            it.tag = false
            it.setImageDrawable(null)
        }
        modes.remove(row)
        renumber.remove(row)
        destinations.remove(row)
        rows.remove(row)
        body.removeView(row)
        hint.visibility = if (rows.size > 1) View.VISIBLE else View.GONE
        renumber.values.forEach { it() }
        rows.forEach { styleCard(it) }

        // Spacing and the viewport may change after the removal. Restore each visible
        // position before the next frame is drawn, then animate to the new layout.
        val listener =
            ViewTreeObserver.OnPreDrawListener {
                cancelPendingLayout()
                if (!closed.get()) {
                    rows.forEachIndexed { slot, survivor ->
                        survivor.y = before.getValue(survivor) + scroll.scrollY
                        animateRow(survivor, slot, 180)
                    }
                }
                true
            }
        pendingLayout = listener
        body.viewTreeObserver.addOnPreDrawListener(listener)
    }

    /** Remove a pending layout animation when the dialog closes or the next frame arrives. */
    private fun cancelPendingLayout() {
        val listener = pendingLayout ?: return
        pendingLayout = null
        if (body.viewTreeObserver.isAlive) body.viewTreeObserver.removeOnPreDrawListener(listener)
    }

    /** Drop image references and pending work on every exit path. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        cancelHold()
        cancelPendingLayout()
        finishDrag(false)
        rows.forEach { it.animate().cancel() }
        worker.shutdownNow()
        thumbs.values.forEach { it.setImageDrawable(null) }
        thumbs.clear()
    }
}
