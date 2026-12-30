package io.github.zerodivideerror.imageoverlay

import kotlin.math.roundToInt

/** Vertical page boundaries relative to the selected crop, not the scaled preview. */
@ConsistentCopyVisibility
data class PageLayout private constructor(val cuts: List<Float>, val index: Int) {
    val count: Int get() = cuts.size + 1
    fun withIndex(next: Int): PageLayout = copy(index=next.coerceIn(0,count-1))
    fun moveCut(cut: Int, position: Float): PageLayout {
        if (cut !in cuts.indices || !position.isFinite()) return this
        val low = (cuts.getOrNull(cut-1) ?: 0f) + MIN_GAP
        val high = maxOf(low,(cuts.getOrNull(cut+1) ?: 1f) - MIN_GAP)
        return copy(cuts=cuts.toMutableList().apply { set(cut,position.coerceIn(low,high)) }.toList())
    }
    fun bounds(crop: Crop, width: Int, height: Int): IntArray {
        val b=crop.bounds(width,height)
        val h=b[3]-b[1]
        // Images/crops smaller than the requested page count still yield valid, nonempty regions.
        val edges=mutableListOf(0)
        cuts.forEachIndexed { i, fraction ->
            val ideal=(h*fraction.toDouble()).roundToInt()
            val edge=if(h>=count) ideal.coerceIn(edges.last()+1,h-(count-i-1))
                else ideal.coerceIn(edges.last(),h)
            edges.add(edge)
        }
        edges.add(h)
        val top=edges[index].coerceAtMost(h-1)
        val bottom=edges[index+1].coerceIn(top+1,h)
        return intArrayOf(b[0],b[1]+top,b[2],b[1]+bottom)
    }
    fun encode(): String = cuts.joinToString(",")
    companion object {
        const val MAX_PAGES=16
        private const val MIN_GAP=.015f
        fun even(count: Int): PageLayout {
            val n=count.coerceIn(1,MAX_PAGES)
            return PageLayout((1 until n).map { it.toFloat()/n },0)
        }
        fun decode(encoded: String, index: Int): PageLayout {
            if(encoded.isBlank()) return even(1)
            val values=encoded.split(",").mapNotNull { it.toFloatOrNull() }
            if(values.size!=encoded.split(",").size || values.size>=MAX_PAGES ||
                values.any { !it.isFinite() || it<MIN_GAP || it>1f-MIN_GAP } ||
                values.zipWithNext().any { (a,b) -> b-a<MIN_GAP-.00001f }) return even(1)
            return PageLayout(values,index.coerceIn(0,values.size))
        }
    }
}
