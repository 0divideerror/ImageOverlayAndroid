package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.*
import org.junit.Test

class PreviewTransformTest {
    @Test fun zoomPreservesThePointUnderFingersWhenNotClamped() {
        val before=PreviewTransform()
        val after=before.gesture(2f,20f,50f,20f,50f,200f,400f,300f,400f)
        assertEquals(2f,after.zoom,.001f)
        assertEquals(-20f,after.x,.001f)
        assertEquals(-50f,after.y,.001f)
        assertEquals(20f,(20f-before.x)*after.zoom+after.x,.001f)
        assertEquals(50f,(50f-before.y)*after.zoom+after.y,.001f)
    }
    @Test fun twoFingerPanMovesViewportAndClampsToEdges() {
        val z=PreviewTransform(4f)
        val p=z.gesture(1f,0f,0f,80f,-90f,100f,300f,300f,400f)
        assertEquals(50f,p.x,.001f)
        assertEquals(-90f,p.y,.001f)
        val extreme=p.gesture(1f,0f,0f,-10000f,10000f,100f,300f,300f,400f)
        assertEquals(-50f,extreme.x,.001f)
        assertEquals(400f,extreme.y,.001f)
    }
    @Test fun fitResetAndMaximumZoomAreBounded() {
        val z=PreviewTransform(3f,20f,100f)
        assertEquals(PreviewTransform(),z.gesture(.001f,5f,10f,20f,30f,100f,300f,300f,400f))
        val max=PreviewTransform().gesture(1000f,0f,0f,0f,0f,100f,300f,300f,400f)
        assertEquals(PreviewTransform.MAX_ZOOM,max.zoom,.001f)
        for(f in listOf(0f,-2f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertEquals(z,z.gesture(f,0f,0f,0f,0f,100f,300f,300f,400f))
        }
    }
    @Test fun visibleRegionUsesNormalizedCoordinatesWithOverscan() {
        val region=PreviewRegion.visible(-100f,-200f,500f,1000f,300f,400f)
        assertEquals(.128f,region.left,.001f)
        assertEquals(.152f,region.top,.001f)
        assertEquals(.872f,region.right,.001f)
        assertEquals(.648f,region.bottom,.001f)
        val whole=PreviewRegion.visible(20f,20f,200f,300f,300f,400f)
        assertEquals(PreviewRegion(0f,0f,1f,1f),whole)
    }
    @Test fun pixelRegionHandlesVeryLongAndTinyImages() {
        val region=PreviewRegion(.25f,.5f,.75f,.75f)
        assertArrayEquals(intArrayOf(250,5000,750,7500),region.bounds(1000,10000))
        assertArrayEquals(intArrayOf(0,0,1,1),region.bounds(1,1))
        assertEquals(region,PreviewRegion.fromBounds(intArrayOf(250,5000,750,7500),1000,10000))
        assertThrows(IllegalArgumentException::class.java){region.bounds(0,1)}
        assertThrows(IllegalArgumentException::class.java){region.bounds(1,0)}
    }
}
