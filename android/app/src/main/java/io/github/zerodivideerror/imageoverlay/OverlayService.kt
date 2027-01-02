package io.github.zerodivideerror.imageoverlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.roundToInt

class OverlayService : Service() {
    companion object {
        const val SHOW = "show"
        const val STOP = "stop"
        const val TOGGLE = "toggle"
        const val CHANNEL = "overlay"
        const val ID = 1

        @Volatile var running = false
            private set
        private val observers = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

        /** Subscribe to service-running changes and immediately deliver the current state. */
        fun addRunningObserver(observer: () -> Unit) {
            observers.add(observer)
            observer()
        }

        /** Remove a previously registered running-state observer. */
        fun removeRunningObserver(observer: () -> Unit) {
            observers.remove(observer)
        }

        /** Update the shared running flag and notify registered observers. */
        private fun publishRunning(value: Boolean) {
            running = value
            for (observer in observers) observer()
        }
    }

    private lateinit var state: OverlayState
    private lateinit var wm: WindowManager
    private var root: FrameLayout? = null
    private var photo: ImageView? = null
    private var bitmap: Bitmap? = null
    private var loadedRequest: RenderRequest? = null
    private var job: java.util.concurrent.Future<*>? = null
    private var close: TextView? = null
    private var navigation: LinearLayout? = null
    private var previous: TextView? = null
    private var nextPage: TextView? = null
    private var pageLabel: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var generation = 0
    private val worker =
        java.util.concurrent.ThreadPoolExecutor(
            1,
            1,
            0L,
            java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        )
    private val main = Handler(Looper.getMainLooper())
    private val hideClose =
        Runnable {
            close?.visibility = View.GONE
            navigation?.visibility = View.GONE
        }

    /** Cancel the auto-hide timer and hide close and page navigation controls. */
    private fun hideCloseButton() {
        main.removeCallbacks(hideClose)
        close?.visibility = View.GONE
        navigation?.visibility = View.GONE
    }

    /** Temporarily show available controls unless touch-through mode is active. */
    private fun showCloseButton() {
        if (state.passThrough) return
        main.removeCallbacks(hideClose)
        close?.visibility = View.VISIBLE
        updateNavigation(loadedRequest != currentRequest())
        navigation?.visibility = if (displayPageCount() > 1) View.VISIBLE else View.GONE
        main.postDelayed(hideClose, 2500L)
    }

    /** Update the localized page indicator and disable navigation beyond the first or last page. */
    private fun updateNavigation(loading: Boolean) {
        val index = state.multiCollection?.pageIndex ?: state.pages.index
        val count = displayPageCount()
        pageLabel?.text = localizedText(R.string.page_position, index + 1, count) + if (loading) "…" else ""
        previous?.isEnabled = index > 0
        previous?.alpha = if (index > 0) 1f else .4f
        nextPage?.isEnabled = index < count - 1
        nextPage?.alpha = if (index < count - 1) 1f else .4f
    }

    /** Return the active presentation page count, retaining single-image behavior. */
    private fun displayPageCount() = state.multiCollection?.pageCount ?: state.pages.count

    /** Move by a bounded page offset, preserve the window anchor and preferred width, and decode the next page. */
    private fun turnPage(delta: Int) {
        if (state.passThrough || !running) return
        val collection = state.multiCollection
        val index = collection?.pageIndex ?: state.pages.index
        val next = (index + delta).coerceIn(0, displayPageCount() - 1)
        if (next == index) return
        // Keep the same anchor and intended width even if the next slice has another aspect ratio.
        lp?.let { p ->
            val preferred = state.geometry?.width ?: (screen().first * .6f).roundToInt()
            state.geometry = Geometry(p.x, p.y, preferred, p.height)
        }
        if (collection != null) state.updateCollection(collection.withPage(next)) else state.pages = state.pages.withIndex(next)
        showCloseButton()
        loadCurrentPage()
    }

    /** Resolve a formatted service string using the current application language. */
    private fun localizedText(
        id: Int,
        vararg args: Any,
    ): String = AppLanguage.localized(this).getString(id, *args)

