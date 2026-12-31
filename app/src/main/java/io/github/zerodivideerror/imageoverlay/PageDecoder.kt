package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.media.ExifInterface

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
private fun decodeRegion(context: Context, sourceUri: String, maxSide: Int, bounds: (Int,Int)->IntArray): DecodedRegion =
    withCheckedImage(context,sourceUri) { file,format ->
        // The region decoder and EXIF parser only receive the checked snapshot.
        // ImageDecoder handles orientation and formats without region decoding.
        val regionCapable=format==ImageFormat.JPEG || format==ImageFormat.PNG || format==ImageFormat.WEBP
        val orientation=if(regionCapable) try {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
        } catch(e: java.io.IOException) { ExifInterface.ORIENTATION_UNDEFINED }
        else ExifInterface.ORIENTATION_UNDEFINED
        if(regionCapable && (orientation==ExifInterface.ORIENTATION_NORMAL || orientation==ExifInterface.ORIENTATION_UNDEFINED)) {
            val region=try {
                val reader=BitmapRegionDecoder.newInstance(file.absolutePath,false)
                if(reader==null) null else try {
                    ImageInputPolicy.checkDimensions(reader.width,reader.height)
                    val b=bounds(reader.width,reader.height)
                    val sample=regionSample(b[2]-b[0],b[3]-b[1],maxSide)
                    val decoded=reader.decodeRegion(Rect(b[0],b[1],b[2],b[3]),BitmapFactory.Options().apply {
                        inSampleSize=sample
                        inPreferredConfig=Bitmap.Config.ARGB_8888
                    })
                    decoded?.let { DecodedRegion(checkedDecodedBitmap(it,maxSide),PreviewRegion.fromBounds(b,reader.width,reader.height)) }
                } finally { reader.recycle() }
            } catch(e: ImageRejectedException) { throw e }
              catch(e: java.io.IOException) { null }
              catch(e: IllegalArgumentException) { null }
              catch(e: RuntimeException) { if(e is SecurityException) throw e else null }
            if(region!=null) return@withCheckedImage region
        }
        var decodedBounds=PreviewRegion(0f,0f,1f,1f)
        val decoded=ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder,info,_ ->
            val size=configureImageDecoder(decoder,info,format,maxSide)
            val b=bounds(size.width,size.height)
            decodedBounds=PreviewRegion.fromBounds(b,size.width,size.height)
            decoder.setCrop(Rect(b[0],b[1],b[2],b[3]))
        }
        DecodedRegion(checkedDecodedBitmap(decoded,maxSide),decodedBounds)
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
