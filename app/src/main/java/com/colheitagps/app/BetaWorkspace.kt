package com.colheitagps.app

/** One test organisation. Never select a company or fall back to production data. */
internal object BetaWorkspace {
    const val ID = "professional"
    const val TITLE = "DM AGRO Professional • Beta gratuita"
    const val SUBTITLE = "Gestão Operacional Agrícola"
    const val ROOT = "ambientes/professional"
    const val LOCAL = "professional"
    const val personalUse = true
    val notificationsReady = false
    val credentialChangesReady = false
    fun path(relative: String): String {
        require(relative.isNotBlank() && !relative.startsWith('/') && relative.split('/').none { it in setOf("", ".", "..") })
        return "$ROOT/$relative"
    }
    fun prefs(name: String) = "professional_$name"
}
