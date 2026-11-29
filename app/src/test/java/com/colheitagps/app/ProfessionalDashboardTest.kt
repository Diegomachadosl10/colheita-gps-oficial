package com.colheitagps.app

import android.app.Application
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
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class ProfessionalDashboardTest {
    private fun views(v:View):List<View> = listOf(v)+(if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList())
    private fun activity(role:String):MainActivity {
        val a=Robolectric.buildActivity(MainActivity::class.java).get()
        AppTheme.apply(a)
        val store=TeamStore(a.applicationContext,"santo_inacio_C")
        ReflectionHelpers.setField(a,"teamAccess",TeamAccess("dashboard-fixture",mapOf("nome" to "Pessoa de teste","papel" to role,"status" to "aprovado","frenteId" to "santo_inacio","turno" to "C")))
        ReflectionHelpers.setField(a,"teamStore",store)
        ReflectionHelpers.setField(a,"papelAtual",role)
        ReflectionHelpers.setField(a,"acessoConfirmado",true)
        val maintenance=JSONArray()
        MaintenanceRecords.ensureEquipment(maintenance,"22071")
        MaintenanceRecords.ensureEquipment(maintenance,"22282")
        maintenance.put(JSONObject().put("id","open").put("equipamento","22071").put("descricao","Rolamento").put("urgente",true))
        maintenance.put(JSONObject().put("id","done").put("equipamento","22282").put("descricao","Concluída").put("concluida",true))
        val stock=JSONArray().put(JSONObject().put("id","stock").put("os","K/39").put("areaRestante","38").put("produtividade","80"))
            .put(JSONObject().put("id","free").put("os","K/40").put("areaRestante","Área a conferir").put("produtividade","Outro texto livre"))
        store.prefs("registros_v3").edit().putString("pendencias",maintenance.toString()).putString("estoques_salvos",stock.toString()).commit()
        ReflectionHelpers.callInstanceMethod<Unit>(a,"inicio")
        return a
    }
    private fun metrics(a:MainActivity)=views(a.window.decorView).filter {it.tag=="indicadorInicio"}
    private fun labels(v:View)=views(v).filterIsInstance<TextView>().map {it.text.toString()}
    @Test fun theManagerSeesMeasuredValuesWithoutTreatingFreeTextAsZeroAndCanOpenTheStock() {
        val a=activity("supervisor")
        val cards=metrics(a)
        assertEquals(4,cards.size)
        assertTrue(cards.any {labels(it).containsAll(listOf("Equipamentos","2"))})
        assertTrue(cards.any {labels(it).containsAll(listOf("Pendências","1","1 urgente em aberto"))})
        val stock=cards.single {labels(it).contains("Estoque restante")}
        assertTrue(labels(stock).contains("38 ha"))
        assertTrue(cards.any {labels(it).containsAll(listOf("Produtividade","80 t/ha"))})
        stock.performClick()
        assertTrue(labels(a.window.decorView).contains("Estoque de cana"))
    }
    @Test fun anOperatorDoesNotSeeManagementIndicatorsEvenWhenTheDeviceHasCachedStock() {
        val a=activity("operador")
        assertEquals(2,metrics(a).size)
        val text=metrics(a).flatMap(::labels)
        assertFalse(text.contains("Estoque restante"))
        assertFalse(text.contains("Produtividade"))
        assertFalse(text.contains("38 ha"))
        assertTrue(text.contains("Equipamentos"))
    }
}
