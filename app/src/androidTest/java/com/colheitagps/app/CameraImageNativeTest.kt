package com.colheitagps.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CameraImageNativeTest {
    @Test fun fullResolutionCameraPhotosAreRotatedBoundedAndHaveNoSoftwareStamp() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.filesDir,"professional/equipes/santo_inacio_C/camera-native-${UUID.randomUUID()}").apply {mkdirs()}
        try {
            val input=File(root,"camera.jpg")
            Bitmap.createBitmap(3200,1600,Bitmap.Config.ARGB_8888).also {bitmap->bitmap.eraseColor(Color.BLUE);input.outputStream().use {bitmap.compress(Bitmap.CompressFormat.JPEG,90,it)};bitmap.recycle()}
            ExifInterface(input.path).apply {setAttribute(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_ROTATE_90.toString());setAttribute(ExifInterface.TAG_SOFTWARE,"DM AGRO");saveAttributes()}
            val uri=FileProvider.getUriForFile(context,"${context.packageName}.files",input)
            val output=PhotoFiles.importImage(context,uri,File(root,"result.jpg"))
            val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeFile(output.path,bounds)
            assertTrue(bounds.outWidth<bounds.outHeight);assertTrue(maxOf(bounds.outWidth,bounds.outHeight)<=2400)
            assertNull(ExifInterface(output.path).getAttribute(ExifInterface.TAG_SOFTWARE))
            assertTrue(input.isFile);assertTrue(output.length()>0)
        } finally {root.deleteRecursively()}
    }
}
