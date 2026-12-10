package com.colheitagps.app

import android.content.SharedPreferences
import java.io.File

/** Gallery trash preserves the original paths used by saved records and drafts. */
internal class PhotoLibrary(root:File,private val prefs:SharedPreferences) {
    private val folder=File(root,"fotos").canonicalFile
    private fun deleted()=prefs.getStringSet("lixeira",emptySet()).orEmpty().toSet()
    private fun owned(file:File):File=file.canonicalFile.also {
        require(it.parentFile==folder&&it.isFile&&it.extension.lowercase() in setOf("jpg","jpeg","png")) {"Foto indisponível nesta galeria."}
    }
    fun photos(trash:Boolean=false):List<File> {
        val removed=deleted()
        return folder.listFiles().orEmpty().mapNotNull {try {owned(it)} catch(_:Exception) {null}}
            .filter {(it.name in removed)==trash}.sortedByDescending {it.lastModified()}
    }
    fun trashed(file:File)=owned(file).name in deleted()
    fun setTrashed(file:File,value:Boolean) {
        val name=owned(file).name
        val names=deleted().toMutableSet().apply {if(value) add(name) else remove(name)}
        check(prefs.edit().putStringSet("lixeira",names).commit()) {"Não foi possível atualizar a galeria."}
    }
}
