package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlin.math.roundToInt

data class Crop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    /** Clamp crop insets so at least ten percent of each source dimension remains selected. */
    fun normalized(): Crop {
        val l = left.coerceIn(0f, .9f)
        val t = top.coerceIn(0f, .9f)
        return Crop(l, t, right.coerceIn(0f, .9f - l), bottom.coerceIn(0f, .9f - t))
    }

    /** Move or resize the normalized crop by the supplied source-relative deltas while retaining a valid rectangle. */
    fun drag(
        handle: CropHandle,
        dx: Float,
        dy: Float,
    ): Crop {
        val c = normalized()
        if (handle == CropHandle.MOVE) {
            val x = dx.coerceIn(-c.left, c.right)
            val y = dy.coerceIn(-c.top, c.bottom)
            return Crop(c.left + x, c.top + y, c.right - x, c.bottom - y).normalized()
        }
        return Crop(
            if (handle.left) (c.left + dx).coerceIn(0f, (.9f - c.right).coerceAtLeast(0f)) else c.left,
            if (handle.top) (c.top + dy).coerceIn(0f, (.9f - c.bottom).coerceAtLeast(0f)) else c.top,
            if (handle.right) (c.right - dx).coerceIn(0f, (.9f - c.left).coerceAtLeast(0f)) else c.right,
            if (handle.bottom) (c.bottom - dy).coerceIn(0f, (.9f - c.top).coerceAtLeast(0f)) else c.bottom,
        ).normalized()
    }

    /**
     * Convert normalized crop insets to a nonempty source-pixel rectangle.
     * @param w positive source image width in pixels.
     * @param h positive source image height in pixels.
     * @return left, top, right, bottom coordinates using exclusive right and bottom edges.
     */
    fun bounds(
        w: Int,
        h: Int,
    ): IntArray {
        val c = normalized()
        val x = (w * c.left).roundToInt().coerceIn(0, w - 1)
        val y = (h * c.top).roundToInt().coerceIn(0, h - 1)
        val r = (w * (1 - c.right)).roundToInt().coerceIn(x + 1, w)
        val b = (h * (1 - c.bottom)).roundToInt().coerceIn(y + 1, h)
        return intArrayOf(x, y, r, b)
    }
}

enum class CropHandle(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false,
) {
    MOVE,
    LEFT(left = true),
    TOP(top = true),
    RIGHT(right = true),
    BOTTOM(bottom = true),
    TOP_LEFT(left = true, top = true),
    TOP_RIGHT(top = true, right = true),
    BOTTOM_LEFT(left = true, bottom = true),
    BOTTOM_RIGHT(right = true, bottom = true),
}

data class Geometry(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    /** Constrain the window anchor while keeping a visible handle within the available screen. */
    fun clamped(
        screenW: Int,
        screenH: Int,
        handle: Int,
    ): Geometry =
        copy(
            x = x.coerceIn(-(width - handle).coerceAtLeast(0), (screenW - width).coerceAtLeast(-(width - handle).coerceAtLeast(0))),
            y = y.coerceIn(0, (screenH - handle).coerceAtLeast(0)),
        )
}

data class ImageSelection(
    val uri: String,
    val revision: Long,
)

