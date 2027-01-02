package io.github.zerodivideerror.imageoverlay
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayStateTest {
    /** Verify that crop bounds are calculated in original image coordinates. */
    @Test
    fun `crop bounds are calculated in original image coordinates`() {
        assertArrayEquals(intArrayOf(100, 100, 700, 450), Crop(.1f, .2f, .3f, .1f).bounds(1000, 500))
    }

    /** Verify that crop retains a nonempty region even with excessive insets. */
    @Test
    fun `crop retains a nonempty region even with excessive insets`() {
        val b = Crop(.9f, .9f, .9f, .9f).bounds(100, 100)
        assertTrue(b[2] > b[0])
        assertTrue(b[3] > b[1])
    }

    /** Verify that a single pixel image retains its only pixel after cropping. */
    @Test
    fun `a single pixel image retains its only pixel after cropping`() {
        assertArrayEquals(intArrayOf(0, 0, 1, 1), Crop(.9f, .9f, .9f, .9f).bounds(1, 1))
    }

    /** Verify that dragging a crop corner preserves the opposite corner. */
    @Test
    fun `dragging a crop corner preserves the opposite corner`() {
        val c = Crop().drag(CropHandle.TOP_LEFT, .25f, .3f)
        assertEquals(.25f, c.left, .001f)
        assertEquals(.3f, c.top, .001f)
        assertEquals(0f, c.right, .001f)
        assertEquals(0f, c.bottom, .001f)
    }

    /** Verify that dragging an edge cannot collapse the crop frame. */
    @Test
    fun `dragging an edge cannot collapse the crop frame`() {
        val c = Crop(.2f, .1f, .2f, .1f).drag(CropHandle.BOTTOM_RIGHT, -1f, -1f)
        assertEquals(.1f, 1 - c.left - c.right, .001f)
        assertEquals(.1f, 1 - c.top - c.bottom, .001f)
    }

    /** Verify that moving the crop preserves its size and clamps it to the image. */
    @Test
    fun `moving the crop preserves its size and clamps it to the image`() {
        val c = Crop(.2f, .3f, .3f, .2f).drag(CropHandle.MOVE, 2f, -2f)
        assertEquals(.5f, c.left, .001f)
        assertEquals(0f, c.top, .001f)
        assertEquals(0f, c.right, .001f)
        assertEquals(.5f, c.bottom, .001f)
    }

    /** Verify that overlay position keeps the close handle on screen. */
    @Test
    fun `overlay position keeps the close handle on screen`() {
        val g = Geometry(2000, -100, 800, 500).clamped(400, 700, 36)
        assertEquals(-400, g.x)
        assertEquals(0, g.y)
    }
}
