package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri

data class PageRequest(val selection: ImageSelection, val crop: Crop, val pages: PageLayout)

data class DecodedRegion(val bitmap: Bitmap,val region: PreviewRegion)

/**
 * Decode only the current page from the original whenever the format supports region decoding.
 * @param request snapshot of the source selection, crop and page layout.
 * @param maxSide upper bound for either decoded pixel dimension.
 * @return software bitmap owned by the caller.
 */
fun loadPage(context: Context, request: PageRequest, maxSide: Int = 2048): Bitmap =
    decodeRegion(context,request.selection.uri,maxSide) { w,h -> request.pages.bounds(request.crop,w,h) }.bitmap

/** Decode the requested normalized viewport region at a bounded preview resolution. */
fun loadPreviewRegion(context: Context,selection: ImageSelection,region: PreviewRegion): DecodedRegion =
    decodeRegion(context,selection.uri,1536) { w,h -> region.bounds(w,h) }

/** Prefer sampled region decoding; fall back to bounded, orientation-aware ImageDecoder cropping for unsupported or rotated sources. */
@Suppress("DEPRECATION")
private fun decodeRegion(context: Context, sourceUri: String, maxSide: Int, bounds: (Int,Int)->IntArray): DecodedRegion {
    val uri=Uri.parse(sourceUri)
    val resolver=context.contentResolver
    // ImageDecoder honors EXIF rotation; the region decoder uses unrotated source coordinates.
    // Fall back for rotated images and unsupported formats rather than crop the wrong region.
    val orientation=try {
        resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_UNDEFINED
    } catch(e: java.io.IOException) { ExifInterface.ORIENTATION_UNDEFINED }
    if(orientation==ExifInterface.ORIENTATION_NORMAL || orientation==ExifInterface.ORIENTATION_UNDEFINED) {
        val region=try {
            resolver.openInputStream(uri)?.use { input ->
                val reader=BitmapRegionDecoder.newInstance(input,false) ?: return@use null
                try {
                    val b=bounds(reader.width,reader.height)
                    val sample=regionSample(b[2]-b[0],b[3]-b[1],maxSide)
                    val decoded=reader.decodeRegion(Rect(b[0],b[1],b[2],b[3]),BitmapFactory.Options().apply {
                        inSampleSize=sample
                        inPreferredConfig=Bitmap.Config.ARGB_8888
                    })
                    decoded?.let { DecodedRegion(it,PreviewRegion.fromBounds(b,reader.width,reader.height)) }
                } finally { reader.recycle() }
            }
        } catch(e: java.io.IOException) { null }
          catch(e: IllegalArgumentException) { null }
          catch(e: RuntimeException) { if(e is SecurityException) throw e else null }
        if(region!=null) return region
    }
    // Fallback keeps the total decoded image bounded (and correctly oriented).
    var decodedBounds=PreviewRegion(0f,0f,1f,1f)
    val decoded=ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,uri)) { decoder,info,_ ->
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.memorySizePolicy=ImageDecoder.MEMORY_POLICY_LOW_RAM
        val size=decodeSize(info.size.width,info.size.height,maxSide)
        if(size.width!=info.size.width || size.height!=info.size.height) decoder.setTargetSize(size.width,size.height)
        val b=bounds(size.width,size.height)
        decodedBounds=PreviewRegion.fromBounds(b,size.width,size.height)
        decoder.setCrop(Rect(b[0],b[1],b[2],b[3]))
    }
    return DecodedRegion(decoded,decodedBounds)
}

/** Return a power-of-two sample factor whose rounded-up dimensions fit the maximum side. */
fun regionSample(width: Int,height: Int,maxSide: Int): Int {
    require(width>0 && height>0 && maxSide>0)
    val largest=maxOf(width,height).toLong()
    var sample=1
    // Use a power of two, rounding the resulting region up to bound either axis.
    while ((largest+sample-1)/sample>maxSide && sample<(1 shl 30)) sample*=2
    return sample
}
