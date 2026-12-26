package com.colheitagps.app

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/** Authenticated directory of names/statuses. Never contains people, credentials or business records. */
internal object FrontCatalog {
    data class Front(val name:String,val active:Boolean=true)
    data class Snapshot(val version:Long,val fronts:Map<String,Front>) {
        fun names(activeOnly:Boolean=false)=fronts.filterValues {!activeOnly||it.active}.mapValues {it.value.name}
    }
    private val seed=linkedMapOf("santo_inacio" to "Santo Inácio","santa_ines" to "Santa Inês","itororo" to "Itororó",
        "cafeara" to "Cafeara","lupionopolis" to "Lupionópolis","colorado" to "Colorado","sandovalina" to "Sandovalina",
        "jardim_olinda" to "Jardim Olinda","itaguaje" to "Itaguajé")
    @Volatile var current=Snapshot(0,seed.mapValues {Front(it.value)})
        private set
    private var loadedRoot=""
    private val worker=Executors.newCachedThreadPool {job->Thread(job,"dm-agro-fronts").apply {isDaemon=true}}
    fun id(name:String)=Normalizer.normalize(name,Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"")
        .lowercase(Locale.ROOT).trim().replace(Regex("[^a-z0-9]+"),"_").trim('_')
    fun validate(fronts:Map<String,Front>) {
        require(fronts.size in 1..50&&fronts.values.any {it.active}) {"Mantenha ao menos uma frente ativa, com limite de 50 frentes."}
        require(fronts.all {(key,value)->key.matches(Regex("[a-z][a-z0-9_]{0,59}"))&&value.name.trim().length in 3..80}) {"Informe nomes de frente de 3 a 80 caracteres."}
        require(fronts.values.map {id(it.name)}.distinct().size==fronts.size) {"Já existe uma frente com esse nome."}
    }
    fun decode(data:Map<String,Any>?):Snapshot {
        if(data==null) return Snapshot(0,seed.mapValues {Front(it.value)})
        require((data["schema"] as? Number)?.toInt()==1)
        val version=(data["versao"] as? Number)?.toLong()?:error("Versão do catálogo ausente")
        require(version>0)
        val rows=data["frentes"] as? Map<*,*>?:error("Catálogo de frentes inválido")
        val fronts=rows.entries.associate {(key,value)->
            val row=value as? Map<*,*>?:error("Frente inválida")
            (key as? String?:error("Identificador inválido")) to Front(row["nome"] as? String?:error("Nome inválido"),row["ativa"] as? Boolean?:error("Situação inválida"))
        }
        validate(fronts)
        return Snapshot(version,fronts)
    }
    @Synchronized fun load(context:Context) {
        val root=context.applicationContext.filesDir.canonicalPath
        if(root==loadedRoot) return
        loadedRoot=root
        val raw=context.applicationContext.getSharedPreferences(BetaWorkspace.prefs("catalogo"),0).getString("frentes",null)
        current=try {raw?.let {decode(jsonMap(JSONObject(it)))}?:decode(null)} catch(_:Exception) {decode(null)}
    }
    private fun jsonMap(json:JSONObject):Map<String,Any> = json.keys().asSequence().associateWith {key->
        val value=json.get(key);if(value is JSONObject) jsonMap(value) else value
    }
    @Synchronized private fun install(context:Context,snapshot:Snapshot) {
        load(context)
        if(snapshot.version<current.version) return
        val map=mapOf("schema" to 1,"versao" to snapshot.version,"frentes" to snapshot.fronts.mapValues {(_,v)->mapOf("nome" to v.name,"ativa" to v.active)})
        val prefs=context.applicationContext.getSharedPreferences(BetaWorkspace.prefs("catalogo"),0)
        check(prefs.edit().putString("frentes",JSONObject(map).toString()).commit())
        current=snapshot
    }
    private fun document(project:String):String {
        require(project.matches(Regex("[a-z][a-z0-9-]{3,62}")))
        return "projects/$project/databases/(default)/documents/"+BetaWorkspace.path("configuracao/frentes")
    }
    private fun request(address:String,payload:JSONObject?=null,token:String?=null):Pair<Int,JSONObject> {
        val connection=URL(address).openConnection() as HttpsURLConnection
        connection.connectTimeout=6_000;connection.readTimeout=6_000;connection.instanceFollowRedirects=false;connection.useCaches=false
        connection.requestMethod=if(payload==null) "GET" else "POST"
        connection.setRequestProperty("Accept","application/json")
        token?.let {connection.setRequestProperty("Authorization","Bearer $it")}
        return try {
            if(payload!=null) {
                connection.doOutput=true;connection.setRequestProperty("Content-Type","application/json; charset=UTF-8")
                connection.outputStream.use {it.write(payload.toString().toByteArray(Charsets.UTF_8))}
            }
            val code=connection.responseCode
            val stream=if(code in 200..299) connection.inputStream else connection.errorStream
            val raw=stream?.bufferedReader()?.use {reader->
                val out=StringBuilder();val block=CharArray(2048)
                while(true) {val n=reader.read(block);if(n<0) break;out.append(block,0,n);require(out.length<=131072)}
                out.toString()
            }.orEmpty()
            code to JSONObject(raw)
        } finally {connection.disconnect()}
    }
    private fun read(project:String,token:String):Pair<Snapshot,String?> {
        val name=document(project)
        val (code,json)=request("https://firestore.googleapis.com/v1/$name",token=token)
        val data=FirestoreAccessHttp.parse(code,json.toString(),name)
        return decode(data) to json.optString("updateTime").takeIf {it.isNotBlank()}
    }
    fun refresh(context:Context,done:(Boolean)->Unit={}) {
        load(context)
        val app=context.applicationContext
        val user=try {FirebaseAuth.getInstance().currentUser} catch(_:Exception) {null}
        if(user==null) {done(false);return}
        val project=try {FirebaseApp.getInstance().options.projectId} catch(_:Exception) {null}
        if(project==null||project.startsWith("demo-")) {done(false);return}
        val task=Tasks.call(worker,java.util.concurrent.Callable {
            val token=Tasks.await(user.getIdToken(false),5,TimeUnit.SECONDS).token?:error("Sessão indisponível")
            require(FirebaseAuth.getInstance().currentUser?.uid==user.uid)
            read(project,token).first
        })
        Tasks.withTimeout(task,15,TimeUnit.SECONDS).addOnCompleteListener {result->
            if(result.isSuccessful&&FirebaseAuth.getInstance().currentUser?.uid==user.uid) try {
                val snapshot=result.result;val changed=snapshot!=current
                install(app,snapshot);done(changed)
            } catch(_:Exception) {done(false)} else done(false)
        }
    }
    /** An authenticated compare-and-set commit; no offline write queue or silent overwrite. */
    fun save(context:Context,base:Snapshot,fronts:Map<String,Front>,done:(String?)->Unit) {
        try {validate(fronts);require(fronts.keys.containsAll(base.fronts.keys)) {"Arquive uma frente em vez de apagar seu histórico."}}
        catch(e:Exception) {done(e.message?:"Confira as frentes.");return}
        val user=try {FirebaseAuth.getInstance().currentUser} catch(_:Exception) {null}
        if(user==null||!TeamPolicy.primary(user.uid)) {done("Somente Diego Machado pode gerenciar as frentes.");return}
        val app=context.applicationContext
        val project=FirebaseApp.getInstance().options.projectId?:return done("Configuração do projeto indisponível.")
        val task=Tasks.call(worker,java.util.concurrent.Callable {
            val token=Tasks.await(user.getIdToken(false),5,TimeUnit.SECONDS).token?:error("Sessão indisponível")
            val (remote,updated)=read(project,token)
            require(remote.version==base.version) {"Outra alteração foi salva. Atualize a lista antes de editar novamente."}
            require(FirebaseAuth.getInstance().currentUser?.uid==user.uid)
            fun encoded(value:Any):JSONObject=when(value) {
                is String->JSONObject().put("stringValue",value)
                is Boolean->JSONObject().put("booleanValue",value)
                is Number->JSONObject().put("integerValue",value.toString())
                is Map<*,*>->JSONObject().put("mapValue",JSONObject().put("fields",JSONObject().apply {for((k,v) in value) put(k.toString(),encoded(v!!))}))
                else->error("Valor inválido")
            }
            val snapshot=Snapshot(base.version+1,fronts.toMap())
            val values=mapOf("schema" to 1,"versao" to snapshot.version,"frentes" to fronts.mapValues {(_,v)->mapOf("nome" to v.name,"ativa" to v.active)})
            val fields=JSONObject().apply {for((key,value) in values) put(key,encoded(value))}
            val name=document(project)
            val precondition=if(updated==null) JSONObject().put("exists",false) else JSONObject().put("updateTime",updated)
            val write=JSONObject().put("update",JSONObject().put("name",name).put("fields",fields)).put("currentDocument",precondition)
                .put("updateTransforms",JSONArray().put(JSONObject().put("fieldPath","atualizadoEm").put("setToServerValue","REQUEST_TIME")))
            val endpoint="https://firestore.googleapis.com/v1/projects/$project/databases/(default)/documents:commit"
            val (code,_)=request(endpoint,JSONObject().put("writes",JSONArray().put(write)),token)
            require(code==200) {if(code in setOf(409,412)) "O catálogo mudou. Atualize antes de salvar novamente." else if(code==403) "Sem permissão no servidor para gerenciar as frentes." else "Não foi possível confirmar a alteração no servidor. Atualize a lista antes de tentar novamente."}
            snapshot
        })
        Tasks.withTimeout(task,20,TimeUnit.SECONDS).addOnCompleteListener {result->
            if(result.isSuccessful) try {install(app,result.result);done(null)} catch(_:Exception) {done("Alteração confirmada no servidor, mas o cache local não foi salvo. Atualize a lista.")}
            else {
                var cause:Throwable?=result.exception
                repeat(8) {cause?.cause?.let {cause=it}}
                done(if(cause is IllegalArgumentException) cause?.message else "Não foi possível confirmar o envio. Atualize a lista antes de tentar novamente.")
            }
        }
    }
}
