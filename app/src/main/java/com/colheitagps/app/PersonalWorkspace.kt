package com.colheitagps.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Reuse the existing Beta storage paths. No records, files or cloud permissions are migrated. */
internal object PersonalWorkspace {
    private const val DEFAULT = "santo_inacio_C"
    private fun preferences(context:Context,uid:String) = context.applicationContext.getSharedPreferences(
        BetaWorkspace.prefs("uso_pessoal_"+MessageDigest.getInstance("SHA-256").digest(uid.toByteArray()).joinToString("") {"%02x".format(it)}),0)

    fun remember(context:Context,access:TeamAccess,team:String):Boolean {
        require(access.mayUse(team))
        return preferences(context,access.uid).edit().putString("equipe",team).commit()
    }

    private fun containsRecords(value:Any?):Boolean = when(value) {
        is String -> if(value.isBlank()) false else try {JSONArray(value).length()>0} catch(_:Exception) {
            try {JSONObject(value).length()>0} catch(_:Exception) {true}
        }
        is Boolean -> value
        is Number -> value.toDouble()!=0.0
        else -> false
    }

    private fun localData(context:Context,team:String):Long? {
        val app=context.applicationContext
        var found=false;var modified=0L
        for(name in TeamPolicy.preferences) {
            val key=BetaWorkspace.prefs("equipe_${team}_$name")
            if(app.getSharedPreferences(key,0).all.any {(key,value)->!key.startsWith("_")&&containsRecords(value)}) {
                found=true;modified=maxOf(modified,File(app.applicationInfo.dataDir,"shared_prefs/$key.xml").lastModified())
            }
        }
        val directory=File(app.filesDir,"${BetaWorkspace.LOCAL}/equipes/$team")
        if(directory.isDirectory) directory.walkTopDown().maxDepth(6).filter {it.isFile&&it.length()>0&&it.extension.lowercase() in setOf("pdf","jpg","jpeg","png","webp")}.forEach {
            found=true;modified=maxOf(modified,it.lastModified())
        }
        return if(found) modified else null
    }

    fun resolve(context:Context,access:TeamAccess):String {
        val saved=preferences(context,access.uid).getString("equipe",null)
        if(saved!=null&&access.mayUse(saved)) return saved
        access.team?.takeIf(access::mayUse)?.let {return it}
        val allowed=TeamPolicy.fronts.keys.flatMap {front->TeamPolicy.shifts.map {"${front}_$it"}}.filter(access::mayUse)
        val existing=allowed.mapNotNull {team->localData(context,team)?.let {team to it}}
            .maxWithOrNull(compareBy<Pair<String,Long>> {it.second}.thenBy {it.first==DEFAULT}.thenBy {it.first})?.first
        return existing?:DEFAULT.takeIf {it in allowed}?:allowed.firstOrNull()
            ?:throw IllegalStateException("A conta não possui uma área de registros autorizada.")
    }
}
