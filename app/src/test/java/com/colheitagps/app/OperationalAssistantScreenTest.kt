package com.colheitagps.app

import android.app.AlertDialog
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class OperationalAssistantScreenTest {
    private fun views(v:View):List<View> = listOf(v)+(if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList())
    private fun activity(role:String):MainActivity {
        val a=Robolectric.buildActivity(MainActivity::class.java).get();AppTheme.apply(a)
        ReflectionHelpers.setField(a,"teamAccess",TeamAccess("assistant-fixture",mapOf("papel" to role,"status" to "aprovado","frenteId" to "santo_inacio","turno" to "C")))
        ReflectionHelpers.setField(a,"teamStore",TeamStore(a.applicationContext,"santo_inacio_C"))
        ReflectionHelpers.setField(a,"papelAtual",role);ReflectionHelpers.setField(a,"acessoConfirmado",true)
        return a
    }
    private fun interpret(a:MainActivity,text:String):EditText {
        ReflectionHelpers.callInstanceMethod<Unit>(a,"assistenteOperacional")
        val input=views(a.window.decorView).filterIsInstance<EditText>().single()
        input.setText(text)
        views(a.window.decorView).filterIsInstance<TextView>().single {it.text=="Interpretar"}.performClick()
        return input
    }
    private fun records(a:MainActivity,key:String)=JSONArray(ReflectionHelpers.getField<TeamStore>(a,"teamStore").prefs("registros_v3").getString(key,"[]"))
    @Test fun preparingAndConfirmingOnlyOpenAnEditableFormAndNeverReplaceAnExistingManualDraft() {
        val a=activity("operador")
        val drafts=FieldDrafts(a.applicationContext,"santo_inacio_C","assistant-fixture")
        drafts.write("pendencia_nova_",JSONObject().put("equipamento","22071").put("descricao","Manter o relato manual"))
        interpret(a,"Colhedora 22282 parou para trocar rolamento")
        assertEquals(0,records(a,"pendencias").length())
        val confirmation=ShadowAlertDialog.getLatestAlertDialog()
        assertEquals("Abrir formulário",confirmation.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val form=ShadowAlertDialog.getLatestAlertDialog()
        val fields=views(form.window!!.decorView).filterIsInstance<EditText>()
        assertTrue(fields.any {it.text.toString()=="22282"})
        assertTrue(fields.any {it.text.toString()=="parou para trocar rolamento"})
        assertEquals(0,records(a,"pendencias").length())
        form.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0,records(a,"pendencias").length())
        assertEquals("22071",drafts.read("pendencia_nova_")!!.getString("equipamento"))
        assertEquals("Manter o relato manual",drafts.read("pendencia_nova_")!!.getString("descricao"))
    }
    @Test fun anOperatorCannotPrepareStockOrTruckRecordsByUsingTheAssistant() {
        val a=activity("operador")
        for(text in listOf("Estoque do K/39, área 40 hectares, produtividade 80","Caminhão 10880 chegou agora")) {
            val input=interpret(a,text)
            assertTrue(input.error.toString().contains("supervisor ou administrador"))
            assertEquals(0,records(a,"estoques_salvos").length())
            assertEquals(0,records(a,"caminhoes").length())
        }
    }
}
