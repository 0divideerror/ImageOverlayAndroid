package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.min

/** Displays the entire source, with an editable crop rectangle in source coordinates. */
class CropPreview(context: Context) : View(context) {
    var onCropCommitted: (Crop) -> Unit = {}
    var onPagesCommitted: (PageLayout) -> Unit = {}
    private var pages=PageLayout.even(1)
    private var startPages=pages
    private var activeCut=-1
    private var bitmap: Bitmap? = null
    private var crop=Crop()
    private var opacity=1f
    private val image=RectF()
    private val frame=RectF()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var handle: CropHandle?=null
    private var startCrop=Crop()
    private var startX=0f
    private var startY=0f
    init {
        contentDescription="画像のトリミングプレビュー"
        isClickable=true
    }
    fun setImage(source: Bitmap?, current: Crop, alpha: Float, layout: PageLayout=PageLayout.even(1)) {
        bitmap=source
        crop=current.normalized()
        pages=layout
        opacity=alpha.coerceIn(.1f,1f)
        invalidate()
    }
    private fun layoutImage(): Boolean {
        val source=bitmap ?: return false
        if(source.isRecycled || width<=dp(36) || height<=dp(36)) return false
        val pad=dp(18).toFloat()
        val scale=min((width-2*pad)/source.width,(height-2*pad)/source.height)
        val w=source.width*scale
        val h=source.height*scale
        image.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
        frame.set(image.left+crop.left*w,image.top+crop.top*h,
                  image.right-crop.right*w,image.bottom-crop.bottom*h)
        return !image.isEmpty
    }
    private fun dp(n:Int)=context.dp(n)
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if(!layoutImage()) {
            paint.color=0xFF335E55.toInt(); paint.textAlign=Paint.Align.CENTER
            paint.textSize=dp(15).toFloat(); paint.style=Paint.Style.FILL
            canvas.drawText("画像を選択してください",width/2f,height/2f,paint)
            return
        }
        val source=bitmap ?: return
        paint.style=Paint.Style.FILL; paint.alpha=255
        canvas.drawBitmap(source,null,image,paint)
        // Shade the discarded area without modifying the source bitmap.
        paint.color=0xA8000000.toInt()
        canvas.drawRect(image.left,image.top,image.right,frame.top,paint)
        canvas.drawRect(image.left,frame.bottom,image.right,image.bottom,paint)
        canvas.drawRect(image.left,frame.top,frame.left,frame.bottom,paint)
        canvas.drawRect(frame.right,frame.top,image.right,frame.bottom,paint)
        // Show the current opacity within the retained rectangle against the preview background.
        paint.color=0xFFE5EAE5.toInt()
        paint.alpha=((1f-opacity)*255).toInt()
        canvas.drawRect(frame,paint)
        paint.alpha=255
        paint.style=Paint.Style.STROKE; paint.strokeWidth=dp(3).toFloat(); paint.color=Color.BLACK
        canvas.drawRect(frame,paint)
        paint.strokeWidth=dp(1).toFloat(); paint.color=Color.WHITE
        canvas.drawRect(frame,paint)
        paint.strokeWidth=dp(1).toFloat(); paint.color=0x66FFFFFF
        for(i in 1..2) {
            val x=frame.left+frame.width()*i/3f
            val y=frame.top+frame.height()*i/3f
            canvas.drawLine(x,frame.top,x,frame.bottom,paint)
            if(pages.count==1) canvas.drawLine(frame.left,y,frame.right,y,paint)
        }
        paint.style=Paint.Style.FILL
        if(pages.count>1) {
            val edges=listOf(0f)+pages.cuts+1f
            paint.color=0x40335E55
            canvas.drawRect(frame.left,frame.top+frame.height()*edges[pages.index],frame.right,
                frame.top+frame.height()*edges[pages.index+1],paint)
            for(cut in pages.cuts) {
                val y=frame.top+frame.height()*cut
                paint.color=Color.WHITE; paint.strokeWidth=dp(5).toFloat()
                canvas.drawLine(frame.left,y,frame.right,y,paint)
                paint.color=0xFF007D76.toInt(); paint.strokeWidth=dp(2).toFloat()
                canvas.drawLine(frame.left,y,frame.right,y,paint)
                canvas.drawCircle(frame.centerX(),y,dp(6).toFloat(),paint)
                paint.color=Color.WHITE; canvas.drawCircle(frame.centerX(),y,dp(3).toFloat(),paint)
            }
            paint.textSize=dp(12).toFloat(); paint.textAlign=Paint.Align.LEFT
            for(i in 0 until pages.count) {
                if(frame.height()*(edges[i+1]-edges[i])<dp(15)) continue
                val y=frame.top+frame.height()*(edges[i]+edges[i+1])/2+dp(4)
                val text="P"+(i+1)
                val x=if(frame.right+dp(30)<width) frame.right+dp(8) else frame.left+dp(3)
                paint.color=0xE6335E55.toInt()
                canvas.drawRoundRect(x-dp(2),y-dp(13),x+paint.measureText(text)+dp(2),y+dp(3),dp(4).toFloat(),dp(4).toFloat(),paint)
                paint.color=Color.WHITE; canvas.drawText(text,x,y,paint)
            }
        }
        val xs=floatArrayOf(frame.left,frame.centerX(),frame.right)
        val ys=floatArrayOf(frame.top,frame.centerY(),frame.bottom)
        for(x in xs) for(y in ys) {
            if(x==frame.centerX() && y==frame.centerY()) continue
            paint.color=0xFF263A33.toInt(); canvas.drawCircle(x,y,dp(7).toFloat(),paint)
            paint.color=Color.WHITE; canvas.drawCircle(x,y,dp(5).toFloat(),paint)
        }
    }
    private fun pickHandle(x:Float,y:Float): CropHandle? {
        val slop=dp(22).toFloat()
        if(x<frame.left-slop || x>frame.right+slop || y<frame.top-slop || y>frame.bottom+slop) return null
        val xSlop=min(slop,frame.width()/3f)
        val ySlop=min(slop,frame.height()/3f)
        val left=abs(x-frame.left)<=xSlop || x<frame.left
        val right=abs(x-frame.right)<=xSlop || x>frame.right
        val top=abs(y-frame.top)<=ySlop || y<frame.top
        val bottom=abs(y-frame.bottom)<=ySlop || y>frame.bottom
        return when {
            left && top -> CropHandle.TOP_LEFT
            right && top -> CropHandle.TOP_RIGHT
            left && bottom -> CropHandle.BOTTOM_LEFT
            right && bottom -> CropHandle.BOTTOM_RIGHT
            left -> CropHandle.LEFT
            right -> CropHandle.RIGHT
            top -> CropHandle.TOP
            bottom -> CropHandle.BOTTOM
            frame.contains(x,y) -> CropHandle.MOVE
            else -> null
        }
    }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(!layoutImage()) return false
                activeCut=-1
                if(pages.count>1 && abs(event.x-frame.centerX())<=dp(24) && frame.height()>0f) {
                    val tolerance=min(dp(14).toFloat(),frame.height()/pages.count/3f)
                    activeCut=pages.cuts.indices.minByOrNull { abs(event.y-(frame.top+frame.height()*pages.cuts[it])) }
                        ?.takeIf { abs(event.y-(frame.top+frame.height()*pages.cuts[it]))<=tolerance } ?: -1
                }
                handle=if(activeCut>=0) null else pickHandle(event.x,event.y) ?: return false
                startCrop=crop; startPages=pages; startX=event.x; startY=event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if(activeCut>=0) pages=startPages.moveCut(activeCut,(event.y-frame.top)/frame.height())
                else {
                    val active=handle ?: return false
                    crop=startCrop.drag(active,(event.x-startX)/image.width(),(event.y-startY)/image.height())
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                if(handle==null && activeCut<0) return false
                if(event.actionMasked==MotionEvent.ACTION_CANCEL) { crop=startCrop; pages=startPages }
                else {
                    if(activeCut>=0) onPagesCommitted(pages) else onCropCommitted(crop)
                    performClick()
                }
                handle=null; activeCut=-1; parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
            else -> return handle!=null || activeCut>=0
        }
    }
    override fun performClick():Boolean { super.performClick(); return true }
}
