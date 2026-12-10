package com.colheitagps.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File

/** Bounded, upright images without camera/app EXIF labels; never decode a full 48 MP photo. */
internal object PhotoFiles {
    fun importImage(context:Context,uri:Uri,destination:File):File {
        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        context.contentResolver.openInputStream(uri)?.use {BitmapFactory.decodeStream(it,null,bounds)}
        require(bounds.outWidth>0&&bounds.outHeight>0) {"A imagem não pôde ser lida."}
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>2400) sample*=2
        val bitmap=context.contentResolver.openInputStream(uri)?.use {BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply {inSampleSize=sample})}
            ?:error("Imagem indisponível")
        var rotated:Bitmap?=null
        val draft=File(destination.parentFile,destination.name+".tmp")
        try {
            val orientation=try {context.contentResolver.openInputStream(uri)?.use {ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)}} catch(_:Exception) {null}
            val matrix=Matrix().apply {when(orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL->setScale(-1f,1f)
                ExifInterface.ORIENTATION_ROTATE_180->setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL->setScale(1f,-1f)
                ExifInterface.ORIENTATION_TRANSPOSE->{setRotate(90f);postScale(-1f,1f)}
                ExifInterface.ORIENTATION_ROTATE_90->setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE->{setRotate(-90f);postScale(-1f,1f)}
                ExifInterface.ORIENTATION_ROTATE_270->setRotate(-90f)
            }}
            val upright=if(matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,matrix,true)
            rotated=upright
            destination.parentFile?.mkdirs()
            draft.outputStream().use {check(upright.compress(Bitmap.CompressFormat.JPEG,90,it))}
            check(draft.renameTo(destination)) {"Não foi possível guardar a foto."}
            return destination
        } finally {if(rotated!==bitmap) rotated?.recycle();bitmap.recycle();draft.delete()}
    }
}
