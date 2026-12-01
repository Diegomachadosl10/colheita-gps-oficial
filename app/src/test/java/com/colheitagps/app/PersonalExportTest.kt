package com.colheitagps.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class PersonalExportTest {
    private fun neutral(text:String) {
        for(word in listOf("DM AGRO","Colheita GPS","Santo Inácio","Turno C")) assertFalse(word,text.contains(word,true))
    }
    @Test fun stockAndMaintenanceMessagesRetainBusinessDetailsWithoutAppOrGroupHeaders() {
        val stock=JSONObject().put("os","K/39").put("talhoes","1 ao 10").put("areaRestante","38").put("produtividade","80")
        val message=StockBatch.singleText(stock,"Santo Inácio • Turno C","30/11/2026")
        neutral(message);assertTrue(message.contains("K/39"));assertTrue(message.contains("38 ha"))
        val row=JSONObject().put("id","p").put("equipamento","22071").put("descricao","Vazamento no motor").put("osPendencia","192071144")
        val before=row.toString()
        val pending=MaintenanceShareData.message(listOf(row),"Santo Inácio • Turno C","30/11/2026")
        neutral(pending);assertTrue(pending.contains("22071"));assertTrue(pending.contains("192071144"));assertEquals(before,row.toString())
    }
    @Test fun chooserSanitizesTextAndSubjectWithoutLosingThePhotoOrItsReadGrant() {
        val photo=Uri.parse("content://test.files/foto.jpg")
        val send=Intent(Intent.ACTION_SEND).apply {type="image/jpeg";putExtra(Intent.EXTRA_STREAM,photo)
            putExtra(Intent.EXTRA_TEXT,"DM AGRO — ESTOQUE DE CANA\nSanto Inácio • Turno C\nLote: K/39")
            putExtra(Intent.EXTRA_SUBJECT,"Colheita GPS • Estoque");addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)}
        PersonalExport.intent(Intent.createChooser(send,"Enviar"))
        neutral(send.getStringExtra(Intent.EXTRA_TEXT)!!);neutral(send.getStringExtra(Intent.EXTRA_SUBJECT)!!)
        @Suppress("DEPRECATION") assertEquals(photo,send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
    }
    @Test fun renderedReportsUseNeutralCopiesAndDoNotRewriteStoredContent() {
        val source=FieldReport("DM AGRO • Relatório de turno","Santo Inácio • Turno C","Frente: Santo Inácio",
            listOf(ReportSection("Informações",listOf("Registro","Descrição"),listOf(listOf("22071","Trocar rolamento\nO.S.: 123")))))
        val clean=PersonalExport.report(source)
        neutral(clean.title+clean.team+clean.period);assertEquals("",clean.team)
        assertEquals(source.sections[0].rows,clean.sections[0].rows)
        assertTrue(source.team.contains("Santo Inácio"));assertTrue(source.title.contains("DM AGRO"))
    }
    @Test fun legacyGroupColumnsAreRemovedWithoutMovingTheRemainingBusinessCells() {
        val source=FieldReport("Estoque","Equipe",sections=listOf(ReportSection("Lotes",listOf("Lote","Frente","Turno","Área"),
            listOf(listOf("K/39","Santo Inácio","C","38 ha")))))
        val clean=PersonalExport.report(source)
        assertEquals(listOf("Lote","Área"),clean.sections.single().columns)
        assertEquals(listOf("K/39","38 ha"),clean.sections.single().rows.single())
        assertEquals(4,source.sections.single().rows.single().size)
    }
}
