package com.colheitagps.app

import android.app.AlertDialog
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class,qualifiers="w393dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersonalControlsTest {
    private fun activity(role:String="supervisor"):Pair<MainActivity,TeamStore> {
        val a=Robolectric.buildActivity(MainActivity::class.java).get();AppTheme.apply(a)
        val store=TeamStore(a.applicationContext,"santo_inacio_C")
        ReflectionHelpers.setField(a,"teamAccess",TeamAccess("controls-fixture",mapOf("nome" to "Pessoa fictícia","papel" to role,"status" to "aprovado","frenteId" to "santo_inacio","turno" to "C")))
        ReflectionHelpers.setField(a,"teamStore",store);ReflectionHelpers.setField(a,"papelAtual",role);ReflectionHelpers.setField(a,"acessoConfirmado",true)
        return a to store
    }
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList()
    private fun click(dialog:AlertDialog,button:Int) {dialog.getButton(button).performClick();shadowOf(Looper.getMainLooper()).idle()}
    private fun latest()=ShadowAlertDialog.getLatestAlertDialog()
    private fun openPhoto(a:MainActivity,f:File)=ReflectionHelpers.callInstanceMethod<Unit>(a,"verFotoPessoal",ReflectionHelpers.ClassParameter.from(File::class.java,f))
    @Test fun photoDeletionCanBeCancelledRestoredAndNeverBreaksAnExistingAttachment() {
        val (a,store)=activity();val f=File(store.files,"fotos/camera.jpg").apply {parentFile!!.mkdirs()}
        Bitmap.createBitmap(120,160,Bitmap.Config.ARGB_8888).also {b->f.outputStream().use {b.compress(Bitmap.CompressFormat.JPEG,90,it)};b.recycle()}
        val row=JSONObject().put("id","photo-issue").put("equipamento","21569").put("foto",f.path)
        val original=JSONArray().put(row).toString();store.prefs("registros_v3").edit().putString("pendencias",original).commit()
        val library=PhotoLibrary(store.files,store.prefs("galeria_fotos"))
        openPhoto(a,f);click(latest(),AlertDialog.BUTTON_NEUTRAL);click(latest(),AlertDialog.BUTTON_NEGATIVE)
        assertEquals(listOf(f),library.photos());assertTrue(f.isFile)
        openPhoto(a,f);click(latest(),AlertDialog.BUTTON_NEUTRAL);click(latest(),AlertDialog.BUTTON_POSITIVE)
        assertTrue(library.photos().isEmpty());assertEquals(listOf(f),library.photos(true));assertTrue(f.isFile)
        assertEquals(original,store.prefs("registros_v3").getString("pendencias",null))
        val reloaded=PhotoLibrary(store.files,store.prefs("galeria_fotos"));assertTrue(reloaded.trashed(f))
        openPhoto(a,f);assertEquals("Restaurar",latest().getButton(AlertDialog.BUTTON_NEUTRAL).text.toString());click(latest(),AlertDialog.BUTTON_NEUTRAL)
        assertEquals(listOf(f),library.photos());assertTrue(library.photos(true).isEmpty())
        val outside=File(store.files,"mapa.jpg").apply {writeText("not a gallery file")}
        try {library.setTrashed(outside,true);fail("Paths outside the camera gallery must be rejected")} catch(_:IllegalArgumentException) {}
        assertTrue(outside.exists())
    }
    @Test fun equipmentIssueDeletionRequiresConfirmationAndPreservesTheEquipmentAndOtherRows() {
        val (a,store)=activity();val all=JSONArray();MaintenanceRecords.ensureEquipment(all,"21569");MaintenanceRecords.ensureEquipment(all,"22071")
        all.put(JSONObject().put("id","p1").put("equipamento","21569").put("descricao","Rolamento"))
        all.put(JSONObject().put("id","p2").put("equipamento","21569").put("descricao","Mangueira").put("concluida",true))
        all.put(JSONObject().put("id","other").put("equipamento","22071").put("descricao","Outra pendência"))
        store.prefs("registros_v3").edit().putString("pendencias",all.toString()).commit()
        fun select() {
            ReflectionHelpers.callInstanceMethod<Unit>(a,"excluirPendenciasEquipamento",ReflectionHelpers.ClassParameter.from(String::class.java,"21569"))
            shadowOf(Looper.getMainLooper()).idle()
            click(latest(),AlertDialog.BUTTON_NEUTRAL)
            assertEquals("Desmarcar todas",latest().getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
            click(latest(),AlertDialog.BUTTON_POSITIVE)
            assertEquals("Excluir pendências",latest().getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        }
        select();assertFalse(FieldReports.rows(JSONArray(store.prefs("registros_v3").getString("pendencias","[]"))).any(RecordArchive::archived))
        click(latest(),AlertDialog.BUTTON_NEGATIVE)
        select();click(latest(),AlertDialog.BUTTON_POSITIVE)
        val saved=FieldReports.rows(JSONArray(store.prefs("registros_v3").getString("pendencias","[]")))
        assertTrue(saved.filter {it.optString("id") in setOf("p1","p2")}.all(RecordArchive::archived))
        assertFalse(saved.single {it.optString("id")=="other"}.let(RecordArchive::archived))
        assertTrue(saved.filter(MaintenanceRecords::isEquipment).none(RecordArchive::archived))
        assertTrue(MaintenanceRecords.summaries(JSONArray(saved)).any {it.number=="21569"&&it.open==0})
        val (operator,operatorStore)=activity("operador")
        val before=operatorStore.prefs("registros_v3").getString("pendencias",null)
        val previous=latest()
        ReflectionHelpers.callInstanceMethod<Unit>(operator,"excluirPendenciasEquipamento",ReflectionHelpers.ClassParameter.from(String::class.java,"21569"))
        assertSame(previous,latest());assertEquals(before,operatorStore.prefs("registros_v3").getString("pendencias",null))
    }
    @Test fun onlySelectedIssuesCanBeArchivedEvenWithForeignOrCatalogIdsInTheSelection() {
        val all=JSONArray();MaintenanceRecords.ensureEquipment(all,"21569")
        all.put(JSONObject().put("id","chosen").put("equipamento","21569").put("foto","/photo.jpg"))
        all.put(JSONObject().put("id","keep").put("equipamento","21569"))
        all.put(JSONObject().put("id","foreign").put("equipamento","22071"))
        all.put(JSONObject().put("id","part").put("equipamento","21569").put("categoriaRegistro","peca"))
        val original=all.toString()
        val saved=FieldReports.rows(MaintenanceRecords.archiveIssues(all,"21569",setOf("chosen","foreign","part",MaintenanceRecords.equipmentId("21569")),"sup","Pessoa","01/12/2026"))
        assertEquals(listOf("chosen"),saved.filter(RecordArchive::archived).map {it.optString("id")})
        assertEquals("/photo.jpg",saved.single {it.optString("id")=="chosen"}.getString("foto"));assertEquals(original,all.toString())
    }
    @Test fun theMapHasOneContextualBarAndCancellingAContourReturnsToTheSameBar() {
        val (a,_)=activity()
        val bitmap=Bitmap.createBitmap(400,600,Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE);val canvas=Canvas(this);val pen=Paint().apply {color=Color.GRAY;style=Paint.Style.STROKE;strokeWidth=2f}
            for(y in 80..500 step 60) canvas.drawRect(30f,y.toFloat(),370f,y+45f,pen)
            pen.style=Paint.Style.FILL;pen.textSize=18f;canvas.drawText("MAPA FICTÍCIO PARA TESTE",35f,48f,pen)
        }
        ReflectionHelpers.callInstanceMethod<Unit>(a,"mostrarMapa",ReflectionHelpers.ClassParameter.from(Bitmap::class.java,bitmap),
            ReflectionHelpers.ClassParameter.from(String::class.java,"single-bar"),ReflectionHelpers.ClassParameter.from(GeoPdf::class.java,null))
        val root=a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(786,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1640,View.MeasureSpec.EXACTLY));root.layout(0,0,786,1640)
        shadowOf(Looper.getMainLooper()).idle()
        val map=ReflectionHelpers.getField<MapaView>(a,"mapa")
        // This fixture bypasses Activity.onCreate/window attachment and its posted initial fit.
        assertTrue(map.width>0&&map.height>0)
        ReflectionHelpers.getField<MapViewport>(map,"viewport").fit(bitmap.width,bitmap.height,map.width,map.height)
        val bar=views(root).single {it.tag=="barraMapa"} as ViewGroup
        assertEquals(4,bar.childCount)
        assertEquals(1,views(root).count {it.contentDescription=="Mais ferramentas do mapa"})
        (bar.getChildAt(0) as TextView).performClick();shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("+ Ponto","Voltar","Concluir","⋯"),(0 until bar.childCount).map {(bar.getChildAt(it) as TextView).text.toString()})
        bar.getChildAt(0).performClick()
        assertEquals(1,map.quantidadePontos())
        root.measure(View.MeasureSpec.makeMeasureSpec(786,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1640,View.MeasureSpec.EXACTLY));root.layout(0,0,786,1640)
        val preview=Bitmap.createBitmap(786,1640,Bitmap.Config.ARGB_8888);root.draw(Canvas(preview))
        var parent:View=bar;var left=0;var top=0
        while(parent!==root) {left+=parent.left;top+=parent.top;parent=parent.parent as View}
        assertTrue(top>=0&&top+bar.height<=root.height)
        assertEquals("The single toolbar must remain visible over the map",Color.WHITE,preview.getPixel(left+bar.width/2,top+bar.height-12))
        System.getenv("DM_AGRO_THEME_PREVIEW_DIR")?.let {folder->
            File(folder).mkdirs();File(folder,"mapa-barra-unica.png").outputStream().use {preview.compress(Bitmap.CompressFormat.PNG,100,it)}
        };preview.recycle()
        bar.getChildAt(1).performClick();assertEquals(0,map.quantidadePontos())
        bar.getChildAt(3).performClick();val redoMenu=latest();val redoItems=redoMenu.listView.adapter
        val redoIndex=(0 until redoItems.count).single {redoItems.getItem(it)=="Refazer ponto"}
        redoMenu.listView.performItemClick(redoItems.getView(redoIndex,null,redoMenu.listView),redoIndex,redoItems.getItemId(redoIndex));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,map.quantidadePontos())
        bar.getChildAt(3).performClick();val menu=latest();val items=menu.listView.adapter
        val index=(0 until items.count).single {items.getItem(it)=="Cancelar contorno"}
        menu.listView.performItemClick(items.getView(index,null,menu.listView),index,items.getItemId(index));shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,map.quantidadePontos());click(latest(),AlertDialog.BUTTON_POSITIVE)
        assertEquals(0,map.quantidadePontos());assertEquals("Pintar",(bar.getChildAt(0) as TextView).text.toString())
        assertEquals(1,views(root).count {it.tag=="barraMapa"})
        ReflectionHelpers.getField<MapLocationTracker?>(a,"gpsTracker")?.stop()
    }
}
