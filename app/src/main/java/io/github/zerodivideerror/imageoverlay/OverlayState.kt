package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlin.math.roundToInt

data class Crop(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    fun normalized(): Crop {
        val l = left.coerceIn(0f, .9f)
        val t = top.coerceIn(0f, .9f)
        return Crop(l, t, right.coerceIn(0f, .9f-l), bottom.coerceIn(0f, .9f-t))
    }
    fun drag(handle: CropHandle, dx: Float, dy: Float): Crop {
        val c=normalized()
        if (handle==CropHandle.MOVE) {
            val x=dx.coerceIn(-c.left,c.right)
            val y=dy.coerceIn(-c.top,c.bottom)
            return Crop(c.left+x,c.top+y,c.right-x,c.bottom-y).normalized()
        }
        return Crop(
            if(handle.left) (c.left+dx).coerceIn(0f,(.9f-c.right).coerceAtLeast(0f)) else c.left,
            if(handle.top) (c.top+dy).coerceIn(0f,(.9f-c.bottom).coerceAtLeast(0f)) else c.top,
            if(handle.right) (c.right-dx).coerceIn(0f,(.9f-c.left).coerceAtLeast(0f)) else c.right,
            if(handle.bottom) (c.bottom-dy).coerceIn(0f,(.9f-c.top).coerceAtLeast(0f)) else c.bottom
        ).normalized()
    }
    fun bounds(w: Int, h: Int): IntArray {
        val c = normalized()
        val x = (w*c.left).roundToInt().coerceIn(0,w-1)
        val y = (h*c.top).roundToInt().coerceIn(0,h-1)
        val r = (w*(1-c.right)).roundToInt().coerceIn(x+1,w)
        val b = (h*(1-c.bottom)).roundToInt().coerceIn(y+1,h)
        return intArrayOf(x,y,r,b)
    }
}

enum class CropHandle(val left:Boolean=false,val top:Boolean=false,val right:Boolean=false,val bottom:Boolean=false) {
    MOVE, LEFT(left=true), TOP(top=true), RIGHT(right=true), BOTTOM(bottom=true),
    TOP_LEFT(left=true,top=true), TOP_RIGHT(top=true,right=true),
    BOTTOM_LEFT(left=true,bottom=true), BOTTOM_RIGHT(right=true,bottom=true)
}

data class Geometry(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun clamped(screenW: Int, screenH: Int, handle: Int): Geometry =
        copy(x=x.coerceIn(-(width-handle).coerceAtLeast(0), (screenW-width).coerceAtLeast(-(width-handle).coerceAtLeast(0))),
             y=y.coerceIn(0,(screenH-handle).coerceAtLeast(0)))
}

data class ImageSelection(val uri: String, val revision: Long)

