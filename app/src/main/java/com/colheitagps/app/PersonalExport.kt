package com.colheitagps.app

import android.content.Intent

/** Export only business content; internal organisation and application labels never travel with it. */
internal object PersonalExport {
    fun ungrouped(value:String):String {
        var text=value
        for((before,after) in listOf(
            "PARA O PRÓXIMO TURNO" to "A FAZER", "Relatórios de turno" to "Relatórios",
            "Relatório de turno" to "Relatório", "RELATÓRIO DE TURNO" to "RELATÓRIO",
            "Passagem de turno" to "Resumo do dia", "Equipe selecionada" to "Registros", "Chuva por turno" to "Chuva",
            "próximo turno" to "próximo registro", "Próximo turno" to "A fazer",
            "Histórico do turno" to "Histórico", "Acumulado do turno" to "Acumulado do dia",
            "acumulado do turno" to "acumulado do dia", "Relato livre do turno" to "Relato livre",
            "Turno atual" to "Hoje", "turno atual" to "dia atual", "fim do turno" to "fim do dia"
        )) text=text.replace(before,after,ignoreCase=true)
        return text.lines().mapNotNull {line->
            val stripped=line.replace(Regex("\\s*[•·/]\\s*Turno\\s+[ABC]\\b.*$",RegexOption.IGNORE_CASE),"")
            when {
                stripped.trim() in TeamPolicy.fronts.values -> null
                Regex("^\\s*(Frente(?: de serviço)?|Turno|Equipe selecionada)\\s*[:•]",RegexOption.IGNORE_CASE).containsMatchIn(stripped)->null
                Regex("^\\s*Turno\\s+[ABC]\\b",RegexOption.IGNORE_CASE).containsMatchIn(stripped)->null
                else->stripped
            }
        }.joinToString("\n").replace(Regex("\n{3,}"),"\n\n").trim()
    }
    fun text(value:String):String = ungrouped(value).lines().mapNotNull {line->
        val clean=line.replace(Regex("\\b(?:DM[ _-]*AGRO(?: PROFESSIONAL)?|COLHEITA[ _-]*GPS)\\b\\s*[•·—:\\-]?\\s*",RegexOption.IGNORE_CASE),"").trimEnd()
        clean.takeUnless {it.trim() in setOf("Meus registros","Uso pessoal","Gestão Operacional Agrícola")}
    }.joinToString("\n").replace(Regex("\n{3,}"),"\n\n").trim()

    fun report(value:FieldReport)=value.copy(title=text(value.title),team="",period=text(value.period),
        sections=value.sections.map {section->
            val keep=section.columns.indices.filter {i->!section.columns[i].trim().matches(Regex("^(Turno|Frente(?: de serviço)?|Equipe)$",RegexOption.IGNORE_CASE))}
            section.copy(title=text(section.title),columns=keep.map {text(section.columns[it])},rows=section.rows.map {row->keep.map {i->text(row.getOrElse(i) {""})}})
        },
        pictures=value.pictures.map {it.copy(caption=text(it.caption))})

    fun intent(value:Intent):Intent {
        if(value.action==Intent.ACTION_CHOOSER) {
            @Suppress("DEPRECATION") val inner=value.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            inner?.let(::intent)
        } else if(value.action in setOf(Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE)) {
            for(key in listOf(Intent.EXTRA_TEXT,Intent.EXTRA_SUBJECT,Intent.EXTRA_TITLE))
                value.getCharSequenceExtra(key)?.let {value.putExtra(key,text(it.toString()))}
        }
        return value
    }
}
