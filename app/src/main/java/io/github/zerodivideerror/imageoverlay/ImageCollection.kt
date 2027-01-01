package io.github.zerodivideerror.imageoverlay

import java.util.Base64

/** Each source keeps its non-destructive crop and its own subdivision. */
internal data class CollectionImage(
    val uri: String,
    val crop: Crop = Crop(),
    val pages: PageLayout = PageLayout.even(1),
)

/** Independent source pages or a width-aligned virtual vertical strip. */
internal enum class CollectionMode { INDIVIDUAL, JOINED }

/**
 * Immutable collection model; editing the selected source does not change the current overlay page.
 * Source identity is an exact URI, not a filename or list position.
 */
@ConsistentCopyVisibility
internal data class ImageCollection private constructor(
    val images: List<CollectionImage>,
    val editIndex: Int,
    val mode: CollectionMode,
    val joinedPages: PageLayout,
    val pageIndex: Int,
) {
    val editor: CollectionImage get() = images[editIndex]
    val pageCount: Int get() = if (mode == CollectionMode.JOINED) joinedPages.count else images.sumOf { it.pages.count }
    val uris: Set<String> get() = images.map { it.uri }.toSet()

    /** Select an editor image without moving the displayed overlay page. */
    fun edit(index: Int): ImageCollection = copy(editIndex = index.coerceIn(images.indices))

    /** Replace the current source's editing information, keeping its identity. */
    fun editCurrent(
        crop: Crop = editor.crop,
        pages: PageLayout = editor.pages,
    ): ImageCollection =
        create(
            images.mapIndexed { i, image -> if (i == editIndex) image.copy(crop = crop, pages = pages) else image },
            editIndex,
            mode,
            joinedPages,
            pageIndex,
        )

    /** Append distinct sources and edit the first newly added image, preserving existing edits and the overlay page. */
    fun append(uris: List<String>): ImageCollection? {
        val additions = uris.distinct().filterNot { it in this.uris }
        if (images.size + additions.size > MAX_IMAGES || additions.any { !validUri(it) }) return null
        if (additions.isEmpty()) return this
        return create(images + additions.map { CollectionImage(it) }, images.size, mode, joinedPages, pageIndex)
    }

    /** Move one image, retaining the editor and resetting the display to the start. */
    fun move(
        from: Int,
        to: Int,
    ): ImageCollection {
        if (from !in images.indices || to !in images.indices || from == to) return this
        val updated = images.toMutableList()
        updated.add(to, updated.removeAt(from))
        return create(updated, updated.indexOfFirst { it.uri == editor.uri }, mode, joinedPages, 0)
    }

    /** Remove one image; null means the final source was removed. */
    fun remove(index: Int): ImageCollection? {
        if (index !in images.indices) return this
        val updated = images.filterIndexed { i, _ -> i != index }
        if (updated.isEmpty()) return null
        val retained = updated.indexOfFirst { it.uri == editor.uri }
        return create(updated, if (retained >= 0) retained else index.coerceAtMost(updated.lastIndex), mode, joinedPages, 0)
    }

    /** Change presentation mode without altering individual crops or either subdivision layout. */
    fun withMode(next: CollectionMode): ImageCollection = if (next == mode) this else create(images, editIndex, next, joinedPages, 0)

    /** Update the virtual strip's page boundaries, clamping the active page. */
    fun withJoinedPages(next: PageLayout): ImageCollection = create(images, editIndex, mode, next, pageIndex)

    /** Clamp an overlay page selection to the current presentation's valid range. */
    fun withPage(index: Int): ImageCollection = copy(pageIndex = index.coerceIn(0, pageCount - 1))

    /** Resolve a flattened page to its source and its local page index. */
    fun individualPage(): Pair<CollectionImage, PageLayout> {
        require(mode == CollectionMode.INDIVIDUAL)
        var remaining = pageIndex
        for (image in images) {
            if (remaining < image.pages.count) return image to image.pages.withIndex(remaining)
            remaining -= image.pages.count
        }
        error("Collection page invariant violated")
    }

    companion object {
        const val MAX_IMAGES = 16
        const val MAX_URI_LENGTH = 4096

        /** Bound persisted references independently from provider/image validation. */
        internal fun validUri(uri: String): Boolean =
            uri.isNotBlank() && uri.length <= MAX_URI_LENGTH && uri.toByteArray(Charsets.UTF_8).size <= MAX_URI_LENGTH

        /** Create a validated snapshot, clamping editor and display positions after edits. */
        fun create(
            images: List<CollectionImage>,
            editIndex: Int = 0,
            mode: CollectionMode = CollectionMode.INDIVIDUAL,
            joinedPages: PageLayout = PageLayout.even(1),
            pageIndex: Int = 0,
        ): ImageCollection {
            require(images.size in 1..MAX_IMAGES && images.all { validUri(it.uri) } && images.distinctBy { it.uri }.size == images.size)
            require(images.all { listOf(it.crop.left, it.crop.top, it.crop.right, it.crop.bottom).all(Float::isFinite) })
            val normalized = images.map { it.copy(crop = it.crop.normalized(), pages = it.pages.withIndex(0)) }
            val count = if (mode == CollectionMode.JOINED) joinedPages.count else normalized.sumOf { it.pages.count }
            return ImageCollection(
                normalized,
                editIndex.coerceIn(normalized.indices),
                mode,
                joinedPages.withIndex(0),
                pageIndex.coerceIn(
                    0,
                    count - 1,
                ),
            )
        }

        /** Project the legacy image record onto the collection model without changing its current page. */
        fun single(
            uri: String,
            crop: Crop = Crop(),
            pages: PageLayout = PageLayout.even(1),
        ): ImageCollection = create(listOf(CollectionImage(uri, crop, pages)), pageIndex = pages.index)
    }
}