    private val languageListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AppLanguage.KEY) refreshLanguage()
        }

    /** Refresh localized notification and control descriptions without restarting the service. */
    private fun refreshLanguage() {
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, localizedText(R.string.overlay_channel), NotificationManager.IMPORTANCE_LOW),
        )
        close?.contentDescription = localizedText(R.string.close_overlay)
        previous?.contentDescription = localizedText(R.string.previous_page)
        nextPage?.contentDescription = localizedText(R.string.next_page)
        if (running) {
            updateNavigation(loadedRequest != currentRequest())
            manager.notify(ID, notification())
        }
    }

    /** Return null because this foreground service does not expose a binding interface. */
    override fun onBind(intent: Intent?) = null

    /** Initialize persisted settings, window management, and the app-language listener. */
    override fun onCreate() {
        super.onCreate()
        state = OverlayState(this)
        wm = requireNotNull(getSystemService(WindowManager::class.java))
        AppLanguage.preferences(this).registerOnSharedPreferenceChangeListener(languageListener)
        refreshLanguage()
    }

    /** Enter the foreground, validate overlay access and selection, and handle show, stop, or touch-through requests. */
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(ID, notification())
            }
            if (intent?.action == STOP || !Settings.canDrawOverlays(this) || state.selection == null) {
                stopSelf()
                return START_NOT_STICKY
            }
            if (intent?.action == TOGGLE) state.passThrough = !state.passThrough
            publishRunning(true)
            loadCurrentPage()
        } catch (e: Exception) {
            fail(e)
        }
        return START_NOT_STICKY
    }

    /** Snapshot the selection revision, crop, and page layout used to identify a decode request. */
    private data class RenderRequest(
        val selection: ImageSelection,
        val page: PageRequest,
        val multi: CollectionRequest?,
    )

    private fun currentRequest(): RenderRequest? =
        state.selection?.let {
            RenderRequest(
                it,
                PageRequest(it, state.crop, state.pages),
                state.multiCollection?.let { c ->
                    CollectionRequest(it, c)
                },
            )
        }

    /** Decode or revalidate a page asynchronously and reject stale results before updating the window. */
    private fun loadCurrentPage() {
        val request = currentRequest() ?: return
        val reuse = loadedRequest == request && bitmap != null
        val token = ++generation
        job?.cancel(true)
        worker.purge()
        job =
            worker.submit {
                val result =
                    runCatching {
                        if (reuse) {
                            if (request.multi != null) {
                                checkCollectionReadable(applicationContext, request.multi.collection)
                            } else {
                                checkImageReadable(applicationContext, request.selection.uri)
                            }
                            null
                        } else if (request.multi != null) {
                            loadCollectionPage(applicationContext, request.multi)
                        } else {
                            loadPage(applicationContext, request.page)
                        }
                    }
                main.post {
                    if (token != generation || !running || currentRequest() != request) {
                        result.getOrNull()?.recycle()
                        return@post
                    }
                    result
                        .onSuccess { next ->
                            if (next != null) {
                                bitmap = next
                                loadedRequest = request
                            }
                            val keepControls = close?.visibility == View.VISIBLE && !state.passThrough
                            try {
                                applySettings(keepControls)
                            } catch (e: Exception) {
                                fail(e)
                            }
                        }.onFailure {
                            if (it is OutOfMemoryError) {
                                Toast.makeText(this, localizedText(R.string.overlay_memory_error), Toast.LENGTH_LONG).show()
                            } else {
                                state.clearSelection(request.selection)
                                Toast
                                    .makeText(
                                        this,
                                        localizedText(
                                            if (it is ImageRejectedException) R.string.image_rejected else R.string.image_missing,
                                        ),
                                        Toast.LENGTH_LONG,
                                    ).show()
                            }
                            stopSelf()
                        }
                }
            }
    }

    /** Log only the exception type, report the error, and stop without exposing provider details. */
    private fun fail(e: Throwable) {
        android.util.Log.e("ImageOverlay", "Unable to show overlay (" + e.javaClass.simpleName + ")")
        Toast.makeText(this, localizedText(R.string.overlay_error), Toast.LENGTH_LONG).show()
        stopSelf()
    }

    /** Build an immutable service PendingIntent for a notification action. */
    private fun action(
        name: String,
        id: Int,
    ): PendingIntent =
        PendingIntent.getService(
            this,
            id,
            Intent(this, OverlayService::class.java).setAction(name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Build the ongoing notification with open-app, touch-mode, and close actions. */
    private fun notification(): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return Notification
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_overlay)
            .setContentTitle(localizedText(R.string.app_name))
            .setContentText(if (state.passThrough) localizedText(R.string.touch_through_active) else localizedText(R.string.show_controls))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action
                    .Builder(
                        null,
                        if (state.passThrough) localizedText(R.string.restore_touch) else localizedText(R.string.touch_through),
                        action(TOGGLE, 1),
                    ).build(),
            ).addAction(Notification.Action.Builder(null, localizedText(R.string.close), action(STOP, 2)).build())
            .build()
    }

    /** Return available screen dimensions in pixels, excluding system-bar and cutout insets on modern Android. */
    @Suppress("DEPRECATION")
    private fun screen(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            val insets =
                metrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
            return (bounds.width() - insets.left - insets.right).coerceAtLeast(dp(100)) to
                (bounds.height() - insets.top - insets.bottom).coerceAtLeast(dp(100))
        }
        val point = Point()
        wm.defaultDisplay.getSize(point)
        return point.x to point.y
    }

    /** Create or update the overlay window, fitted geometry, bitmap, opacity, controls, and notification. */
    private fun applySettings(keepControls: Boolean = false) {
        val source = bitmap ?: return
        val aspect = source.width.toFloat() / source.height
        val multiple = displayPageCount() > 1
        val (sw, sh) = screen()
        val initialW = (sw * .6f).roundToInt()
        val saved = state.geometry
        val size =
            fitOverlaySize(
                (saved?.width ?: initialW).toFloat(),
                aspect,
                sw,
                sh,
                dp(if (multiple) 120 else 90),
                dp(if (multiple) 72 else 36),
            )
        val width = size.width
        val height = size.height
        val geometry = Geometry(saved?.x ?: ((sw - width) / 2), saved?.y ?: ((sh - height) / 2).coerceAtLeast(0), width, height)
        if (root == null) {
            val frame = FrameLayout(this)
            val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            frame.addView(image, FrameLayout.LayoutParams(-1, -1))
            val button =
                TextView(this).apply {
                    text = "×"
                    textSize = 20f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background =
                        android.graphics.drawable.InsetDrawable(
                            android.graphics.drawable.GradientDrawable().apply {
                                setColor(0xB3232927.toInt())
                                cornerRadius =
                                    dp(14).toFloat()
                            },
                            dp(4),
                        )
                    visibility = View.GONE
                    contentDescription = localizedText(R.string.close_overlay)
                    setOnClickListener { stopSelf() }
                }
            frame.addView(button, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.RIGHT))
            val bar =
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background =
                        android.graphics.drawable.GradientDrawable().apply {
                            setColor(0xD2232927.toInt())
                            cornerRadius = dp(12).toFloat()
                        }
                    visibility = View.GONE
                }

            /** Create a page navigation control with a localized accessibility description. */
            fun control(
                text: String,
                description: String,
                action: () -> Unit,
            ) = TextView(this).apply {
                this.text = text
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                contentDescription = description
                setOnClickListener { action() }
            }
            val back = control("‹", localizedText(R.string.previous_page)) { turnPage(-1) }
            val forward = control("›", localizedText(R.string.next_page)) { turnPage(1) }
            val label =
                TextView(this).apply {
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    maxLines = 1
                }
            bar.addView(back, LinearLayout.LayoutParams(0, -1, 1f))
            bar.addView(label, LinearLayout.LayoutParams(0, -1, 1.6f))
            bar.addView(forward, LinearLayout.LayoutParams(0, -1, 1f))
            frame.addView(
                bar,
                FrameLayout.LayoutParams(-1, dp(36), Gravity.BOTTOM).apply {
                    leftMargin = dp(4)
                    rightMargin = dp(4)
                    bottomMargin = dp(4)
                },
            )
            root = frame
            photo = image
            close = button
            navigation = bar
            previous = back
            nextPage = forward
            pageLabel = label
            frame.setOnClickListener { showCloseButton() }
            frame.setOnTouchListener(Gesture())
            lp =
                WindowManager
                    .LayoutParams(
                        width,
                        height,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                        PixelFormat.TRANSLUCENT,
                    ).apply { gravity = Gravity.TOP or Gravity.LEFT }
            updateGeometry(geometry, false)
            setMode()
            wm.addView(frame, lp)
        } else {
            updateGeometry(geometry, false)
            setMode()
        }
        // The decoder already returned only the selected page.
        photo?.setImageBitmap(source)
        photo?.let { applyBorder(it, state.overlayBorder) }
        photo?.alpha = if (state.passThrough) 1f else state.opacity
        if (keepControls && !state.passThrough) showCloseButton() else hideCloseButton()
        root?.let { wm.updateViewLayout(it, lp) }
        requireNotNull(getSystemService(NotificationManager::class.java)).notify(ID, notification())
    }

    /** Draw a thin two-tone frame over the image without changing layout or decode dimensions. */
    private fun applyBorder(
        image: ImageView,
        enabled: Boolean,
    ) {
        if (image.clipToOutline == enabled) return
        image.clipToOutline = enabled
        if (!enabled) {
            image.foreground = null
            image.outlineProvider = ViewOutlineProvider.BACKGROUND
            return
        }
        val stroke = dp(1)
        val radius = dp(4).toFloat()

        /** The transparent interior preserves the pixels and inherits the image opacity. */
        fun line(
            color: Int,
            corner: Float,
        ) = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = corner
            setStroke(stroke, color)
        }
        image.outlineProvider =
            object : ViewOutlineProvider() {
                /** Clip only the photo, leaving navigation and close controls unchanged. */
                override fun getOutline(
                    view: View,
                    outline: Outline,
                ) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
        image.foreground =
            LayerDrawable(
                arrayOf(line(0xFF20372F.toInt(), radius), line(0xFFF8FAF8.toInt(), (radius - stroke).coerceAtLeast(0f))),
            ).apply {
                setLayerInset(1, stroke, stroke, stroke, stroke)
            }
    }

    /** Set touch-through window flags and cap obscuring opacity according to Android's touch security limit. */
    private fun setMode() {
        val p = lp ?: return
        p.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (state.passThrough) {
            p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            // Android 12+ allows touch-through for sufficiently transparent overlays.
            val maxOpacity =
                if (Build.VERSION.SDK_INT >=
                    31
                ) {
                    requireNotNull(getSystemService(android.hardware.input.InputManager::class.java)).maximumObscuringOpacityForTouch
                } else {
                    .8f
                }
            p.alpha = minOf(state.opacity, maxOpacity, .79f)
        } else {
            p.alpha = 1f
        }
    }

    /** Clamp the window position so controls remain reachable and optionally apply it to WindowManager. */
    private fun updateGeometry(
        g: Geometry,
        update: Boolean = true,
    ) {
        val p = lp ?: return
        val (w, h) = screen()
        val c = g.clamped(w, h, dp(36))
        p.x = c.x
        p.y = c.y
        p.width = c.width
        p.height = c.height
        if (update) {
            root?.let {
                try {
                    wm.updateViewLayout(it, p)
                } catch (e: Exception) {
                    fail(e)
                }
            }
        }
    }

    /** Persist the current overlay window's position and size. */
    private fun saveGeometry() {
        lp?.let { state.geometry = Geometry(it.x, it.y, it.width, it.height) }
    }

    inner class Gesture : View.OnTouchListener {
        private var oldX = 0f
        private var oldY = 0f
        private var oldSpan = 0f
        private var startW = 0
        private var startH = 0
        private var startX = 0
        private var startY = 0
        private var pinching = false
        private var ignoreMove = false
        private var dragged = false
        private var downX = 0f
        private var downY = 0f
        private val touchSlop = ViewConfiguration.get(this@OverlayService).scaledTouchSlop

        /** Measure the Euclidean distance between the first two touch pointers. */
        private fun span(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))

        /** Handle taps, dragging, and pinch resizing; persist final geometry and suppress accidental clicks after movement. */
        override fun onTouch(
            v: View,
            e: MotionEvent,
        ): Boolean {
            val p = lp ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    oldX = e.rawX
                    oldY = e.rawY
                    downX = oldX
                    downY = oldY
                    pinching = false
                    ignoreMove = false
                    dragged =
                        false
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (e.pointerCount == 2) {
                        dragged = true
                        hideCloseButton()
                        oldSpan = span(e).coerceAtLeast(1f)
                        startW = p.width
                        startH = p.height
                        startX = p.x
                        startY = p.y
                        pinching = true
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    if (pinching && e.pointerCount >= 2) {
                        val (sw, sh) = screen()
                        val aspect = startW.toFloat() / startH
                        val multiple = displayPageCount() > 1
                        val size =
                            fitOverlaySize(
                                startW * span(e) / oldSpan,
                                aspect,
                                sw,
                                sh,
                                dp(if (multiple) 120 else 90),
                                dp(if (multiple) 72 else 36),
                            )
                        val nw = size.width
                        val nh = size.height
                        updateGeometry(Geometry(startX + (startW - nw) / 2, startY + (startH - nh) / 2, nw, nh))
                    } else if (!ignoreMove) {
                        val x = e.rawX
                        val y = e.rawY
                        if (!dragged) {
                            if (hypot(x - downX, y - downY) <= touchSlop) return true
                            dragged = true
                            hideCloseButton()
                        }
                        updateGeometry(Geometry(p.x + (x - oldX).roundToInt(), p.y + (y - oldY).roundToInt(), p.width, p.height))
                        oldX = x
                        oldY = y
                    }
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    pinching = false
                    ignoreMove = true
                    saveGeometry()
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragged) v.performClick() else saveGeometry()
                }

                MotionEvent.ACTION_CANCEL -> {
                    saveGeometry()
                }
            }
            return true
        }
    }

    /** Refresh translated controls and refit the overlay after a configuration change. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLanguage()
        if (root !=
            null
        ) {
            runCatching { applySettings() }.onFailure { fail(it) }
        }
    }

    /** Unregister listeners, stop decoding, detach the overlay window and bitmap, and remove the foreground notification. */
    override fun onDestroy() {
        AppLanguage.preferences(this).unregisterOnSharedPreferenceChangeListener(languageListener)
        publishRunning(false)
        generation++
        job?.cancel(true)
        worker.shutdownNow()
        hideCloseButton()
        photo?.setImageDrawable(null)
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        photo = null
        close = null
        navigation = null
        previous = null
        nextPage = null
        pageLabel = null
        lp = null
        bitmap = null
        loadedRequest = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
