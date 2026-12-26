package com.colheitagps.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Persist the destination before opening the camera so Android process recreation loses no photo. */
internal object PhotoCapture {
    const val REQUEST=8891
    data class Pending(val file:File,val uid:String,val team:String,val target:Int,val draft:String,val record:String,val completed:Boolean)
    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(BetaWorkspace.prefs("camera_pendente"),0)
    fun pending(context:Context):Pending? {return try {
        val j=JSONObject(prefs(context).getString("capture",null)?:return null)
        val file=File(j.getString("file")).canonicalFile
        val base=context.applicationContext.filesDir.canonicalPath+File.separator
        if(!file.path.startsWith(base)) null else Pending(file,j.getString("uid"),j.getString("team"),j.getInt("target"),j.optString("draft"),j.optString("record"),j.optBoolean("completed"))
    } catch(_:Exception) {null}}
    fun create(context:Context,root:File,uid:String,team:String,target:Int,draft:String,record:String):Intent {
        require(uid.isNotBlank()&&team.isNotBlank()&&target in setOf(301,306,307,309,310))
        val file=File(root,"fotos_camera/${UUID.randomUUID()}.jpg").apply {parentFile!!.mkdirs();check(createNewFile())}
        val uri=FileProvider.getUriForFile(context,"${context.packageName}.files",file)
        val json=JSONObject().put("file",file.path).put("uid",uid).put("team",team).put("target",target).put("draft",draft).put("record",record)
        check(prefs(context).edit().putString("capture",json.toString()).commit())
        return Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            clipData=ClipData.newUri(context.contentResolver,"Foto",uri)
        }
    }
    fun complete(context:Context,success:Boolean) {
        val j=try {JSONObject(prefs(context).getString("capture",null)?:return)} catch(_:Exception) {return}
        if(success) check(prefs(context).edit().putString("capture",j.put("completed",true).toString()).commit())
        else {pending(context)?.file?.delete();clear(context)}
    }
    fun clear(context:Context) {prefs(context).edit().remove("capture").commit()}
}
