package io.github.zerodivideerror.imageoverlay

import java.util.Base64

/** A named, non-destructive reference to an existing image and its editing state. */
internal data class SavedSet(val name: String,val uri: String,val crop: Crop,val pages: PageLayout)

/** Versioned records with delimiter-safe UTF-8 fields; malformed records are ignored individually. */
internal object SavedSetCodec {
    const val MAX_NAME_LENGTH=80
    private fun encodeText(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun decodeText(value: String) = String(Base64.getUrlDecoder().decode(value),Charsets.UTF_8)
    fun encode(sets: List<SavedSet>): String = sets.joinToString("\n") {
        listOf("v1",encodeText(it.name),encodeText(it.uri),it.crop.left,it.crop.top,it.crop.right,it.crop.bottom,
            it.pages.encode(),it.pages.index,it.pages.overlapPercent).joinToString("|")
    }
    fun decode(value: String): List<SavedSet> = value.lineSequence().mapNotNull { line ->
        runCatching {
            val f=line.split('|')
            if(f.size!=10 || f[0]!="v1") return@runCatching null
            val name=decodeText(f[1])
            val uri=decodeText(f[2])
            val crop=(3..6).map { f[it].toFloat() }
            if(name.isBlank() || name.length>MAX_NAME_LENGTH || uri.isBlank() || crop.any { !it.isFinite() }) return@runCatching null
            SavedSet(name,uri,Crop(crop[0],crop[1],crop[2],crop[3]).normalized(),PageLayout.decode(f[7],f[8].toInt(),f[9].toInt()))
        }.getOrNull()
    }.distinctBy { it.name }.toList()
}
