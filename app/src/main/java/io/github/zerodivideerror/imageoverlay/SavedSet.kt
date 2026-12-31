package io.github.zerodivideerror.imageoverlay

import java.util.Base64

/** A named, non-destructive reference to an existing image and its editing state. */
internal data class SavedSet(val name: String,val uri: String,val crop: Crop,val pages: PageLayout,val savedAtMillis: Long?=null)

/** Filter names by a trimmed case-insensitive query, then sort newest first with unknown timestamps last. */
internal fun findSavedSets(sets: List<SavedSet>, query: String): List<SavedSet> =
    sets.filter { it.name.contains(query.trim(),ignoreCase=true) }
        .sortedWith(compareByDescending<SavedSet> { it.savedAtMillis ?: Long.MIN_VALUE }.thenBy { it.name.lowercase() })

/** Versioned records; v1 had no timestamp, so its actual date is intentionally unknown. */
internal object SavedSetCodec {
    const val MAX_NAME_LENGTH=80
    /** Encode UTF-8 text as URL-safe Base64 without padding to protect field delimiters. */
    private fun encodeText(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
    /** Decode URL-safe Base64 to the original UTF-8 text. */
    private fun decodeText(value: String) = String(Base64.getUrlDecoder().decode(value),Charsets.UTF_8)
    /** Serialize saved sets in the timestamp-aware v2 format, one pipe-delimited record per line. */
    fun encode(sets: List<SavedSet>): String = sets.joinToString("\n") {
        listOf("v2",encodeText(it.name),encodeText(it.uri),it.crop.left,it.crop.top,it.crop.right,it.crop.bottom,
            it.pages.encode(),it.pages.index,it.pages.overlapPercent,it.savedAtMillis?.toString() ?: "").joinToString("|")
    }
    /** Read v1 and v2 records, skip malformed entries, and retain the first valid record for each name. */
    fun decode(value: String): List<SavedSet> = value.lineSequence().mapNotNull { line ->
        runCatching {
            val f=line.split('|')
            val legacy=f.size==10 && f[0]=="v1"
            if(!legacy && (f.size!=11 || f[0]!="v2")) return@runCatching null
            val name=decodeText(f[1])
            val uri=decodeText(f[2])
            val crop=(3..6).map { f[it].toFloat() }
            if(name.isBlank() || name.length>MAX_NAME_LENGTH || uri.isBlank() || crop.any { !it.isFinite() }) return@runCatching null
            val time=if(legacy) null else f[10].toLongOrNull()?.takeIf { it>0 }
            SavedSet(name,uri,Crop(crop[0],crop[1],crop[2],crop[3]).normalized(),PageLayout.decode(f[7],f[8].toInt(),f[9].toInt()),time)
        }.getOrNull()
    }.distinctBy { it.name }.toList()
}
