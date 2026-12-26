package com.colheitagps.app

import android.content.Context
import org.json.JSONArray

internal class HomeArrangement(context:Context,team:String,uid:String) {
    private val prefs=context.applicationContext.getSharedPreferences(BetaWorkspace.prefs("inicio_${team}_${uid}"),Context.MODE_PRIVATE)
    private fun current(title:String)=if(title=="Relatórios") "Relatório diário" else title
    private fun favorites()=prefs.getStringSet("favoritas",emptySet()).orEmpty().map(::current).toSet()
    fun order(available:List<String>):List<String> {
        val saved=try {JSONArray(prefs.getString("ordem","[]"))} catch(_:Exception) {JSONArray()}
        val favorites=favorites()
        val ordered=((0 until saved.length()).map {current(saved.optString(it))}+available).filter {it in available}.distinct()
        return ordered.filter {it in favorites}+ordered.filter {it !in favorites}
    }
    fun favorite(title:String)=current(title) in favorites()
    fun save(order:List<String>) {check(prefs.edit().putString("ordem",JSONArray(order).toString()).commit())}
    fun toggle(title:String) {val stars=favorites().toMutableSet();val canonical=current(title);if(!stars.add(canonical)) stars.remove(canonical);check(prefs.edit().putStringSet("favoritas",stars).commit())}
}
