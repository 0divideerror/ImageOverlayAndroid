package io.github.zerodivideerror.imageoverlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : ThemedActivity() {
    private lateinit var state: OverlayState
    private var automaticUpdate: UpdateCheck? = null
    private var automaticNotice: android.app.AlertDialog? = null
    private var checkedOnLaunch = false
    private lateinit var preview: CropPreview
    private lateinit var permissionHelp: Button
    private lateinit var status: TextView
    private var statusMessage = R.string.no_selection

    /** Store and display a localized status resource so observer callbacks can distinguish transitions. */
    private fun setStatus(message: Int) {
        statusMessage = message
        status.setText(message)
    }

    private lateinit var clearImage: ImageButton
    private lateinit var resetCrop: ImageButton
    private lateinit var selectionActions: LinearLayout
    private lateinit var addImages: ImageButton
    private lateinit var clearAll: ImageButton
    private var management: android.app.AlertDialog? = null
    private var galleryRows: GalleryRows? = null
    private lateinit var previousImage: ImageButton
    private lateinit var nextImage: ImageButton
    private lateinit var previewImageNumber: TextView
    private var collectionJob: java.util.concurrent.Future<*>? = null
    private var collectionTicket = 0
    private var pendingGrants = emptySet<String>()
    private lateinit var overlayToggle: Button
    private lateinit var bottomOverlayToggle: Button
    private var startRequested = false
    private lateinit var pageMinus: Button
    private lateinit var pagePlus: Button
    private lateinit var pageCount: TextView
    private lateinit var overlapControls: LinearLayout
    private lateinit var overlapValue: TextView
    private lateinit var overlapSeek: SeekBar
    private lateinit var zoomValue: TextView
    private lateinit var zoomMinus: Button
    private lateinit var zoomPlus: Button
    private lateinit var zoomReset: Button
    private var previewZoom = 1f
    private var tileGeneration = 0
    private var tileJob: java.util.concurrent.Future<*>? = null
    private val tileWorker =
        java.util.concurrent.ThreadPoolExecutor(
            1,
            1,
            0L,
            java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        )
    private lateinit var pass: Switch
    private lateinit var border: Switch
    private lateinit var opacityValue: TextView
    private lateinit var opacity: SeekBar
    private var bitmap: Bitmap? = null
    private var bitmapSelection: ImageSelection? = null
    private var loadingSelection: ImageSelection? = null
    private var job: java.util.concurrent.Future<*>? = null
    private var pendingShow = false
    private var syncing = false
    private var generation = 0
    private val worker =
        java.util.concurrent.ThreadPoolExecutor(
            1,
            1,
            0L,
            java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        )
    private val bg: Int
        get() = palette.background
    private val ink: Int
        get() = palette.ink
    private val green: Int
        get() = palette.accent
    private val stopRed: Int
        get() = palette.danger
    private val warningYellow: Int
        get() = palette.warning
    private val warningInk: Int
        get() = palette.onWarning

    /** Build the editor screen, wire controls, and restore any pending overlay request. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        state = OverlayState(this)
        pendingShow = savedInstanceState?.getBoolean("pendingShow") ?: false
        val scroll =
            ScrollView(this).apply {
                setBackgroundColor(bg)
                setFillViewport(true)
            }
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(24), dp(20), dp(24))
            }
        scroll.addView(body)
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(scroll)
        val heading =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        heading.addView(label(getString(R.string.app_name), 30, true), LinearLayout.LayoutParams(0, -2, 1f))
        val languageButton =
            ImageButton(this).apply {
                background = rounded(palette.surface, 12)
                setImageResource(R.drawable.ic_language)
                setColorFilter(green)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = getString(R.string.language_current, languageName(AppLanguage.choice(this@MainActivity)))
                tooltipText = contentDescription
                setOnClickListener { chooseLanguage() }
            }
        heading.addView(languageButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
        val themeButton =
            ImageButton(this).apply {
                background = rounded(palette.surface, 12)
                setImageResource(R.drawable.ic_theme)
                setColorFilter(green)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = getString(R.string.theme_current, themeName(AppTheme.choice(this@MainActivity)))
                tooltipText = contentDescription
                setOnClickListener { chooseTheme() }
            }
        heading.addView(themeButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
        body.addView(heading)
        body.addView(label(getString(R.string.description), 14))
        status = label("", 13)
        body.addView(status, spacing(-1, -2, 12))
        permissionHelp =
            button(getString(R.string.open_app_info), false) {
                runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                    .onFailure { setStatus(R.string.app_info_error) }
            }
        body.addView(permissionHelp, spacing(-1, dp(48), 6))
        overlayToggle = button(getString(R.string.show_overlay), true) { toggleOverlay() }.apply { id = R.id.overlay_toggle_top }
        body.addView(overlayToggle, spacing(-1, dp(56), 8))
        preview =
            CropPreview(this).apply {
                background = rounded(palette.preview, 16)
                clipToOutline = true
                setOnClickListener { if (state.uri == null) pick() }
                onCropCommitted = { crop ->
                    state.crop = crop
                    updateCropReset()
                    refreshOverlay()
                }
                onPagesCommitted = { layout ->
                    state.pages = layout
                    updatePreview()
                    refreshOverlay()
                }
                onViewportChanged = { region -> requestPreviewRegion(region) }
                onZoomChanged = { zoom ->
                    previewZoom = zoom
                    updateZoomControls()
                }
            }
        val gallery =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(palette.preview, 16)
                clipToOutline = true
            }
        body.addView(gallery, spacing(-1, -2, 14))
        val stage = FrameLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        gallery.addView(stage, -1, dp(320))
        stage.addView(preview, -1, -1)

        /** Touch passes through to the editor for gesture arbitration. Accessibility clicks remain independent. */
        fun action(
            icon: Int,
            description: Int,
            gravity: Int,
            click: () -> Unit,
        ): ImageButton {
            val control =
                object : ImageButton(this@MainActivity) {
                    /** Let the preview distinguish taps from a drag starting on a crop handle. */
                    override fun onTouchEvent(event: android.view.MotionEvent): Boolean =
                        if (bitmap == null &&
                            description == R.string.remove_image
                        ) {
                            super.onTouchEvent(event)
                        } else {
                            false
                        }

                    /** Invoke the same action from keyboard or accessibility focus. */
                    override fun performClick(): Boolean = super.performClick()
                }.apply {
                    setImageResource(icon)
                    setColorFilter(if (description == R.string.remove_image) palette.danger else green)
                    setBackgroundColor(Color.TRANSPARENT)
                    contentDescription = getString(description)
                    setOnClickListener { click() }
                }
            stage.addView(control, FrameLayout.LayoutParams(dp(48), dp(48), gravity))
            return control
        }
        previousImage =
            action(R.drawable.ic_previous, R.string.previous_image, Gravity.START or Gravity.CENTER_VERTICAL) { changePreviewImage(-1) }
        nextImage = action(R.drawable.ic_next, R.string.next_image, Gravity.END or Gravity.CENTER_VERTICAL) { changePreviewImage(1) }
        clearImage =
            action(R.drawable.ic_remove_current, R.string.remove_image, Gravity.END or Gravity.TOP) {
                val current = state.collection ?: return@action
                removeSource(current, current.editIndex)
            }
        preview.onNavigate = { changePreviewImage(it) }
        preview.onRemove = { clearImage.performClick() }
        selectionActions =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

        /** Add a compact action with an accessible label and full touch target. */
        fun tool(
            icon: Int,
            label: Int,
            action: () -> Unit,
        ): ImageButton {
            val control =
                warningIcon(icon, label, action).apply {
                    setBackgroundResource(android.R.drawable.list_selector_background)
                    setColorFilter(green)
                }
            selectionActions.addView(control, dp(48), dp(48))
            return control
        }
        addImages = tool(R.drawable.ic_gallery_add, R.string.add_images) { pick(true) }
        tool(R.drawable.ic_gallery_grid, R.string.manage_images) { manageImages() }
        previewImageNumber = label("", 14, true).apply { gravity = Gravity.CENTER }
        selectionActions.addView(previewImageNumber, LinearLayout.LayoutParams(0, dp(48), 1f))
        resetCrop =
            tool(R.drawable.ic_reset_crop, R.string.reset_crop) {
                state.crop = Crop()
                updatePreview()
                refreshOverlay()
            }
        clearAll =
            tool(R.drawable.ic_delete, R.string.clear_selection) {
                clearSelection(R.string.selection_cleared)
            }
        gallery.addView(selectionActions, -1, dp(48))
        body.addView(button(getString(R.string.my_sets), false) { showMySets() }, spacing(-1, dp(48), 8))
        val zoomRow =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        zoomValue = label(getString(R.string.zoom_percent, 100), 13, true).apply { gravity = Gravity.CENTER_VERTICAL }
        zoomMinus = button("−", false) { preview.zoomBy(1f / 1.5f) }.apply { contentDescription = getString(R.string.zoom_out) }
        zoomPlus = button("＋", false) { preview.zoomBy(1.5f) }.apply { contentDescription = getString(R.string.zoom_in) }
        zoomReset = button(getString(R.string.fit_preview), false) { preview.resetZoom() }
        zoomRow.addView(zoomValue, LinearLayout.LayoutParams(0, dp(44), 1f))
        zoomRow.addView(zoomMinus, LinearLayout.LayoutParams(dp(42), dp(44)).apply { rightMargin = dp(4) })
        zoomRow.addView(zoomPlus, LinearLayout.LayoutParams(dp(42), dp(44)).apply { rightMargin = dp(4) })
        zoomRow.addView(zoomReset, LinearLayout.LayoutParams(dp(92), dp(44)))
        body.addView(zoomRow, spacing(-1, dp(44), 6))
        body.addView(label(getString(R.string.preview_help), 13), spacing(-1, -2, 6))
        val paging =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        pageMinus = button("−", false) { changePageCount(-1) }.apply { contentDescription = getString(R.string.remove_page) }
        pagePlus = button("＋", false) { changePageCount(1) }.apply { contentDescription = getString(R.string.add_page) }
        pageCount = label("", 14, true).apply { gravity = Gravity.CENTER }
        paging.addView(pageMinus, LinearLayout.LayoutParams(dp(48), dp(44)))
        paging.addView(pageCount, LinearLayout.LayoutParams(0, dp(44), 1f))
        paging.addView(pagePlus, LinearLayout.LayoutParams(dp(48), dp(44)))
        body.addView(paging, spacing(-1, dp(48), 8))
        body.addView(label(getString(R.string.pages_help), 13), spacing(-1, -2, 4))
        overlapControls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        overlapValue = label("", 14, true)
        overlapControls.addView(overlapValue)
        overlapSeek =
            SeekBar(this).apply {
                max = PageLayout.MAX_OVERLAP
                contentDescription = getString(R.string.page_overlap)
                progress = state.pages.overlapPercent
            }
        overlapControls.addView(overlapSeek)
        overlapControls.addView(label(getString(R.string.page_overlap_help), 13))
        overlapSeek.setOnSeekBarChangeListener(
            onSeek({ progress ->
                state.pages = state.pages.withOverlap(progress)
                updatePreview()
            }, { refreshOverlay() }),
        )
        body.addView(overlapControls, spacing(-1, -2, 10))
        body.addView(label(getString(R.string.opacity), 18, true), spacing(-1, -2, 20))
        opacityValue = label("", 14)
        body.addView(opacityValue)
        opacity =
            SeekBar(this).apply {
                max = 90
                progress = ((state.opacity - .1f) * 100).toInt().coerceIn(0, 90)
            }
        body.addView(opacity)
        opacity.setOnSeekBarChangeListener(
            onSeek({ p ->
                state.opacity = (p + 10) / 100f
                updatePreview()
                opacityValue.text =
                    getString(R.string.percent, p + 10)
            }, { refreshOverlay() }),
        )
        border =
            Switch(this).apply {
                text = getString(R.string.overlay_border)
                setTextColor(ink)
                isChecked = state.overlayBorder
                setOnCheckedChangeListener { _, checked ->
                    if (!syncing) {
                        state.overlayBorder = checked
                        refreshOverlay()
                    }
                }
            }
        body.addView(border, spacing(-1, dp(50), 8))
        pass =
            Switch(this).apply {
                text = getString(R.string.touch_through)
                setTextColor(ink)
                isChecked = state.passThrough
                setOnCheckedChangeListener { _, checked ->
                    if (!syncing) {
                        state.passThrough = checked
                        if (checked) requestNotifications()
                        refreshOverlay()
                    }
                }
            }
        body.addView(pass, spacing(-1, dp(50), 8))
        body.addView(label(getString(R.string.touch_through_help), 13))
        bottomOverlayToggle = button(getString(R.string.show_overlay), true) { toggleOverlay() }.apply { id = R.id.overlay_toggle_bottom }
        body.addView(bottomOverlayToggle, spacing(-1, dp(56), 16))
        body.addView(
            button(getString(R.string.reset_position), false) {
                state.geometry = null
                refreshOverlay()
                Toast.makeText(this, getString(R.string.position_reset), Toast.LENGTH_SHORT).show()
            },
            spacing(-1, dp(48), 8),
        )
        body.addView(label(getString(R.string.overlay_help), 13), spacing(-1, -2, 14))
        body.addView(
            button(getString(R.string.about_title), false) {
                startActivity(Intent(this, AboutActivity::class.java))
            },
            spacing(-1, dp(48), 18),
        )
        updatePreview()
    }

    /** Open the saved-set screen with the revision of the currently decoded selection. */
    private fun showMySets() {
        cancelCollectionLoad()
        cancelSavedSetLoad()
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(this, MySetsActivity::class.java)
                .putExtra(
                    MySetsActivity.EXTRA_EDIT_REVISION,
                    if (bitmap != null &&
                        bitmapSelection == state.selection
                    ) {
                        state.selection?.revision ?: -1L
                    } else {
                        -1L
                    },
                ),
            MySetsActivity.REQUEST,
        )
    }

    private var requestedSetName: String? = null
    private var savedSetJob: java.util.concurrent.Future<*>? = null
    private var savedSetGeneration = 0

    /** Invalidate outstanding set-loading callbacks, cancel their work, and purge queued tasks. */
    private fun cancelSavedSetLoad() {
        savedSetGeneration++
        savedSetJob?.cancel(true)
        savedSetJob = null
        worker.purge()
    }

    /** Decode first: a stale/deleted saved image must not discard the current editing session. */
    private fun loadNamedSet(name: String) {
        val set =
            state.savedSets.firstOrNull { it.name == name } ?: run {
                setStatus(R.string.set_missing)
                Toast.makeText(this, R.string.set_missing, Toast.LENGTH_LONG).show()
                recoverPreviousPreview()
                return
            }
        cancelSavedSetLoad()
        // A previous preview completion must not clear the selection during a new set load.
        generation++
        job?.cancel(true)
        worker.purge()
        job = null
        loadingSelection = null
        val token = savedSetGeneration
        val previous = state.selection
        setStatus(R.string.loading_set)
        val ctx = applicationContext
        val activity = java.lang.ref.WeakReference(this)
        val main = Handler(Looper.getMainLooper())
        savedSetJob =
            worker.submit {
                val result =
                    runCatching {
                        set.collection?.let { checkCollectionReadable(ctx, it) }
                        loadImage(ctx, set.uri, 1024)
                    }
                main.post {
                    val target = activity.get()
                    if (target == null) {
                        result.getOrNull()?.recycle()
                    } else {
                        target.completeSavedSetLoad(token, previous, set, result)
                    }
                }
            }
    }

    /** Accept a decoded set only if its generation, selection, and record are still current; otherwise dispose of the result. */
    private fun completeSavedSetLoad(
        token: Int,
        previous: ImageSelection?,
        set: SavedSet,
        result: Result<Bitmap>,
    ) {
        if (isDestroyed || isFinishing || token != savedSetGeneration) {
            result.getOrNull()?.recycle()
            return
        }
        savedSetJob = null
        if (state.selection != previous || state.savedSets.none { it == set }) {
            result.getOrNull()?.recycle()
            if (state.uri == null) {
                discardPreview()
                setStatus(R.string.no_selection)
            } else {
                loadPreview()
            }
            return
        }
        result
            .onSuccess { decoded ->
                discardPreview()
                if (!state.restoreSet(set.name)) {
                    decoded.recycle()
                    setStatus(R.string.set_missing)
                    Toast.makeText(this, R.string.set_missing, Toast.LENGTH_LONG).show()
                    recoverPreviousPreview()
                    return@onSuccess
                }
                bitmap = decoded
                bitmapSelection = state.selection
                updatePreview()
                setStatus(if (OverlayService.running) R.string.overlay_running else R.string.image_selected)
                if (pendingShow) {
                    pendingShow = false
                    requestShow()
                } else {
                    refreshOverlay()
                }
            }.onFailure {
                val message = if (it is OutOfMemoryError) R.string.preview_memory_error else R.string.set_image_unavailable
                setStatus(message)
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                recoverPreviousPreview()
            }
    }

    /** Keep or reload the previous selection after a saved-set load fails. */
    private fun recoverPreviousPreview() {
        if (state.uri == null) {
            if (bitmap != null || bitmapSelection != null) discardPreview()
            return
        }
        if (bitmap == null || bitmapSelection != state.selection) loadPreview()
    }

    /** Map a stable language choice to its localized display label. */
    private fun languageName(choice: LanguageChoice): String =
        getString(
            when (choice) {
                LanguageChoice.SYSTEM -> R.string.language_system
                LanguageChoice.JAPANESE -> R.string.language_japanese
                LanguageChoice.ENGLISH -> R.string.language_english
            },
        )

    /** Show language choices and recreate the activity if the persisted choice changes. */
    private fun chooseLanguage() {
        val choices = LanguageChoice.entries
        android.app.AlertDialog
            .Builder(this)
            .setTitle(R.string.language)
            .setSingleChoiceItems(
                choices.map { languageName(it) }.toTypedArray(),
                choices.indexOf(AppLanguage.choice(this)),
            ) { dialog, index ->
                dialog.dismiss()
                val choice = choices[index]
                if (choice != AppLanguage.choice(this)) {
                    AppLanguage.save(this, choice)
                    recreate()
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Map stable theme identifiers to translated labels. */
    private fun themeName(choice: ThemeChoice): String =
        getString(
            when (choice) {
                ThemeChoice.SYSTEM -> R.string.theme_system
                ThemeChoice.LIGHT -> R.string.theme_light
                ThemeChoice.DARK -> R.string.theme_dark
                ThemeChoice.HIGH_CONTRAST -> R.string.theme_high_contrast
            },
        )

    /** Choose one appearance with a checked radio item, then rebuild the editor without changing saved edits. */
    private fun chooseTheme() {
        val choices = ThemeChoice.entries
        android.app.AlertDialog
            .Builder(this)
            .setTitle(R.string.theme_settings)
            .setSingleChoiceItems(
                choices.map { themeName(it) }.toTypedArray(),
                choices.indexOf(AppTheme.choice(this)),
            ) { dialog, index ->
                dialog.dismiss()
                val choice = choices[index]
                if (choice != AppTheme.choice(this)) {
                    AppTheme.save(this, choice)
                    recreate()
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Refresh shared settings and permissions, then restore a requested set or reload the current source. */
    override fun onResume() {
        super.onResume()
        if (!::state.isInitialized) return
        maybeCheckForUpdate()
        syncing = true
        pass.isChecked = state.passThrough
        border.isChecked = state.overlayBorder
        syncing = false
        updatePreview()
        setStatus(
            when {
                state.uri == null -> R.string.no_selection
                !Settings.canDrawOverlays(this) -> R.string.permission_needed
                OverlayService.running -> R.string.overlay_running
                else -> R.string.ready
            },
        )
        permissionHelp.visibility = if (Settings.canDrawOverlays(this)) View.GONE else View.VISIBLE
        requestedSetName?.let { name ->
            requestedSetName = null
            loadNamedSet(name)
            return
        }
        if (savedSetJob != null) return
        if (state.uri == null) {
            discardPreview()
        } else {
            loadPreview()
        }
    }

    /** Preserve the pending overlay-show request across activity recreation. */
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pendingShow", pendingShow)
        super.onSaveInstanceState(outState)
    }

    /** Prefer the system photo picker and retain the document provider fallback. */
    @Suppress("DEPRECATION")
    private fun pick(
        append: Boolean = false,
        files: Boolean = false,
    ) {
        val remaining = pickerCapacity(if (append) state.collection?.images?.size ?: 0 else 0)
        if (remaining == 0) {
            setStatus(R.string.collection_limit)
            return
        }
        cancelCollectionLoad()
        cancelSavedSetLoad()
        val code = if (append) 103 else 100
        if (!files && (
                Build.VERSION.SDK_INT >= 33 ||
                    (
                        Build.VERSION.SDK_INT >= 30 && android.os.ext.SdkExtensions
                            .getExtensionVersion(Build.VERSION_CODES.R) >= 2
                    )
            )
        ) {
            try {
                val photos =
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        type = "image/*"
                        if (remaining > 1) {
                            putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, remaining)
                        }
                    }
                startActivityForResult(photos, code)
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // Some system images lack an installed photo picker.
            } catch (_: SecurityException) {
                // A restricted profile may still allow the document picker.
            }
        }
        try {
            val documents =
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "image/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, remaining > 1)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
            startActivityForResult(documents, code)
        } catch (_: Exception) {
            setStatus(R.string.picker_error)
        }
    }

    /** Process the selected document, saved-set result, or overlay permission result. */
    @Deprecated("Activity result API")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode in listOf(100, 103) && resultCode == RESULT_OK) {
            acceptDocuments(data, requestCode == 103)
        } else if (requestCode == MySetsActivity.REQUEST && resultCode == RESULT_OK) {
            requestedSetName = data?.getStringExtra(MySetsActivity.EXTRA_NAME)
        } else if (requestCode == 101) {
            if (!Settings.canDrawOverlays(this)) {
                pendingShow = false
                updateOverlayToggle()
                setStatus(R.string.permission_denied)
            }
        }
    }

    /** Remove exactly the displayed source. Reject callbacks from stale management rows. */
    private fun removeSource(
        snapshot: ImageCollection,
        index: Int,
    ): Boolean {
        if (snapshot != state.collection || index !in snapshot.images.indices) return false
        cancelCollectionLoad()
        val next = snapshot.remove(index)
        if (next != null) return applyCollectionEdit(next)
        clearSelection(R.string.selection_cleared)
        return state.uri == null
    }

    /** Cancel stale collection validation and release only grants not retained elsewhere. */
    private fun cancelCollectionLoad() {
        collectionTicket++
        collectionJob?.cancel(true)
        collectionJob = null
        worker.purge()
        pendingGrants.forEach(state::abandonGrant)
        pendingGrants = emptySet()
    }

    /** Obtain all grants, reject invalid or oversized batches, and validate before replacing the editor. */
    private fun acceptDocuments(
        data: Intent?,
        append: Boolean,
    ) {
        val selected = linkedSetOf<Uri>()
        data?.clipData?.let { clip ->
            if (clip.itemCount > ImageCollection.MAX_IMAGES) {
                setStatus(R.string.collection_limit)
                return
            }
            for (i in 0 until clip.itemCount) {
                val item = clip.getItemAt(i).uri
                if (item == null) {
                    setStatus(R.string.image_rejected)
                    return
                }
                selected.add(item)
            }
        }
        data?.data?.let(selected::add)
        if (selected.isEmpty()) return
        val uris = selected.map(Uri::toString)
        if (selected.any { it.scheme != "content" || it.authority.isNullOrBlank() } || uris.any { !ImageCollection.validUri(it) }) {
            setStatus(R.string.image_rejected)
            return
        }
        val previous = state.selection
        val current = state.collection
        if (append && current == null) return
        val next =
            if (append && current != null) {
                current.append(uris)
            } else {
                runCatching { ImageCollection.create(uris.map { CollectionImage(it) }) }.getOrNull()
            }
        if (next == null) {
            setStatus(R.string.collection_limit)
            return
        }
        if (append && next == current) return
        cancelCollectionLoad()
        val acquired = mutableSetOf<String>()
        try {
            selected.filterNot { append && it.toString() in current?.uris.orEmpty() }.forEach { uri ->
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                acquired.add(uri.toString())
            }
        } catch (e: Exception) {
            acquired.forEach(state::abandonGrant)
            setStatus(R.string.image_access_error)
            return
        }
        // Preserve the existing editor until validation has succeeded for every selected source.
        pendingGrants = acquired.toSet()
        val ticket = ++collectionTicket
        val target = java.lang.ref.WeakReference(this)
        val ctx = applicationContext
        val main = Handler(Looper.getMainLooper())
        val legacySingle = !append && selected.size == 1 && state.multiCollection == null
        setStatus(R.string.loading_collection)
        collectionJob =
            worker.submit {
                val result = runCatching { checkCollectionReadable(ctx, next) }
                main.post { target.get()?.completeCollectionLoad(ticket, previous, current, next, legacySingle, append, result) }
            }
    }

    /** Accept only the still-current validated batch and clean up uncommitted grants on every outcome. */
    private fun completeCollectionLoad(
        ticket: Int,
        previous: ImageSelection?,
        original: ImageCollection?,
        next: ImageCollection,
        legacySingle: Boolean,
        append: Boolean,
        result: Result<Unit>,
    ) {
        if (ticket != collectionTicket || isDestroyed || isFinishing) return
        collectionJob = null
        val grants = pendingGrants
        pendingGrants = emptySet()
        if (previous != state.selection || original != state.collection || result.isFailure) {
            grants.forEach(state::abandonGrant)
            setStatus(if (result.exceptionOrNull() is OutOfMemoryError) R.string.preview_memory_error else R.string.image_rejected)
            return
        }
        val applied = if (legacySingle) state.selectImage(next.editor.uri) else state.replaceCollection(next, resetGeometry = !append)
        grants.forEach(state::abandonGrant)
        if (!applied) {
            setStatus(R.string.set_write_error)
            return
        }
        discardPreview()
        loadPreview()
    }

    /** Persist a collection edit and reload the selected source if its revision changed. */
    private fun applyCollectionEdit(next: ImageCollection): Boolean {
        val old = state.multiCollection
        val applied =
            if (old != null && next.uris == old.uris && next.editor.uri == old.editor.uri) {
                state.updateCollection(next)
            } else {
                state.replaceCollection(next)
            }
        if (!applied) {
            setStatus(R.string.set_write_error)
            return false
        }
        if (bitmapSelection != state.selection) {
            setStatus(R.string.loading_collection)
            discardPreview()
            loadPreview()
        } else {
            updatePreview()
            refreshOverlay()
        }
        return true
    }

    /** Switch the preview's editor source without changing the overlay's displayed page. */
    private fun changePreviewImage(delta: Int) {
        val current = state.multiCollection ?: return
        val target = current.editIndex + delta
        if (target in current.images.indices) applyCollectionEdit(current.edit(target))
    }

    /** List selected images in display order, with independent editing, movement, deletion and presentation controls. */
    private fun manageImages() {
        galleryRows?.close()
        management?.dismiss()
        val collection = state.collection ?: return
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(6), dp(16), dp(16))
            }
        val scroll = ScrollView(this).apply { addView(body) }
        val dialog =
            android.app.AlertDialog
                .Builder(this)
                .setTitle(R.string.manage_images)
                .setView(scroll)
                .setNegativeButton(R.string.close_dialog, null)
                .create()
        val files =
            button(getString(R.string.add_files), false) {
                dialog.dismiss()
                pick(true, files = true)
            }
        files.isEnabled = collection.images.size < ImageCollection.MAX_IMAGES
        val rows =
            GalleryRows(
                this,
                scroll,
                body,
                collection,
                select = { snapshot, index ->
                    val current = state.collection
                    if (current != null && current.images == snapshot.images && applyCollectionEdit(current.edit(index))) dialog.dismiss()
                },
                remove = { snapshot, index ->
                    val current = state.collection
                    val removed = current != null && current.images == snapshot.images && removeSource(current, index)
                    if (removed) {
                        files.isEnabled = true
                        if (state.uri == null) dialog.dismiss()
                    }
                    removed
                },
                move = { snapshot, from, to ->
                    val current = state.collection
                    current != null && current.images == snapshot.images && applyCollectionEdit(current.move(from, to))
                },
            )
        rows.attach { active ->
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setText(if (active) R.string.done_sorting else R.string.close_dialog)
        }
        body.addView(files, -1, dp(48))
        management = dialog
        galleryRows = rows
        dialog.setOnDismissListener {
            rows.close()
            if (management === dialog) {
                management = null
                galleryRows = null
            }
        }
        dialog.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            if (!rows.exitSorting()) dialog.dismiss()
        }
    }

    /** Stop a running or pending overlay, or request a new one. */
    private fun toggleOverlay() {
        if (OverlayService.running || pendingShow || startRequested) {
            pendingShow = false
            startRequested = false
            stopService(Intent(this, OverlayService::class.java))
            setStatus(R.string.overlay_stopped)
            updateOverlayToggle()
        } else {
            requestShow()
        }
    }

    /** Synchronize both show/stop buttons with the running, pending, and selected-image states. */
    private fun updateOverlayToggle() {
        if (!::overlayToggle.isInitialized || !::bottomOverlayToggle.isInitialized) return
        val active = OverlayService.running || pendingShow || startRequested
        val enabled = active || state.uri != null
        for (toggle in listOf(overlayToggle, bottomOverlayToggle)) {
            toggle.setText(if (active) R.string.stop_overlay else R.string.show_overlay)
            (toggle.background as? GradientDrawable)?.setColor(if (active) stopRed else green)
            toggle.setTextColor(if (active) palette.onDanger else palette.onAccent)
            toggle.isEnabled = enabled
            toggle.alpha = if (enabled || palette.highContrast) 1f else .45f
            if (!enabled && palette.highContrast) {
                (toggle.background as? GradientDrawable)?.setColor(palette.surface)
                toggle.setTextColor(palette.disabled)
            }
        }
    }

    private val overlayObserver: () -> Unit = {
        startRequested = false
        updateOverlayToggle()
        if (::status.isInitialized) {
            if (OverlayService.running) {
                setStatus(R.string.overlay_running)
            } else if (statusMessage == R.string.overlay_running || statusMessage == R.string.overlay_starting) {
                setStatus(R.string.overlay_stopped)
            }
        }
    }

    /** Verify selection readiness and overlay permission before starting the service. */
    private fun requestShow() {
        if (state.uri == null) {
            pick()
            return
        }
        if (bitmapSelection != state.selection || loadingSelection != null) {
            pendingShow = true
            updateOverlayToggle()
            loadPreview()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            pendingShow = true
            updateOverlayToggle()
            @Suppress("DEPRECATION")
            try {
                startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), 101)
            } catch (e: Exception) {
                pendingShow = false
                updateOverlayToggle()
                Toast.makeText(this, getString(R.string.settings_error), Toast.LENGTH_LONG).show()
            }
            return
        }
        requestNotifications()
        showService()
    }

    /** Request notification permission once on Android 13 or later when needed. */
    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("notificationAsked", false)
        ) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notificationAsked", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 200)
        }
    }

    /** Start or refresh the foreground overlay service and recover the button state if startup fails. */
    private fun showService() {
        try {
            startRequested = true
            updateOverlayToggle()
            startForegroundService(Intent(this, OverlayService::class.java).setAction(OverlayService.SHOW))
            setStatus(R.string.overlay_starting)
        } catch (e: Exception) {
            startRequested = false
            updateOverlayToggle()
            Toast.makeText(this, getString(R.string.start_error), Toast.LENGTH_LONG).show()
        }
    }

    /** Refresh an already running overlay only while overlay permission is available. */
    private fun refreshOverlay() {
        if (OverlayService.running && Settings.canDrawOverlays(this)) showService()
    }

    /** Invalidate queued preview work and detach references to the previous image before redrawing. */
    private fun discardPreview() {
        cancelSavedSetLoad()
        generation++
        job?.cancel(true)
        worker.purge()
        job = null
        loadingSelection = null
        bitmapSelection = null
        bitmap = null
        updatePreview()
    }

    /** Stop the overlay, clear the current image reference, and display the supplied status message. */
    private fun clearSelection(message: Int) {
        cancelCollectionLoad()
        pendingShow = false
        startRequested = false
        stopService(Intent(this, OverlayService::class.java))
        if (state.selection != null && !state.clearSelection()) {
            setStatus(R.string.set_write_error)
            return
        }
        discardPreview()
        setStatus(message)
    }

    /** Decode the current image off the UI thread, or recheck access when the existing bitmap can be reused. */
    private fun loadPreview() {
        val selection = state.selection ?: return
        if (loadingSelection == selection) return
        loadingSelection = selection
        val ticket = ++generation
        val reuse = bitmapSelection == selection && bitmap != null
        val collection = state.multiCollection
        job?.cancel(true)
        worker.purge()
        val ctx = applicationContext
        val activity = java.lang.ref.WeakReference(this)
        val main = Handler(Looper.getMainLooper())
        job =
            worker.submit {
                val result =
                    runCatching {
                        if (collection != null) checkCollectionReadable(ctx, collection)
                        if (reuse) {
                            if (collection == null) checkImageReadable(ctx, selection.uri)
                            null
                        } else {
                            loadImage(ctx, selection.uri, 1024)
                        }
                    }
                main.post {
                    val target = activity.get()
                    if (target == null) {
                        result.getOrNull()?.recycle()
                    } else {
                        target.completePreviewLoad(ticket, selection, result)
                    }
                }
            }
    }

    /** Handle a current preview result, discard stale bitmaps, and distinguish memory exhaustion from missing images. */
    private fun completePreviewLoad(
        ticket: Int,
        selection: ImageSelection,
        result: Result<Bitmap?>,
    ) {
        if (ticket != generation || isDestroyed) {
            result.getOrNull()?.recycle()
            return
        }
        job = null
        loadingSelection = null
        if (state.selection != selection) {
            result.getOrNull()?.recycle()
            if (state.uri == null) {
                pendingShow = false
                discardPreview()
                setStatus(R.string.image_unavailable)
            }
            return
        }
        result
            .onSuccess { next ->
                val changed = bitmapSelection != selection
                if (next != null) {
                    bitmap = next
                    bitmapSelection = selection
                }
                updatePreview()
                setStatus(if (OverlayService.running) R.string.overlay_running else R.string.image_selected)
                if (pendingShow) {
                    pendingShow = false
                    requestShow()
                } else if (changed) {
                    refreshOverlay()
                }
            }.onFailure {
                if (it is OutOfMemoryError) {
                    pendingShow = false
                    stopService(Intent(this, OverlayService::class.java))
                    discardPreview()
                    setStatus(R.string.preview_memory_error)
                } else {
                    clearSelection(if (it is ImageRejectedException) R.string.image_rejected else R.string.image_missing)
                }
            }
    }

    /** Cancel obsolete tile work and decode the requested zoomed region on a dedicated worker. */
    private fun requestPreviewRegion(region: PreviewRegion?) {
        val ticket = ++tileGeneration
        tileJob?.cancel(true)
        tileWorker.purge()
        tileJob = null
        if (region == null) {
            preview.setTile(null)
            return
        }
        val selection = state.selection ?: return
        if (bitmapSelection != selection || isDestroyed || tileWorker.isShutdown) return
        val ctx = applicationContext
        val activity = java.lang.ref.WeakReference(this)
        val main = Handler(Looper.getMainLooper())
        tileJob =
            tileWorker.submit {
                val result = runCatching { loadPreviewRegion(ctx, selection, region) }
                main.post {
                    val decoded = result.getOrNull() ?: return@post
                    val target = activity.get()
                    if (target == null || ticket != target.tileGeneration || target.isDestroyed || target.state.selection != selection) {
                        decoded.bitmap.recycle()
                    } else {
                        target.tileJob = null
                        target.preview.setTile(decoded)
                    }
                }
            }
    }

    /** Update zoom text and enable only controls valid for the current viewport and image. */
    private fun updateZoomControls() {
        if (!::zoomValue.isInitialized) return
        zoomValue.text = getString(R.string.zoom_percent, (previewZoom * 100).toInt())
        zoomMinus.isEnabled = bitmap != null && previewZoom > 1.001f
        zoomPlus.isEnabled = bitmap != null && previewZoom < PreviewTransform.MAX_ZOOM - .001f
        zoomReset.isEnabled = zoomMinus.isEnabled
        for (b in listOf(zoomMinus, zoomPlus, zoomReset)) b.alpha = if (b.isEnabled || palette.highContrast) 1f else .45f
    }

    /** Rebuild evenly spaced pages at the requested count while preserving the overlap percentage. */
    private fun changePageCount(delta: Int) {
        if (state.uri == null) return
        val previous = state.pages
        state.pages = PageLayout.even(previous.count + delta).withOverlap(previous.overlapPercent)
        updatePreview()
        refreshOverlay()
    }

    /** Render the preview and synchronize editing controls with persisted overlay settings. */
    private fun updatePreview() {
        opacityValue.text = getString(R.string.percent, (state.opacity * 100).toInt())
        val layout = state.pages
        preview.setImage(bitmap, state.crop, state.opacity, layout, state.uri == null)
        updateZoomControls()
        pageCount.text =
            if (layout.count ==
                1
            ) {
                getString(R.string.no_pages)
            } else {
                resources.getQuantityString(R.plurals.page_count, layout.count, layout.count)
            }
        overlapControls.visibility = if (state.uri != null && layout.count > 1) View.VISIBLE else View.GONE
        overlapValue.text = getString(R.string.page_overlap_value, layout.overlapPercent)
        if (overlapSeek.progress != layout.overlapPercent) overlapSeek.progress = layout.overlapPercent
        pageMinus.isEnabled = state.uri != null && layout.count > 1
        pagePlus.isEnabled = state.uri != null && layout.count < PageLayout.MAX_PAGES
        pageMinus.alpha = if (pageMinus.isEnabled || palette.highContrast) 1f else .45f
        pagePlus.alpha = if (pagePlus.isEnabled || palette.highContrast) 1f else .45f
        selectionActions.visibility = if (state.uri != null) View.VISIBLE else View.GONE
        val collection = state.multiCollection
        val multiple = (collection?.images?.size ?: 0) > 1
        preview.navigationEnabled = multiple
        clearImage.visibility = if (state.uri != null) View.VISIBLE else View.GONE
        previewImageNumber.visibility = if (multiple) View.VISIBLE else View.INVISIBLE
        previousImage.visibility = if (multiple) View.VISIBLE else View.GONE
        nextImage.visibility = if (multiple) View.VISIBLE else View.GONE
        if (collection != null) {
            previewImageNumber.text = getString(R.string.preview_image_number, collection.editIndex + 1, collection.images.size)
            previousImage.isEnabled = collection.editIndex > 0
            nextImage.isEnabled = collection.editIndex < collection.images.lastIndex
            previousImage.alpha = if (previousImage.isEnabled || palette.highContrast) 1f else .18f
            nextImage.alpha = if (nextImage.isEnabled || palette.highContrast) 1f else .18f
        }
        clearAll.visibility = if (multiple) View.VISIBLE else View.INVISIBLE
        addImages.isEnabled = (collection?.images?.size ?: 0) < ImageCollection.MAX_IMAGES
        addImages.alpha = if (addImages.isEnabled || palette.highContrast) 1f else .4f
        clearImage.isEnabled = state.uri != null
        clearImage.alpha = if (clearImage.isEnabled || palette.highContrast) 1f else .45f
        updateCropReset()
        if (palette.highContrast) {
            for (control in listOf(previousImage, nextImage, addImages)) {
                control.setColorFilter(if (control.isEnabled) green else palette.disabled)
            }
        }
        updateOverlayToggle()
    }

    /** Offer reset only when the active image has nonzero crop insets. */
    private fun updateCropReset() {
        resetCrop.isEnabled = state.uri != null && state.crop != Crop()
        resetCrop.alpha = if (resetCrop.isEnabled || palette.highContrast) 1f else .30f
        if (palette.highContrast) resetCrop.setColorFilter(if (resetCrop.isEnabled) green else palette.disabled)
    }

    /** Adapt SeekBar callbacks into user-only value changes and a separate finalization callback. */
    private fun onSeek(
        change: (Int) -> Unit,
        stop: () -> Unit,
    ) = object : SeekBar.OnSeekBarChangeListener {
        /** Forward user-generated slider changes; ignore programmatic synchronization. */
        override fun onProgressChanged(
            s: SeekBar,
            p: Int,
            fromUser: Boolean,
        ) {
            if (fromUser) change(p)
        }

        /** No initialization is required before a slider drag. */
        override fun onStartTrackingTouch(s: SeekBar) {}

        /** Finalize the user change when slider tracking ends. */
        override fun onStopTrackingTouch(s: SeekBar) {
            stop()
        }
    }

    /** Create a themed text label using the requested size and emphasis. */
    private fun label(
        t: String,
        size: Int,
        bold: Boolean = false,
    ) = TextView(this).apply {
        text = t
        textSize = size.toFloat()
        setTextColor(ink)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    /** Create a solid rounded background with a density-independent corner radius. */
    private fun rounded(
        color: Int,
        r: Int,
    ) = GradientDrawable().apply {
        setColor(color)
        if (palette.highContrast) setStroke(dp(1), palette.outline)
        cornerRadius = dp(r).toFloat()
    }

    /** Create a themed action button and bind the supplied click callback. */
    private fun button(
        t: String,
        primary: Boolean,
        action: () -> Unit,
    ) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 16f
        setTextColor(
            android.content.res.ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(
                    if (palette.highContrast) palette.disabled else if (primary) palette.onAccent else green,
                    if (primary) palette.onAccent else green,
                ),
            ),
        )
        background = rounded(if (primary) green else palette.surface, 12)
        setOnClickListener { action() }
    }

    /** Create a destructive/reset icon button with a localized accessibility label. */
    private fun warningIcon(
        drawable: Int,
        description: Int,
        action: () -> Unit,
    ) = ImageButton(this).apply {
        background = rounded(warningYellow, 12)
        setImageResource(drawable)
        setColorFilter(warningInk)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = getString(description)
        tooltipText = contentDescription
        setOnClickListener { action() }
    }

    /** Create row layout parameters with a density-independent top margin. */
    private fun spacing(
        w: Int,
        h: Int,
        top: Int,
    ) = LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    private val selectionListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "pageIndex" && ::preview.isInitialized) updatePreview()
            if (key == "uri" && state.uri == null && ::preview.isInitialized) {
                pendingShow = false
                discardPreview()
                setStatus(R.string.image_unavailable)
            }
        }

    /** Register service and selection observers while the activity is visible. */
    override fun onStart() {
        super.onStart()
        OverlayService.addRunningObserver(overlayObserver)
        getSharedPreferences("overlay", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(selectionListener)
    }

    /** Cancel set loading and unregister observers to avoid retaining the stopped activity. */
    override fun onStop() {
        cancelCollectionLoad()
        cancelSavedSetLoad()
        OverlayService.removeRunningObserver(overlayObserver)
        getSharedPreferences("overlay", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(selectionListener)
        super.onStop()
    }

    /** Check at most once on editor launch, only when the user has explicitly opted in. */
    private fun maybeCheckForUpdate() {
        if (checkedOnLaunch) return
        checkedOnLaunch = true
        if (!UpdateSettings.due(this, System.currentTimeMillis())) return
        automaticUpdate =
            UpdateCheck(this).also { request ->
                request.start(UpdateSettings.preview(this)) { result ->
                    result.getOrNull()?.let { automaticNotice = showUpdateNotice(this, it) }
                }
            }
    }

    /** Cancel background update checks and notices when the editor leaves the foreground. */
    override fun onPause() {
        automaticUpdate?.close()
        automaticUpdate = null
        automaticNotice?.dismiss()
        automaticNotice = null
        super.onPause()
    }

    /** Invalidate asynchronous image work, shut down both executors, and detach the preview. */
    override fun onDestroy() {
        galleryRows?.close()
        management?.dismiss()
        galleryRows = null
        management = null
        cancelCollectionLoad()
        cancelSavedSetLoad()
        generation++
        job?.cancel(true)
        worker.shutdownNow()
        tileGeneration++
        tileJob?.cancel(true)
        tileWorker.shutdownNow()
        preview.setImage(null, Crop(), 1f)
        bitmap = null
        super.onDestroy()
    }
}
