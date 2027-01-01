package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinedPagePlannerTest {
    private val a = CollectionImage("content://image/a")
    private val b = CollectionImage("content://image/b")

    /** Distinct image widths align without distortion or gaps. */
    @Test fun `equal width virtual strip preserves each aspect ratio`() {
        val collection = ImageCollection.create(listOf(a, b), mode = CollectionMode.JOINED)
        val result = JoinedPagePlanner.plan(collection, listOf(PixelSize(800, 400), PixelSize(400, 400)))
        assertEquals(PixelSize(1024, 1536), result.size)
        assertEquals(
            listOf(
                JoinedSlice(0, SourceRect(0, 0, 800, 400), 0, 512),
                JoinedSlice(1, SourceRect(0, 0, 400, 400), 512, 1536),
            ),
            result.slices,
        )
    }

    /** Only intersecting source rectangles are selected by the requested page. */
    @Test fun `joined page spans part of consecutive images`() {
        val collection = ImageCollection.create(listOf(a, b), mode = CollectionMode.JOINED, joinedPages = PageLayout.even(3))
        val sizes = listOf(PixelSize(100, 100), PixelSize(100, 100))
        val first = JoinedPagePlanner.plan(collection, sizes)
        val mid = JoinedPagePlanner.plan(collection.withPage(1), sizes)
        val last = JoinedPagePlanner.plan(collection.withPage(2), sizes)
        assertEquals(listOf(0), first.slices.map { it.sourceIndex })
        assertEquals(listOf(0, 1), mid.slices.map { it.sourceIndex })
        assertEquals(listOf(1), last.slices.map { it.sourceIndex })
        assertEquals(0, mid.slices.first().destTop)
        assertEquals(mid.slices.first().destBottom, mid.slices.last().destTop)
        assertEquals(mid.size.height, mid.slices.last().destBottom)
        assertTrue(
            mid.slices
                .first()
                .source.top > 0,
        )
        assertTrue(
            mid.slices
                .last()
                .source.bottom < 100,
        )
    }

    /** Per-image crops affect the virtual aspect and never expose cropped pixels. */
    @Test fun `source rectangles retain crop and overlap boundaries`() {
        val collection =
            ImageCollection.create(
                listOf(a.copy(crop = Crop(.1f, .2f, .2f, .1f)), b),
                mode = CollectionMode.JOINED,
                joinedPages = PageLayout.even(2).withOverlap(50),
            )
        val sizes = listOf(PixelSize(100, 100), PixelSize(100, 100))
        val first = JoinedPagePlanner.plan(collection, sizes)
        val next = JoinedPagePlanner.plan(collection.withPage(1), sizes)
        assertEquals(
            10,
            first.slices
                .first()
                .source.left,
        )
        assertEquals(
            80,
            first.slices
                .first()
                .source.right,
        )
        assertEquals(
            20,
            first.slices
                .first()
                .source.top,
        )
        assertTrue(first.slices.last().sourceIndex == 1)
        assertTrue(next.slices.first().sourceIndex == 0)
    }

    /** Extreme tall strips remain bounded; contiguous rounded destinations cover the complete page. */
    @Test fun `maximum collection of tall sources cannot allocate a huge bitmap`() {
        val images = (0 until ImageCollection.MAX_IMAGES).map { CollectionImage("content://image/$it") }
        val collection = ImageCollection.create(images, mode = CollectionMode.JOINED)
        val sizes = List(images.size) { PixelSize(1, 65_536) }
        val result = JoinedPagePlanner.plan(collection, sizes, 256)
        assertEquals(PixelSize(1, 256), result.size)
        assertEquals(0, result.slices.first().destTop)
        assertEquals(256, result.slices.last().destBottom)
        assertTrue(result.slices.zipWithNext().all { (left, right) -> left.destBottom == right.destTop })
        assertTrue(result.slices.all { it.source.height > 0 && it.source.bottom <= 65_536 })
        val tiny = JoinedPagePlanner.plan(collection, sizes, 1)
        assertEquals(1, tiny.slices.size)
        assertEquals(PixelSize(1, 1), tiny.size)
    }

    /** Invalid dimensions, missing sources, and nonjoined modes fail before allocating pixels. */
    @Test fun `invalid page plans fail closed`() {
        val collection = ImageCollection.create(listOf(a, b), mode = CollectionMode.JOINED)
        val sizes = listOf(PixelSize(100, 100), PixelSize(100, 100))
        assertThrows(IllegalArgumentException::class.java) { JoinedPagePlanner.plan(collection.withMode(CollectionMode.INDIVIDUAL), sizes) }
        assertThrows(IllegalArgumentException::class.java) { JoinedPagePlanner.plan(collection, listOf(sizes.first())) }
        assertThrows(IllegalArgumentException::class.java) { JoinedPagePlanner.plan(collection, sizes, 2049) }
        assertThrows(ImageRejectedException::class.java) { JoinedPagePlanner.plan(collection, listOf(PixelSize(0, 100), sizes.last())) }
    }
}
