package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageCollectionTest {
    private val a = "content://image/a"
    private val b = "content://image/b"
    private val c = "content://image/c"

    /** A reversal must cross the opposite threshold; skipped rows and both list edges are bounded. */
    @Test fun `drag slot ignores jitter and catches fast movements in both directions`() {
        assertEquals(0, dragSlot(.55f, 0, 4))
        assertEquals(1, dragSlot(.57f, 0, 4))
        assertEquals(1, dragSlot(.45f, 1, 4))
        assertEquals(0, dragSlot(.43f, 1, 4))
        assertEquals(4, dragSlot(10f, 0, 4))
        assertEquals(0, dragSlot(-2f, 4, 4))
        assertEquals(0, dragSlot(10f, 0, 0))
    }

    /** Every animated slot must match the order produced by removing and reinserting the source. */
    @Test fun `preview displacements match every possible drop for up to sixteen images`() {
        for (count in 1..ImageCollection.MAX_IMAGES) {
            val indices = 0 until count
            for (from in indices) {
                for (to in indices) {
                    val expected = indices.toMutableList()
                    expected.add(to, expected.removeAt(from))
                    for (index in indices) {
                        assertEquals(expected.indexOf(index), displacedSlot(index, from, to))
                    }
                }
            }
        }
    }

    /** Edge taps and horizontal swipes turn one image without stealing edits, pans or vertical scrolling. */
    @Test fun `preview taps and swipes respect direction thresholds and editor ownership`() {
        assertEquals(-1, previewStep(.25f, 0f, 0f, true, false))
        assertEquals(1, previewStep(.75f, 0f, 0f, true, true))
        assertEquals(0, previewStep(.5f, 0f, 0f, true, true))
        assertEquals(1, previewStep(.5f, -48f, 8f, false, true))
        assertEquals(-1, previewStep(.1f, 60f, 8f, false, true))
        assertEquals(0, previewStep(.8f, 47f, 0f, false, true))
        assertEquals(0, previewStep(.8f, 60f, 40f, false, true))
        assertEquals(0, previewStep(.8f, -100f, 0f, false, false))
    }

    /** Final slot uses a single picker and full collections cannot grow. */
    @Test fun `picker reserves the last slot and ignores duplicates at capacity`() {
        assertEquals(16, pickerCapacity(0))
        assertEquals(15, pickerCapacity(1))
        assertEquals(1, pickerCapacity(15))
        assertEquals(0, pickerCapacity(16))
        assertEquals(0, pickerCapacity(17))
        val full = ImageCollection.single(a).append((1..15).map { "content://image/$it" })!!
        assertTrue(full === full.append(listOf(a, a)))
        assertNull(full.append(listOf(b)))
    }

    /** Individual subpages are flattened in image order independently of the editor. */
    @Test fun `flattened pages cross image boundaries without changing editor`() {
        val collection =
            ImageCollection.create(
                listOf(CollectionImage(a, pages = PageLayout.even(2)), CollectionImage(b, pages = PageLayout.even(3))),
            )
        assertEquals(5, collection.pageCount)
        assertEquals(a, collection.individualPage().first.uri)
        assertEquals(
            1,
            collection
                .withPage(1)
                .individualPage()
                .second.index,
        )
        assertEquals(
            b,
            collection
                .withPage(2)
                .individualPage()
                .first.uri,
        )
        assertEquals(
            2,
            collection
                .withPage(100)
                .individualPage()
                .second.index,
        )
        assertEquals(a, collection.withPage(4).editor.uri)
        assertEquals(0, collection.withPage(-1).pageIndex)
        assertEquals(4, collection.withPage(4).edit(1).pageIndex)
        assertEquals(b, collection.edit(1).editor.uri)
    }

    /** Reordering retains URI-specific edits, while removal clamps the editor and page. */
    @Test fun `reordering and removing preserve source identity`() {
        val original =
            ImageCollection
                .create(listOf(CollectionImage(a), CollectionImage(b), CollectionImage(c)))
                .edit(1)
                .editCurrent(Crop(.2f), PageLayout.even(3))
                .withPage(3)
        val moved = original.move(1, 0)
        assertEquals(listOf(b, a, c), moved.images.map { it.uri })
        assertEquals(b, moved.editor.uri)
        assertEquals(Crop(.2f), moved.editor.crop)
        assertEquals(0, moved.pageIndex)
        assertEquals(moved, moved.move(-1, 0))
        assertEquals(moved, moved.move(0, 0))
        assertEquals(moved, moved.remove(9))
        val removed = moved.remove(0)!!
        assertEquals(a, removed.editor.uri)
        assertEquals(2, removed.pageCount)
        assertNull(removed.remove(1)!!.remove(0))
        assertEquals(b, original.remove(0)!!.editor.uri)
    }

    /** Existing references are not duplicated; oversized selections are rejected as a whole. */
    @Test fun `append deduplicates and enforces a bounded collection`() {
        val initial = ImageCollection.single(a)
        assertEquals(listOf(a, b, c), initial.append(listOf(b, a, b, c))!!.images.map { it.uri })
        assertNull(initial.append((1..16).map { "content://image/$it" }))
        assertNull(initial.append(listOf(" ")))
        assertNull(initial.append(listOf("x".repeat(4097))))
        assertThrows(IllegalArgumentException::class.java) { ImageCollection.create(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { ImageCollection.create(listOf(CollectionImage(a), CollectionImage(a))) }
        assertThrows(IllegalArgumentException::class.java) { ImageCollection.single(a, Crop(Float.NaN)) }
    }

    /** Adding sources selects the first newly added editor while keeping the existing overlay page and edits. */
    @Test fun `append focuses new image without changing existing crops or overlay page`() {
        val original = ImageCollection.single(a, Crop(.2f), PageLayout.even(3).withIndex(2))
        val appended = original.append(listOf(a, b, c, b))!!
        assertEquals(b, appended.editor.uri)
        assertEquals(2, appended.pageIndex)
        assertEquals(original.editor, appended.images.first())
        assertEquals(CollectionImage(b), appended.editor)
        assertEquals(c, appended.edit(2).editor.uri)
        assertEquals(2, appended.edit(2).pageIndex)
        assertEquals(appended, appended.append(listOf(a, b)))
        assertEquals(appended, appended.append(emptyList()))
    }

    /** Both presentation modes retain the other mode's crop and pagination. */
    @Test fun `switching presentation mode preserves independent layouts`() {
        val original = ImageCollection.single(a, pages = PageLayout.even(4).withIndex(3))
        assertEquals(3, original.pageIndex)
        val joined = original.withMode(CollectionMode.JOINED).withJoinedPages(PageLayout.even(2).withOverlap(25)).withPage(1)
        assertEquals(2, joined.pageCount)
        assertEquals(25, joined.joinedPages.overlapPercent)
        assertEquals(joined, joined.withMode(CollectionMode.JOINED))
        assertEquals(4, joined.withMode(CollectionMode.INDIVIDUAL).pageCount)
        assertThrows(IllegalArgumentException::class.java) { joined.individualPage() }
    }

    /** Unicode and delimiters round-trip; a malformed record does not restore a partial collection. */
    @Test fun `collection codec preserves ordered edits and rejects malformed records`() {
        val value =
            ImageCollection.create(
                listOf(CollectionImage("content://z/画像|;😀", Crop(.1f, .2f), PageLayout.even(3)), CollectionImage(b)),
                1,
                CollectionMode.JOINED,
                PageLayout.even(5).withOverlap(30),
                4,
            )
        val encoded = ImageCollectionCodec.encode(value)
        assertEquals(value, ImageCollectionCodec.decode(encoded))
        for (broken in listOf(
            "",
            encoded.replaceFirst("c1", "c2"),
            encoded.replaceFirst("JOINED", "INVALID"),
            encoded.substringBeforeLast(';') + ";!",
            encoded + ";" + encoded.substringAfterLast(';'),
            "x".repeat(100001),
        )) {
            assertNull(ImageCollectionCodec.decode(broken))
        }
    }

    /** New saved-set records retain all sources; legacy records are still v2 and unchanged. */
    @Test fun `saved set codec round trips collections and legacy sets together`() {
        val legacy = SavedSet("old", a, Crop(.1f), PageLayout.even(2), 100)
        val multi = SavedSet.fromCollection("new", ImageCollection.single(a).append(listOf(b))!!.withPage(1), 200)
        val encoded = SavedSetCodec.encode(listOf(legacy, multi))
        assertTrue(encoded.startsWith("v2|"))
        assertTrue(encoded.lines()[1].startsWith("v3|"))
        assertEquals(listOf(legacy, multi), SavedSetCodec.decode(encoded))
        assertEquals(setOf(a, b), multi.references)
        assertEquals(setOf(a), legacy.references)
        assertEquals(2, multi.pageCount)
        assertEquals(2, legacy.pageCount)
    }

    /** A shared URI remains held by every remaining collection or set. */
    @Test fun `grants are released only after the final reference disappears`() {
        assertEquals(setOf(c), unusedCollectionGrants(setOf(a, b, c), setOf(a), listOf(setOf(b))))
        assertEquals(emptySet<String>(), unusedCollectionGrants(setOf(a), emptySet(), listOf(setOf(a))))
        assertEquals(setOf(a), unusedCollectionGrants(setOf(a), emptySet(), emptyList()))
    }
}
