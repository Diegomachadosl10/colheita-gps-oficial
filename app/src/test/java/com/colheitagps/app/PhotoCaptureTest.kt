package com.colheitagps.app

import android.app.Application
import android.content.Intent
import android.content.pm.ProviderInfo
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class PhotoCaptureTest {
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun provider() {
        val info=ProviderInfo().apply {authority="${app.packageName}.files";packageName=app.packageName;name=FileProvider::class.java.name;exported=false;grantUriPermissions=true
            metaData=Bundle().apply {putInt("android.support.FILE_PROVIDER_PATHS",R.xml.shared_paths)}}
        shadowOf(app.packageManager).addOrUpdateProvider(info)
        ReflectionHelpers.getStaticField<MutableMap<String,Any>>(FileProvider::class.java,"sCache").clear()
        FileProvider().also {it.attachInfo(app,info);ShadowContentResolver.registerProviderInternal(info.authority,it)}
    }
    @Test fun cameraGetsAFullSizePrivateOutputAndTheDestinationSurvivesActivityRecreation() {
        val root=File(app.filesDir,"professional/equipes/santo_inacio_C")
        val intent=PhotoCapture.create(app,root,"owner","santo_inacio_C",307,"pendencia_nova","record")
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE,intent.action)
        @Suppress("DEPRECATION") val uri=intent.getParcelableExtra<android.net.Uri>(MediaStore.EXTRA_OUTPUT)
        assertNotNull(uri);assertEquals("content",uri!!.scheme)
        assertTrue(intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION!=0)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
        assertNotEquals(8801,PhotoCapture.REQUEST)
        val before=PhotoCapture.pending(app)!!
        before.file.writeText("camera-result-fixture")
        PhotoCapture.complete(app,true)
        val recovered=PhotoCapture.pending(app)!!
        assertTrue(recovered.completed);assertEquals(before.file,recovered.file)
        assertEquals("pendencia_nova",recovered.draft);assertEquals("owner",recovered.uid)
    }
    @Test fun cancellingAStartedCaptureRemovesOnlyItsEmptyDestination() {
        val root=File(app.filesDir,"professional/equipes/santo_inacio_C")
        val original=File(root,"mapas/original.pdf").apply {parentFile!!.mkdirs();writeText("preserved")}
        PhotoCapture.create(app,root,"owner","santo_inacio_C",310,"","")
        val temporary=PhotoCapture.pending(app)!!.file
        PhotoCapture.complete(app,false)
        assertFalse(temporary.exists());assertNull(PhotoCapture.pending(app));assertEquals("preserved",original.readText())
    }
    @Test fun aCorruptPendingRequestCannotExposeAFileOutsidePrivateAppStorage() {
        val bad=JSONObject().put("file","/tmp/other-file.jpg").put("uid","owner").put("team","santo_inacio_C").put("target",310)
        app.getSharedPreferences(BetaWorkspace.prefs("camera_pendente"),0).edit().putString("capture",bad.toString()).commit()
        assertNull(PhotoCapture.pending(app))
    }
}
