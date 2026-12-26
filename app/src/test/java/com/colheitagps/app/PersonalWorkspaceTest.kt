package com.colheitagps.app

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class PersonalWorkspaceTest {
    private val owner=TeamAccess(TeamPolicy.PRIMARY_ADMIN_UID,emptyMap())
    private val app get()=RuntimeEnvironment.getApplication()

    @Test fun firstUseOpensDirectlyWithoutCreatingAnUnrelatedDataArea() {
        assertEquals("santo_inacio_C",PersonalWorkspace.resolve(app,owner))
        assertFalse(java.io.File(app.filesDir,"professional/equipes").exists())
    }
    @Test fun anExistingBetaMapRemainsInItsOriginalAreaAndNoCopyIsRequired() {
        val store=TeamStore(app,"cafeara_B")
        val file=store.file("mapas/existing.pdf").apply {parentFile!!.mkdirs();writeText("existing-map")}
        store.prefs("mapas").edit().putString("existing","Mapa já importado").commit()
        assertEquals("cafeara_B",PersonalWorkspace.resolve(app,owner))
        assertEquals("existing-map",file.readText())
        assertEquals("Mapa já importado",store.prefs("mapas").getString("existing",null))
        assertFalse(java.io.File(app.filesDir,"professional/equipes/santo_inacio_C").exists())
    }
    @Test fun thePersonalAreaStaysStableAfterReopeningEvenIfAnotherOldAreaChanges() {
        assertTrue(PersonalWorkspace.remember(app,owner,"cafeara_B"))
        val other=TeamStore(app,"itororo_A")
        other.prefs("registros_v3").edit().putString("pendencias","[{\"id\":\"preserved\"}]").commit()
        assertEquals("cafeara_B",PersonalWorkspace.resolve(app,owner))
        assertEquals("[{\"id\":\"preserved\"}]",other.prefs("registros_v3").getString("pendencias",null))
    }
    @Test fun choosingTheMostRecentExistingAreaNeverDeletesOtherMaps() {
        val first=TeamStore(app,"cafeara_A").file("mapas/first.pdf").apply {parentFile!!.mkdirs();writeText("first");setLastModified(1000)}
        val second=TeamStore(app,"itororo_B").file("mapas/second.pdf").apply {parentFile!!.mkdirs();writeText("second");setLastModified(2000)}
        assertEquals("itororo_B",PersonalWorkspace.resolve(app,owner))
        assertEquals("first",first.readText());assertEquals("second",second.readText())
    }
    @Test fun aDifferentAccountCannotReuseTheOwnersAreaOrPromoteItsPermissions() {
        PersonalWorkspace.remember(app,owner,"cafeara_B")
        val operator=TeamAccess("other-person",mapOf("papel" to "operador","status" to "aprovado","frenteId" to "santo_inacio","turno" to "A"))
        assertEquals("santo_inacio_A",PersonalWorkspace.resolve(app,operator))
        assertThrows(IllegalArgumentException::class.java) {PersonalWorkspace.remember(app,operator,"cafeara_B")}
        assertEquals("cafeara_B",PersonalWorkspace.resolve(app,owner))
    }
}
