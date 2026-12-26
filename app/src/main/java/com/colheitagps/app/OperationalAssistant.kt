package com.colheitagps.app

import org.json.JSONObject
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Optional, offline draft preparation. It never writes operational records or paints a map. */
internal object OperationalAssistant {
    enum class Module(val title:String,val management:Boolean=false) {
        PENDING("Pendência"), OCCURRENCE("Ocorrência"), RAIN("Chuva"), PART("Peça a pedir"),
        STOCK("Estoque",true), TRUCK("Caminhão",true), REPORT("Relatório de turno",true),
        MAP("Mapas"), INDICATORS("Indicadores",true)
    }
    data class Suggestion(val module:Module,val fields:JSONObject,val summary:String,val query:Boolean=false) {
        fun allowed(access:TeamAccess)=!module.management||access.manages
    }
    data class Result(val suggestion:Suggestion?=null,val problem:String?=null)
    private fun normal(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT)
    private val equipment=Regex("\\b(?:colhedora|trator|equipamento|caminhao|transbordo|maquina)\\s*(?:numero\\s*)?([0-9]{2,12})\\b")
    private val number="([0-9]{1,9}(?:[.,][0-9]{1,6})?)"
    fun interpret(input:String,now:LocalDateTime):Result {
        val original=input.trim().replace(Regex("^dm\\s*agro[,:\\s]+",RegexOption.IGNORE_CASE),"").trim()
        if(original.isBlank()||original.length>2000) return Result(problem="Escreva um relato de até 2.000 caracteres.")
        val text=normal(original)
        if(Regex("\\b(ontem|anteontem|amanha)\\b|\\b[0-9]{1,2}/[0-9]{1,2}(?:/[0-9]{2,4})?\\b").containsMatchIn(text))
            return Result(problem="Para informar ou consultar outra data, abra o formulário ou o calendário da ferramenta e selecione a data. Não vou assumir a data desse relato.")
        if(Regex("\\b(pinte|pintar|pinta)\\b").containsMatchIn(text))
            return Result(problem="Faça a pintura manualmente em Mapas. O assistente não altera o desenho ou escolhe curvas automaticamente.")
        val query=Regex("^(qual|quais|quanto|quantos|mostrar|mostre|consultar|consulte|listar|liste|ver)\\b").containsMatchIn(text)
        if(query) {
            val module=when {
                text.contains("pendenc")->Module.PENDING
                text.contains("estoque")->Module.STOCK
                text.contains("indicador")||text.contains("produtividade")->Module.INDICATORS
                text.contains("mapa")->Module.MAP
                text.contains("caminhao")||text.contains("caminhoes")->Module.TRUCK
                text.contains("chuva")->Module.RAIN
                text.contains("ocorrenc")->Module.OCCURRENCE
                text.contains("peca")->Module.PART
                text.contains("relatorio")->Module.REPORT
                else->null
            }
            return module?.let {Result(Suggestion(it,JSONObject(),"Consultar ${it.title.lowercase(Locale.ROOT)} da equipe atual",true))}
                ?:Result(problem="Informe a ferramenta que deseja consultar, por exemplo: mostrar pendências abertas.")
        }
        val equipmentNumbers=equipment.findAll(text).map {it.groupValues[1]}.distinct().toList()
        if(equipmentNumbers.size>1) return Result(problem="Há mais de um equipamento no relato. Prepare um registro por vez para conferir o número correto.")
        val identified=equipmentNumbers.singleOrNull().orEmpty()
        val fields=JSONObject()
        fun result(module:Module,vararg lines:String)=Result(Suggestion(module,fields,lines.filter {it.isNotBlank()}.joinToString("\n")))
        if(text.contains("estoque")) {
            val lot=Regex("\\b([a-z]{1,3})\\s*[/\\-]\\s*([0-9]{1,5})\\b").find(text)
                ?.let {"${it.groupValues[1].uppercase(Locale.ROOT)}/${it.groupValues[2]}"}.orEmpty()
            val area=Regex("\\b(?:area\\s*(?:de\\s*)?)?$number\\s*(?:ha|hectares?)\\b").find(text)?.groupValues?.get(1)
                ?:Regex("\\barea\\s*(?:de\\s*)?$number\\b").find(text)?.groupValues?.get(1).orEmpty()
            val yield=Regex("\\bprodutividade\\s*(?:de\\s*)?$number\\b").find(text)?.groupValues?.get(1).orEmpty()
            val plots=Regex("\\btalh(?:ao|oes)\\s+([0-9]+(?:\\s*(?:a|ao|ate|-)\\s*[0-9]+)?)\\b").find(text)?.groupValues?.get(1).orEmpty()
            fields.put("os",lot).put("talhoes",plots).put("areaRestante",area).put("produtividade",yield)
            return result(Module.STOCK,"Lote: ${lot.ifBlank {"informar"}}","Talhões: ${plots.ifBlank {"informar"}}",
                "Área: ${area.ifBlank {"informar"}} ha","Produtividade: ${yield.ifBlank {"informar"}} t/ha",
                if(text.contains("mapa")) "Mapa/foto: escolha o arquivo no formulário" else "")
        }
        val arrival=Regex("\\b(chegou|chegando|entrou|entrada)\\b").containsMatchIn(text)
        val departure=Regex("\\b(saiu|saindo|saida)\\b").containsMatchIn(text)
        val truck=text.contains("caminhao")||Regex("^[0-9]{3,12}\\s+(chegou|chegando|saiu|saindo|entrou)\\b").containsMatchIn(text)
        if(truck) {
            if(arrival==departure) return Result(problem="Informe somente a chegada ou somente a saída do caminhão, em um registro por vez.")
            if(Regex("\\bnao\\s+(chegou|saiu|entrou|esta\\s+saindo)\\b").containsMatchIn(text))
                return Result(problem="O relato diz que o movimento não aconteceu. Confira a informação antes de registrar.")
            val number=identified.ifBlank {Regex("^[0-9]{3,12}\\b").find(text)?.value.orEmpty()}
            val hours=Regex("\\b([01]?[0-9]|2[0-3]):([0-5][0-9])\\b").find(text)
                ?.let {it.groupValues[1].padStart(2,'0')+":"+it.groupValues[2]}
            if(!text.contains("agora")&&hours==null) return Result(problem="Informe o horário ou diga ‘agora’ para registrar o horário atual.")
            val time=hours?:now.format(DateTimeFormatter.ofPattern("HH:mm"))
            val date=now.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            fields.put("numero",number).put(if(arrival) "chegada" else "saida",time)
                .put(if(arrival) "dataEntrada" else "dataSaida",date)
            return result(Module.TRUCK,"Caminhão: ${number.ifBlank {"informar"}}",if(arrival) "Entrada: $date às $time" else "Saída: $date às $time",
                if(departure) "A entrada existente será conferida no formulário" else "")
        }
        if(text.contains("relatorio")||text.contains("relato do turno")) {
            fields.put("descricao",original)
            return result(Module.REPORT,"Relato livre:",original)
        }
        if(text.contains("choveu")||text.contains("chuva")&&Regex("\\b(mm|milimetros?)\\b").containsMatchIn(text)) {
            val amount=Regex("$number\\s*(?:mm|milimetros?)\\b").find(text)?.groupValues?.get(1).orEmpty()
            fields.put("chuvaMm",amount)
            return result(Module.RAIN,"Acumulado: ${amount.ifBlank {"informar"}} mm","Confira a data e o turno antes de salvar.")
        }
        if(Regex("\\b(peca|pecas|pedir|comprar|solicitar)\\b").containsMatchIn(text)) {
            fields.put("nomePeca",original).put("equipamentoReferencia",identified).put("quantidadePeca","")
            return result(Module.PART,"Peça: $original","Equipamento: ${identified.ifBlank {"opcional"}}","Quantidade: informar no formulário")
        }
        val operational=Regex("\\b(abastecer|abastecimento|abastecendo|giro de facas|inverter facas)\\b").containsMatchIn(text)
        val fieldProblem=Regex("\\b(buraco|erosao|carreador|estrada|obstaculo|ocorrencia)\\b").containsMatchIn(text)
        if(operational||fieldProblem) {
            fields.put("descricao",original).put("tipo",when {
                text.contains("buraco")->"Buraco";text.contains("erosao")->"Erosão";text.contains("obstaculo")->"Obstáculo";else->"Outro"
            })
            return result(Module.OCCURRENCE,"Ocorrência de campo:",original,"Localização e GPS: conferir no formulário")
        }
        if(identified.isNotBlank()||Regex("\\b(pendencia|vazamento|quebrou|rolamento|manutencao)\\b").containsMatchIn(text)) {
            val match=equipment.find(text)
            val description=if(match!=null&&match.range.last<original.length&&normal(original.substring(match.range))==match.value)
                original.removeRange(match.range).trim().trimStart(',',':','-',' ').ifBlank {original} else original
            fields.put("equipamento",identified).put("descricao",description)
                .put("urgente",Regex("\\b(urgente|parou)\\b").containsMatchIn(text))
            return result(Module.PENDING,"Equipamento: ${identified.ifBlank {"informar"}}","Pendência: $description",
                if(fields.getBoolean("urgente")) "Prioridade sugerida: urgente — confira" else "Prioridade: conferir")
        }
        return Result(problem="Não consegui identificar o registro com segurança. Informe a ferramenta e o que aconteceu; você também pode abrir a ferramenta e preencher manualmente.")
    }
}
