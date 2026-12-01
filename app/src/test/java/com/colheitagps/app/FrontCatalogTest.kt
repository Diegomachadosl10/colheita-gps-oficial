package com.colheitagps.app

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],manifest=Config.NONE,application=Application::class)
class FrontCatalogTest {
    @Test fun seedHasTheNineInitialFrontsAndStableIdentifiers() {
        val seed=FrontCatalog.decode(null)
        assertEquals(0L,seed.version)
        assertEquals(9,seed.fronts.size)
        assertEquals("Santo Inácio",seed.names()["santo_inacio"])
        assertEquals("jardim_olinda",FrontCatalog.id("  Jardim Olinda  "))
    }
    @Test fun editedNamesAndArchivePreserveTheIdentifierAndHistoryScope() {
        val data=mapOf<String,Any>("schema" to 1,"versao" to 2L,"frentes" to mapOf(
            "santo_inacio" to mapOf("nome" to "Frente Santo Inácio","ativa" to false),
            "nova_frente" to mapOf("nome" to "Nova frente","ativa" to true)))
        val decoded=FrontCatalog.decode(data)
        assertEquals(setOf("santo_inacio","nova_frente"),decoded.names().keys)
        assertEquals(setOf("nova_frente"),decoded.names(activeOnly=true).keys)
        assertEquals("Frente Santo Inácio",decoded.names()["santo_inacio"])
        assertEquals(2L,decoded.version)
    }
    @Test fun corruptAndAmbiguousCataloguesAreRejected() {
        val cases=listOf(
            emptyMap(),
            mapOf("../unsafe" to FrontCatalog.Front("Inválida")),
            mapOf("inactive" to FrontCatalog.Front("Arquivada",false)),
            mapOf("short" to FrontCatalog.Front("ab")),
            mapOf("one" to FrontCatalog.Front("São José"),"two" to FrontCatalog.Front("Sao Jose")),
            (1..51).associate {"frente_$it" to FrontCatalog.Front("Frente $it")})
        for(fronts in cases) assertThrows(IllegalArgumentException::class.java) {FrontCatalog.validate(fronts)}
        assertThrows(IllegalArgumentException::class.java) {FrontCatalog.decode(mapOf("schema" to 2,"versao" to 1,"frentes" to emptyMap<String,Any>()))}
    }
    @Test fun authenticatedDirectoryResponseParsesNestedValuesAndRejectsDeniedReads() {
        val name="projects/demo-dm-agro/databases/(default)/documents/ambientes/professional/configuracao/frentes"
        val response=JSONObject().put("name",name).put("fields",JSONObject("""{
            "schema":{"integerValue":"1"},"versao":{"integerValue":"3"},
            "frentes":{"mapValue":{"fields":{"nova_frente":{"mapValue":{"fields":{
              "nome":{"stringValue":"Nova frente"},"ativa":{"booleanValue":true}
            }}}}}}
        }"""))
        val snapshot=FrontCatalog.decode(FirestoreAccessHttp.parse(200,response.toString(),name))
        assertEquals("Nova frente",snapshot.names()["nova_frente"])
        assertEquals(3L,snapshot.version)
        assertThrows(Exception::class.java) {FirestoreAccessHttp.parse(403,"{}",name)}
    }
}