class OverlayState internal constructor(
    private val prefs: SharedPreferences,
    private val releasePermission: (String) -> Unit,
) {
    /** Use the app's private overlay preferences and release unused persisted document permissions. */
    constructor(context: Context) : this(context.getSharedPreferences("overlay", Context.MODE_PRIVATE), { uri ->
        context.applicationContext.contentResolver.releasePersistableUriPermission(
            Uri.parse(uri),
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    })

    val uri: String? get() = prefs.getString("uri", null)
    internal val multiCollection: ImageCollection? get() = prefs.getString("collection", null)?.let(ImageCollectionCodec::decode)
    internal val collection: ImageCollection? get() = multiCollection ?: uri?.let { ImageCollection.single(it, crop, pages) }
    val selection: ImageSelection? get() = uri?.let { ImageSelection(it, prefs.getLong("revision", 0L)) }

    /** Remove crop, geometry, and page settings from the pending editor without changing display preferences. */
    private fun resetImageSettings(edit: SharedPreferences.Editor): SharedPreferences.Editor =
        edit
            .remove("left")
            .remove("top")
            .remove("right")
            .remove("bottom")
            .remove("x")
            .remove("y")
            .remove("width")
            .remove("height")
            .remove("pageCuts")
            .remove("pageIndex")
            .remove("pageOverlap")

    /** Release persisted read access only when neither the active selection nor a saved set references the URI. */
    private fun releaseIfUnused(uri: String) {
        if (uri !in (collection?.uris ?: emptySet()) && savedSets.none { uri in it.references }) runCatching { releasePermission(uri) }
    }

    /** Write normalized crop insets to the supplied editor without committing it. */
    private fun putCrop(
        edit: SharedPreferences.Editor,
        crop: Crop,
    ): SharedPreferences.Editor {
        val c = crop.normalized()
        return edit
            .putFloat("left", c.left)
            .putFloat("top", c.top)
            .putFloat("right", c.right)
            .putFloat("bottom", c.bottom)
    }

    /** Write page boundaries, selected index, and overlap to the supplied editor without committing it. */
    private fun putPages(
        edit: SharedPreferences.Editor,
        pages: PageLayout,
    ): SharedPreferences.Editor =
        edit.putString("pageCuts", pages.encode()).putInt("pageIndex", pages.index).putInt("pageOverlap", pages.overlapPercent)

    /** Increment the selection revision, reset image-specific settings, and store the new source and edits before releasing the old URI. */
    private fun applySelection(
        uri: String,
        crop: Crop = Crop(),
        pages: PageLayout = PageLayout.even(1),
    ): Boolean {
        val old = collection?.uris.orEmpty()
        val edit =
            resetImageSettings(
                prefs
                    .edit()
                    .remove("collection")
                    .putString("uri", uri)
                    .putLong("revision", prefs.getLong("revision", 0L) + 1),
            )
        val completed = putPages(putCrop(edit, crop), pages)
        if (!commitSelection(completed)) return false
        old.forEach(::releaseIfUnused)
        return true
    }

    /** Store an immutable collection plus its editor projection in one preferences transaction. */
    private fun writeCollection(
        edit: SharedPreferences.Editor,
        value: ImageCollection,
    ): SharedPreferences.Editor =
        putPages(
            putCrop(
                edit.putString("collection", ImageCollectionCodec.encode(value)).putString("uri", value.editor.uri),
                value.editor.crop,
            ),
            value.editor.pages,
        )

    /**
     * Replace the selection atomically before releasing grants. Invalid failed writes restore
     * the previous preference values and retain permissions. Keep geometry when editing membership.
     */
    internal fun replaceCollection(
        next: ImageCollection,
        resetGeometry: Boolean = false,
    ): Boolean {
        val current = multiCollection
        if (!resetGeometry && current == next) return true
        val old = current?.uris ?: setOfNotNull(uri)
        val edit = prefs.edit().putLong("revision", prefs.getLong("revision", 0L) + 1)
        if (resetGeometry) resetImageSettings(edit)
        if (!commitSelection(writeCollection(edit, next))) return false
        old.forEach(::releaseIfUnused)
        return true
    }

    /** Roll back a failed preference transaction without releasing any URI grants. */
    private fun commitSelection(edit: SharedPreferences.Editor): Boolean {
        val snapshot = prefs.all.filterKeys { it in collectionKeys }
        if (edit.commit()) return true
        val rollback = prefs.edit()
        collectionKeys.forEach { rollback.remove(it) }
        snapshot.forEach { (key, value) ->
            when (value) {
                is String -> rollback.putString(key, value)
                is Long -> rollback.putLong(key, value)
                is Int -> rollback.putInt(key, value)
                is Float -> rollback.putFloat(key, value)
                else -> Unit
            }
        }
        rollback.commit()
        return false
    }

    /** Update crop, subdivisions, mode or global page without changing referenced sources. */
    internal fun updateCollection(next: ImageCollection): Boolean {
        val current = multiCollection ?: return false
        if (next.uris != current.uris || next.editor.uri != current.editor.uri) return false
        if (current == next) return true
        writeCollection(prefs.edit(), next).apply()
        return true
    }

    /** Preference keys written by an image-selection transaction. */
    private val collectionKeys =
        setOf(
            "collection",
            "uri",
            "revision",
            "left",
            "top",
            "right",
            "bottom",
            "x",
            "y",
            "width",
            "height",
            "pageCuts",
            "pageIndex",
            "pageOverlap",
        )

    /** Release a newly requested grant if neither existing selection nor a saved set owns it. */
    internal fun abandonGrant(uri: String) = releaseIfUnused(uri)

    /** Select a source image using default crop and page settings. */
    fun selectImage(uri: String) = applySelection(uri)

    /**
     * Forget a selection without modifying or deleting the original image.
     * @param expected revision snapshot; a stale or absent selection is never cleared.
     * @return true only if the expected selection was cleared.
     */
    fun clearSelection(expected: ImageSelection? = selection): Boolean {
        if (expected == null || selection != expected) return false
        val old = collection?.uris.orEmpty()
        if (!commitSelection(resetImageSettings(prefs.edit().remove("uri").remove("collection")))) return false
        old.forEach(::releaseIfUnused)
        return true
    }

    internal val savedSets: List<SavedSet>
        get() = SavedSetCodec.decode(prefs.getString("savedSets", "") ?: "")

    /** Commit named records before releasing a URI; a failed disk write must not revoke access.
     * SharedPreferences can change its in-memory map even on failure, so restore the prior snapshot. */
    private fun writeSavedSets(
        existing: List<SavedSet>,
        next: List<SavedSet>,
    ): Boolean {
        if (prefs.edit().putString("savedSets", SavedSetCodec.encode(next)).commit()) return true
        prefs.edit().putString("savedSets", SavedSetCodec.encode(existing)).commit()
        return false
    }

    /** Create or replace a named snapshot of the selected URI, crop, pages, and timestamp; return false on invalid input or persistence failure. */
    internal fun saveSet(
        name: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val clean = name.trim()
        val selected = uri ?: return false
        if (clean.isEmpty() || clean.length > SavedSetCodec.MAX_NAME_LENGTH) return false
        val existing = savedSets
        val old = existing.firstOrNull { it.name == clean }
        val time = now.takeIf { it > 0 }
        val next = multiCollection?.let { SavedSet.fromCollection(clean, it, time) } ?: SavedSet(clean, selected, crop, pages, time)
        if (old == next) return true
        if (!writeSavedSets(existing, existing.filterNot { it.name == clean } + next)) return false
        old?.references?.forEach(::releaseIfUnused)
        return true
    }

    /** Rename an existing record without altering its timestamp or edits; reject blank or conflicting names. */
    internal fun renameSet(
        name: String,
        newName: String,
    ): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty() || clean.length > SavedSetCodec.MAX_NAME_LENGTH) return false
        val existing = savedSets
        val old = existing.firstOrNull { it.name == name } ?: return false
        if (clean == name) return true
        if (existing.any { it.name == clean }) return false
        return writeSavedSets(existing, existing.map { if (it == old) it.copy(name = clean) else it })
    }

    /** Overwrite editing state and timestamp only if a record with the requested name exists. */
    internal fun updateSet(
        name: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean = savedSets.any { it.name == name } && saveSet(name, now)

    /** Restore a saved source and editing state as a new selection revision; return false if the name is absent. */
    internal fun restoreSet(name: String): Boolean {
        val set = savedSets.firstOrNull { it.name == name } ?: return false
        if (set.collection != null) return replaceCollection(set.collection, resetGeometry = true)
        return applySelection(set.uri, set.crop, set.pages)
    }

    /** Persist removal of a named record before releasing any URI that is no longer referenced. */
    internal fun deleteSet(name: String): Boolean {
        val existing = savedSets
        val set = existing.firstOrNull { it.name == name } ?: return false
        if (!writeSavedSets(existing, existing.filterNot { it.name == name })) return false
        set.references.forEach(::releaseIfUnused)
        return true
    }

    var pages: PageLayout
        get() = PageLayout.decode(prefs.getString("pageCuts", "") ?: "", prefs.getInt("pageIndex", 0), prefs.getInt("pageOverlap", 0))
        set(value) {
            val multi = multiCollection
            if (multi != null) {
                updateCollection(multi.editCurrent(pages = value))
            } else {
                if (pages != value) putPages(prefs.edit(), value).apply()
            }
        }
    var opacity: Float
        get() = prefs.getFloat("opacity", 1f)
        set(value) {
            val target = value.coerceIn(.1f, 1f)
            if (opacity != target) prefs.edit().putFloat("opacity", target).apply()
        }
    var crop: Crop
        get() =
            Crop(
                prefs.getFloat("left", 0f),
                prefs.getFloat("top", 0f),
                prefs.getFloat("right", 0f),
                prefs.getFloat("bottom", 0f),
            ).normalized()
        set(value) {
            val multi = multiCollection
            if (multi != null) {
                updateCollection(multi.editCurrent(crop = value))
            } else {
                if (crop != value.normalized()) putCrop(prefs.edit(), value).apply()
            }
        }

    /** Persist the decorative overlay border independently of source edits and saved sets. */
    var overlayBorder: Boolean
        get() = prefs.getBoolean("overlayBorder", false)
        set(value) {
            if (overlayBorder != value) prefs.edit().putBoolean("overlayBorder", value).apply()
        }
    var passThrough: Boolean
        get() = prefs.getBoolean("pass", false)
        set(value) {
            if (passThrough != value) prefs.edit().putBoolean("pass", value).apply()
        }
    var geometry: Geometry?
        get() =
            if (!prefs.contains(
                    "width",
                )
            ) {
                null
            } else {
                Geometry(prefs.getInt("x", 0), prefs.getInt("y", 0), prefs.getInt("width", 200), prefs.getInt("height", 200))
            }
        set(value) {
            if (geometry == value) return
            if (value == null) {
                prefs.edit().remove("width").apply()
            } else {
                prefs
                    .edit()
                    .putInt("x", value.x)
                    .putInt("y", value.y)
                    .putInt("width", value.width)
                    .putInt("height", value.height)
                    .apply()
            }
        }
}

