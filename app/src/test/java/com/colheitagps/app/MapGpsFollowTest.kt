package com.colheitagps.app

import android.app.Application
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], manifest = Config.NONE, application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapGpsFollowTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun map(): Pair<MapaView, GeoPdf> {
        val file = File(app.cacheDir, "follow-georef.pdf").apply {
            writeText("/MediaBox [0 0 400 400] /BBox [0 0 400 400] /Measure << /LPTS [0 0 1 0 1 1 0 1] /GPTS [-22 -52 -22 -51 -21 -51 -21 -52] >>")
        }
        val geo = GeoPdf.ler(file)!!
        val view = MapaView(app).apply { layout(0, 0, 600, 800) }
        view.carregar(Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888), "gps-follow", geo)
        shadowOf(Looper.getMainLooper()).idle()
        return view to geo
    }
    private fun viewport(view: MapaView) = ReflectionHelpers.getField<MapViewport>(view, "viewport")
    private fun centered(view: MapaView, geo: GeoPdf, lat: Double, lon: Double) {
        val point = geo.gpsParaPixel(lat, lon, 400, 400)!!
        val screen = viewport(view).toScreen(point.x, point.y)
        assertEquals(300f, screen.x, 0.01f)
        assertEquals(400f, screen.y, 0.01f)
    }
    @Test fun followingMovementKeepsTheGpsCenteredWithoutChangingZoomRotationOrSavedPaintings() {
        val (view, geo) = map()
        val viewport = viewport(view)
        val areas = ReflectionHelpers.getField<MutableList<MutableList<PointF>>>(view, "areas")
        areas.add(mutableListOf(PointF(100f, 100f), PointF(160f, 100f), PointF(160f, 160f)))
        ReflectionHelpers.getField<MutableList<Int>>(view, "coresAreas").add(Color.RED)
        assertTrue(view.salvar())
        val saved = app.getSharedPreferences("pinturas", 0).getString("gps-follow", null)
        val hectares = view.hectaresPintados()!!
        assertTrue(hectares > 0.0)
        viewport.gesture(300f, 400f, 320f, 450f, 2f, 53f)
        val zoom = viewport.scale
        view.atualizarGps(-21.8, -51.7)
        view.acompanharGps(true)
        centered(view, geo, -21.8, -51.7)
        view.atualizarGps(-21.6, -51.3)
        centered(view, geo, -21.6, -51.3)
        assertEquals(zoom, viewport.scale, 0f)
        assertEquals(53f, viewport.rotation, 0.001f)
        assertEquals(hectares, view.hectaresPintados()!!, 0.000001)
        assertTrue(view.salvar())
        assertEquals(saved, app.getSharedPreferences("pinturas", 0).getString("gps-follow", null))
    }
    @Test fun followingCanWaitForTheFirstFixAndOnlyMovesForFreshPositionsInsideTheMap() {
        val (view, geo) = map()
        val viewport = viewport(view)
        view.acompanharGps(true)
        val x = viewport.offsetX
        val y = viewport.offsetY
        view.atualizarGps(-21.8, -51.8, false)
        assertEquals(x, viewport.offsetX, 0f)
        assertEquals(y, viewport.offsetY, 0f)
        view.atualizarGps(-21.8, -51.8)
        centered(view, geo, -21.8, -51.8)
        val previous = PointF(viewport.offsetX, viewport.offsetY)
        view.atualizarGps(-21.2, -51.2, false)
        assertEquals(previous.x, viewport.offsetX, 0f)
        assertEquals(previous.y, viewport.offsetY, 0f)
        view.atualizarGps(-25.0, -55.0)
        assertEquals(previous.x, viewport.offsetX, 0f)
        assertEquals(previous.y, viewport.offsetY, 0f)
        view.atualizarGps(-21.2, -51.2)
        centered(view, geo, -21.2, -51.2)
        assertTrue(view.seguindoGps)
    }
    @Test fun touchAndEditingPauseFollowingSoGpsRecoveryCannotMoveThePaintingCrosshair() {
        val (view, _) = map()
        val changes = mutableListOf<Boolean>()
        view.aoAcompanharGps = { changes.add(it) }
        view.atualizarGps(-21.8, -51.8)
        view.acompanharGps(true)
        val viewport = viewport(view)
        val event = MotionEvent.obtain(0, 100, MotionEvent.ACTION_DOWN, 200f, 200f, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
        assertFalse(view.seguindoGps)
        val before = viewport.toMap(300f, 400f)
        view.atualizarGps(-21.2, -51.2)
        assertEquals(before.x, viewport.toMap(300f, 400f).x, 0f)
        assertEquals(before.y, viewport.toMap(300f, 400f).y, 0f)
        view.acompanharGps(true)
        view.iniciar(7)
        view.acompanharGps(true)
        assertFalse(view.seguindoGps)
        assertEquals(listOf(true, false, true, false), changes)
        val editingCenter = viewport.toMap(300f, 400f)
        view.atualizarGps(-21.9, -51.9)
        view.adicionarPontoCentral()
        val point = ReflectionHelpers.getField<MutableList<PointF>>(view, "pontos").single()
        assertEquals(editingCenter.x, point.x, 0f)
        assertEquals(editingCenter.y, point.y, 0f)
    }
    @Test fun theStatusExplainsMapCoverageWithoutMistakingItForSatelliteSignalFailure() {
        val (view, _) = map()
        view.atualizarGps(-25.0, -55.0)
        assertTrue(view.statusLocalizacao("GPS ±5 m").startsWith("GPS fora da área deste mapa"))
        view.atualizarGps(-21.5, -51.5)
        assertEquals("GPS ±5 m", view.statusLocalizacao("GPS ±5 m"))
        view.gpsDesatualizado()
        assertEquals("Sinal GPS fraco", view.statusLocalizacao("Sinal GPS fraco"))
        view.carregar(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888), "no-georef", null)
        view.atualizarGps(-21.5, -51.5)
        assertTrue(view.statusLocalizacao("GPS ±5 m").startsWith("Mapa sem georreferência"))
    }
    @Test fun theExistingGpsButtonAndMenuControlTheSameFollowingStateAndEditingUpdatesTheButton() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        ReflectionHelpers.setField(activity, "teamStore", TeamStore(app, "santo_inacio_C"))
        ReflectionHelpers.setField(activity, "teamAccess", TeamAccess("fixture-supervisor", mapOf(
            "papel" to "supervisor", "status" to "aprovado", "frenteId" to "santo_inacio", "turno" to "C"
        )))
        ReflectionHelpers.setField(activity, "papelAtual", "supervisor")
        ReflectionHelpers.setField(activity, "acessoConfirmado", true)
        val (_, geo) = map()
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "mostrarMapa",
            ReflectionHelpers.ClassParameter.from(Bitmap::class.java, Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)),
            ReflectionHelpers.ClassParameter.from(String::class.java, "follow-ui"),
            ReflectionHelpers.ClassParameter.from(GeoPdf::class.java, geo))
        fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup)
            (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
        val button = views(activity.window.decorView).filterIsInstance<TextView>().single { it.text == "GPS" }
        val map = ReflectionHelpers.getField<MapaView>(activity, "mapa")
        try {
            button.performClick()
            assertTrue(map.seguindoGps)
            assertEquals("Seguindo", button.text.toString())
            button.performClick()
            assertFalse(map.seguindoGps)
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "menu")
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val options = dialog.listView.adapter
            val index = (0 until options.count).single { options.getItem(it) == "Sinal GPS" }
            dialog.listView.performItemClick(options.getView(index, null, dialog.listView), index, options.getItemId(index))
            assertFalse(map.seguindoGps)
            ShadowAlertDialog.getLatestAlertDialog().dismiss()
            button.performClick()
            assertTrue(map.seguindoGps)
            assertEquals("Seguindo", button.text.toString())
            map.iniciar(7)
            assertFalse(map.seguindoGps)
            assertEquals("GPS", button.text.toString())
        } finally {
            ReflectionHelpers.getField<MapLocationTracker?>(activity, "gpsTracker")?.stop()
        }
    }
}
