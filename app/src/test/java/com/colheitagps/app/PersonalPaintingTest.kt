package com.colheitagps.app

import android.app.Application
import android.content.DialogInterface
import android.graphics.Bitmap
import android.graphics.PointF
import android.os.Looper
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersonalPaintingTest {
    private fun view():MapaView {
        val activity=Robolectric.buildActivity(android.app.Activity::class.java).get()
        return MapaView(activity).apply {carregar(Bitmap.createBitmap(300,300,Bitmap.Config.ARGB_8888),"personal-paint-test",null);layout(0,0,300,300);shadowOf(Looper.getMainLooper()).idle()}
    }
    private fun points(v:MapaView)=ReflectionHelpers.getField<MutableList<PointF>>(v,"pontos")
    private fun areas(v:MapaView)=ReflectionHelpers.getField<MutableList<MutableList<PointF>>>(v,"areas")
    private fun triangle(v:MapaView,x:Float) {v.iniciar(7);points(v).addAll(listOf(PointF(x,x),PointF(x+40,x),PointF(x,x+40)));assertTrue(v.fecharArea());assertTrue(v.salvarArea())}
    @Test fun editingTheFirstPolygonNeverDeletesItsNeighbourAndCanBeUndone() {
        val v=view();triangle(v,10f);triangle(v,100f)
        ReflectionHelpers.callInstanceMethod<Unit>(v,"abrirAreaPintada",ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType,20f),ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType,20f))
        ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        points(v)[0]=PointF(12f,12f)
        assertTrue(v.salvar())
        val saved=JSONObject(v.context.getSharedPreferences("pinturas",0).getString("personal-paint-test",null)!!)
        assertEquals(2,saved.getJSONArray("areas").length())
        assertTrue(v.salvarArea());assertEquals(2,areas(v).size);assertEquals(100f,areas(v)[1][0].x,0f)
        v.desfazer();assertEquals(10f,areas(v)[0][0].x,0f);assertEquals(2,areas(v).size)
        v.refazer();assertEquals(12f,areas(v)[0][0].x,0f);assertEquals(100f,areas(v)[1][0].x,0f)
    }
    @Test fun aNewUnfinishedContourCanBeRecoveredWithoutPretendingItWasCommitted() {
        val first=view();first.iniciar(7);points(first).addAll(listOf(PointF(20f,20f),PointF(50f,20f)));assertTrue(first.salvar())
        val next=MapaView(first.context).apply {carregar(Bitmap.createBitmap(300,300,Bitmap.Config.ARGB_8888),"personal-paint-test",null)}
        assertEquals(7,next.modo);assertEquals(2,next.quantidadePontos());assertTrue(areas(next).isEmpty())
        next.cancelarFerramenta()
        val again=MapaView(first.context).apply {carregar(Bitmap.createBitmap(300,300,Bitmap.Config.ARGB_8888),"personal-paint-test",null)}
        assertEquals(0,again.quantidadePontos())
    }
    @Test fun selfCrossingAndCollapsedContoursCannotProduceMisleadingHectares() {
        assertFalse(PaintGeometry.valid(listOf(PointF(0f,0f),PointF(30f,30f),PointF(0f,30f),PointF(30f,0f))))
        assertFalse(PaintGeometry.valid(listOf(PointF(0f,0f),PointF(1f,1f),PointF(2f,2f))))
        assertTrue(PaintGeometry.valid(listOf(PointF(0f,0f),PointF(30f,0f),PointF(30f,30f),PointF(0f,30f))))
    }
}