/** Revalidate source bytes, format and dimensions without allocating a full bitmap. */
fun checkImageReadable(
    context: Context,
    uri: String,
) {
    withCheckedImage(context, uri) { _, _ -> Unit }
}

data class PixelSize(
    val width: Int,
    val height: Int,
)

/**
 * Calculate a positive, aspect-preserving decode size bounded by maxSide without upscaling.
 * @throws IllegalArgumentException if any dimension or the maximum side is nonpositive.
 */
fun decodeSize(
    width: Int,
    height: Int,
    maxSide: Int,
): PixelSize {
    require(width > 0 && height > 0 && maxSide > 0)
    val scale = minOf(1.0, maxSide.toDouble() / maxOf(width, height))
    return PixelSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
}

/** Fit a requested overlay width and aspect ratio within screen-relative limits and minimum control dimensions. */
fun fitOverlaySize(
    desiredWidth: Float,
    aspect: Float,
    screenW: Int,
    screenH: Int,
    minW: Int,
    minH: Int,
): PixelSize {
    require(desiredWidth.isFinite() && aspect.isFinite() && aspect > 0f && screenW > 0 && screenH > 0)
    val maxW = screenW * 2
    val maxH = screenH * 2
    val w = minOf(desiredWidth.coerceAtLeast(minW.toFloat()), maxW.toFloat(), maxH * aspect)
    return PixelSize(
        w.roundToInt().coerceIn(minW.coerceIn(1, maxW), maxW),
        (w / aspect).roundToInt().coerceIn(minH.coerceIn(1, maxH), maxH),
    )
}

/** Decode a software bitmap from a bounded, validated private snapshot. */
fun loadImage(
    context: Context,
    uri: String,
    maxSide: Int = 2048,
): Bitmap =
    withCheckedImage(context, uri) { file, format ->
        checkedDecodedBitmap(
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                configureImageDecoder(decoder, info, format, maxSide)
            },
            maxSide,
        )
    }

/** Convert density-independent pixels to rounded physical pixels for this context. */
fun Context.dp(n: Int): Int = (n * resources.displayMetrics.density).roundToInt()
