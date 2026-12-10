package com.colheitagps.app

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], manifest = Config.NONE, application = Application::class)
class PersonalOfflineAccessTest {
    @Test fun onlyRestoredPersonalOwnerSessionQualifies() {
        val uid = TeamPolicy.PRIMARY_ADMIN_UID
        assertFalse(PersonalOfflineAccess.eligible(null, true))
        assertNull(PersonalOfflineAccess.forOwner("outro-usuario", true))
        assertNull(PersonalOfflineAccess.forOwner(uid, false))
        assertEquals(uid, PersonalOfflineAccess.forOwner(uid, true)?.uid)
    }

    @Test fun reopeningOfflineUsesTheSameMapsAndRecordsWithoutALeaseOrMigration() {
        val app = RuntimeEnvironment.getApplication()
        val uid = TeamPolicy.PRIMARY_ADMIN_UID
        val before = TeamAccess(uid, mapOf("nome" to "Titular", "frenteId" to "colorado", "turno" to "B"))
        val team = PersonalWorkspace.resolve(app, before)
        assertTrue(PersonalWorkspace.remember(app, before, team))
        val original = TeamStore(app, team)
        val pdf = File(original.files, "mapas/preserve.pdf")
        assertTrue(pdf.parentFile!!.mkdirs() || pdf.parentFile!!.isDirectory)
        pdf.writeText("fixture")
        original.prefs("mapas").edit().putString("preserve", "Mapa salvo").commit()

        // No encrypted approval lease or server-supplied profile is needed.
        val offline = requireNotNull(PersonalOfflineAccess.forOwner(uid, true))
        assertTrue(offline.profile.isEmpty())
        val reopened = TeamStore(app, PersonalWorkspace.resolve(app, offline))
        assertEquals(team, reopened.team)
        assertEquals("Mapa salvo", reopened.prefs("mapas").getString("preserve", null))
        assertEquals("fixture", File(reopened.files, "mapas/preserve.pdf").readText())
    }
}