/** Versioned, size-bounded encoding for ordered collections; no bitmaps or source bytes are stored. */
internal object ImageCollectionCodec {
    private const val MAX_ENCODED_LENGTH = 100_000

    /** Encode one URI with delimiter-safe UTF-8. */
    private fun encodeUri(uri: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(uri.toByteArray(Charsets.UTF_8))

    /** Decode one URI and reject oversized or noncanonical input. */
    private fun decodeUri(value: String): String {
        require(value.length <= ImageCollection.MAX_URI_LENGTH * 6)
        val bytes = Base64.getUrlDecoder().decode(value)
        val uri = String(bytes, Charsets.UTF_8)
        require(ImageCollection.validUri(uri) && encodeUri(uri) == value)
        return uri
    }

    /** Encode the current editor, mode, global pages, and per-image crop and subdivision. */
    fun encode(collection: ImageCollection): String {
        val header =
            listOf(
                "c1",
                collection.mode.name,
                collection.editIndex,
                collection.pageIndex,
                collection.joinedPages.encode(),
                collection.joinedPages.overlapPercent,
            ).joinToString("|")
        val body =
            collection.images.joinToString(";") {
                listOf(
                    encodeUri(it.uri),
                    it.crop.left,
                    it.crop.top,
                    it.crop.right,
                    it.crop.bottom,
                    it.pages.encode(),
                    it.pages.overlapPercent,
                ).joinToString("|")
            }
        return "$header;$body".also { require(it.length <= MAX_ENCODED_LENGTH) }
    }

    /** Return null for malformed, unsupported, duplicate or over-limit collection records. */
    fun decode(value: String): ImageCollection? =
        runCatching {
            require(value.length <= MAX_ENCODED_LENGTH)
            val rows = value.split(';', limit = ImageCollection.MAX_IMAGES + 2)
            require(rows.size in 2..ImageCollection.MAX_IMAGES + 1)
            val h = rows.first().split('|')
            require(h.size == 6 && h[0] == "c1")
            val images =
                rows.drop(1).map { row ->
                    val f = row.split('|')
                    require(f.size == 7)
                    val crop = (1..4).map { f[it].toFloat() }
                    CollectionImage(decodeUri(f[0]), Crop(crop[0], crop[1], crop[2], crop[3]), PageLayout.decode(f[5], 0, f[6].toInt()))
                }
            ImageCollection.create(
                images,
                h[2].toInt(),
                CollectionMode.valueOf(h[1]),
                PageLayout.decode(h[4], 0, h[5].toInt()),
                h[3].toInt(),
            )
        }.getOrNull()
}

/** Determine which previously held grants may be released after a successful atomic write. */
internal fun unusedCollectionGrants(
    previous: Set<String>,
    active: Set<String>,
    saved: List<Set<String>>,
): Set<String> = previous.filterNot { it in active || saved.any { references -> it in references } }.toSet()

/** Maximum additional sources for both system pickers. One free slot means single selection. */
internal fun pickerCapacity(selected: Int): Int = ImageCollection.MAX_IMAGES - selected.coerceIn(0, ImageCollection.MAX_IMAGES)

/** Cross the halfway point with a small dead band so a stationary grip cannot oscillate between slots. */
internal fun dragSlot(
    position: Float,
    current: Int,
    last: Int,
): Int {
    var slot = current
    while (slot < last && position > slot + .56f) slot++
    while (slot > 0 && position < slot - .56f) slot--
    return slot
}

/** Predict each row's visual position without mutating the collection before release. */
internal fun displacedSlot(
    index: Int,
    from: Int,
    to: Int,
): Int =
    when {
        index == from -> to
        from < index && index <= to -> index - 1
        to <= index && index < from -> index + 1
        else -> index
    }
