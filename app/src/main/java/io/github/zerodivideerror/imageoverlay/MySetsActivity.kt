package io.github.zerodivideerror.imageoverlay

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class MySetsActivity : ThemedActivity() {
    companion object {
        const val REQUEST = 102
        const val EXTRA_EDIT_REVISION = "editRevision"
        const val EXTRA_NAME = "setName"
    }

    private lateinit var state: OverlayState
    private lateinit var search: EditText
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private lateinit var save: Button
    private lateinit var adapter: SetsAdapter
    private var activeDialog: AlertDialog? = null
    private var saveJob: Future<*>? = null
    private var saving = false
    private val thumbnailWorker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    private val saveWorker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    private val ink: Int
        get() = palette.ink
    private val muted: Int
        get() = palette.muted
    private val green: Int
        get() = palette.accent
    private val outline: Int
        get() = palette.outline
    private val bg: Int
        get() = palette.background

    /** Build the searchable saved-set screen and restore the search query after recreation. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        state = OverlayState(this)
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(bg)
                setPadding(dp(18), dp(16), dp(18), dp(12))
                isFocusableInTouchMode = true
            }
        if (Build.VERSION.SDK_INT >= 30) {
            body.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left + dp(18), bars.top + dp(16), bars.right + dp(18), bars.bottom + dp(12))
                insets
            }
        }
        val header =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        header.addView(icon(R.drawable.ic_back, getString(R.string.back), green) { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label(getString(R.string.my_sets), 26, true), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        body.addView(header)
        search =
            EditText(this).apply {
                hint = getString(R.string.search_sets)
                isSingleLine = true
                textSize = 16f
                setTextColor(ink)
                setHintTextColor(muted)
                background = rounded(palette.card, outline, 12)
                setPadding(dp(14), 0, dp(14), 0)
                setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
                compoundDrawableTintList = ColorStateList.valueOf(green)
                compoundDrawablePadding = dp(10)
                setText(savedInstanceState?.getString("search").orEmpty())
            }
        body.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
        save =
            Button(this).apply {
                setText(R.string.save_current_set)
                isAllCaps = false
                textSize = 15f
                setTextColor(palette.onAccent)
                background = rounded(green, green, 12)
                setOnClickListener { nameDialog(null) }
            }
        body.addView(
            save,
            LinearLayout.LayoutParams(-1, dp(50)).apply {
                topMargin = dp(10)
                bottomMargin = dp(12)
            },
        )
        empty =
            label("", 15).apply {
                gravity = Gravity.CENTER
                setTextColor(muted)
                setPadding(dp(12), dp(30), dp(12), dp(30))
            }
        body.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        list =
            ListView(this).apply {
                divider = ColorDrawable(Color.TRANSPARENT)
                dividerHeight = dp(8)
                setDrawSelectorOnTop(false)
                clipToPadding = false
                setPadding(0, 0, 0, dp(6))
            }
        adapter = SetsAdapter()
        list.adapter = adapter
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        search.addTextChangedListener(
            object : TextWatcher {
                /** No work is needed before the search field changes. */
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) {}

                /** Refresh the list whenever the search query changes. */
                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) {
                    refresh()
                }

                /** No additional work is needed after refreshing the search results. */
                override fun afterTextChanged(s: Editable?) {}
            },
        )
        setContentView(body)
        body.requestFocus()
        refresh()
    }

    /** Refresh the list when returning to the saved-set screen. */
    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) refresh()
    }

    /** Preserve the search query across activity recreation. */
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("search", search.text.toString())
        super.onSaveInstanceState(out)
    }

    /** Check that the current selection revision matches the editor's validated image revision. */
    private fun hasCurrentImage() = state.selection?.let { it.revision == intent.getLongExtra(EXTRA_EDIT_REVISION, -1L) } == true

    /** Allow creating or updating a set only while the image is current and no save is in flight. */
    private fun canSave() = !saving && hasCurrentImage()

    /** Filter and sort saved sets, update empty-state messaging, and synchronize save availability. */
    private fun refresh() {
        val all = state.savedSets
        adapter.items = findSavedSets(all, search.text.toString())
        adapter.notifyDataSetChanged()
        list.visibility = if (adapter.items.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = if (adapter.items.isEmpty()) View.VISIBLE else View.GONE
        empty.setText(if (all.isEmpty()) R.string.no_sets else R.string.no_search_results)
        save.setText(if (saving) R.string.saving_set else R.string.save_current_set)
        save.isEnabled = canSave()
        save.alpha = if (save.isEnabled || palette.highContrast) 1f else .45f
        if (palette.highContrast) {
            (save.background as? GradientDrawable)?.setColor(if (save.isEnabled) green else palette.surface)
            save.setTextColor(if (save.isEnabled) palette.onAccent else palette.disabled)
        }
    }

    /** Create a themed text label with optional bold emphasis. */
    private fun label(
        value: String,
        size: Int,
        bold: Boolean = false,
    ) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(ink)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    /** Create a rounded background with the requested fill and border. */
    private fun rounded(
        fill: Int,
        stroke: Int,
        radius: Int,
    ) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(radius).toFloat()
    }

    /** Create an accessible, themed icon action with a tooltip and click handler. */
    private fun icon(
        drawable: Int,
        description: String,
        tint: Int,
        action: () -> Unit,
    ) = ImageButton(this).apply {
        setImageResource(drawable)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = rounded(bg, outline, 10)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        contentDescription = description
        tooltipText = description
        setOnClickListener { action() }
    }

    /** Format the saved timestamp in the app locale, or display the unknown-date label for legacy records. */
    private fun dateLabel(set: SavedSet): String {
        val date =
            set.savedAtMillis?.let {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, resources.configuration.locales[0]).format(Date(it))
            } ?: getString(R.string.date_unknown)
        return getString(R.string.saved_at, date)
    }

    /** Format the page count using the localized plural or the unsplit-image label. */
    private fun pageLabel(set: SavedSet) =
        if (set.pageCount == 1) {
            getString(R.string.no_pages)
        } else {
            resources.getQuantityString(R.plurals.page_count, set.pageCount, set.pageCount)
        }

    private inner class SetsAdapter : BaseAdapter() {
        var items: List<SavedSet> = emptyList()

        /** Return the number of currently filtered saved sets. */
        override fun getCount() = items.size

        /** Return the saved-set record at the supplied adapter position. */
        override fun getItem(position: Int) = items[position]

        /** Use the current adapter position as the row ID. */
        override fun getItemId(position: Int) = position.toLong()

        /** Build the saved-set card with independent preview, rename, update, and delete actions. */
        override fun getView(
            position: Int,
            convertView: View?,
            parent: ViewGroup,
        ): View {
            val set = getItem(position)
            return LinearLayout(this@MySetsActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(palette.card, outline, 14)
                setPadding(dp(14), dp(12), dp(14), dp(10))
                // Keep the rename control separate from the preview's accessibility target.
                val titleRow =
                    LinearLayout(this@MySetsActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            label(set.name, 18, true).apply {
                                maxLines = 2
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                isFocusable = true
                                contentDescription = getString(R.string.open_set_action, set.name, dateLabel(set), pageLabel(set))
                                setOnClickListener { detail(set) }
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        addView(
                            icon(R.drawable.ic_edit, getString(R.string.rename_set_action, set.name), green) { nameDialog(set) },
                            LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) },
                        )
                        addView(
                            ImageView(this@MySetsActivity).apply {
                                setImageResource(R.drawable.ic_chevron)
                                setColorFilter(green)
                                scaleType = ImageView.ScaleType.CENTER_INSIDE
                                setPadding(dp(12), dp(12), dp(12), dp(12))
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                setOnClickListener { detail(set) }
                            },
                            LinearLayout.LayoutParams(dp(48), dp(48)),
                        )
                    }
                addView(titleRow)
                addView(
                    label(dateLabel(set), 13).apply {
                        setTextColor(muted)
                        setOnClickListener { detail(set) }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
                )
                if (set.collection !=
                    null
                ) {
                    addView(
                        label(getString(R.string.collection_saved_count, set.collection.images.size), 13).apply { setTextColor(muted) },
                    )
                }
                addView(
                    label(pageLabel(set), 13).apply {
                        setTextColor(muted)
                        setOnClickListener { detail(set) }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
                )
                addView(
                    View(this@MySetsActivity).apply { setBackgroundColor(outline) },
                    LinearLayout.LayoutParams(-1, dp(1).coerceAtLeast(1)).apply {
                        topMargin =
                            dp(10)
                        ; bottomMargin = dp(8)
                    },
                )
                val actions =
                    LinearLayout(this@MySetsActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity =
                            Gravity.END or Gravity.CENTER_VERTICAL
                    }
                val update =
                    icon(R.drawable.ic_update, getString(R.string.update_set_action, set.name), green) { confirmUpdate(set) }.apply {
                        isEnabled =
                            canSave()
                        ; alpha = if (isEnabled || palette.highContrast) 1f else .4f
                        if (palette.highContrast && !isEnabled) setColorFilter(palette.disabled)
                    }
                val delete =
                    icon(R.drawable.ic_delete, getString(R.string.delete_set_action, set.name), palette.danger) { confirmDelete(set) }
                for (action in listOf(update, delete)) {
                    actions.addView(
                        action,
                        LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                            leftMargin =
                                dp(8)
                        },
                    )
                }
                addView(actions)
            }
        }
    }

    /** Replace the active dialog and invoke its cleanup callback on dismissal. */
    private fun showDialog(
        dialog: AlertDialog,
        afterDismiss: () -> Unit = {},
    ) {
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.setOnDismissListener {
            afterDismiss()
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.show()
    }

    /** Display a short localized status message. */
    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    /** Prompt for a new or renamed set name, validating empty names and duplicate names before saving. */
    private fun nameDialog(set: SavedSet?) {
        val field =
            EditText(this).apply {
                hint = getString(R.string.set_name)
                isSingleLine = true
                filters = arrayOf(android.text.InputFilter.LengthFilter(SavedSetCodec.MAX_NAME_LENGTH))
                setText(set?.name.orEmpty())
                selectAll()
            }
        val validation =
            label("", 14).apply {
                setTextColor(palette.danger)
                visibility = View.GONE
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        val container =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(6), dp(24), 0)
                addView(field, LinearLayout.LayoutParams(-1, -2))
                addView(validation, LinearLayout.LayoutParams(-1, -2))
            }
        field.addTextChangedListener(
            object : TextWatcher {
                /** No preparation is needed before editing a name. */
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) {}

                /** Clear the previous validation message when the user edits the name. */
                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) {
                    validation.visibility = View.GONE
                }

                /** No further work is needed after editing a name. */
                override fun afterTextChanged(s: Editable?) {}
            },
        )
        val dialog =
            AlertDialog
                .Builder(this)
                .setTitle(if (set == null) R.string.save_current_set else R.string.rename_set)
                .setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, null)
                .create()
        showDialog(dialog)
        field.requestFocus()
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = field.text.toString().trim()
            if (name.isEmpty()) {
                validation.setText(R.string.set_name_required)
                validation.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (set != null) {
                if (state.savedSets.any { it.name == name && it.name != set.name }) {
                    validation.setText(R.string.set_name_conflict)
                    validation.visibility =
                        View.VISIBLE
                } else if (state.renameSet(set.name, name)) {
                    dialog.dismiss()
                    refresh()
                    toast(R.string.set_renamed)
                } else {
                    toast(R.string.set_write_error)
                }
            } else if (state.savedSets.any { it.name == name }) {
                dialog.dismiss()
                showDialog(
                    AlertDialog
                        .Builder(this)
                        .setMessage(getString(R.string.overwrite_set, name))
                        .setNegativeButton(
                            android.R.string.cancel,
                            null,
                        ).setPositiveButton(R.string.save) { _, _ -> saveSet(name, true) }
                        .create(),
                )
            } else {
                if (saveSet(name, false)) dialog.dismiss()
            }
        }
    }

    /** Validate the current selection and expected record, then check image readability off the UI thread. */
    private fun saveSet(
        name: String,
        update: Boolean,
    ): Boolean {
        val selected = state.selection
        if (!canSave() || selected == null) {
            toast(R.string.set_save_error)
            return false
        }
        val original = state.savedSets.firstOrNull { it.name == name }
        if (update != (original != null)) {
            toast(R.string.set_save_error)
            return false
        }
        // Provider I/O can block; verify the source off the UI thread and recheck identity.
        saving = true
        refresh()
        val ctx = applicationContext
        val snapshot = state.multiCollection
        val target = WeakReference(this)
        val main = Handler(Looper.getMainLooper())
        saveJob =
            saveWorker.submit {
                val readable =
                    runCatching {
                        if (snapshot != null) {
                            checkCollectionReadable(ctx, snapshot)
                        } else {
                            checkImageReadable(ctx, selected.uri)
                        }
                    }.isSuccess
                main.post { target.get()?.completeSave(name, update, selected, original, snapshot, readable) }
            }
        return true
    }

    /** Commit the set only if the image is readable and the captured selection and record are unchanged. */
    private fun completeSave(
        name: String,
        update: Boolean,
        selected: ImageSelection,
        original: SavedSet?,
        snapshot: ImageCollection?,
        readable: Boolean,
    ) {
        if (isDestroyed || isFinishing) return
        saving = false
        saveJob = null
        val unchanged =
            state.selection == selected && state.multiCollection == snapshot && hasCurrentImage() &&
                state.savedSets.firstOrNull { it.name == name } == original
        val ok = readable && unchanged && (if (update) state.updateSet(name) else state.saveSet(name))
        toast(
            if (ok) {
                R.string.set_saved
            } else if (!readable) {
                R.string.set_image_unavailable
            } else {
                R.string.set_save_error
            },
        )
        refresh()
    }

    /** Confirm replacing the saved editing state, distinguishing same-image updates from source replacement. */
    private fun confirmUpdate(set: SavedSet) {
        if (!canSave()) return
        val message =
            if (state.collection?.images?.map { it.uri } ==
                (set.collection?.images?.map { it.uri } ?: listOf(set.uri))
            ) {
                R.string.confirm_update_set
            } else {
                R.string.confirm_replace_set
            }
        showDialog(
            AlertDialog
                .Builder(this)
                .setTitle(R.string.update_set)
                .setMessage(getString(message, set.name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.update_set) { _, _ -> saveSet(set.name, true) }
                .create(),
        )
    }

    /** Confirm deletion of a saved reference without deleting the source image. */
    private fun confirmDelete(set: SavedSet) {
        showDialog(
            AlertDialog
                .Builder(this)
                .setMessage(getString(R.string.confirm_delete_set, set.name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.delete_set) { _, _ ->
                    if (!state.deleteSet(set.name)) toast(R.string.set_write_error)
                    refresh()
                }.create(),
        )
    }

    /** Show a single set's lazily decoded thumbnail and metadata; enable loading only after successful decoding. */
    private fun detail(set: SavedSet) {
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), 0, dp(24), dp(8))
            }
        val preview =
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = rounded(bg, outline, 12)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = getString(R.string.set_thumbnail)
            }
        body.addView(preview, LinearLayout.LayoutParams(-1, dp(200)))
        val message = label(getString(R.string.loading_set), 14).apply { setTextColor(muted) }
        body.addView(message, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        body.addView(label(dateLabel(set), 13).apply { setTextColor(muted) })
        body.addView(label(pageLabel(set), 13).apply { setTextColor(muted) })
        val dialog =
            AlertDialog
                .Builder(this)
                .setTitle(set.name)
                .setView(body)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.load_set) { _, _ ->
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_NAME, set.name))
                    finish()
                }.create()
        var detailJob: Future<*>? = null
        showDialog(dialog) {
            detailJob?.cancel(true)
            thumbnailWorker.purge()
            preview.setImageDrawable(null)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        val ctx = applicationContext
        val main = Handler(Looper.getMainLooper())
        val d = WeakReference(dialog)
        val p = WeakReference(preview)
        val m = WeakReference(message)
        // Only decode this selected card, at thumbnail size. No list-wide image I/O.
        detailJob =
            thumbnailWorker.submit {
                val result =
                    runCatching {
                        val collection = set.collection
                        if (collection != null) {
                            checkCollectionReadable(ctx, collection)
                            loadCollectionPage(ctx, CollectionRequest(ImageSelection(collection.editor.uri, 0), collection), 320)
                        } else {
                            loadImage(ctx, set.uri, 320)
                        }
                    }
                main.post {
                    val target = d.get()
                    val image = p.get()
                    val status = m.get()
                    if (target?.isShowing != true || image == null || status == null) {
                        result.getOrNull()?.recycle()
                        return@post
                    }
                    result
                        .onSuccess {
                            image.setImageBitmap(it)
                            status.setText(R.string.set_actions_help)
                            target.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        }.onFailure {
                            status.setText(if (it is OutOfMemoryError) R.string.preview_memory_error else R.string.set_image_unavailable)
                            status.setTextColor(palette.danger)
                        }
                }
            }
    }

    /** Dismiss the detail dialog, cancel saving, and shut down thumbnail and save workers. */
    override fun onDestroy() {
        activeDialog?.dismiss()
        saveJob?.cancel(true)
        saveWorker.shutdownNow()
        thumbnailWorker.shutdownNow()
        super.onDestroy()
    }
}
