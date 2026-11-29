package com.colheitagps.app

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class OperationalAssistantTest {
    private val now=LocalDateTime.of(2026,11,29,1,23)
    private fun suggestion(text:String)=OperationalAssistant.interpret(text,now).also {assertNull(it.problem)}.suggestion!!
    @Test fun naturalMaintenanceSpeechPreparesADraftWithTheCorrectNumberAndNoInventedOrder() {
        val s=suggestion("DM AGRO, Colhedora 22282 parou para trocar rolamento")
        assertEquals(OperationalAssistant.Module.PENDING,s.module)
        assertEquals("22282",s.fields.getString("equipamento"))
        assertEquals("parou para trocar rolamento",s.fields.getString("descricao"))
        assertTrue(s.fields.getBoolean("urgente"))
        assertFalse(s.fields.has("osPendencia"));assertFalse(s.fields.has("id"));assertFalse(s.query)
    }
    @Test fun fuelAndKnifeRotationRemainOperationalOccurrencesInsteadOfMaintenanceIssues() {
        for(text in listOf("Colhedora 22282 parou para abastecer","Colhedora 22282 parou para giro de facas"))
            assertEquals(text,OperationalAssistant.Module.OCCURRENCE,suggestion(text).module)
    }
    @Test fun stockKeepsDecimalCommaAndDoesNotPretendToHaveSelectedAPaintedMap() {
        val s=suggestion("Estoque do K/39, área 40,5 hectares, produtividade 80, talhões 1 ao 10 e coloque o mapa pintado")
        assertEquals(OperationalAssistant.Module.STOCK,s.module)
        assertEquals("K/39",s.fields.getString("os"));assertEquals("40,5",s.fields.getString("areaRestante"))
        assertEquals("80",s.fields.getString("produtividade"));assertEquals("1 ao 10",s.fields.getString("talhoes"))
        assertFalse(s.fields.has("fotoEstoque"));assertTrue(s.summary.contains("escolha o arquivo"))
    }
    @Test fun truckArrivalAndDepartureUseTheExplicitHourOrTheInjectedCurrentTime() {
        val first=suggestion("Caminhão 10880 chegou agora")
        assertEquals("10880",first.fields.getString("numero"));assertEquals("01:23",first.fields.getString("chegada"))
        assertEquals("29/11/2026",first.fields.getString("dataEntrada"));assertFalse(first.fields.has("saida"))
        val second=suggestion("10880 saindo agora")
        assertEquals("01:23",second.fields.getString("saida"));assertFalse(second.fields.has("chegada"))
        assertEquals("15:20",suggestion("Caminhão 10880 entrou às 15:20").fields.getString("chegada"))
    }
    @Test fun ambiguousTruckMovementsAndDatesMustBeCorrectedInsteadOfGuessed() {
        for(text in listOf("Caminhão 10880 chegou e saiu agora","Caminhão 10880 chegou","Caminhão 10880 não chegou agora",
            "Caminhão 10880 saiu ontem às 23:20","Choveu 25 mm em 24/11/2026")) {
            val result=OperationalAssistant.interpret(text,now)
            assertNull(text,result.suggestion);assertFalse(text,result.problem.isNullOrBlank())
        }
    }
    @Test fun twoEquipmentNumbersCannotBeSilentlyAssignedToOneIssue() {
        assertNull(OperationalAssistant.interpret("Colhedora 22282 e trator 22071 pararam para trocar rolamento",now).suggestion)
    }
    @Test fun readOnlyQueriesAndRoleChecksDoNotGrantAnOperatorManagementAccess() {
        val access=TeamAccess("operator",mapOf("papel" to "operador","status" to "aprovado","frenteId" to "santo_inacio","turno" to "C"))
        val pending=suggestion("Mostrar pendências abertas")
        assertTrue(pending.query);assertTrue(pending.allowed(access));assertEquals(0,pending.fields.length())
        assertFalse(suggestion("Consultar estoque").allowed(access))
        assertFalse(suggestion("Caminhão 10880 chegou agora").allowed(access))
    }
    @Test fun rainPartsAndShiftReportsPreserveTheUserNarrativeWithoutFabricatingQuantity() {
        assertEquals("12,5",suggestion("Choveu 12,5 mm").fields.getString("chuvaMm"))
        val parts=suggestion("Pedir rolamento para colhedora 22282")
        assertEquals(OperationalAssistant.Module.PART,parts.module);assertEquals("",parts.fields.getString("quantidadePeca"))
        val report=suggestion("Relatório do turno: trabalhamos no K/39 e houve chuva")
        assertEquals(OperationalAssistant.Module.REPORT,report.module);assertTrue(report.fields.getString("descricao").contains("K/39"))
    }
    @Test fun paintingByVoiceIsNeverReintroducedAndUnrecognizedTextCreatesNothing() {
        for(text in listOf("Pinte metade da curva de 2,99 do talhão 11 do K39","","Uma frase sem ferramenta")) {
            val result=OperationalAssistant.interpret(text,now)
            assertNull(result.suggestion);assertFalse(result.problem.isNullOrBlank())
        }
    }
}
