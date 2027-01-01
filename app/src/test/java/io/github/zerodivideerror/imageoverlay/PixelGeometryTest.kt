package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min
import kotlin.random.Random

/** Implementation-side checks for the integer geometry contracts proved in PixelGeometry.lean. */
class PixelGeometryTest {
    /** Confirm positive half-open bounds for arbitrary finite crop candidates and source dimensions. */
    @Test
    fun `crop and preview clamps retain at least one pixel even at extreme dimensions`() {
        val rng = Random(20261231)
        val sizes = listOf(1, 2, 3, 15, 16, 17, 999, 100_000, Int.MAX_VALUE)
        for (w in sizes) {
            for (h in sizes) {
                repeat(12) {
                    val a = FloatArray(4) { rng.nextFloat() * 4f - 2f }
                    val crop = Crop(a[0], a[1], a[2], a[3])
                    val c = crop.normalized()
                    assertTrue(c.left + c.right <= .900001f && c.top + c.bottom <= .900001f)
                    for (b in listOf(crop.bounds(w, h), PreviewRegion(a[0], a[1], a[2], a[3]).bounds(w, h))) {
                        assertTrue(b[0] >= 0 && b[0] < b[2] && b[2] <= w)
                        assertTrue(b[1] >= 0 && b[1] < b[3] && b[3] <= h)
                    }
                }
            }
        }
    }

    /** Check actual page output against independently calculated shared pixel counts and crop coverage. */
    @Test
    fun `rounded custom pages cover the crop and share the exact band whenever each page has a row`() {
        val rng = Random(3247)
        for (h in listOf(1, 2, 3, 7, 15, 16, 17, 31, 101, 16000, Int.MAX_VALUE)) {
            for (n in 1..PageLayout.MAX_PAGES) {
                repeat(5) {
                    val crop = Crop(.1f, rng.nextFloat() * .35f, .2f, rng.nextFloat() * .35f)
                    val b = crop.bounds(123, h)
                    val height = b[3] - b[1]
                    var layout = PageLayout.even(n)
                    for (cut in layout.cuts.indices.shuffled(rng)) {
                        layout = layout.moveCut(cut, rng.nextFloat())
                    }
                    val base = (0 until n).map { layout.withIndex(it).bounds(crop, 123, h) }
                    for (percent in listOf(0, 1, 25, 49, 50)) {
                        val pages = (0 until n).map { layout.withOverlap(percent).withIndex(it).bounds(crop, 123, h) }
                        assertEquals(b[1], pages.first()[1])
                        assertEquals(b[3], pages.last()[3])
                        pages.forEach { p ->
                            assertEquals(b[0], p[0])
                            assertEquals(b[2], p[2])
                            assertTrue(p[1] >= b[1] && p[1] < p[3] && p[3] <= b[3])
                        }
                        for (i in 0 until n - 1) {
                            assertTrue("gap at h=$h n=$n index=$i", pages[i][3] >= pages[i + 1][1])
                            if (height >= n) {
                                val shorter = min(base[i][3] - base[i][1], base[i + 1][3] - base[i + 1][1])
                                val shared = ((shorter.toLong() * percent + 50) / 100).toInt()
                                val intersection =
                                    min(pages[i][3], pages[i + 1][3]) -
                                        maxOf(pages[i][1], pages[i + 1][1])
                                assertEquals("overlap at h=$h n=$n index=$i rate=$percent", shared, intersection)
                                assertEquals(base[i][3] + (shared - shared / 2), pages[i][3])
                                assertEquals(base[i + 1][1] - shared / 2, pages[i + 1][1])
                            }
                        }
                    }
                }
            }
        }
    }

    /** Confirm the exact asymmetric split of an odd shared band from the Lean examples. */
    @Test
    fun `three shared rows split into two below and one above the boundary`() {
        val layout = PageLayout.even(2).moveCut(0, 5f / 13f).withOverlap(50)
        assertArrayEquals(intArrayOf(0, 0, 1, 7), layout.bounds(Crop(), 1, 13))
        assertArrayEquals(intArrayOf(0, 4, 1, 13), layout.withIndex(1).bounds(Crop(), 1, 13))
    }
}