class OverlayState internal constructor(
    private val prefs: SharedPreferences,
    private val releasePermission: (String) -> Unit
) {
    constructor(context: Context) : this(context.getSharedPreferences("overlay", Context.MODE_PRIVATE), { uri ->
        context.applicationContext.contentResolver.releasePersistableUriPermission(Uri.parse(uri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    })
    val uri: String? get() = prefs.getString("uri", null)
    val selection: ImageSelection? get() = uri?.let { ImageSelection(it, prefs.getLong("revision", 0L)) }
    private fun resetImageSettings(edit: SharedPreferences.Editor): SharedPreferences.Editor =
        edit.remove("left").remove("top").remove("right").remove("bottom")
            .remove("x").remove("y").remove("width").remove("height").remove("pageCuts").remove("pageIndex").remove("pageOverlap")
    private fun releaseIfUnused(uri: String) {
        if(this.uri!=uri && savedSets.none { it.uri==uri }) runCatching { releasePermission(uri) }
    }
    private fun putCrop(edit: SharedPreferences.Editor,crop: Crop): SharedPreferences.Editor {
        val c=crop.normalized()
        return edit.putFloat("left",c.left).putFloat("top",c.top).putFloat("right",c.right).putFloat("bottom",c.bottom)
    }
    private fun putPages(edit: SharedPreferences.Editor,pages: PageLayout): SharedPreferences.Editor =
        edit.putString("pageCuts",pages.encode()).putInt("pageIndex",pages.index).putInt("pageOverlap",pages.overlapPercent)
    private fun applySelection(uri: String,crop: Crop=Crop(),pages: PageLayout=PageLayout.even(1)) {
        val old=this.uri
        val edit=resetImageSettings(prefs.edit().putString("uri",uri).putLong("revision",prefs.getLong("revision",0L)+1))
        putPages(putCrop(edit,crop),pages).apply()
        if(old!=null) releaseIfUnused(old)
    }
    fun selectImage(uri: String) = applySelection(uri)
    /** Forget a selection without modifying or deleting the original image. */
    fun clearSelection(expected: ImageSelection? = selection): Boolean {
        if (expected == null || selection != expected) return false
        resetImageSettings(prefs.edit().remove("uri")).apply()
        releaseIfUnused(expected.uri)
        return true
    }

    internal val savedSets: List<SavedSet>
        get()=SavedSetCodec.decode(prefs.getString("savedSets","") ?: "")
    /** Commit named records before releasing a URI; a failed disk write must not revoke access.
     * SharedPreferences can change its in-memory map even on failure, so restore the prior snapshot. */
    private fun writeSavedSets(existing: List<SavedSet>,next: List<SavedSet>): Boolean {
        if(prefs.edit().putString("savedSets",SavedSetCodec.encode(next)).commit()) return true
        prefs.edit().putString("savedSets",SavedSetCodec.encode(existing)).commit()
        return false
    }
    internal fun saveSet(name: String, now: Long=System.currentTimeMillis()): Boolean {
        val clean=name.trim()
        val selected=uri ?: return false
        if(clean.isEmpty() || clean.length>SavedSetCodec.MAX_NAME_LENGTH) return false
        val existing=savedSets
        val old=existing.firstOrNull { it.name==clean }
        val next=SavedSet(clean,selected,crop,pages,now.takeIf { it>0 })
        if(!writeSavedSets(existing,existing.filterNot { it.name==clean }+next)) return false
        old?.let { releaseIfUnused(it.uri) }
        return true
    }
    internal fun renameSet(name: String,newName: String): Boolean {
        val clean=newName.trim()
        if(clean.isEmpty() || clean.length>SavedSetCodec.MAX_NAME_LENGTH) return false
        val existing=savedSets
        val old=existing.firstOrNull { it.name==name } ?: return false
        if(clean==name) return true
        if(existing.any { it.name==clean }) return false
        return writeSavedSets(existing,existing.map { if(it==old) it.copy(name=clean) else it })
    }
    internal fun updateSet(name: String,now: Long=System.currentTimeMillis()): Boolean =
        savedSets.any { it.name==name } && saveSet(name,now)
    internal fun restoreSet(name: String): Boolean {
        val set=savedSets.firstOrNull { it.name==name } ?: return false
        applySelection(set.uri,set.crop,set.pages)
        return true
    }
    internal fun deleteSet(name: String): Boolean {
        val existing=savedSets
        val set=existing.firstOrNull { it.name==name } ?: return false
        if(!writeSavedSets(existing,existing.filterNot { it.name==name })) return false
        releaseIfUnused(set.uri)
        return true
    }
    var pages: PageLayout
        get() = PageLayout.decode(prefs.getString("pageCuts","") ?: "",prefs.getInt("pageIndex",0),prefs.getInt("pageOverlap",0))
        set(value) { putPages(prefs.edit(),value).apply() }
    var opacity: Float
        get() = prefs.getFloat("opacity", 1f)
        set(value) { prefs.edit().putFloat("opacity", value.coerceIn(.1f,1f)).apply() }
    var crop: Crop
        get() = Crop(prefs.getFloat("left",0f),prefs.getFloat("top",0f),prefs.getFloat("right",0f),prefs.getFloat("bottom",0f)).normalized()
        set(value) { putCrop(prefs.edit(),value).apply() }
    var passThrough: Boolean
        get() = prefs.getBoolean("pass",false)
        set(value) { prefs.edit().putBoolean("pass",value).apply() }
    var geometry: Geometry?
        get() = if (!prefs.contains("width")) null else Geometry(prefs.getInt("x",0),prefs.getInt("y",0),prefs.getInt("width",200),prefs.getInt("height",200))
        set(value) { if(value==null) prefs.edit().remove("width").apply() else prefs.edit().putInt("x",value.x).putInt("y",value.y).putInt("width",value.width).putInt("height",value.height).apply() }
}

fun checkImageReadable(context: Context, uri: String) {
    val source = context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")
        ?: throw java.io.FileNotFoundException("Image no longer available")
    source.use { }
}

data class PixelSize(val width: Int, val height: Int)
fun decodeSize(width: Int, height: Int, maxSide: Int): PixelSize {
    require(width > 0 && height > 0 && maxSide > 0)
    val scale = minOf(1.0, maxSide.toDouble()/maxOf(width,height))
    return PixelSize((width*scale).roundToInt().coerceAtLeast(1),(height*scale).roundToInt().coerceAtLeast(1))
}
fun fitOverlaySize(desiredWidth: Float, aspect: Float, screenW: Int, screenH: Int, minW: Int, minH: Int): PixelSize {
    require(desiredWidth.isFinite() && aspect.isFinite() && aspect > 0f && screenW > 0 && screenH > 0)
    val maxW = screenW*2
    val maxH = screenH*2
    val w = minOf(desiredWidth.coerceAtLeast(minW.toFloat()), maxW.toFloat(), maxH*aspect)
    return PixelSize(w.roundToInt().coerceIn(minW.coerceIn(1,maxW),maxW),
        (w/aspect).roundToInt().coerceIn(minH.coerceIn(1,maxH),maxH))
}

fun loadImage(context: Context, uri: String, maxSide: Int = 2048): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
        val size = decodeSize(info.size.width,info.size.height,maxSide)
        if (size.width != info.size.width || size.height != info.size.height) decoder.setTargetSize(size.width,size.height)
    }

fun Context.dp(n: Int): Int = (n * resources.displayMetrics.density).roundToInt()
