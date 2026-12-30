package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.*
import org.junit.Test

class PageLayoutTest {
    @Test fun defaultPageMatchesCrop() {
        val crop=Crop(.1f,.2f,.3f,.1f)
        assertArrayEquals(crop.bounds(1000,5000),PageLayout.even(1).bounds(crop,1000,5000))
    }
    @Test fun pagesCoverCropWithoutOverlapOrGaps() {
        val crop=Crop(.1f,.13f,.1f,.07f)
        val bounds=crop.bounds(123,987)
        for(count in 1..PageLayout.MAX_PAGES) {
            val layout=PageLayout.even(count)
            assertEquals(count,layout.count)
            var previous=bounds[1]
            for(i in 0 until count) {
                val page=layout.withIndex(i).bounds(crop,123,987)
                assertEquals(bounds[0],page[0])
                assertEquals(previous,page[1])
                assertEquals(bounds[2],page[2])
                assertTrue(page[3]>page[1])
                previous=page[3]
            }
            assertEquals(bounds[3],previous)
        }
    }
    @Test fun customCutsChangePagesWithoutChangingOverallCrop() {
        val layout=PageLayout.even(3).moveCut(0,.2f).moveCut(1,.75f)
        assertArrayEquals(intArrayOf(0,0,200,200),layout.bounds(Crop(),200,1000))
        assertArrayEquals(intArrayOf(0,200,200,750),layout.withIndex(1).bounds(Crop(),200,1000))
        assertArrayEquals(intArrayOf(0,750,200,1000),layout.withIndex(2).bounds(Crop(),200,1000))
        assertEquals(layout.withIndex(2),PageLayout.decode(layout.encode(),2))
    }
    @Test fun boundaryCannotCrossNeighbourOrDisappear() {
        val layout=PageLayout.even(3)
        assertEquals(layout,layout.moveCut(-1,.2f))
        assertEquals(layout,layout.moveCut(2,.2f))
        assertEquals(layout,layout.moveCut(0,Float.NaN))
        assertEquals(layout,layout.moveCut(0,Float.POSITIVE_INFINITY))
        val moved=layout.moveCut(0,5f).moveCut(1,-5f)
        assertTrue(moved.cuts[1]>moved.cuts[0])
        assertEquals(moved,PageLayout.decode(moved.encode(),0))
        assertEquals(.015f,layout.moveCut(0,-1f).cuts[0],.0001f)
        assertEquals(.985f,layout.moveCut(1,2f).cuts[1],.0001f)
    }
    @Test fun invalidPersistedSettingsRecoverToSinglePage() {
        for(value in listOf("", "x", "NaN", "Infinity", "0.0", "1.0", ".5,.4", ".2,.201", (1..16).joinToString(","){".2"})) {
            assertEquals(PageLayout.even(1),PageLayout.decode(value,10))
        }
        assertEquals(0,PageLayout.decode(".5",-4).index)
        assertEquals(1,PageLayout.decode(".5",100).index)
        assertEquals(1,PageLayout.even(-5).count)
        assertEquals(PageLayout.MAX_PAGES,PageLayout.even(100).count)
        assertEquals(0,PageLayout.even(3).withIndex(-4).index)
        assertEquals(2,PageLayout.even(3).withIndex(10).index)
    }
    @Test fun extremeCropAlwaysHasNonemptyPage() {
        val pages=PageLayout.even(16)
        for(i in 0 until pages.count) {
            assertArrayEquals(intArrayOf(0,0,1,1),pages.withIndex(i).bounds(Crop(.9f,.9f,.9f,.9f),1,1))
        }
    }
    @Test fun sampleSizeBoundsLongRegionWithoutLoadingFullImage() {
        assertEquals(1,regionSample(1080,1500,2048))
        assertEquals(2,regionSample(800,4096,2048))
        assertEquals(4,regionSample(800,4097,2048))
        assertEquals(8,regionSample(1080,16000,2048))
        for(values in listOf(Triple(0,1,1),Triple(1,0,1),Triple(1,1,0))) {
            assertThrows(IllegalArgumentException::class.java) { regionSample(values.first,values.second,values.third) }
        }
    }
    @Test fun overlapSharesSamePixelsBetweenAdjacentPages() {
        val pages=PageLayout.even(2).withOverlap(20)
        assertArrayEquals(intArrayOf(0,0,200,550),pages.bounds(Crop(),200,1000))
        assertArrayEquals(intArrayOf(0,450,200,1000),pages.withIndex(1).bounds(Crop(),200,1000))
        val band=pages.overlapBand(0)
        assertEquals(.45f,band.first,.00001f)
        assertEquals(.55f,band.second,.00001f)
        assertEquals(band.second,pages.normalizedBounds().second,.00001f)
        assertEquals(band.first,pages.withIndex(1).normalizedBounds().first,.00001f)
    }
    @Test fun unequalPagesUseShorterPageAtEachBoundary() {
        val pages=PageLayout.even(3).moveCut(0,.2f).moveCut(1,.75f).withOverlap(40)
        assertArrayEquals(intArrayOf(0,0,200,240),pages.bounds(Crop(),200,1000))
        assertArrayEquals(intArrayOf(0,160,200,800),pages.withIndex(1).bounds(Crop(),200,1000))
        assertArrayEquals(intArrayOf(0,700,200,1000),pages.withIndex(2).bounds(Crop(),200,1000))
        assertEquals(pages.withIndex(2),PageLayout.decode(pages.encode(),2,40))
    }
    @Test fun overlapClampsAndKeepsEveryRegionInsideCrop() {
        assertEquals(0,PageLayout.even(2).withOverlap(-1).overlapPercent)
        assertEquals(PageLayout.MAX_OVERLAP,PageLayout.even(2).withOverlap(999).overlapPercent)
        assertEquals(0,PageLayout.decode(".5",0,-1).overlapPercent)
        assertEquals(PageLayout.MAX_OVERLAP,PageLayout.decode(".5",0,999).overlapPercent)
        for(h in listOf(1,5,16,17,100,1001)) for(n in 1..16) {
            val crop=Crop(.1f,.13f,.1f,.07f)
            val b=crop.bounds(20,h)
            val pages=PageLayout.even(n).withOverlap(50)
            var end=b[1]
            for(j in 0 until n) {
                val p=pages.withIndex(j).bounds(crop,20,h)
                assertTrue(p[1]>=b[1] && p[1]<=end && p[3]<=b[3] && p[3]>p[1])
                end=p[3]
            }
            assertEquals(b[3],end)
        }
    }
}
