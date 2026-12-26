
package com.colheitagps.app

import android.Manifest
import android.net.Uri
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.location.*
import android.os.*
import android.provider.OpenableColumns
import android.view.*
import android.widget.*
import org.json.*
import java.io.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : Activity() {
    override fun startActivity(intent:Intent) {super.startActivity(PersonalExport.intent(intent))}
    // Permissões obtidas do cadastro aprovado no Firestore.
    // Falha de rede ou perfil desconhecido: acesso bloqueado.
    private var papelAtual = ""
    private var acessoConfirmado = false
    private var podeAprovarUsuarios = false
    private var teamAccess: TeamAccess? = null
    private var teamStore: TeamStore? = null
    private var teamSync: TeamSync? = null
    private var profileWatch: com.google.firebase.firestore.ListenerRegistration? = null
    private var syncLabel: TextView? = null
    private var syncMessage = "Sincronizando meus registros…"
    private var sessionName = ""
    private var refreshList: (() -> Unit)? = null
    private var returnToParent: (() -> Unit)? = null
    private val syncUiHandler = Handler(Looper.getMainLooper())
    private var refreshPending = false
    private var relatorioAtual: (() -> FieldReport?)? = null
    private var compartilharImagemAtual:(()->Unit)?=null
    private var salvarRascunhoAtivo:(()->Unit)?=null
    private var activeDraftKey=""
    private var receberFotoEstoque:((File)->Unit)?=null
    private var filtroParadaChuva=false
    private var notificationEvent=""
    private var notificationTeam=""
    private var notificationUid=""
    private var notificationDeadline=0L
    private var notificationRoute:NotificationRoutes.Record?=null
    private var notificationResolving=false
    private var photoEditTarget:JSONObject?=null
    private var photoEditResult:Intent?=null
    private fun chaveSessao()="${teamAccess?.uid}|${teamStore?.team}"
    private fun rascunhos()=FieldDrafts(applicationContext,teamStore!!.team,teamAccess!!.uid)
    private fun registrarRascunho(key:String,fields:List<EditText>,capture:()->JSONObject):()->Unit {
        val store=teamStore!!.team;val uid=teamAccess!!.uid
        val save:()->Unit={if(teamStore?.team==store&&teamAccess?.uid==uid) rascunhos().write(key,capture())}
        activeDraftKey=key
        salvarRascunhoAtivo=save;FieldDrafts.watch(fields,save);return save
    }
    private fun historicoCorrecoes(group:String,id:String) {
        val row=FieldReports.rows(todosRegistros(group)).firstOrNull {it.optString("id")==id}?:return
        AlertDialog.Builder(this).setTitle("Histórico de correções").setView(ScrollView(this).apply {addView(texto(RecordEdits.text(row)).apply {setPadding(dp(18),dp(10),dp(18),dp(16))})}).setPositiveButton("Fechar",null).show()
    }
    private var buscaEstoque=""
    private var buscaEquipamento=""
    private var buscaMapas=""
    private data class AssistedDraft(val module:OperationalAssistant.Module,val fields:JSONObject,val key:String=java.util.UUID.randomUUID().toString())
    private var assistedDraft:AssistedDraft?=null
    private var assistantVoiceInput:EditText?=null
    private var assistantVoiceSession=""
    private fun takeAssistance(module:OperationalAssistant.Module):AssistedDraft? {
        val result=assistedDraft?.takeIf {it.module==module}
        assistedDraft=null
        return result
    }
    private val verificarAcessoOffline=object:Runnable {
        override fun run() {
            if(isFinishing||isDestroyed) return
            if(AccessRepository.offlineEntryExpired()) {
                salvarRascunhoAtivo?.invoke();mapa?.salvar();gpsTracker?.stop();teamSync?.stop();acessoConfirmado=false
                Toast.makeText(this@MainActivity,"Conecte à internet para renovar seu acesso offline. Seus registros foram preservados.",Toast.LENGTH_LONG).show()
                startActivity(Intent(this@MainActivity,LoginActivity::class.java).apply {flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK})
                finish();return
            }
            syncUiHandler.postDelayed(this,60_000)
        }
    }

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        if (name in setOf("mapas", "pinturas") && teamStore != null && teamAccess?.manages == false)
            teamStore!!.privateMapPrefs(name, teamAccess!!.uid)
        else if (name in TeamPolicy.preferences && teamStore != null) teamStore!!.prefs(name)
        else super.getSharedPreferences(BetaWorkspace.prefs(name), mode)
    override fun getFilesDir(): File = teamStore?.files ?: File(super.getFilesDir(), BetaWorkspace.LOCAL).apply { mkdirs() }
    override fun getCacheDir(): File = teamStore?.cache ?: File(super.getCacheDir(), BetaWorkspace.LOCAL).apply { mkdirs() }

    private fun chooseTeam(access: TeamAccess) {
        val alertTeam=intent.getStringExtra("equipeAlerta")
        notificationEvent=intent.getStringExtra("eventoAlerta").orEmpty()
        notificationTeam=alertTeam.orEmpty();notificationUid=intent.getStringExtra("usuarioAlerta").orEmpty()
        intent.removeExtra("eventoAlerta");intent.removeExtra("usuarioAlerta")
        intent.removeExtra("equipeAlerta")
        val alertPermitted=notificationEvent.isBlank()||(intent.getStringExtra("ambienteAlerta")==BetaWorkspace.ID&&NotificationRoutes.authorized(access,notificationUid,notificationTeam)&&
            AgroNotifications.mayDisplay(access.uid,access.profile,notificationTeam,applicationContext.getSharedPreferences(BetaWorkspace.prefs("avisos_${access.uid}"),0).getString("frente","santo_inacio").orEmpty()))
        if(!alertPermitted) {
            notificationEvent="";notificationTeam="";notificationUid=""
            Toast.makeText(this,"Este aviso pertence a outra conta ou equipe.",Toast.LENGTH_LONG).show()
        }
        if(alertTeam!=null && alertTeam.substringBeforeLast('_') in TeamPolicy.fronts && alertTeam.substringAfterLast('_') in TeamPolicy.shifts &&
            access.mayUse(alertTeam)&&alertPermitted&&(notificationUid.isBlank()||notificationUid==access.uid)) { openTeam(access,alertTeam); return }
        photoEditTarget?.let {target->
            val team=target.optString("team")
            if(target.optString("uid")==access.uid&&team.substringBeforeLast('_') in TeamPolicy.fronts&&team.substringAfterLast('_') in TeamPolicy.shifts&&access.mayUse(team)) {openTeam(access,team);return}
        }
        if(BetaWorkspace.personalUse) {openTeam(access,PersonalWorkspace.resolve(applicationContext,access));return}
        if (!access.manages) { openTeam(access, access.team!!); return }
        val ids = TeamPolicy.fronts.keys.flatMap { f -> TeamPolicy.shifts.map { "${f}_$it" } }.filter(access::mayUse)
        AlertDialog.Builder(this).setTitle("Qual equipe deseja acompanhar?")
            .setItems(ids.map(TeamPolicy::label).toTypedArray()) { _, index -> openTeam(access, ids[index]) }
            .setNegativeButton("Voltar") { _, _ -> moveTaskToBack(true) }.show()
    }
    private fun openTeam(access: TeamAccess, id: String) {
        require(access.mayUse(id)) { "Frente não autorizada" }
        if(BetaWorkspace.personalUse) PersonalWorkspace.remember(applicationContext,access,id)
        assistedDraft=null;assistantVoiceInput=null;assistantVoiceSession=""
        notificationRoute=null;notificationResolving=false
        if(teamStore?.team!=id||teamAccess?.uid!=access.uid) {buscaEstoque="";buscaEquipamento="";buscaMapas="";filtroParadaChuva=false}
        salvarRascunhoAtivo?.invoke();salvarRascunhoAtivo=null;receberFotoEstoque=null
        gpsTracker?.stop()
        mapa?.salvar(); mapa = null; chaveAtual = ""
        teamSync?.stop()
        profileWatch?.remove()
        teamStore = TeamStore(applicationContext, id)
        teamAccess = access
        if (!access.manages) teamStore!!.preservePreviousMaps(access.uid)
        papelAtual = access.role
        podeAprovarUsuarios = access.manages
        acessoConfirmado = true
        syncMessage = "Sincronizando meus registros…"
        teamSync = TeamSync(applicationContext, access, teamStore!!, {
            if (!refreshPending) {
                refreshPending = true
                syncUiHandler.postDelayed({
                    refreshPending = false
                    if (!isFinishing && !isDestroyed && hasWindowFocus() && mapa == null) refreshList?.invoke()
                    abrirRegistroDoAviso()
                }, 300)
            }
        }, { message -> syncMessage = message; syncLabel?.text = "● ${DashboardUi.status(message)}" })
        teamSync!!.start()
        if (!access.primary) profileWatch = FirebaseFirestore.getInstance().collection(BetaWorkspace.path("usuarios")).document(access.uid)
            .addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE) { document, _ ->
                if (document != null && !document.metadata.isFromCache) AccessRepository.observeProfile(access.uid, document.data)
                if (document != null && !document.metadata.isFromCache && !isFinishing && !isDestroyed &&
                    (!TeamPolicy.allowed(access.uid, document.data) || TeamPolicy.team(document.data) != access.team || AccessPolicy.role(document.data) != access.role)) {
                    profileWatch?.remove(); profileWatch = null
                    gpsTracker?.stop()
                    mapa?.salvar(); mapa = null
                    teamSync?.stop(); teamSync = null
                    acessoConfirmado = false
                    startActivity(Intent(this, LoginActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    })
                    finish()
                }
            }
        inicio()
        prepararGps()
        processarFotoMarcada()
        processarFotoCamera()
        if(notificationEvent.isNotBlank()) {notificationDeadline=SystemClock.elapsedRealtime()+20000;syncUiHandler.post(verificarRegistroDoAviso)}
        AgroNotifications.offer(this, access)
    }
    private val verificarRegistroDoAviso=object:Runnable {
        override fun run() {
            if(notificationEvent.isBlank()||isFinishing||isDestroyed) return
            if(!hasWindowFocus()) return
            if(abrirRegistroDoAviso()) return
            if(SystemClock.elapsedRealtime()<notificationDeadline) syncUiHandler.postDelayed(this,750)
            else {
                notificationEvent=""
                Toast.makeText(this@MainActivity,"O registro do aviso ainda não está disponível. Ele aparecerá após a sincronização da equipe.",Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun abrirRegistroDoAviso():Boolean {
        if(notificationEvent.isBlank()||!acessoConfirmado||isFinishing||isDestroyed||!hasWindowFocus()||salvarRascunhoAtivo!=null||mapa!=null) return false
        val access=teamAccess?:return false
        if(!NotificationRoutes.authorized(access,notificationUid,notificationTeam)||teamStore?.team!=notificationTeam) {notificationEvent="";return true}
        if(notificationEvent.startsWith("user_")) {
            notificationEvent="";startActivity(Intent(this,AdminActivity::class.java));return true
        }
        if(notificationEvent.startsWith("test_")) {notificationEvent="";return true}
        val route=notificationRoute
        if(route==null) {
            if(!notificationResolving) {
                val event=notificationEvent;val team=notificationTeam;val uid=notificationUid
                notificationResolving=true
                teamSync?.notificationRecord(event) {resolved->
                    if(notificationEvent==event&&notificationTeam==team&&notificationUid==uid) {
                        notificationResolving=false;notificationRoute=resolved
                        if(resolved!=null) abrirRegistroDoAviso()
                    }
                }
            }
            return false
        }
        return mostrarRegistroDoAviso(route)
    }
    private fun mostrarRegistroDoAviso(route:NotificationRoutes.Record):Boolean {
        val access=teamAccess?:return false
        if(!acessoConfirmado||!NotificationRoutes.authorized(access,notificationUid,notificationTeam)||teamStore?.team!=notificationTeam) return false
        val all=if(route.group=="pendencias") maintenanceCatalog() else todosRegistros(route.group)
        val row=FieldReports.rows(all).firstOrNull {it.optString("id")==route.id}?:return false
        notificationEvent="";syncUiHandler.removeCallbacks(verificarRegistroDoAviso)
        if(RecordArchive.archived(row)) {detalhesExcluido(route.group,route.id);return true}
        when(route.group) {
            "pendencias"->when {
                MaintenanceRecords.isEquipment(row)->{pendenciasEquipamento(row.optString("equipamento"));opcoesEquipamento(row.optString("equipamento"))}
                PartsRecords.isPart(row)->{pecas(PartsRecords.historical(row));opcoesPeca(row,PartsRecords.historical(row))}
                else->{pendenciasEquipamento(row.optString("equipamento"),row.optBoolean("concluida"));comRegistroAtual("pendencias",route.id) {opcoesPendencia(it)}}
            }
            "ocorrencias_campo"->if(RainRecords.isRain(row)) {chuvas();detalhesChuva(row)} else {ocorrenciasCampo(row.optBoolean("concluida"));comRegistroAtual(route.group,route.id) {opcoesOcorrencia(it)}}
            "estoques_salvos"->{estoque();abrirEstoqueSalvo(row)}
            "caminhoes"->{
                diaCaminhoes=TruckShift.entry(row)?.let {TruckRecords.label(TruckShift.at(it).date)}?:"todos";corteCaminhoes=null;caminhoes()
                AlertDialog.Builder(this).setTitle("Caminhão ${row.optString("numero")}").setMessage(TruckRecords.details(row)).setNegativeButton("Fechar",null)
                    .setPositiveButton("Editar") {_,_->comRegistroAtual(route.group,route.id) {editarCaminhao(it)}}.show()
            }
            else->{inicio();AlertDialog.Builder(this).setTitle(RecordArchive.title(route.group,row)).setMessage(RecordArchive.description(row)).setPositiveButton("Fechar",null).show()}
        }
        return true
    }
    private fun syncDetails() {
        val sync = teamSync ?: return
        AlertDialog.Builder(this).setTitle("Sincronização da equipe").setMessage(sync.diagnostics())
            .setPositiveButton("Tentar novamente") { _, _ -> sync.retry() }
            .setNeutralButton("Usar versões compartilhadas") { _, _ ->
                AlertDialog.Builder(this).setMessage("Suas cópias conflitantes ficam preservadas nos arquivos da equipe. Recarregar as versões compartilhadas?")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Recarregar") { _, _ -> sync.useSharedCopies() }.show()
            }.setNegativeButton("Fechar", null).show()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus) {
            StartupUpdates.focused(this)
            if(notificationEvent.isNotBlank()) {
                notificationDeadline=SystemClock.elapsedRealtime()+20000
                syncUiHandler.removeCallbacks(verificarRegistroDoAviso);syncUiHandler.post(verificarRegistroDoAviso)
            }
            if(telaAtual=="caminhoes"&&diaCaminhoes.isBlank()) atualizarTurnoCaminhoes.run()
        }
        teamSync?.available(hasFocus && mapa == null)
    }
    private fun pausarSincronizacao() {
        teamSync?.available(false)
        synchronized(teamStore?.lock ?: this) { /* Finish any incoming cache write before opening a form. */ }
    }
    private fun funcionarioRestrito() = papelAtual in TeamPolicy.leafRoles
    private fun podeGerenciar() = acessoConfirmado &&
        (papelAtual == "administrador" || papelAtual == "supervisor")
    private fun exigirGestor(): Boolean {
        if (podeGerenciar()) return true
        Toast.makeText(this, "Função exclusiva de supervisor ou administrador", Toast.LENGTH_LONG).show()
        return false
    }
    private fun carregarPermissoes() {
        val usuario = FirebaseAuth.getInstance().currentUser
        if (usuario == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        sessionName = usuario.displayName.orEmpty()
        AccessRepository.recentEntry()?.let { access -> chooseTeam(access); return }
        EntryLoading.show(this)
        AccessRepository.loadEntryTeamAccess(this, { access ->
            if (TeamPolicy.allowed(access.uid, access.profile)) {
                chooseTeam(access)
            } else {
                acessoConfirmado = false
                AlertDialog.Builder(this).setTitle("Acesso não autorizado")
                    .setMessage("Sua conta precisa de aprovação e de um perfil válido. Procure o administrador principal.")
                    .setCancelable(false).setPositiveButton("Voltar ao login") { _, _ ->
                        AccessRepository.logout(this)
                    }.show()
            }
        }, {error->
            AlertDialog.Builder(this).setTitle("Não foi possível abrir o aplicativo")
                .setMessage(AccessFailures.description(error))
                .setCancelable(false).setPositiveButton("Tentar novamente") { _, _ ->
                    carregarPermissoes()
                }.setNegativeButton("Voltar ao login") { _, _ ->
                    AccessRepository.logout(this)
                }.show()
        })
    }

    private val palette get()=AppTheme.colors(this)
    private val verde get()=palette.primary
    private val escuro get()=palette.header
    private var themeScreen:()->Unit={inicio()}
    private var renderedNight:Boolean?=null
    private var raiz: FrameLayout? = null
    private var mapa: MapaView? = null
    private var chaveAtual = ""
    private var nomeAtual = ""
    private var gpsTracker: MapLocationTracker? = null
    private var foregroundGps=false
    private var gpsWarmupDeadline=0L
    private var gpsMessage="Preparando localização por satélite"
    private var gpsDialogStatus:TextView?=null
    private val encerrarPreparoGps=Runnable {if(mapa==null) {gpsTracker?.stop();local=null}}
    private fun prepararGps() {
        if(!foregroundGps||!acessoConfirmado||checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) return
        if(mapa==null&&SystemClock.elapsedRealtime()>=gpsWarmupDeadline) {gpsTracker?.stop();local=null;return}
        iniciarGps(false)
        syncUiHandler.removeCallbacks(encerrarPreparoGps)
        if(mapa==null) syncUiHandler.postDelayed(encerrarPreparoGps,(gpsWarmupDeadline-SystemClock.elapsedRealtime()).coerceAtLeast(1))
    }
    private fun estadoGps() {
        val battery=if((getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode==true) "\nEconomia de bateria ativa: ela pode atrasar a busca por satélites." else ""
        val text=texto(gpsMessage+battery+"\n\nA localização vem dos satélites e funciona sem internet. Na primeira busca, fique a céu aberto. Uma posição antiga permanece indicada como antiga, sem fingir que é atual.",15f).apply {setPadding(dp(20),dp(14),dp(20),dp(14))}
        gpsDialogStatus=text
        val dialog=AlertDialog.Builder(this).setTitle("Sinal GPS").setView(text).setPositiveButton("Fechar",null)
            .setNeutralButton("Reiniciar busca") {_,_->iniciarGps();gpsTracker?.restart()}
            .setNegativeButton("Ajustes do celular") {_,_->startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))}.create()
        dialog.setOnDismissListener {gpsDialogStatus=null};dialog.show()
    }
    private var local: Location? = null
    private var status: TextView? = null
    private var telaAtual = "inicio"
    private var fotoPendente: String? = null
    private var fotosFormulario = mutableListOf<String>()
    private var atualizarFotosFormulario: (() -> Unit)? = null
    private var imagemPendente: File? = null
    private var pecaRascunho: JSONObject? = null
    private var atualizarFotosPeca: (() -> Unit)? = null
    private var fotoCameraPeca: File? = null
    private fun todosRegistros(key:String):JSONArray = synchronized(teamStore?.lock ?: this) {
        val prefs=getSharedPreferences(if(key=="movimentos") "controle_colheita" else "registros_v3",0)
        val array = try { JSONArray(prefs.getString(key,"[]")) } catch(_:Exception) {JSONArray()}
        var assigned = false
        for (i in 0 until array.length()) {
            val record = array.optJSONObject(i) ?: continue
            if (record.optString("id").isBlank()) { record.put("id", if(MaintenanceRecords.isEquipment(record)) MaintenanceRecords.equipmentId(record.optString("equipamento")) else java.util.UUID.randomUUID().toString()); assigned = true }
        }
        if (assigned) prefs.edit().putString(key,array.toString()).commit()
        for (i in 0 until array.length()) array.optJSONObject(i)?.let { record ->
            record.put("__syncBase", teamSync?.baseRevision(key, record.optString("id")) ?: 0L)
        }
        array
    }
    private fun dados(key:String):JSONArray {
        val all=todosRegistros(key)
        return if(key=="pendencias") MaintenanceRecords.issues(all) else RecordArchive.active(all)
    }
    private fun colocarRegistro(array: JSONArray, index: Int, record: JSONObject): Boolean {
        if (record.optString("id").isBlank()) record.put("id", java.util.UUID.randomUUID().toString())
        if (index < 0) { array.put(record); return true }
        for (i in 0 until array.length()) if (array.optJSONObject(i)?.optString("id") == record.optString("id")) {
            array.put(i, record); return true
        }
        val copy = File(filesDir, "conflitos/rascunho_${System.currentTimeMillis()}.json")
        copy.parentFile?.mkdirs(); copy.writeText(record.toString(2))
        Toast.makeText(this, "Este registro foi removido em outro aparelho. Seu rascunho foi preservado.", Toast.LENGTH_LONG).show()
        return false
    }
    private fun guardar(key: String, arr: JSONArray) {
        synchronized(teamStore?.lock ?: this) {
            val prefs = getSharedPreferences(if(key=="movimentos") "controle_colheita" else "registros_v3", 0)
            val old = try { JSONArray(prefs.getString(key, "[]")) } catch (_: Exception) { JSONArray() }
            val value = if (key == "pendencias") {
                MaintenanceRecords.merge(arr, old)
            } else RecordArchive.merge(arr,old)
            val audited=RecordEdits.stamp(old,value,teamAccess?.uid.orEmpty(),teamAccess?.profile?.get("nome")?.toString().orEmpty(),archiveDate())
            prefs.edit().putString(key, audited.toString()).apply()
            syncMessage="Salvo neste celular • aguardando verificação do envio"
            syncLabel?.text="● ${DashboardUi.status(syncMessage)}"
        }
    }
    private fun comRegistroAtual(group: String, id: String, action: (Int) -> Unit) {
        pausarSincronizacao()
        val current = dados(group)
        val index = (0 until current.length()).firstOrNull { current.optJSONObject(it)?.optString("id") == id }
        if (index != null) action(index) else {
            teamSync?.available(hasWindowFocus() && mapa == null)
            Toast.makeText(this, "Este registro foi removido em outro aparelho.", Toast.LENGTH_LONG).show()
            refreshList?.invoke()
        }
    }
    private fun exigirEdicao(group: String, record: JSONObject?): Boolean {
        if (record != null && RecordArchive.archived(record)) {
            Toast.makeText(this, "Registro excluído: restaure antes de editar. Somente o gestor pode restaurar.", Toast.LENGTH_LONG).show()
            return false
        }
        if (record == null || teamSync?.canEdit(group, record.optString("id")) != false) return true
        teamSync?.available(hasWindowFocus() && mapa == null)
        Toast.makeText(this, "Somente o autor ou o supervisor pode alterar este registro.", Toast.LENGTH_LONG).show()
        return false
    }
    private fun mostrarFotos(record: JSONObject) {
        mostrarFotosRegistro(record,"pendencias")
    }
    private fun mostrarFotosRegistro(record:JSONObject,group:String) {
        val photos = fotosPendencia(record)
        if (photos.isEmpty()) { Toast.makeText(this, "As fotos são compartilhadas separadamente. Peça ao autor para enviá-las.", Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this).setTitle("Fotos").setItems(photos.indices.map { "Foto ${it + 1}" }.toTypedArray()) { _, index ->
            mostrarFotoRegistro(record,group,photos[index])
        }.show()
    }
    private fun mostrarFotoRegistro(record:JSONObject,group:String,file:File) {
        try {
            val bitmap=PhotoMarkup.decode(PhotoMarkup.checked(filesDir,file),1400)
            val image=ImageView(this).apply {setImageBitmap(bitmap);adjustViewBounds=true;contentDescription="Foto do registro"}
            val dialog=AlertDialog.Builder(this).setView(ScrollView(this).apply {addView(image)}).setPositiveButton("Fechar",null)
            val editable=PhotoMarkup.attached(record,file.path)&&!RecordArchive.archived(record)&&teamSync?.canEdit(group,record.optString("id"))!=false&&(!PartsRecords.isPart(record)||podeEditarPeca(record))
            if(editable) dialog.setNegativeButton("Marcar foto") {_,_->
                if(!exigirEdicao(group,record)) return@setNegativeButton
                pausarSincronizacao()
                photoEditTarget=JSONObject().put("uid",teamAccess!!.uid).put("team",teamStore!!.team).put("group",group).put("id",record.optString("id")).put("source",file.path)
                startActivityForResult(Intent(this,PhotoMarkupActivity::class.java).putExtra("uid",teamAccess!!.uid).putExtra("team",teamStore!!.team).putExtra("photo",file.path),8810)
            }
            val original=PhotoMarkup.open(filesDir,file).original
            if(original.canonicalPath!=file.canonicalPath) dialog.setNeutralButton("Ver original") {_,_->mostrarFotoRegistro(record,group,original)}
            dialog.create().apply {setOnDismissListener {image.setImageDrawable(null);bitmap.recycle()};show()}
        } catch(_:Exception) {Toast.makeText(this,"Esta foto não está disponível neste celular.",Toast.LENGTH_LONG).show()}
        catch(_:OutOfMemoryError) {Toast.makeText(this,"Memória insuficiente para abrir a foto.",Toast.LENGTH_LONG).show()}
    }
    private fun processarFotoMarcada() {
        val target=photoEditTarget?:return;val result=photoEditResult?:return
        if(teamStore==null||teamAccess==null||!acessoConfirmado) return
        photoEditResult=null;photoEditTarget=null
        if(target.optString("uid")!=teamAccess?.uid||target.optString("team")!=teamStore?.team) return
        try {
            val group=target.getString("group");val id=target.getString("id")
            val changed=PhotoMarkup.checked(filesDir,File(result.getStringExtra("markedPhoto").orEmpty()))
            val source=target.getString("source")
            require(result.getStringExtra("sourcePhoto")==source)
            synchronized(teamStore!!.lock) {
                val all=if(group=="pendencias") maintenanceCatalog() else todosRegistros(group)
                val index=(0 until all.length()).firstOrNull {all.optJSONObject(it)?.optString("id")==id}?:error("Registro indisponível")
                val row=all.getJSONObject(index)
                require(!RecordArchive.archived(row)&&exigirEdicao(group,row)&&(!PartsRecords.isPart(row)||podeEditarPeca(row)))
                val updated=PhotoMarkup.replace(row,source,changed.path)
                updated.put("__syncBase",teamSync?.baseRevision(group,id)?:0L);all.put(index,updated)
                if(group=="pendencias") guardarCatalogoManutencao(all) else guardar(group,all)
                if(group=="estoques_salvos"&&progresso().optString("id")==id) getSharedPreferences("controle_colheita",0).edit().putString("progresso",updated.toString()).commit()
            }
            Toast.makeText(this,"Foto marcada salva. A original foi preservada.",Toast.LENGTH_LONG).show()
            when(group) {"pendencias"->if(PartsRecords.isPart(FieldReports.rows(maintenanceCatalog()).first {it.optString("id")==id})) pecas() else pendencias();"ocorrencias_campo"->ocorrenciasCampo();ShiftReports.GROUP->relatoriosTurno();else->estoque()}
        } catch(_:Exception) {Toast.makeText(this,"A foto marcada foi preservada neste aparelho, mas o registro mudou. Abra o registro e tente novamente.",Toast.LENGTH_LONG).show()}
    }
    private fun remover(key: String, index: Int, retorno: () -> Unit) {
        pausarSincronizacao()
        if (!exigirGestor()) return
        val selected = dados(key).optJSONObject(index) ?: return
        if (!exigirEdicao(key, selected)) return
        AlertDialog.Builder(this).setTitle(if (key == "pendencias") "Excluir pendência?" else "Excluir registro?")
            .setMessage(if (key == "pendencias")
                "Equipamento ${selected.optString("equipamento")}\n${selected.optString("descricao")}\n\nA pendência sairá da lista ativa e permanecerá no histórico, com suas informações e fotos deste aparelho. O equipamento continuará cadastrado."
                else "O registro sairá da lista ativa e permanecerá em Registros excluídos, com seus dados e fotos deste aparelho. Somente o gestor pode restaurar.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Excluir") { _, _ ->
                if(!exigirGestor()) return@setPositiveButton
                val atual = dados(key)
                val registro = (0 until atual.length()).mapNotNull { atual.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == selected.optString("id") }
                if (registro == null) { retorno(); return@setPositiveButton }
                if (!exigirEdicao(key, registro)) return@setPositiveButton
                val novo = JSONArray()
                for (i in 0 until atual.length()) {
                    val item = atual.optJSONObject(i) ?: continue
                    if (item.optString("id") != selected.optString("id")) novo.put(item)
                    else novo.put(arquivarManutencao(item))
                }
                guardar(key, novo)
                retorno()
            }.show()
    }
    private fun campo(hintTexto: String, valor: String = "") = EditText(this).apply {AppTheme.field(this)

        hint = hintTexto
        setText(valor)
        setSingleLine(false)
    }
    private fun escolherFonteFoto(target:Int) {
        AlertDialog.Builder(this).setTitle("Adicionar foto").setItems(arrayOf("Tirar foto agora","Escolher da galeria")) {_,option->
            if(option==0) tirarFoto(target) else startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                type="image/*";if(target==307) putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
            },target)
        }.setNegativeButton("Cancelar",null).show()
    }
    private fun tirarFoto(target:Int) {
        val access=teamAccess?:return;val store=teamStore?:return
        if(!acessoConfirmado) return
        if(target==307&&fotosFormulario.size>=12) {Toast.makeText(this,"Limite de 12 fotos por registro.",Toast.LENGTH_LONG).show();return}
        salvarRascunhoAtivo?.invoke()
        try {
            val intent=PhotoCapture.create(this,store.files,access.uid,store.team,target,
                if(target in setOf(306,307)&&salvarRascunhoAtivo!=null) activeDraftKey else "",fotoPendente.orEmpty())
            startActivityForResult(intent,PhotoCapture.REQUEST)
        } catch(_:android.content.ActivityNotFoundException) {PhotoCapture.complete(this,false);Toast.makeText(this,"Não há câmera disponível neste aparelho.",Toast.LENGTH_LONG).show()}
        catch(_:Exception) {Toast.makeText(this,"Não foi possível abrir a câmera. O rascunho foi preservado.",Toast.LENGTH_LONG).show()}
    }
    private fun processarFotoCamera() {
        val pending=PhotoCapture.pending(applicationContext)?:return
        val access=teamAccess?:return;val store=teamStore?:return
        if(!pending.completed||!acessoConfirmado||pending.uid!=access.uid||pending.team!=store.team) return
        if(!pending.file.canonicalPath.startsWith(store.files.canonicalPath+File.separator)) {PhotoCapture.clear(this);return}
        if(!pending.file.isFile||pending.file.length()==0L) {PhotoCapture.clear(this);return}
        try {
            val uri=androidx.core.content.FileProvider.getUriForFile(this,"$packageName.files",pending.file)
            val file=PhotoFiles.importImage(this,uri,File(store.files,"fotos/foto_${java.util.UUID.randomUUID()}.jpg"))
            if(pending.target in setOf(306,307)) {
                if(pending.draft.isNotBlank()) {
                    val draft=rascunhos().read(pending.draft)?:JSONObject()
                    if(pending.target==306) draft.put("fotoEstoque",file.path)
                    else {val photos=draft.optJSONArray("fotos")?:JSONArray();photos.put(file.path);draft.put("fotos",photos)}
                    rascunhos().write(pending.draft,draft)
                }
                if(pending.draft==activeDraftKey&&pending.target==306&&receberFotoEstoque!=null) receberFotoEstoque?.invoke(file)
                else if(pending.draft==activeDraftKey&&pending.target==307&&atualizarFotosFormulario!=null) {
                    fotosFormulario.add(file.path);atualizarFotosFormulario?.invoke()
                } else Toast.makeText(this,"Foto guardada no rascunho e em Fotos.",Toast.LENGTH_LONG).show()
            } else if(pending.target in setOf(301,309)) {
                val group=if(pending.target==301) "pendencias" else "ocorrencias_campo"
                val all=dados(group);val row=FieldReports.rows(all).firstOrNull {it.optString("id")==pending.record}
                if(row!=null&&exigirEdicao(group,row)) {
                    val photos=row.optJSONArray("fotos")?:JSONArray()
                    photos.put(file.path);row.put("fotos",photos)
                    if(group=="pendencias") row.put("foto",file.path)
                    guardar(group,all)
                    if(group=="pendencias") pendencias() else ocorrenciasCampo()
                } else Toast.makeText(this,"Foto guardada em Fotos; o registro original não está disponível para edição.",Toast.LENGTH_LONG).show()
            }
            PhotoCapture.clear(this);pending.file.delete()
            if(pending.target==310) {galeriaFotos();verFotoPessoal(file)}
        } catch(_:Exception) {Toast.makeText(this,"A foto original ficou guardada. Não foi possível anexá-la agora.",Toast.LENGTH_LONG).show()}
    }
    private fun galeriaFotos()=galeriaFotos(false)
    private fun galeriaFotos(lixeira:Boolean) {
        val column=pagina(if(lixeira) "Fotos excluídas" else "Fotos",parent={if(lixeira) galeriaFotos() else inicio()})
        themeScreen={galeriaFotos(lixeira)};refreshList={galeriaFotos(lixeira)};relatorioAtual=null
        val library=PhotoLibrary(filesDir,teamStore!!.prefs("galeria_fotos"))
        if(!lixeira) column.addView(botao("Tirar foto agora",true) {tirarFoto(310)})
        val photos=library.photos(lixeira)
        if(photos.isEmpty()) column.addView(texto(if(lixeira) "A lixeira está vazia." else "Suas fotos tiradas aqui ficam neste celular. Você escolhe quando e para quem enviar.",15f))
        for(file in photos) column.addView(cartao(java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",Locale("pt","BR")).format(java.util.Date(file.lastModified())),
            if(lixeira) "Toque para ver ou restaurar" else "Toque para ver, enviar ou excluir") {verFotoPessoal(file)})
        if(!lixeira&&library.photos(true).isNotEmpty()) column.addView(botao("Lixeira de fotos") {galeriaFotos(true)})
    }
    private fun verFotoPessoal(file:File) {
        val session=chaveSessao()
        val library=PhotoLibrary(filesDir,teamStore!!.prefs("galeria_fotos"))
        val excluded=try {library.trashed(file)} catch(_:Exception) {return}
        val bitmap=StockShareFiles.decode(file,1200)
        val image=ImageView(this).apply {setImageBitmap(bitmap);adjustViewBounds=true}
        val builder=AlertDialog.Builder(this).setTitle(if(excluded) "Foto excluída" else "Foto").setView(ScrollView(this).apply {addView(image)}).setNegativeButton("Fechar",null)
        if(!excluded) builder.setPositiveButton("Enviar") {_,_->
            if(chaveSessao()!=session||!acessoConfirmado) return@setPositiveButton
            val uri=androidx.core.content.FileProvider.getUriForFile(this,"$packageName.files",file)
            val intent=Intent(Intent.ACTION_SEND).apply {type="image/jpeg";putExtra(Intent.EXTRA_STREAM,uri);clipData=ClipData.newUri(contentResolver,"Foto",uri);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            SharePreview.review(this,intent,{acessoConfirmado&&chaveSessao()==session}) {startActivity(Intent.createChooser(intent,"Enviar foto"))}
        }
        builder.setNeutralButton(if(excluded) "Restaurar" else "Excluir") {_,_->
            if(chaveSessao()!=session||!acessoConfirmado) return@setNeutralButton
            if(excluded) {
                try {library.setTrashed(file,false);galeriaFotos(true)} catch(_:Exception) {Toast.makeText(this,"Não foi possível restaurar a foto.",Toast.LENGTH_LONG).show()}
            } else AlertDialog.Builder(this).setTitle("Excluir esta foto?")
                .setMessage("Ela sairá da galeria e poderá ser restaurada na lixeira. Fotos já anexadas a pendências, estoques e outros registros serão mantidas.")
                .setNegativeButton("Cancelar",null).setPositiveButton("Excluir") {_,_->
                    if(chaveSessao()!=session||!acessoConfirmado) return@setPositiveButton
                    try {library.setTrashed(file,true);galeriaFotos()} catch(_:Exception) {Toast.makeText(this,"Não foi possível excluir a foto.",Toast.LENGTH_LONG).show()}
                }.show()
        }
        val dialog=builder.create();dialog.setOnDismissListener {image.setImageDrawable(null);bitmap?.recycle()};dialog.show()
    }

    private fun tratarResultadoFoto(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        if (requestCode == 304) {
            val destino = data?.data ?: return
            val origem = imagemPendente ?: return
            try {
                contentResolver.openOutputStream(destino)?.use { out -> origem.inputStream().use { it.copyTo(out) } }
                Toast.makeText(this, "Imagem salva e pronta para compartilhar", Toast.LENGTH_LONG).show()
            } catch (_: Exception) { Toast.makeText(this, "Erro ao salvar imagem", Toast.LENGTH_LONG).show() }
            imagemPendente = null
            return
        }
        if (requestCode == 306) {
            val receive=receberFotoEstoque?:return
            val uri = data?.data ?: return
            try {
                val destino = File(filesDir, "foto_estoque_${System.currentTimeMillis()}.jpg")
                PhotoFiles.importImage(this,uri,destino)
                val nomeFoto = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
                } ?: "Foto do estoque.jpg"
                getSharedPreferences("controle_colheita", 0).edit()
                    .putString("nome_foto_estoque", nomeFoto).apply()
                receive(destino)
                Toast.makeText(this, "Foto anexada ao estoque", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Erro ao anexar foto: ${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == 307 || requestCode == 308) {
            try {
                if (requestCode == 307) {
                    val uris = mutableListOf<android.net.Uri>()
                    data?.clipData?.let { clips -> for (i in 0 until clips.itemCount) uris.add(clips.getItemAt(i).uri) }
                    if (uris.isEmpty()) data?.data?.let { uris.add(it) }
                    if(uris.size>12-fotosFormulario.size) Toast.makeText(this,"Até 12 fotos por registro. As primeiras serão anexadas.",Toast.LENGTH_LONG).show()
                    for (uri in uris.take((12-fotosFormulario.size).coerceAtLeast(0))) {
                        val arquivo = File(filesDir, "pendencia_foto_${System.currentTimeMillis()}_${fotosFormulario.size}.jpg")
                        PhotoFiles.importImage(this,uri,arquivo)
                        if (arquivo.length() > 0) fotosFormulario.add(arquivo.absolutePath)
                    }
                } else {
                    val miniatura = data?.extras?.get("data") as? Bitmap
                    if (miniatura != null) {
                        val arquivo = File(filesDir, "pendencia_camera_${System.currentTimeMillis()}.jpg")
                        arquivo.outputStream().use { miniatura.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                        fotosFormulario.add(arquivo.absolutePath)
                    }
                }
                atualizarFotosFormulario?.invoke()
            } catch (e: Exception) { Toast.makeText(this, "Erro na foto: ${e.message}", Toast.LENGTH_LONG).show() }
            return
        }
        if (requestCode == 309) {
            val uri = data?.data ?: return
            val id = fotoPendente ?: return
            try {
                val arquivo = File(filesDir, "campo_${System.currentTimeMillis()}.jpg")
                PhotoFiles.importImage(this,uri,arquivo)
                val arr = dados("ocorrencias_campo")
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (obj.optString("id") == id) {
                        val fotos = obj.optJSONArray("fotos") ?: JSONArray()
                        fotos.put(arquivo.absolutePath)
                        obj.put("fotos", fotos)
                        break
                    }
                }
                guardar("ocorrencias_campo", arr)
                ocorrenciasCampo()
            } catch (e: Exception) { Toast.makeText(this, "Erro ao anexar foto: ${e.message}", Toast.LENGTH_LONG).show() }
            return
        }
        if (requestCode == 301) {
            val uri = data?.data ?: return
            val id = fotoPendente ?: return
            try {
                val arquivo = File(filesDir, "pendencia_${id}_${System.currentTimeMillis()}.jpg")
                PhotoFiles.importImage(this,uri,arquivo)
                val arr = dados("pendencias")
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    if (item.optString("id") == id) {
                        if (!exigirEdicao("pendencias", item)) { fotoPendente = null; pendencias(); return }
                        val fotos = item.optJSONArray("fotos") ?: JSONArray().also { lista ->
                            val anterior = item.optString("foto")
                            if (anterior.isNotBlank()) lista.put(anterior)
                        }
                        fotos.put(arquivo.absolutePath)
                        item.put("fotos", fotos)
                        item.put("foto", arquivo.absolutePath)
                        break
                    }
                }
                guardar("pendencias", arr)
                pendencias()
            } catch (_: Exception) { Toast.makeText(this, "Não foi possível salvar a foto", Toast.LENGTH_LONG).show() }
        }
    }


    private fun exportarBackup() {
        if (!exigirGestor()) return
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "Copia-de-seguranca.zip")
        }, 305)
    }

    private fun escreverBackup(destino: Uri) {
        val preferencias = TeamPolicy.preferences.toList()
        val indices = JSONObject().put("_equipeId", teamStore!!.team).put("_ambiente", BetaWorkspace.ID)
        val tipos = JSONObject()
        for (nome in preferencias) {
            val dados = JSONObject()
            val tiposGrupo = JSONObject()
            for ((chave, valor) in getSharedPreferences(nome, 0).all) {
                dados.put(chave, teamStore!!.encode(valor?.toString() ?: ""))
                tiposGrupo.put(chave, when (valor) { is Boolean -> "Boolean"; is Int -> "Int"; is Long -> "Long"; is Float -> "Float"; else -> "String" })
            }
            indices.put(nome, dados)
            tipos.put(nome, tiposGrupo)
        }
        indices.put("_tipos", tipos)
        val saida = contentResolver.openOutputStream(destino)
            ?: throw IOException("Destino indisponível")
        ZipOutputStream(saida).use { zip ->
            zip.putNextEntry(ZipEntry("preferencias.json"))
            zip.write(indices.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            val raiz = filesDir.canonicalFile
            raiz.walkTopDown().filter { it.isFile }.forEach { arquivo ->
                val relativo = arquivo.relativeTo(raiz).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry("arquivos/" + relativo))
                arquivo.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }


    private fun solicitarRestauracaoBackup() {
        if (!exigirGestor()) return
        AlertDialog.Builder(this)
            .setTitle("Restaurar cópia de segurança")
            .setMessage("Os dados atuais poderão ser substituídos. Faça um backup antes de continuar.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Escolher ZIP") { _, _ ->
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                }, 310)
            }.show()
    }

    private fun restaurarBackupZip(origem: Uri) {
        val preferenciasPermitidas = TeamPolicy.preferences
        val pastaTemp = File(cacheDir, "restauracao_${System.currentTimeMillis()}")
        if (!pastaTemp.mkdirs()) throw IOException("Não foi possível preparar restauração")
        try {
            var indices: JSONObject? = null
            var total = 0L
            val arquivos = mutableListOf<Pair<File, String>>()
            contentResolver.openInputStream(origem)?.use { entrada ->
                java.util.zip.ZipInputStream(entrada).use { zip ->
                    while (true) {
                        val item = zip.nextEntry ?: break
                        if (item.isDirectory) { zip.closeEntry(); continue }
                        val nome = item.name
                        if (nome != "preferencias.json" && !nome.startsWith("arquivos/"))
                            throw IOException("Arquivo ZIP incompatível")
                        if (nome.startsWith("arquivos/") && nome.removePrefix("arquivos/").isBlank())
                            throw IOException("Nome de arquivo inválido")
                        val destino = File(pastaTemp, nome).canonicalFile
                        if (!destino.path.startsWith(pastaTemp.canonicalPath + File.separator))
                            throw IOException("Caminho inválido no ZIP")
                        destino.parentFile?.mkdirs()
                        destino.outputStream().use { saida ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val lidos = zip.read(buffer)
                                if (lidos < 0) break
                                total += lidos
                                if (total > 300L * 1024 * 1024)
                                    throw IOException("Backup excede 300 MB")
                                saida.write(buffer, 0, lidos)
                            }
                        }
                        if (nome == "preferencias.json")
                            indices = JSONObject(destino.readText(Charsets.UTF_8))
                        else arquivos.add(destino to nome.removePrefix("arquivos/"))
                        zip.closeEntry()
                    }
                }
            } ?: throw IOException("Não foi possível abrir o backup")
            val json = indices ?: throw IOException("Preferências não encontradas no backup")
            require(json.optString("_ambiente") == BetaWorkspace.ID) {"Este backup pertence a outro aplicativo. Os dados atuais foram preservados."}
            val originalTeam = json.optString("_equipeId")
            if (originalTeam.isNotBlank() && originalTeam != teamStore!!.team) throw IOException("Este backup pertence a outra frente e turno.")
            if (originalTeam.isBlank() && teamAccess?.primary != true) throw IOException("Somente o administrador pode atribuir dados antigos sem equipe.")
            mapa?.salvar(); mapa = null
            teamSync?.stop(); teamSync = null
            for (nome in preferenciasPermitidas) {
                val objeto = json.optJSONObject(nome) ?: continue
                val editor = getSharedPreferences(nome, 0).edit()
                editor.clear()
                val chaves = objeto.keys()
                while (chaves.hasNext()) {
                    val chave = chaves.next()
                    val valor = if (originalTeam.isBlank()) teamStore!!.decodeLegacy(objeto.optString(chave)) else teamStore!!.decode(objeto.optString(chave))
                    // Os backups anteriores guardam todos os valores como texto.
                    val atual = getSharedPreferences(nome, 0).all[chave]
                    val type = json.optJSONObject("_tipos")?.optJSONObject(nome)?.optString(chave).orEmpty().ifBlank {
                        when (atual) { is Boolean -> "Boolean"; is Int -> "Int"; is Long -> "Long"; is Float -> "Float"; else -> "String" }
                    }
                    when (type) {
                        "Boolean" -> editor.putBoolean(chave, valor.toBoolean())
                        "Int" -> editor.putInt(chave, valor.toIntOrNull() ?: 0)
                        "Long" -> editor.putLong(chave, valor.toLongOrNull() ?: 0L)
                        "Float" -> editor.putFloat(chave, valor.toFloatOrNull() ?: 0f)
                        else -> editor.putString(chave, valor)
                    }
                }
                if (!editor.commit()) throw IOException("Falha ao restaurar preferências")
            }
            for ((arquivo, relativo) in arquivos) {
                val destino = File(filesDir, relativo).canonicalFile
                if (!destino.path.startsWith(filesDir.canonicalPath + File.separator))
                    throw IOException("Destino inválido")
                destino.parentFile?.mkdirs()
                arquivo.copyTo(destino, overwrite = true)
            }
        } finally {
            pastaTemp.deleteRecursively()
            if (teamSync == null && teamAccess != null && teamStore != null) openTeam(teamAccess!!, teamStore!!.team)
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun texto(s: String, size: Float = 15f, color:Int=palette.text) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER_VERTICAL
            setLineSpacing(dp(2).toFloat(),1f)
        }

    private fun botao(s: String, primary:Boolean=false, acao: () -> Unit) =
        Button(this).apply {
            text=s;AppTheme.action(this,primary)
            setOnClickListener { acao() }
        }

    /** Secondary actions wrap into a vertical list on narrow screens or larger text. */
    private fun acoes(coluna:LinearLayout,vararg actions:Pair<String,()->Unit>) {
        val stack=resources.configuration.screenWidthDp<360||resources.configuration.fontScale>=1.3f
        for(chunk in actions.toList().chunked(if(stack) 1 else 2)) {
            val row=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;isBaselineAligned=false;tag="acoesFerramenta"}
            chunk.forEachIndexed {index,action->
                row.addView(botao(action.first,acao=action.second),LinearLayout.LayoutParams(0,-1,1f).apply {if(index>0) marginStart=dp(10)})
            }
            coluna.addView(row,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10);bottomMargin=dp(2)})
        }
    }

    private fun atalhos(coluna:LinearLayout,vararg actions:Triple<String,FieldIcon,()->Unit>) {
        val stack=resources.configuration.screenWidthDp<360||resources.configuration.fontScale>=1.3f
        for(chunk in actions.toList().chunked(if(stack) 1 else 2)) {
            val row=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;isBaselineAligned=false;tag="atalhosFerramenta"}
            chunk.forEachIndexed {index,action->
                val button=botao(action.first,acao=action.third).apply {
                    minHeight=dp(88);minimumHeight=dp(88)
                    setCompoundDrawables(null,FieldIconDrawable(this@MainActivity,action.second,palette.accent).apply {setBounds(0,0,dp(28),dp(28))},null,null)
                    compoundDrawablePadding=dp(8)
                }
                row.addView(button,LinearLayout.LayoutParams(0,-1,1f).apply {if(index>0) marginStart=dp(10)})
            }
            if(chunk.size==1&&!stack) row.addView(View(this),LinearLayout.LayoutParams(0,-1,1f).apply {marginStart=dp(10)})
            coluna.addView(row,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        }
    }

    private fun secao(titulo:String)=texto(titulo,14f,palette.muted).apply {
        setTypeface(null,Typeface.BOLD);setPadding(0,dp(20),0,dp(4))
    }

    private fun botaoVoltar(acao: () -> Unit): View =
        TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = "Voltar"
            background = GradientDrawable().apply {
                setColor(0xFF173F2D.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF279965.toInt())
            }
            elevation = dp(2).toFloat()
            setOnClickListener { acao() }
        }

    private fun apresentacao() {
        val base = tela()
        base.setBackgroundColor(0xFF071810.toInt())
        val imagem = ImageView(this).apply {
            setImageResource(R.drawable.splash_dm_agro)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "DM AGRO - ${BetaWorkspace.SUBTITLE} - Desenvolvido por Diego Machado"
        }
        base.addView(imagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(base)
        base.requestApplyInsets()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed) inicio()
        }, 2000L)
    }

    private fun redondo(s: String, acao: () -> Unit) =
        TextView(this).apply {
            text = s
            textSize = 29f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(verde)
            }
            elevation = dp(7).toFloat()
            setOnClickListener { acao() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FrontCatalog.load(applicationContext)
        FrontCatalog.refresh(applicationContext)
        photoEditTarget=savedInstanceState?.getString("photoEditTarget")?.let {try {JSONObject(it)} catch(_:Exception) {null}}
        AppTheme.apply(this)
        renderedNight=AppTheme.night(this)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        }
        carregarPermissoes()
    }
    override fun onSaveInstanceState(outState:Bundle) {
        salvarRascunhoAtivo?.invoke()
        photoEditTarget?.let {outState.putString("photoEditTarget",it.toString())}
        super.onSaveInstanceState(outState)
    }
    override fun onResume() {
        super.onResume()
        foregroundGps=true
        gpsWarmupDeadline=SystemClock.elapsedRealtime()+120_000
        prepararGps()
        syncUiHandler.removeCallbacks(verificarAcessoOffline);verificarAcessoOffline.run()
        if(isFinishing) return
        StartupUpdates.resume(this)
        if (mapa != null) iniciarGps(solicitarPermissao = false)
        if(acessoConfirmado&&teamStore!=null) {
            if(renderedNight!=AppTheme.night(this)) {AppTheme.apply(this);renderedNight=AppTheme.night(this);themeScreen();return}
            if(salvarRascunhoAtivo==null) {if(telaAtual=="inicio") inicio() else if(telaAtual=="caminhoes") caminhoes()}
        }
    }

    private fun tela(): FrameLayout =
        FrameLayout(this).apply {
            setBackgroundColor(palette.background)
            setOnApplyWindowInsetsListener { v, ins ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = ins.getInsets(
                        WindowInsets.Type.statusBars() or
                        WindowInsets.Type.navigationBars() or
                        WindowInsets.Type.displayCutout()
                    )
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(
                        ins.systemWindowInsetLeft,
                        ins.systemWindowInsetTop,
                        ins.systemWindowInsetRight,
                        ins.systemWindowInsetBottom
                    )
                }
                ins
            }
            raiz = this
        }

    private fun pasta() =
        File(filesDir, "mapas").apply { mkdirs() }

    private fun prefs() =
        getSharedPreferences("mapas", 0)

    private fun arquivos() =
        pasta().listFiles()
            ?.filter { it.extension.equals("pdf", true) && prefs().contains(it.nameWithoutExtension) }
            ?.sortedBy { it.name }
            ?: emptyList()

    private fun nome(id: String) =
        prefs().getString(id, "Mapa PDF") ?: "Mapa PDF"

    private fun escolherTema() {
        AppTheme.choose(this) {renderedNight=AppTheme.night(this);themeScreen()}
    }

    private fun campoBusca(hintText:String,value:String,onChange:(String)->Unit):EditText = EditText(this).apply {AppTheme.field(this)

        hint=hintText;contentDescription=hintText;setSingleLine(true);textSize=16f
        setTextColor(palette.text);setHintTextColor(palette.muted);setPadding(dp(14),dp(12),dp(14),dp(12));minimumHeight=dp(48)
        background=GradientDrawable().apply {setColor(palette.surface);cornerRadius=dp(12).toFloat();setStroke(dp(1),palette.border)}
        inputType=android.text.InputType.TYPE_CLASS_TEXT;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        setText(value)
        addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(text:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun afterTextChanged(text:android.text.Editable?) {}
            override fun onTextChanged(text:CharSequence?,start:Int,before:Int,count:Int) {onChange(text.toString())}
        })
    }

    private fun cartao(titulo: String, subtitulo: String, acao: () -> Unit): View {
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(palette.surface)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1).coerceAtLeast(1),palette.border)
            }
            isFocusable=true;minimumHeight=dp(72)
            setOnClickListener { acao() }
        }
        caixa.addView(texto(titulo,17f,palette.text).apply {setTypeface(null,Typeface.BOLD)})
        caixa.addView(texto(subtitulo,14f,palette.muted).apply {setPadding(0,dp(5),0,0)})
        return caixa
    }

    private fun compartilharRelatorio(report:FieldReport) {
        val store=teamStore?:return;val uid=teamAccess?.uid?:return
        FieldReportSharing.share(this,report,store.cache) {
            acessoConfirmado&&teamStore?.team==store.team&&teamAccess?.uid==uid
        }
    }
    private fun compartilharRelatorioPdf(report:FieldReport) {
        val store=teamStore?:return;val uid=teamAccess?.uid?:return
        FieldReportSharing.sharePdf(this,report,store.cache) {
            acessoConfirmado&&teamStore?.team==store.team&&teamAccess?.uid==uid
        }
    }
    private fun relatorioGrupo(title:String,group:String,records:List<JSONObject>,period:String=""):FieldReport {
        val root=filesDir.canonicalPath+File.separator
        val pictures=records.flatMap {item->
            val paths=mutableListOf<String>()
            item.optJSONArray("fotos")?.let {photos->for(i in 0 until photos.length()) paths.add(photos.optString(i))}
            for(key in listOf("foto","fotoEstoque")) item.optString(key).takeIf {it.isNotBlank()}?.let(paths::add)
            paths.distinct().mapNotNull {path->
                val file=File(path)
                if(file.isFile&&file.canonicalPath.startsWith(root)) ReportPicture(file,RecordArchive.title(group,item)) else null
            }
        }
        return FieldReport(title,TeamPolicy.label(teamStore!!.team),period,listOf(FieldReports.group(title,group,records)),pictures)
    }
    private fun secoesOrdens(mapId:String?=null):ReportSection {
        val orders=getSharedPreferences("ordens_servico",0);val plots=getSharedPreferences("talhoes_por_os",0)
        val rows=orders.all.keys.filter {mapId==null||it==mapId}.sortedBy {nome(it)}.flatMap {id->
            val values=try {JSONArray(orders.getString(id,"[]"))} catch(_:Exception) {JSONArray()}
            (0 until values.length()).map {i->val number=values.optString(i);listOf(nome(id),number,plots.getString(id+"_"+number,"").orEmpty())}
        }
        return ReportSection("Ordens de serviço",listOf("Mapa","O.S.","Talhões"),rows)
    }
    private fun relatorioPadrao(title:String):FieldReport? {
        fun group(key:String,filter:(JSONObject)->Boolean={true})=relatorioGrupo(title,key,FieldReports.rows(dados(key)).filter(filter))
        return when(title) {
            "Pendências de manutenção" -> {
                val catalog=maintenanceCatalog()
                val visible=MaintenanceRecords.search(catalog,buscaEquipamento)
                val numbers=visible.map {it.number}.toSet()
                val issues=MaintenanceShareData.open(catalog).filter {MaintenanceRecords.number(it.optString("equipamento")) in numbers&&(!filtroParadaChuva||it.optBoolean("paradaChuva"))}
                val summary=visible.filter {!filtroParadaChuva||issues.any {row->MaintenanceRecords.number(row.optString("equipamento"))==it.number}}
                    .map {item->listOf(item.number,issues.count {MaintenanceRecords.number(it.optString("equipamento"))==item.number}.toString(),item.completed.toString())}
                val report=relatorioGrupo(title,"pendencias",issues)
                report.copy(sections=listOf(ReportSection("Equipamentos",listOf("Equipamento","Pendências abertas","Concluídas"),summary))+report.sections)
            }
            "Histórico de pendências" -> group("pendencias") {RecordArchive.archived(it)||it.optBoolean("concluida")}
            "Peças a pedir" -> relatorioGrupo(title,"pendencias",FieldReports.rows(dadosPecas()).filter {!PartsRecords.historical(it)})
            "Histórico de peças" -> relatorioGrupo(title,"pendencias",FieldReports.rows(dadosPecas()).filter(PartsRecords::historical))
            "Registro de chuva" -> group("ocorrencias_campo",RainRecords::isRain)
            "Ocorrências de campo" -> group("ocorrencias_campo") {!RainRecords.isRain(it)&&!it.optBoolean("concluida")}
            "Histórico de ocorrências" -> group("ocorrencias_campo") {!RainRecords.isRain(it)&&it.optBoolean("concluida")}
            "Estoque de cana" -> group("estoques_salvos")
            "Histórico do estoque" -> group("historico_estoque")
            "Ordens de serviço" -> if(podeGerenciar()) FieldReport(title,TeamPolicy.label(teamStore!!.team),sections=listOf(secoesOrdens())) else null
            "Registros excluídos" -> if(podeGerenciar()) FieldReport(title,TeamPolicy.label(teamStore!!.team),sections=RecordArchive.labels.map {(key,label)->FieldReports.group(label,key,FieldReports.rows(todosRegistros(key)).filter(RecordArchive::archived))}) else null
            "Equipamentos excluídos" -> relatorioGrupo(title,"pendencias",FieldReports.rows(maintenanceCatalog()).filter {MaintenanceRecords.isEquipment(it)&&RecordArchive.archived(it)})
            else -> null
        }
    }

    private fun pagina(titulo: String, parent: () -> Unit = { inicio() }): LinearLayout {
        syncUiHandler.removeCallbacks(atualizarTurnoCaminhoes)
        renderedNight=AppTheme.night(this)
        themeScreen={inicio()}
        relatorioAtual = {relatorioPadrao(titulo)}
        compartilharImagemAtual=null
        if(titulo=="DM AGRO") relatorioAtual=null
        returnToParent = if (titulo == "DM AGRO") null else parent
        telaAtual = if (titulo == "DM AGRO") "inicio" else "pagina"
        teamSync?.available(hasWindowFocus() && mapa == null)
        refreshList = when (titulo) {
            "DM AGRO" -> ({ inicio() })
            "Pendências de manutenção" -> ({ pendencias() })
            "Pendências concluídas" -> ({ historicoPendencias() })
            "Ocorrências de campo" -> ({ ocorrenciasCampo() })
            "Histórico de ocorrências" -> ({ ocorrenciasCampo(true) })
            "Estoque de cana" -> ({ estoque() })
            else -> null
        }
        val base = tela()
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        val topo = LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(12),dp(8),dp(8),dp(8))
            background=GradientDrawable().apply {setColor(palette.header);cornerRadius=dp(16).toFloat()}
        }
        if (telaAtual != "inicio") topo.addView(
            botaoVoltar { voltarTela() },
            LinearLayout.LayoutParams(dp(46), dp(46))
        )
        if (telaAtual == "inicio") topo.addView(DashboardUi(this).brand(), LinearLayout.LayoutParams(0, -2, 1f))
        else topo.addView(texto(titulo, 22f, Color.WHITE).apply {
            setPadding(dp(10), 0, 0, 0)
            setTypeface(null,Typeface.BOLD);textSize=20f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(TextView(this).apply {
            text="?";textSize=20f;setTextColor(Color.WHITE);gravity=Gravity.CENTER;minimumWidth=dp(44);minimumHeight=dp(48)
            contentDescription="Ajuda desta tela"
            setOnClickListener {AlertDialog.Builder(this@MainActivity).setTitle("Como usar • ${if(titulo=="DM AGRO") "Início" else titulo}")
                .setMessage(ScreenHelp.text(titulo)).setPositiveButton("Entendi",null).show()}
        })
        topo.addView(TextView(this).apply {
            text = "⋮"; textSize = 26f; setTextColor(Color.WHITE)
            setPadding(dp(12), 0, dp(8), 0)
            contentDescription = "Mais opções"; minWidth = dp(48); minHeight = dp(48); gravity = Gravity.CENTER
            setOnClickListener { v -> PopupMenu(this@MainActivity, v).apply {
                val report=relatorioAtual?.invoke()
                if(report!=null&&titulo!="Estoque de cana") menu.add(0,4,0,"Compartilhar imagem").setOnMenuItemClickListener {
                    compartilharImagemAtual?.invoke() ?: relatorioAtual?.invoke()?.let(::compartilharRelatorio);true
                }
                if(report!=null&&titulo!="Estoque de cana") menu.add(0,5,1,"Enviar em PDF").setOnMenuItemClickListener {
                    compartilharRelatorioPdf(report);true
                }
                menu.add(0,1,1,"Tema do aplicativo").setOnMenuItemClickListener {escolherTema();true}
                menu.add(0,2,2,"Configurações").setOnMenuItemClickListener {configuracoes();true}
                menu.add(0,3,3,"Sair da conta").setOnMenuItemClickListener {sairDaConta();true}
                show()
            } }
        })
        coluna.addView(topo,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(8)})
        val rolagem = ScrollView(this).apply { addView(coluna) }
        base.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(base)
        base.requestApplyInsets()
        return coluna
    }

    private fun configuracoes() {
        val coluna=pagina("Configurações")
        themeScreen={configuracoes()};relatorioAtual=null
        coluna.addView(secao("Aplicativo"))
        val installed = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        coluna.addView(texto("DM AGRO $installed • Uso pessoal\n${BetaWorkspace.SUBTITLE}\nDesenvolvido por Diego Machado", 15f))
        coluna.addView(botao("Organizar início") {organizarInicio()})
        coluna.addView(botao("Verificar atualização") {startActivity(Intent(this,UpdateActivity::class.java))})
        coluna.addView(botao("Enviar sugestão ou comunicar erro") {enviarFeedback()})
        if(!BetaWorkspace.personalUse&&teamAccess?.primary==true) coluna.addView(botao("Gerenciar frentes") {catalogoFrentes()})
        if(podeGerenciar()&&BetaWorkspace.notificationsReady) coluna.addView(botao("Notificações") {startActivity(Intent(this,NotificationSettingsActivity::class.java))})
        if(podeGerenciar()) {
            coluna.addView(secao("Registros"))
            coluna.addView(botao("Registros excluídos") {registrosExcluidos()})
        }
        coluna.addView(botao("Sincronização") {syncDetails()})
        if(podeGerenciar()) coluna.addView(botao("Cópia de segurança") {
            AlertDialog.Builder(this).setTitle("Cópia de segurança").setItems(arrayOf("Exportar cópia de segurança","Restaurar cópia de segurança")) {_,index->
                if(index==0) exportarBackup() else solicitarRestauracaoBackup()
            }.setNegativeButton("Cancelar",null).show()
        })
        coluna.addView(secao("Privacidade"))
        coluna.addView(botao("Privacidade e uso dos dados") {
            AlertDialog.Builder(this).setTitle("Privacidade e uso dos dados").setView(ScrollView(this).apply {
                addView(texto(PrivacyInfo.text,15f).apply {setPadding(dp(20),dp(12),dp(20),dp(20))})
            }).setPositiveButton("Fechar",null).show()
        })
    }

    private fun inicio() {
        mapa?.salvar(); mapa = null; status = null
        prepararGps()
        val access = teamAccess ?: return
        val store = teamStore ?: return
        val ui = DashboardUi(this)
        val coluna = pagina("DM AGRO")
        themeScreen={inicio()}
        raiz?.setBackgroundColor(palette.background)
        coluna.addView(ui.text("Olá, ${DashboardUi.name(access, sessionName)}", 25f, bold = true).apply {
            setPadding(0, dp(18), 0, dp(3))
        })

        val teamPanel=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(8),0,dp(8))}
        val teamInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if(!BetaWorkspace.personalUse) teamInfo.addView(ui.text(TeamPolicy.label(store.team), 16f, bold = true))
        syncLabel = ui.text("● ${DashboardUi.status(syncMessage)}", 13f, ui.mint).also {
            it.setPadding(0, dp(7), 0, 0); it.setOnClickListener { syncDetails() }; teamInfo.addView(it)
        }
        teamPanel.addView(teamInfo, LinearLayout.LayoutParams(0, -2, 1f))
        if (!BetaWorkspace.personalUse&&access.manages) teamPanel.addView(ui.text("Trocar", 14f, ui.mint, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, 0, 0)
            contentDescription = "Trocar equipe"; setOnClickListener { chooseTeam(access) }
        })
        coluna.addView(teamPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        if(AccessRepository.offlineEntry()) coluna.addView(ui.text("Acesso offline • aprovação confirmada nas últimas 24 horas. Registros ficam neste celular até sincronizar. Aprovações de usuários exigem conexão.",13f,ui.mint).apply {setPadding(0,dp(8),0,0)})
        if (access.primary && access.profile["nome"]?.toString().isNullOrBlank()) coluna.addView(botao("Definir meu nome") { definirNome() })
        val summary=OperationalIndicators.build(maintenanceCatalog(),if(access.manages) listaEstoques() else JSONArray(),dados("ocorrencias_campo"))
        val metrics=mutableListOf(
            DashboardUi.Metric("Equipamentos",summary.equipment.toString(),"Cadastrados nos meus registros") {pendencias()},
            DashboardUi.Metric("Pendências",summary.pending.toString(),"${summary.urgent} ${if(summary.urgent==1) "urgente" else "urgentes"} em aberto") {pendencias()}
        )
        if(access.manages) {
            metrics.add(DashboardUi.Metric("Estoque restante",summary.stockArea?.let {"${OperationalIndicators.label(it)} ha"}?:"—",
                if(summary.numericLots==0) "Sem área numérica informada" else "${summary.numericLots} ${if(summary.numericLots==1) "lote" else "lotes"} com área informada") {estoque()})
            metrics.add(DashboardUi.Metric("Produtividade",summary.weightedYield?.let {"${OperationalIndicators.label(it)} t/ha"}?:"—",
                if(summary.comparableLots==0) "Sem dados para calcular" else "Ponderada pela área dos lotes") {indicadores()})
        }

        val verse=DailyVerse.forDate()
        val overview=LinearLayout(this).apply {orientation=if(resources.configuration.fontScale>=1.45f||resources.configuration.screenWidthDp<360) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL;isBaselineAligned=false}
        val weather=WeatherActivity.homeCard(this,store.team)
        val reading=ui.panel {
            AlertDialog.Builder(this).setTitle("Versículo do dia • ${verse.reference}").setMessage(verse.text).setPositiveButton("Fechar",null).show()
        }.apply {
            orientation=LinearLayout.VERTICAL
            addView(ui.text("Versículo do dia",12f,palette.accent,true))
            addView(ui.text(verse.text,14f).apply {setPadding(0,dp(6),0,dp(4));maxLines=4;ellipsize=android.text.TextUtils.TruncateAt.END})
            addView(ui.text(verse.reference,12f,ui.mint))
        }
        if(overview.orientation==LinearLayout.HORIZONTAL) {
            overview.addView(weather,LinearLayout.LayoutParams(0,-1,1f))
            overview.addView(reading,LinearLayout.LayoutParams(0,-1,1f).apply {marginStart=dp(10)})
        } else {
            overview.addView(weather,LinearLayout.LayoutParams(-1,-2))
            overview.addView(reading,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        }
        val quick=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        for((label,action) in listOf<Pair<String,()->Unit>>("Mapa" to {biblioteca()},"Pendência" to {editarPendencia(-1)},"Foto" to {tirarFoto(310)}))
            quick.addView(botao(label,acao=action),LinearLayout.LayoutParams(0,dp(56),1f).apply {setMargins(dp(3),dp(12),dp(3),0)})
        coluna.addView(quick,LinearLayout.LayoutParams(-1,dp(74)))
        if(access.manages) coluna.addView(botao("Relatório diário • escrever e anexar fotos",true) {relatoriosTurno()}, LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(6)})
        coluna.addView(ui.text("Ferramentas", 23f, bold = true).apply { setPadding(0, dp(24), 0, dp(3)) })
        val tiles=homeTiles(access)
        val arrangement=HomeArrangement(applicationContext,store.team,access.uid)
        val ordered=arrangement.order(tiles.map {it.title}).mapNotNull {title->tiles.firstOrNull {it.title==title}}
        ui.grid(coluna, ordered)
        coluna.addView(ui.text("Resumo dos registros",17f,bold=true).apply {setPadding(0,dp(20),0,0)})
        ui.metrics(coluna,metrics)
        coluna.addView(overview,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(20)})
        coluna.addView(ui.text("Desenvolvido por Diego Machado",12f,ui.mint).apply {setPadding(0,dp(16),0,0)})
        if (!BetaWorkspace.personalUse&&access.manages) coluna.addView(ui.panel { startActivity(Intent(this, AdminActivity::class.java)) }.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(FieldIconView(this@MainActivity, FieldIcon.PEOPLE), LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
                addView(ui.text(if (access.primary) "Gerenciar usuários" else "Aprovar minha equipe", 17f, bold = true))
                addView(ui.text(if (access.primary) "Administrador" else "Supervisor da equipe", 13f, ui.mint))
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

    }

    private fun homeTiles(access:TeamAccess):MutableList<DashboardUi.Tile> {
        val open = MaintenanceRecords.summaries(maintenanceCatalog()).sumOf { it.open }
        val tiles = mutableListOf(
            DashboardUi.Tile("Mapas", FieldIcon.MAP, { biblioteca() }),
            DashboardUi.Tile("Fotos", FieldIcon.CAMERA, {galeriaFotos()}),
            DashboardUi.Tile("Equipamentos", FieldIcon.EQUIPMENT, { equipamentos() }),
            DashboardUi.Tile("Pendências", FieldIcon.PENDING, { pendencias() }, open),
            DashboardUi.Tile("Peças a pedir", FieldIcon.PART, { pecas() }),
            DashboardUi.Tile("Chuva", FieldIcon.RAIN, { chuvas() })
        )
        if (access.manages) tiles.addAll(listOf(
            DashboardUi.Tile("Estoque", FieldIcon.STOCK, { estoque() }),
            DashboardUi.Tile("Ordens de serviço", FieldIcon.ORDER, { paginaOrdens() })
        ))
        tiles.add(DashboardUi.Tile("Ocorrências", FieldIcon.OCCURRENCE, { ocorrenciasCampo() }))
        tiles.add(DashboardUi.Tile("DM AGRO IA", FieldIcon.BRAND, { assistenteOperacional() }))
        if (access.manages) tiles.addAll(listOf(
            DashboardUi.Tile("Caminhões", FieldIcon.TRUCK, { abrirCaminhoes() }),
            DashboardUi.Tile("Relatório diário", FieldIcon.ORDER, { relatoriosTurno() }),
            DashboardUi.Tile("Indicadores", FieldIcon.STOCK, { indicadores() }),

            DashboardUi.Tile("Calendário", FieldIcon.CALENDAR, { calendario() })
        ))
        if(!BetaWorkspace.personalUse&&access.manages) tiles.add(DashboardUi.Tile("Equipes",FieldIcon.PEOPLE,{equipes()}))
        tiles.add(DashboardUi.Tile("Configurações",FieldIcon.HISTORY,{configuracoes()}))
        return tiles
    }

    private fun equipes() {
        if(BetaWorkspace.personalUse) {inicio();return}
        if(!exigirGestor()) return
        val access=teamAccess?:return
        val column=pagina("Equipes")
        themeScreen={equipes()};relatorioAtual=null
        column.addView(texto("DM AGRO • Nossa empresa",19f,palette.text).apply {setTypeface(null,Typeface.BOLD);setPadding(0,dp(16),0,dp(8))})
        column.addView(texto("Frentes e turnos que você pode acompanhar",14f,palette.muted))
        if(access.primary) column.addView(botao("Gerenciar frentes") {catalogoFrentes()})
        for(front in TeamPolicy.fronts.keys) {
            val permitted=TeamPolicy.shifts.map {"${front}_$it"}.filter(access::mayUse)
            if(permitted.isEmpty()) continue
            column.addView(secao(TeamPolicy.fronts.getValue(front)))
            for(team in permitted) column.addView(cartao("Turno ${team.substringAfterLast('_')}",TruckShift.hours(team.substringAfterLast('_'))) {openTeam(access,team)},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        }
        column.addView(botao(if(access.primary) "Gerenciar usuários" else "Aprovar minha equipe") {startActivity(Intent(this,AdminActivity::class.java))})
    }

    private fun catalogoFrentes() {
        if(BetaWorkspace.personalUse) {inicio();return}
        if(!acessoConfirmado||teamAccess?.primary!=true) return
        val session=chaveSessao()
        val column=pagina("Frentes de serviço")
        telaAtual="frentes"
        themeScreen={catalogoFrentes()};relatorioAtual=null
        column.addView(texto("Cadastre e organize as frentes da nossa empresa. Arquivar preserva os registros e impede novos cadastros nessa frente.",15f,palette.muted))
        column.addView(botao("Cadastrar frente",true) {editarFrente(null)})
        for((id,front) in FrontCatalog.current.fronts.entries.sortedWith(compareBy({!it.value.active},{it.value.name}))) {
            column.addView(cartao(front.name,if(front.active) "Ativa • toque para editar" else "Arquivada • histórico preservado") {editarFrente(id)},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        }
        column.addView(botao("Atualizar lista") {
            FrontCatalog.refresh(applicationContext) {changed->
                if(chaveSessao()==session&&teamAccess?.primary==true&&telaAtual=="frentes") {
                    catalogoFrentes()
                    Toast.makeText(this,if(changed) "Lista atualizada" else "Lista mantida. Se estiver sem conexão, tente novamente depois.",Toast.LENGTH_LONG).show()
                }
            }
        })
        column.addView(texto("Turnos atuais: A, 07:00–15:20; B, 15:20–23:20; C, 23:20–07:00.",14f,palette.muted))
    }

    private fun editarFrente(id:String?) {
        if(!acessoConfirmado||teamAccess?.primary!=true) return
        val session=chaveSessao()
        val base=FrontCatalog.current
        val existing=id?.let {base.fronts[it]} ?: if(id!=null) return else null
        val form=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(12),dp(24),0)}
        val name=campo("Nome da frente",existing?.name.orEmpty()).apply {filters=arrayOf(android.text.InputFilter.LengthFilter(80))}
        val active=CheckBox(this).apply {text="Frente ativa";isChecked=existing?.active?:true;minHeight=dp(56)}
        val feedback=texto("A alteração precisa ser confirmada pelo servidor.",14f,palette.muted)
        form.addView(name);form.addView(active);form.addView(feedback)
        val dialog=AlertDialog.Builder(this).setTitle(if(id==null) "Cadastrar frente" else "Editar frente").setView(form).setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(chaveSessao()!=session||teamAccess?.primary!=true) {dialog.dismiss();return@setOnClickListener}
            val label=name.text.toString().trim()
            val key=id?:FrontCatalog.id(label)
            val next=base.fronts.toMutableMap()
            if(id==null&&key in next) {feedback.text="Já existe uma frente com esse nome.";return@setOnClickListener}
            next[key]=FrontCatalog.Front(label,active.isChecked)
            try {FrontCatalog.validate(next)} catch(e:IllegalArgumentException) {feedback.text=e.message;return@setOnClickListener}
            dialog.setCancelable(false);dialog.setCanceledOnTouchOutside(false)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false;dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=false
            feedback.text="Confirmando alteração…"
            FrontCatalog.save(applicationContext,base,next) {error->
                if(isFinishing||isDestroyed||chaveSessao()!=session) {dialog.dismiss();return@save}
                if(error==null) {dialog.dismiss();catalogoFrentes()}
                else {feedback.text=error;dialog.setCancelable(true);dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=true;dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true}
            }
        }}
        dialog.show()
    }

    private fun assistenteOperacional() {
        val access=teamAccess?:return
        val session=chaveSessao()
        val column=pagina("DM AGRO IA")
        telaAtual="assistente";themeScreen={assistenteOperacional()};relatorioAtual=null
        column.addView(texto("Prepare um registro e confira antes de salvar",20f,palette.text).apply {setTypeface(null,Typeface.BOLD);setPadding(0,dp(18),0,dp(8))})
        column.addView(texto("Um registro por vez. Exemplos: ‘Colhedora 22282 parou para trocar rolamento’ ou ‘Estoque K/39, área 40 hectares, produtividade 80’.",14f,palette.muted))
        val input=campo("Conte o que aconteceu",rascunhos().read("assistente_local")?.optString("texto").orEmpty()).apply {
            minLines=4;filters=arrayOf(android.text.InputFilter.LengthFilter(2000));inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        column.addView(input)
        registrarRascunho("assistente_local",listOf(input)) {JSONObject().put("texto",input.text.toString())}
        acoes(column,"Falar" to {
            if(chaveSessao()==session&&acessoConfirmado) {
                assistantVoiceInput=input;assistantVoiceSession=session
                try {
                    startActivityForResult(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,"pt-BR")
                        putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
                        putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,"Conte o registro que deseja preparar")
                    },8820)
                } catch(_:Exception) {
                    assistantVoiceInput=null;assistantVoiceSession=""
                    Toast.makeText(this,"Use o microfone do teclado ou digite o relato neste celular.",Toast.LENGTH_LONG).show()
                }
            }
        },"Interpretar" to interpret@{
            if(chaveSessao()!=session||!acessoConfirmado) return@interpret
            val result=OperationalAssistant.interpret(input.text.toString(),java.time.LocalDateTime.now(relogioCaminhoes))
            val suggestion=result.suggestion
            if(suggestion==null) {input.error=result.problem;return@interpret}
            if(!suggestion.allowed(access)) {input.error="Essa ferramenta é reservada ao supervisor ou administrador.";return@interpret}
            AlertDialog.Builder(this).setTitle(if(suggestion.query) "Conferir consulta" else "Conferir informações")
                .setMessage("${TeamPolicy.label(teamStore!!.team)}\n\n${suggestion.summary}\n\n${if(suggestion.query) "A consulta usa os dados disponíveis da equipe." else "O formulário será aberto para revisão. Nada foi salvo como registro."}")
                .setNegativeButton("Corrigir",null).setPositiveButton(if(suggestion.query) "Abrir consulta" else "Abrir formulário") {_,_->
                    if(chaveSessao()==session&&acessoConfirmado&&suggestion.allowed(teamAccess!!)) openAssistedForm(suggestion)
                }.show()
        })
        column.addView(texto("A interpretação de texto funciona no aparelho. O reconhecimento de voz depende do serviço instalado no celular e pode precisar de internet. O microfone só é acionado quando você toca em Falar.",13f,palette.muted).apply {setPadding(0,dp(16),0,0)})
    }

    private fun openAssistedForm(suggestion:OperationalAssistant.Suggestion) {
        val access=teamAccess?:return
        if(!acessoConfirmado||!suggestion.allowed(access)) return
        if(suggestion.query) {
            when(suggestion.module) {
                OperationalAssistant.Module.PENDING->pendencias()
                OperationalAssistant.Module.STOCK->estoque()
                OperationalAssistant.Module.TRUCK->abrirCaminhoes()
                OperationalAssistant.Module.REPORT->relatoriosTurno()
                OperationalAssistant.Module.MAP->biblioteca()
                OperationalAssistant.Module.INDICATORS->indicadores()
                OperationalAssistant.Module.RAIN->chuvas()
                OperationalAssistant.Module.PART->pecas()
                OperationalAssistant.Module.OCCURRENCE->ocorrenciasCampo()
            }
            return
        }
        val fields=JSONObject(suggestion.fields.toString())
        if(suggestion.module==OperationalAssistant.Module.TRUCK&&fields.has("saida")) {
            val candidates=FieldReports.rows(dados("caminhoes")).filter {MaintenanceRecords.number(it.optString("numero"))==MaintenanceRecords.number(fields.optString("numero"))&&it.optString("saida").isBlank()}
            if(candidates.size!=1) {
                Toast.makeText(this,if(candidates.isEmpty()) "Não há uma entrada em aberto para esse caminhão. Confira a lista antes de registrar a saída." else "Há mais de uma entrada em aberto. Escolha o registro correto na lista.",Toast.LENGTH_LONG).show()
                abrirCaminhoes();return
            }
            val record=candidates.single()
            comRegistroAtual("caminhoes",record.getString("id")) {index->
                assistedDraft=AssistedDraft(suggestion.module,fields);editarCaminhao(index)
            }
            return
        }
        assistedDraft=AssistedDraft(suggestion.module,fields)
        when(suggestion.module) {
            OperationalAssistant.Module.PENDING->editarPendencia(-1)
            OperationalAssistant.Module.STOCK->editarProgressoColheita(true)
            OperationalAssistant.Module.TRUCK->editarCaminhao(-1)
            OperationalAssistant.Module.REPORT->editarRelatorioTurno(-1)
            OperationalAssistant.Module.OCCURRENCE->editarOcorrencia(-1)
            OperationalAssistant.Module.RAIN->formularioChuva(dataHoje())
            OperationalAssistant.Module.PART->editarPeca()
            else->{assistedDraft=null}
        }
    }

    private fun enviarFeedback() {
        val session=chaveSessao()
        val input=campo("Conte o que aconteceu ou escreva sua sugestão").apply {minLines=4;filters=arrayOf(android.text.InputFilter.LengthFilter(4000))}
        val dialog=AlertDialog.Builder(this).setTitle("Sugestão ou erro").setView(input)
            .setMessage("Você confere a mensagem e escolhe para quem enviar. Nenhum mapa, cadastro ou foto será anexado automaticamente.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Conferir",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(chaveSessao()!=session) {dialog.dismiss();return@setOnClickListener}
            if(input.text.isNullOrBlank()) {input.error="Escreva sua mensagem.";return@setOnClickListener}
            val installed=packageManager.getPackageInfo(packageName,0).versionName.orEmpty()
            val share=Intent(Intent.ACTION_SEND).apply {type="text/plain";putExtra(Intent.EXTRA_TEXT,"DM AGRO • Feedback\nVersão $installed • Android API ${Build.VERSION.SDK_INT}\n\n${input.text.toString().trim()}")}
            dialog.dismiss()
            SharePreview.review(this,share,{acessoConfirmado&&chaveSessao()==session}) {
                try {startActivity(Intent.createChooser(share,"Enviar feedback"))} catch(_:Exception) {Toast.makeText(this,"Não foi possível abrir o envio.",Toast.LENGTH_LONG).show()}
            }
        }};dialog.show()
    }

    private fun indicadores() {
        if(!exigirGestor()) return
        val column=pagina("Indicadores");themeScreen={indicadores()};refreshList={indicadores()}
        val team=teamStore!!.team
        val value=OperationalIndicators.build(maintenanceCatalog(),listaEstoques(),dados("ocorrencias_campo"))
        val now=java.time.LocalDateTime.now(relogioCaminhoes)
        val period=TruckShift.at(now)
        column.addView(texto(TeamPolicy.label(team),17f,palette.accent))
        column.addView(texto("Registros ativos disponíveis nesta equipe • ${DashboardUi.status(syncMessage)}",14f,palette.muted))
        val rows=listOf(
            "Equipamentos cadastrados" to value.equipment.toString(),
            "Pendências abertas" to "${value.pending} • ${value.urgent} urgentes",
            "Lotes com estoque" to value.lots.toString(),
            "Área restante informada" to "${OperationalIndicators.label(value.stockArea)}${if(value.stockArea!=null) " ha" else ""}\n${value.numericLots} de ${value.lots} lotes com área numérica",
            "Produtividade ponderada por área" to "${OperationalIndicators.label(value.weightedYield)}${if(value.weightedYield!=null) " t/ha" else ""}\n${value.comparableLots} lotes comparáveis",
            "Ocorrências abertas" to value.occurrences.toString(),
            "Data atual" to now.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")),
            "Área colhida" to "Ainda sem classificação e período suficientes para somar as pinturas com segurança."
        )
        for((title,detail) in rows) column.addView(cartao(title,detail) {},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        column.addView(texto("Áreas e produtividades são informações dos estoques ativos; textos livres e valores ambíguos ficam fora do cálculo. Lotes de períodos diferentes não devem ser comparados. Não há subtração automática nem estimativa de toneladas.",14f,palette.muted).apply {setPadding(0,dp(14),0,0)})
        relatorioAtual={FieldReport("Indicadores operacionais",TeamPolicy.label(team),"Situação dos registros disponíveis • ${now.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))}",listOf(ReportSection("Equipe selecionada",listOf("Indicador","Valor / abrangência"),rows.map {listOf(it.first,it.second)})))}
    }

    private fun relatoriosTurno() {
        if(!exigirGestor()) return
        val column=pagina("Relatório diário");themeScreen={relatoriosTurno()};refreshList={relatoriosTurno()}
        column.addView(texto("Escreva o que aconteceu no dia e anexe fotos. Seus relatórios ficam salvos neste celular.",15f,palette.muted))
        column.addView(botao("+ Novo relatório diário",true) {editarRelatorioTurno(-1)})
        val rows=FieldReports.rows(dados(ShiftReports.GROUP)).asReversed()
        relatorioAtual={relatorioGrupo("Relatórios",ShiftReports.GROUP,FieldReports.rows(dados(ShiftReports.GROUP)))}
        if(rows.isEmpty()) column.addView(texto("Nenhum relatório salvo. Registre o relato e as pendências para acompanhar.",15f))
        for(row in rows) column.addView(cartao(row.optString("dataCadastro"),row.optString("descricao").take(180)+"\nFotos: ${row.optJSONArray("fotos")?.length()?:0}") {
            comRegistroAtual(ShiftReports.GROUP,row.optString("id")) {index->opcoesRelatorioTurno(index)}
        },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
    }

    private fun opcoesRelatorioTurno(index:Int) {
        if(!exigirGestor()) return
        val row=dados(ShiftReports.GROUP).optJSONObject(index)?:return
        val session=chaveSessao()
        AlertDialog.Builder(this).setTitle("Relatório • ${row.optString("dataCadastro")}")
            .setItems(arrayOf("Editar","Enviar mensagem","Compartilhar imagem","Enviar em PDF","Ver fotos","Histórico de correções","Excluir")) {_,option->
                if(chaveSessao()!=session||!podeGerenciar()) return@setItems
                when(option) {
                    0->editarRelatorioTurno(index)
                    1->{val share=Intent(Intent.ACTION_SEND).apply {type="text/plain";putExtra(Intent.EXTRA_TEXT,ShiftReports.text(teamStore!!.team,row))}
                        SharePreview.review(this,share,{acessoConfirmado&&podeGerenciar()&&chaveSessao()==session}) {
                            try {startActivity(Intent.createChooser(share,"Enviar relatório"))} catch(_:Exception) {Toast.makeText(this,"Não foi possível abrir o envio.",Toast.LENGTH_LONG).show()}
                        }}
                    2->compartilharRelatorio(relatorioGrupo("Relatório",ShiftReports.GROUP,listOf(row)))
                    3->compartilharRelatorioPdf(relatorioGrupo("Relatório",ShiftReports.GROUP,listOf(row)))
                    4->mostrarFotosRegistro(row,ShiftReports.GROUP)
                    5->historicoCorrecoes(ShiftReports.GROUP,row.optString("id"))
                    6->remover(ShiftReports.GROUP,index) {relatoriosTurno()}
                }
            }.setNegativeButton("Voltar",null).show()
    }

    private fun editarRelatorioTurno(index:Int) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val previous=if(index>=0) dados(ShiftReports.GROUP).optJSONObject(index)?:return else null
        if(!exigirEdicao(ShiftReports.GROUP,previous)) return
        val session=chaveSessao();val team=teamStore!!.team;val access=teamAccess!!
        val assistance=if(index<0) takeAssistance(OperationalAssistant.Module.REPORT) else null
        val draftKey=assistance?.let {"relatorio_assistido_${it.key}"}?:"relatorio_${previous?.optString("id")?:"novo"}"
        val saved=assistance?.fields?:rascunhos().read(draftKey)
        val now=java.time.LocalDateTime.now(relogioCaminhoes)
        var date=RainRecords.date(saved?.optString("dataCadastro").orEmpty())?:RainRecords.date(previous?.optString("dataCadastro").orEmpty())?:if(BetaWorkspace.personalUse) now.toLocalDate() else ShiftHandover.latest(team.substringAfterLast('_'),now).date
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(10))}
        lateinit var day:Button
        day=botao("Data do relatório: ${TruckRecords.label(date)}") {escolherDiaCaminhao(date) {selected->date=selected;day.text="Data do relatório: ${TruckRecords.label(date)}";salvarRascunhoAtivo?.invoke()}}
        body.addView(day)
        body.addView(texto("Data do registro. Seus relatos ficam organizados por dia.",14f,palette.muted))
        val description=campo("Escreva o que aconteceu hoje…",saved?.optString("descricao")?:previous?.optString("descricao").orEmpty()).apply {minLines=6;gravity=Gravity.TOP;filters=arrayOf(android.text.InputFilter.LengthFilter(12000))}
        val pending=campo("Pendências para acompanhar (opcional)",saved?.optString("pendencias")?:previous?.optString("pendencias").orEmpty()).apply {minLines=2;filters=arrayOf(android.text.InputFilter.LengthFilter(6000))}
        val lot=campo("Lote / O.S. (opcional)",saved?.optString("os")?:previous?.optString("os").orEmpty()).apply {filters=arrayOf(android.text.InputFilter.LengthFilter(200))}
        body.addView(description);body.addView(pending);body.addView(lot)
        val photoList=saved?.optJSONArray("fotos")?:previous?.optJSONArray("fotos")?:JSONArray()
        fotosFormulario=(0 until photoList.length()).map {photoList.optString(it)}.filter {it.isNotBlank()}.toMutableList()
        val photoLabel=texto("Fotos anexadas: ${fotosFormulario.size} (até 12)",14f);body.addView(photoLabel)
        val saveDraft=registrarRascunho(draftKey,listOf(description,pending,lot)) {
            JSONObject().put("dataCadastro",TruckRecords.label(date)).put("descricao",description.text.toString())
                .put("pendencias",pending.text.toString()).put("os",lot.text.toString()).put("fotos",JSONArray(fotosFormulario))
        }
        atualizarFotosFormulario={photoLabel.text="Fotos anexadas: ${fotosFormulario.size} (até 12)";saveDraft()}
        body.addView(botao("Adicionar fotos (câmera ou galeria)") {if(fotosFormulario.size<12) escolherFonteFoto(307) else Toast.makeText(this,"Limite de 12 fotos.",Toast.LENGTH_LONG).show()})
        body.addView(botao("Ver fotos anexadas",true) {
            val photos=fotosPendencia(JSONObject().put("fotos",JSONArray(fotosFormulario))).mapNotNull {file->runCatching {PhotoMarkup.checked(filesDir,file)}.getOrNull()}
            if(photos.isEmpty()) Toast.makeText(this,"Nenhuma foto disponível neste celular.",Toast.LENGTH_SHORT).show()
            else AlertDialog.Builder(this).setTitle("Fotos anexadas").setItems(photos.indices.map {"Foto ${it+1}"}.toTypedArray()) {_,i->
                val bitmap=runCatching {StockShareFiles.decode(photos[i],1200)}.getOrNull()
                if(bitmap==null) Toast.makeText(this,"Não foi possível abrir a foto.",Toast.LENGTH_SHORT).show()
                else {
                    val image=ImageView(this).apply {setImageBitmap(bitmap);adjustViewBounds=true;contentDescription="Foto anexada"}
                    AlertDialog.Builder(this).setView(ScrollView(this).apply {addView(image)}).setPositiveButton("Fechar",null).create().apply {
                        setOnDismissListener {image.setImageDrawable(null);bitmap.recycle()};show()
                    }
                }
            }.setNegativeButton("Voltar",null).show()
        })
        body.addView(botao("Remover foto do relatório") {if(fotosFormulario.isNotEmpty()) AlertDialog.Builder(this).setTitle("Remover foto")
            .setItems(fotosFormulario.indices.map {"Foto ${it+1}"}.toTypedArray()) {_,i->fotosFormulario.removeAt(i);atualizarFotosFormulario?.invoke()}.show()})
        val dialog=AlertDialog.Builder(this).setTitle(if(previous==null) "Novo relatório diário" else "Editar relatório diário")
            .setView(ScrollView(this).apply {addView(body)}).setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create()
        var completed=false
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(completed) return@setOnClickListener
            if(chaveSessao()!=session||!podeGerenciar()) {dialog.dismiss();return@setOnClickListener}
            try {
                val updated=ShiftReports.save(previous,ShiftReports.Draft(date,description.text.toString(),pending.text.toString(),lot.text.toString()),team,access.uid,access.profile["nome"]?.toString().orEmpty(),fotosFormulario,java.time.LocalDateTime.now(relogioCaminhoes))
                val all=dados(ShiftReports.GROUP)
                if(!colocarRegistro(all,index,updated)) return@setOnClickListener
                guardar(ShiftReports.GROUP,all);completed=true;rascunhos().clear(draftKey);salvarRascunhoAtivo=null;atualizarFotosFormulario=null
                dialog.dismiss();relatoriosTurno()
            } catch(error:IllegalArgumentException) {Toast.makeText(this,error.message?:"Confira o relatório.",Toast.LENGTH_LONG).show()}
        }}
        dialog.setOnDismissListener {if(salvarRascunhoAtivo===saveDraft) {saveDraft();salvarRascunhoAtivo=null;atualizarFotosFormulario=null}}
        dialog.show()
    }
    private fun organizarInicio() {
        val access=teamAccess?:return;val store=teamStore?:return
        val arrangement=HomeArrangement(applicationContext,store.team,access.uid)
        val available=homeTiles(access).map {it.title}
        val content=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(12))}
        content.addView(texto("Marque favoritas para aparecerem primeiro. Use as setas para organizar cada grupo.",14f))
        val rows=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL};content.addView(rows)
        fun render() {
            rows.removeAllViews();val order=arrangement.order(available)
            order.forEachIndexed {index,title->
                val row=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
                row.addView(CheckBox(this).apply {text=title;isChecked=arrangement.favorite(title);setTextColor(palette.text);minHeight=dp(52);setOnCheckedChangeListener {_,_->arrangement.toggle(title);render()}},LinearLayout.LayoutParams(0,-2,1f))
                for((label,delta) in listOf("↑" to -1,"↓" to 1)) row.addView(botao(label) {
                    val next=index+delta
                    if(next in order.indices) {val changed=order.toMutableList();java.util.Collections.swap(changed,index,next);arrangement.save(changed);render()}
                }.apply {contentDescription="${if(delta<0) "Subir" else "Descer"} $title";isEnabled=index+delta in order.indices&&arrangement.favorite(title)==arrangement.favorite(order[index+delta])},LinearLayout.LayoutParams(dp(48),dp(52)).apply {marginStart=dp(4)})
                rows.addView(row)
            }
        };render()
        AlertDialog.Builder(this).setTitle("Organizar início").setView(ScrollView(this).apply {addView(content)}).setPositiveButton("Concluir") {_,_->inicio()}.show()
    }

    private fun passagemTurno(selected:java.time.LocalDate?=null) {
        if(!exigirGestor()) return
        val session=chaveSessao();val team=teamStore!!.team
        val now=java.time.LocalDateTime.now(relogioCaminhoes)
        val latest=ShiftHandover.latest(team.substringAfterLast('_'),now)
        val period=TruckShift.period(latest.shift,selected?:latest.date)
        val column=pagina("Passagem de turno");themeScreen={passagemTurno(period.date)}
        val draftKey="passagem_${period.key}"
        column.addView(texto(TeamPolicy.label(team),17f,palette.accent))
        column.addView(botao("${TruckRecords.label(period.date)} • Turno ${period.shift}") {
            escolherDiaCaminhao(period.date) {day->
                if(day>latest.date) Toast.makeText(this,"Escolha um turno que já começou.",Toast.LENGTH_LONG).show() else passagemTurno(day)
            }
        })
        column.addView(texto("Pendências, peças e estoque mostram a situação atual. Caminhões respeitam o período escolhido. Confira a sincronização antes de enviar.",14f,palette.muted))
        val note=campo("Pendências para acompanhar (opcional)",rascunhos().read(draftKey)?.optString("recado").orEmpty()).apply {filters=arrayOf(android.text.InputFilter.LengthFilter(1000));minLines=2}
        column.addView(note,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(12)})
        val draftStore=rascunhos()
        FieldDrafts.watch(listOf(note)) {if(chaveSessao()==session) draftStore.write(draftKey,JSONObject().put("recado",note.text.toString()))}
        fun summary()=ShiftHandover.build(team,period,java.time.LocalDateTime.now(relogioCaminhoes),maintenanceCatalog(),listaEstoques(),dados("caminhoes"),note.text.toString())
        val content=texto("",15f).apply {setTextIsSelectable(true);setPadding(0,dp(16),0,dp(8))}
        fun refresh() {if(chaveSessao()==session) content.text=PersonalExport.text(summary().text)}
        acoes(column,"Compartilhar mensagem" to {
            if(chaveSessao()==session&&podeGerenciar()) {
                val message=summary().text
                val share=Intent(Intent.ACTION_SEND).apply {type="text/plain";putExtra(Intent.EXTRA_TEXT,message)}
                SharePreview.review(this,share,{acessoConfirmado&&podeGerenciar()&&chaveSessao()==session}) {
                    try {startActivity(Intent.createChooser(share,"Compartilhar passagem de turno"))} catch(_:Exception) {Toast.makeText(this,"Não foi possível abrir o compartilhamento.",Toast.LENGTH_LONG).show()}
                }
            }
        },"Compartilhar imagem" to {
            if(chaveSessao()==session&&podeGerenciar()) compartilharRelatorio(summary().report)
        })
        column.addView(content);refreshList={refresh()};refresh()
        relatorioAtual={if(chaveSessao()==session&&podeGerenciar()) summary().report else null}
    }

    private fun guardarCatalogoManutencao(all:JSONArray) = synchronized(teamStore!!.lock) {
        val old=maintenanceCatalog()
        val audited=RecordEdits.stamp(old,all,teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate())
        getSharedPreferences("registros_v3",0).edit().putString("pendencias",audited.toString()).apply()
        syncMessage="Salvo neste celular • aguardando verificação do envio";syncLabel?.text="● ${DashboardUi.status(syncMessage)}"
    }
    private fun programarPreventiva(number:String) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val session=chaveSessao()
        val record=FieldReports.rows(maintenanceCatalog()).firstOrNull {MaintenanceRecords.isEquipment(it)&&MaintenanceRecords.number(it.optString("equipamento"))==number&&!RecordArchive.archived(it)}?:return
        val base=teamSync?.baseRevision("pendencias",record.optString("id"))?:0L
        val ui=AccessUi(this,false);val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(16))}
        body.addView(texto("Programe a próxima revisão por data, horímetro ou ambos. O destaque aparece a 7 dias ou 50 horas do prazo. Atualize o horímetro conforme a leitura do equipamento.",14f))
        val service=ui.field(body,"Próxima revisão (ex.: óleo e filtros)").apply {setText(record.optString("preventivaServico"));filters=arrayOf(android.text.InputFilter.LengthFilter(160))}
        var day=record.optString("preventivaData")
        val dateButton=botao("") {}
        fun dateLabel() {dateButton.text=PreventiveMaintenance.date(day)?.let {"Data da revisão: ${TruckRecords.label(it)}"}?:"Escolher data da revisão (opcional)"}
        dateButton.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Data da revisão").setItems(arrayOf("Escolher data","Sem data, usar horímetro")) {_,option->
                if(option==1) {day="";dateLabel()} else escolherDiaCaminhao(PreventiveMaintenance.date(day)?:java.time.LocalDate.now()) {date->day=date.toString();dateLabel()}
            }.show()
        };dateLabel();body.addView(dateButton)
        val current=ui.field(body,"Horímetro atual (h, opcional)").apply {setText(record.optString("horimetroAtual"));FieldWorkflow.numeric(this)}
        val next=ui.field(body,"Próxima revisão no horímetro (h, opcional)").apply {setText(record.optString("proximaRevisaoHoras"));FieldWorkflow.numeric(this)}
        fun save(updated:JSONObject) {
            check(chaveSessao()==session&&podeGerenciar()) {"A conta ou equipe mudou. Abra o equipamento novamente."}
            synchronized(teamStore!!.lock) {
                val all=maintenanceCatalog();val index=(0 until all.length()).firstOrNull {all.optJSONObject(it)?.optString("id")==record.optString("id")}?:error("Equipamento indisponível")
                check(!RecordArchive.archived(all.getJSONObject(index))) {"Restaure o equipamento antes de editar."}
                all.put(index,updated.put("__syncBase",base));guardarCatalogoManutencao(all)
            }
        }
        val dialog=AlertDialog.Builder(this).setTitle("Revisão • $number").setView(ScrollView(this).apply {addView(body)})
            .setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null)
        if(record.optString("preventivaServico").isNotBlank()) dialog.setNeutralButton("Remover programação") {_,_->
            AlertDialog.Builder(this).setTitle("Remover próxima revisão?").setMessage("A correção ficará no histórico do equipamento.").setNegativeButton("Cancelar",null).setPositiveButton("Remover") {_,_->
                try {save(JSONObject(record.toString()).apply {PreventiveMaintenance.fields.forEach {remove(it)}});pendenciasEquipamento(number)} catch(e:Exception) {Toast.makeText(this,e.message,Toast.LENGTH_LONG).show()}
            }.show()
        }
        val form=dialog.create();form.setOnShowListener {form.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {save(PreventiveMaintenance.update(record,service.text.toString(),day,current.text.toString(),next.text.toString()));form.dismiss();pendenciasEquipamento(number)}
            catch(e:Exception) {Toast.makeText(this,e.message?:"Confira os dados da revisão.",Toast.LENGTH_LONG).show()}
        }};form.show()
    }

    private fun definirNome() {
        if (teamAccess?.primary != true) return
        val input = campo("Seu nome")
        AlertDialog.Builder(this).setTitle("Como deseja ser chamado?").setView(input)
            .setNegativeButton("Cancelar", null).setPositiveButton("Salvar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.length !in 3..100) { Toast.makeText(this, "Informe seu nome, de 3 a 100 caracteres.", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                FirebaseFirestore.getInstance().document(BetaWorkspace.path("usuarios/${teamAccess!!.uid}"))
                    .set(mapOf("nome" to name), com.google.firebase.firestore.SetOptions.merge())
                    .addOnSuccessListener { if (!isDestroyed) { teamAccess = teamAccess!!.copy(profile = teamAccess!!.profile + ("nome" to name)); inicio() } }
                    .addOnFailureListener { Toast.makeText(this, "Não foi possível salvar. Confira as regras desta atualização e a conexão.", Toast.LENGTH_LONG).show() }
            }.show()
    }

    private fun paginaOrdens() {
        if (!exigirGestor()) return
        val coluna = pagina("Ordens de serviço")
        themeScreen={paginaOrdens()}
        coluna.addView(texto("Selecione um mapa para consultar ou editar suas O.S.", 14f).apply {
            setPadding(0, dp(16), 0, dp(8))
        })
        coluna.addView(botao("O.S. encerradas / histórico") {historicoOrdensEncerradas()})
        val todos = arquivos()
        if (todos.isEmpty()) coluna.addView(texto("Nenhum mapa importado."))
        for (f in todos) {
            val id = f.nameWithoutExtension
            coluna.addView(cartao(nome(id), "Abrir ordens de serviço") { ordens(id) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun registros(): JSONArray = dados("movimentos")

    private fun listaEstoques(): JSONArray = dados("estoques_salvos")
    private fun salvarEstoqueAtual(obj: JSONObject) {
        val arr = listaEstoques()
        val id = obj.optString("id").ifBlank { System.currentTimeMillis().toString() }
        obj.put("id", id)
        if (obj.optString("dataCadastro").isBlank()) obj.put("dataCadastro", dataHoje())
        var pos = -1
        for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("id") == id) pos = i
        if (pos >= 0) arr.put(pos, obj) else arr.put(obj)
        guardar("estoques_salvos", arr)
        getSharedPreferences("controle_colheita", 0).edit().putString("progresso", obj.toString()).commit()
    }
    private fun abrirEstoqueSalvo(obj: JSONObject) {
        pausarSincronizacao()
        getSharedPreferences("controle_colheita", 0).edit()
            .putString("progresso", obj.toString()).commit()
        val lote = obj.optString("os")
        val detalhe = "Lote: $lote\n${StockBatch.details(obj)}"
        AlertDialog.Builder(this).setTitle("Estoque $lote")
            .setView(ScrollView(this).apply {addView(texto(detalhe, 15f))})
            .setItems(arrayOf("Editar estoque", "Compartilhar estoque", "Excluir estoque", "Histórico de correções", "Ver / marcar foto", "Enviar em PDF")) { _, escolha ->
                when (escolha) {
                    5 -> comRegistroAtual("estoques_salvos",obj.optString("id")) { index->
                        if(exigirGestor()) try {
                            val date=java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",Locale("pt","BR")).format(java.util.Date())
                            val current=listaEstoques().getJSONObject(index)
                            compartilharRelatorioPdf(StockSharing.pdfReport(teamStore!!,listOf(current),date,teamAccess!!.profile["nome"]?.toString().orEmpty()))
                        } catch(error:Exception) {Toast.makeText(this,error.message?:"Confira o estoque antes de gerar o PDF.",Toast.LENGTH_LONG).show()}
                    }
                    4 -> {
                        val photo=StockShareFiles.photo(filesDir,obj)
                        if(photo!=null) mostrarFotoRegistro(obj,"estoques_salvos",photo) else Toast.makeText(this,"Este lote não tem foto salva neste celular.",Toast.LENGTH_LONG).show()
                    }
                    3 -> historicoCorrecoes("estoques_salvos",obj.optString("id"))
                    0 -> editarProgressoColheita(false)
                    1 -> escolherCompartilhamentoEstoque()
                    2 -> comRegistroAtual("estoques_salvos",obj.optString("id")) { current->remover("estoques_salvos",current) {
                        if(progresso().optString("id")==obj.optString("id")) getSharedPreferences("controle_colheita",0).edit().remove("progresso").commit()
                        estoque()
                    } }
                }
            }.show()
    }
    private fun estoque() {
        if (!exigirGestor()) return
        val coluna=pagina("Estoque de cana")
        themeScreen={estoque()}
        atalhos(coluna,
            Triple("Novo estoque",FieldIcon.ADD,{editarProgressoColheita(true)}),
            Triple("Vários lotes",FieldIcon.STOCK,{cadastrarLotes()}),
            Triple("Compartilhar",FieldIcon.SHARE,{selecionarEstoques()}),
            Triple("Calendário",FieldIcon.CALENDAR,{calendario(parent={estoque()})}))
        coluna.addView(secao("Estoques salvos"))
        val results=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;tag="resultadosEstoque"}
        fun render() {
            results.removeAllViews()
            val all=listaEstoques()
            val rows=(all.length()-1 downTo 0).mapNotNull {all.optJSONObject(it)}.filter {
                QuickFind.matches(buscaEstoque,it.optString("os"),it.optString("talhoes"),it.optString("observacoes"))
            }
            for(item in rows) {
                val lote=item.optString("os").ifBlank {"Sem lote"}
                val detalhe="Talhões: ${item.optString("talhoes")}\n${StockBatch.quantity(item.optString("areaRestante"),"ha")} • ${StockBatch.quantity(item.optString("produtividade"),"t/ha")}"+
                    item.optString("atualizadoEm").takeIf {it.isNotBlank()}?.let {"\nAtualizado em $it • ${item.optString("atualizadoPorNome")}"}.orEmpty()
                results.addView(cartao(lote,detalhe) {abrirEstoqueSalvo(item)},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
            }
            if(rows.isEmpty()) results.addView(texto(if(all.length()==0) "Nenhum estoque cadastrado ainda." else "Nenhum lote encontrado. Altere ou apague a busca.",14f))
        }
        coluna.addView(campoBusca("Buscar lote ou talhão",buscaEstoque) {buscaEstoque=it;render()},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        coluna.addView(results)
        refreshList={render()};render()
    }

    private var mapaEstoqueSelecionado: File? = null
    private fun cadastrarLotes() {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val formSession=chaveSessao()
        val ui=AccessUi(this,attach=false)
        val content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(16)) }
        val rows=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        content.addView(texto("Preencha um cartão por lote. Até 20 lotes por cadastro.",14f,palette.text));content.addView(rows)
        val inputs=mutableListOf<Pair<LinearLayout,List<EditText>>>()
        fun addLot() {
            if(inputs.size>=20) { Toast.makeText(this,"Salve estes lotes antes de adicionar outros.",Toast.LENGTH_LONG).show();return }
            val card=ui.card().apply { elevation=0f;background=ui.background(0xFFF1F6F1.toInt()) }
            rows.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
            val fields=listOf("Lote","Talhões","Área (ha) • texto livre","Produtividade (t/ha) • texto livre","Observações (opcional)").map { ui.field(card,it) }
            fields.last().apply {inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE;minLines=2}
            ui.button(card,"Remover este lote",true) { rows.removeView(card);inputs.removeAll { it.first===card } }
            inputs.add(card to fields)
        }
        addLot()
        ui.button(content,"+ Adicionar outro lote",true) { addLot() }
        val dialog=AlertDialog.Builder(this).setTitle("Cadastrar vários lotes").setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("Cancelar",null).setPositiveButton("Salvar todos",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val drafts=inputs.map { (_,fields)->StockBatch.Draft(fields[0].text.toString(),fields[1].text.toString(),fields[2].text.toString(),fields[3].text.toString(),fields[4].text.toString()) }
                val records=try { StockBatch.records(drafts,dataHoje()) } catch(error:IllegalArgumentException) {
                    Toast.makeText(this,error.message,Toast.LENGTH_LONG).show();return@setOnClickListener
                }
                fun saveBatch(update:Boolean) {
                    if(!acessoConfirmado||chaveSessao()!=formSession||!exigirGestor()) return
                    val all=listaEstoques();val saved=mutableListOf<JSONObject>()
                    for(record in records) {
                        val existing=FieldWorkflow.matches(all,record)
                        if(update&&existing.size==1) {
                            val previous=existing.single();for(key in listOf("os","talhoes","areaRestante","produtividade")) previous.put(key,record.get(key))
                            if(record.optString("observacoes").isNotBlank()) previous.put("observacoes",record.getString("observacoes"))
                            for(i in 0 until all.length()) if(all.getJSONObject(i).optString("id")==previous.optString("id")) all.put(i,previous)
                            saved.add(previous)
                        } else {all.put(record);saved.add(record)}
                    }
                    guardar("estoques_salvos",all);dialog.dismiss();estoque()
                    AlertDialog.Builder(this).setTitle("${saved.size} lote(s) salvo(s)").setMessage("Deseja compartilhar esses lotes juntos?")
                        .setNegativeButton("Agora não",null).setPositiveButton("Compartilhar") {_,_->compartilharLotes(saved)}.show()
                }
                val matches=records.sumOf {FieldWorkflow.matches(listaEstoques(),it).size}
                if(matches==0) saveBatch(false) else AlertDialog.Builder(this).setTitle("Há lotes já cadastrados")
                    .setMessage("Atualizar os lotes com um único registro correspondente? Os demais serão salvos separadamente, preservando o histórico.")
                    .setPositiveButton("Atualizar existentes") {_,_->saveBatch(true)}.setNeutralButton("Salvar separados") {_,_->saveBatch(false)}.setNegativeButton("Voltar",null).show()
            }
        }
        dialog.show()
    }
    private fun selecionarEstoques() {
        if(!exigirGestor()) return
        val all=listaEstoques()
        if(all.length()==0) { Toast.makeText(this,"Cadastre um estoque antes de compartilhar.",Toast.LENGTH_LONG).show();return }
        val records=(all.length()-1 downTo 0).mapNotNull { all.optJSONObject(it) }
        val selected=BooleanArray(records.size)
        val labels=records.map { "Lote ${it.optString("os").ifBlank { "não informado" }} • ${StockBatch.quantity(it.optString("areaRestante"),"ha")}\nTalhões: ${it.optString("talhoes")}" }.toTypedArray()
        val dialog=AlertDialog.Builder(this).setTitle("Selecione os estoques")
            .setMultiChoiceItems(labels,selected) { _,index,value->selected[index]=value }
            .setNegativeButton("Cancelar",null).setNeutralButton("Selecionar todos",null).setPositiveButton("Continuar",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { for(i in selected.indices) {selected[i]=true;dialog.listView.setItemChecked(i,true)} }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ids=records.filterIndexed { index,_->selected[index] }.map { it.optString("id") }.toSet()
                val chosen=StockBatch.selected(all,ids)
                if(chosen.isEmpty()) { Toast.makeText(this,"Selecione pelo menos um lote.",Toast.LENGTH_LONG).show();return@setOnClickListener }
                if(chosen.any { !StockBatch.complete(it) }) { Toast.makeText(this,"Complete lote, talhões, área e produtividade dos estoques selecionados antes de compartilhar.",Toast.LENGTH_LONG).show();return@setOnClickListener }
                dialog.dismiss();compartilharLotes(chosen)
            }
        };dialog.show()
    }
    private fun compartilharLotes(records:List<JSONObject>) {
        if(!exigirGestor()) return
        startActivity(Intent(this,StockShareActivity::class.java)
            .putExtra("team",teamStore!!.team)
            .putStringArrayListExtra("ids",ArrayList(records.map { it.optString("id") })))
    }
    private fun fotoEstoque(): File? {
        val caminho = progresso().optString("fotoEstoque")
        return if (caminho.isNotBlank()) File(caminho).takeIf { it.exists() } else null
    }
    private fun escolherFotoEstoque() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }, 306)
        } catch (e: Exception) {
            Toast.makeText(this, "Não foi possível abrir a galeria", Toast.LENGTH_LONG).show()
        }
    }

    private fun mapasDisponiveisEstoque():List<PaintedMapPicker.Item> =
        teamStore?.let(PaintedMapPicker::items).orEmpty()

    private fun escolherCompartilhamentoEstoque() {
        if (!exigirGestor()) return
        val p = progresso()
        if (p.optString("os").isBlank() || p.optString("talhoes").isBlank() ||
            p.optString("areaRestante").isBlank() || p.optString("produtividade").isBlank()) {
            AlertDialog.Builder(this).setTitle("Complete o estoque")
                .setMessage("Informe lote, talhões, área e produtividade antes de compartilhar.")
                .setPositiveButton("Preencher") { _, _ -> editarProgressoColheita() }
                .setNegativeButton("Cancelar", null).show()
            return
        }
        val foto = fotoEstoque()
        if (foto != null) {
            mapaEstoqueSelecionado = foto
            compartilharEstoqueMensagem()
            return
        }
        val mapas = mapasDisponiveisEstoque()
        if (mapas.isEmpty()) {
            mapaEstoqueSelecionado = null
            compartilharEstoqueMensagem()
            return
        }
        val nomes = mapas.map { it.title } + "Sem foto do mapa"
        AlertDialog.Builder(this).setTitle("Foto para o estoque")
            .setItems(nomes.toTypedArray()) { _, indice ->
                mapaEstoqueSelecionado = mapas.getOrNull(indice)?.file
                compartilharEstoqueMensagem()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun progresso(): JSONObject = try {
        JSONObject(getSharedPreferences("controle_colheita", 0).getString("progresso", "{}") ?: "{}")
    } catch (_: Exception) { JSONObject() }

    private fun editarProgressoColheita(novo:Boolean=false) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val formSession=chaveSessao()
        val original=if(novo) JSONObject() else progresso()
        val assistance=if(novo) takeAssistance(OperationalAssistant.Module.STOCK) else null
        val draftKey=assistance?.let {"estoque_assistido_${it.key}"}?:"estoque_${if(novo) "novo" else original.optString("id","atual")}"
        var current=assistance?.fields?:rascunhos().read(draftKey)?:original
        val ui=AccessUi(this,false)
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(16))}
        if(rascunhos().read(draftKey)!=null) body.addView(texto("Rascunho recuperado • confira antes de salvar",13f,palette.accent))
        val lot=ui.field(body,"Lote (ex.: K/39)").apply {setText(current.optString("os"))}
        val plots=ui.field(body,"Talhões (ex.: 1 a 10, 25, 301)").apply {setText(current.optString("talhoes"));inputType=android.text.InputType.TYPE_CLASS_TEXT}
        val area=ui.field(body,"Área restante (ha) • texto livre").apply {setText(current.optString("areaRestante",current.optString("areaTotal")))}
        val yield=ui.field(body,"Produtividade (t/ha) • texto livre").apply {setText(current.optString("produtividade"))}
        val observations=ui.field(body,"Observações (opcional)").apply {setText(current.optString("observacoes"));inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE;minLines=2}
        fun capture()=JSONObject(current.toString()).put("os",lot.text.toString()).put("talhoes",plots.text.toString()).put("areaRestante",area.text.toString()).put("produtividade",yield.text.toString()).put("observacoes",observations.text.toString())
        val saveDraft=registrarRascunho(draftKey,listOf(lot,plots,area,yield,observations),::capture)
        val photoLabel=texto("",13f,palette.muted)
        fun updatePhoto() {photoLabel.text=if(current.optString("fotoEstoque").isBlank()) "Sem foto anexada" else "Foto / mapa anexado ao rascunho";saveDraft()}
        body.addView(botao("Seleção rápida de talhões (1 a 500)") {
            val entrada = campo("Ex.: 1-10, 15, 28-35, 500", plots.text.toString())
            AlertDialog.Builder(this).setTitle("Selecionar talhões")
                .setMessage("Digite números de 1 a 500 separados por vírgulas. Use hífen para intervalos.")
                .setView(entrada)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Aplicar") { _, _ ->
                    val selecionados = sortedSetOf<Int>()
                    var valido = true
                    for (parte in entrada.text.toString().split(",")) {
                        val pedaco = parte.trim()
                        if (pedaco.isEmpty()) continue
                        val faixa = pedaco.replace(Regex("\\s+[aA]\\s+"), "-")
                            .split("-").map { it.trim().toIntOrNull() }
                        if (faixa.size !in 1..2 || faixa.any { it == null }) {
                            valido = false; break
                        }
                        val primeiro = faixa.first()!!
                        val ultimo = faixa.last()!!
                        if (primeiro !in 1..500 || ultimo !in 1..500 || ultimo < primeiro) {
                            valido = false; break
                        }
                        for (n in primeiro..ultimo) selecionados.add(n)
                    }
                    if (valido && selecionados.isNotEmpty()) {
                        plots.setText(selecionados.joinToString(", "))
                    } else {
                        Toast.makeText(this, "Use talhões de 1 a 500. Ex.: 1-10, 25, 301", Toast.LENGTH_LONG).show()
                    }
                }.show()
        })
        ui.button(body,"Escolher lote já cadastrado",true) {
            val records=FieldReports.rows(listaEstoques())
            AlertDialog.Builder(this).setTitle("Atualizar lote salvo").setItems(records.map {"${it.optString("os")} • ${it.optString("talhoes")}"}.toTypedArray()) {_,i->
                current=JSONObject(records[i].toString());lot.setText(current.optString("os"));plots.setText(current.optString("talhoes"));area.setText(current.optString("areaRestante"));yield.setText(current.optString("produtividade"));observations.setText(current.optString("observacoes"));updatePhoto()
            }.setNegativeButton("Cancelar",null).show()
        }
        ui.button(body,"Adicionar foto / mapa pintado",true) {
            saveDraft()
            val maps=mapasDisponiveisEstoque()
            AlertDialog.Builder(this).setTitle("Adicionar foto").setItems(if(maps.isEmpty()) arrayOf("Tirar foto agora","Escolher da galeria") else arrayOf("Tirar foto agora","Escolher da galeria","Usar mapa pintado salvo")) {_,option->
                if(option in 0..1) {
                    receberFotoEstoque={file->if(acessoConfirmado&&chaveSessao()==formSession) {current.put("fotoEstoque",file.path);updatePhoto()}}
                    if(option==0) tirarFoto(306) else escolherFotoEstoque()
                } else PaintedMapPicker.show(this,maps) {file->current.put("fotoEstoque",file.path);updatePhoto()}
            }.setNegativeButton("Cancelar",null).show()
        }
        body.addView(photoLabel);photoLabel.text=if(current.optString("fotoEstoque").isBlank()) "Sem foto anexada" else "Foto / mapa anexado"
        val dialog=AlertDialog.Builder(this).setTitle(if(novo) "Novo estoque" else "Editar estoque").setView(ScrollView(this).apply {addView(body)})
            .setNegativeButton("Fechar e guardar rascunho") {_,_->saveDraft();salvarRascunhoAtivo=null;receberFotoEstoque=null}.setPositiveButton("Salvar",null).create()
        fun finish(row:JSONObject) {
            if(!acessoConfirmado||chaveSessao()!=formSession||!exigirGestor()) return
            salvarEstoqueAtual(row);rascunhos().clear(draftKey);salvarRascunhoAtivo=null;receberFotoEstoque=null
            dialog.dismiss();estoque()
            AlertDialog.Builder(this).setTitle("Estoque salvo neste celular").setMessage("O registro será sincronizado com a equipe quando houver conexão. Deseja compartilhar agora?")
                .setPositiveButton("Compartilhar") {_,_->escolherCompartilhamentoEstoque()}.setNegativeButton("Agora não",null).show()
        }
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val row=capture()
            try {FieldWorkflow.requireStock(row)} catch(error:IllegalArgumentException) {Toast.makeText(this,error.message,Toast.LENGTH_LONG).show();return@setOnClickListener}
            val duplicates=FieldWorkflow.matches(listaEstoques(),row)
            if(duplicates.isEmpty()) finish(row)
            else AlertDialog.Builder(this).setTitle("Este lote já está cadastrado").setItems((duplicates.map {"Atualizar ${it.optString("os")} • ${it.optString("talhoes")}"}+"Salvar como registro separado").toTypedArray()) {_,i->
                if(i==duplicates.size) finish(row) else {
                    val merged=JSONObject(duplicates[i].toString());for(key in listOf("os","talhoes","areaRestante","produtividade","fotoEstoque")) if(row.has(key)) merged.put(key,row.get(key))
                    if(row.optString("observacoes").isNotBlank()||row.optString("id")==merged.optString("id")) merged.put("observacoes",row.optString("observacoes"))
                    finish(merged)
                }
            }.setNegativeButton("Voltar",null).show()
        }}
        dialog.setOnDismissListener {if(salvarRascunhoAtivo===saveDraft) {saveDraft();salvarRascunhoAtivo=null;receberFotoEstoque=null}}
        dialog.show()
    }

    private fun historicoEstoque() {
        val coluna = pagina("Histórico do estoque")
        themeScreen={historicoEstoque()}
        val arr = dados("historico_estoque")
        if (arr.length() == 0) coluna.addView(texto("Nenhum registro salvo ainda."))
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val resumo = "${o.optString("data")} • O.S. ${o.optString("os")}"
            val detalhe = StockBatch.details(o)
            coluna.addView(cartao(resumo, detalhe) {},
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
    }

    private fun arquivoMapaAtual(): File? {
        val id = getSharedPreferences("controle_colheita", 0).getString("ultimo_mapa", "") ?: ""
        if (id.isBlank() && mapaEstoqueSelecionado == null && fotoEstoque() == null) return null
        return (mapaEstoqueSelecionado ?: fotoEstoque()
            ?: File(filesDir, "mapa_relatorio_$id.png")).takeIf { it.exists() }
    }

    private fun textoEstoque(): String {
        val p = progresso()
        val date=java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",Locale("pt","BR")).format(java.util.Date())
        return StockBatch.singleText(p,TeamPolicy.label(teamStore!!.team),date)
    }

    private fun nomeOriginalMapaEstoque(arquivo: File?): String {
        val selecionado = arquivo?.name?.takeIf {
            it.startsWith("mapa_relatorio_") && it.endsWith(".png")
        }?.removePrefix("mapa_relatorio_")?.removeSuffix(".png")
        val id = selecionado ?: getSharedPreferences("controle_colheita", 0)
            .getString("ultimo_mapa", "").orEmpty()
        return if (id.isNotBlank() && arquivo?.name?.startsWith("mapa_relatorio_") == true) {
            nome(id).substringBeforeLast('.', nome(id))
        } else if (arquivo?.name == "foto_estoque_atual.jpg") {
            getSharedPreferences("controle_colheita", 0)
                .getString("nome_foto_estoque", "Foto do estoque").orEmpty()
                .substringBeforeLast('.', "Foto do estoque")
        } else arquivo?.nameWithoutExtension ?: "Mapa"
    }

    private fun compartilharEstoqueMensagem() {
        if(!exigirGestor()) return
        val store=teamStore?:return;val uid=teamAccess?.uid?:return
        val record=JSONObject(progresso().toString()).apply {
            remove("fotoEstoque")
            mapaEstoqueSelecionado?.takeIf {it.isFile}?.let {put("fotoEstoque",it.path)}
        }
        StockSharing.share(this,store,listOf(record),textoEstoque()) {
            acessoConfirmado&&podeGerenciar()&&teamStore?.team==store.team&&teamAccess?.uid==uid
        }
    }

    private fun salvarImagemMapa() {
        val arquivo = if(chaveAtual.isNotBlank()) File(filesDir,"mapa_relatorio_$chaveAtual.png").takeIf {it.isFile} else arquivoMapaAtual()
        if (arquivo == null) { Toast.makeText(this, "Abra e pinte um mapa primeiro", Toast.LENGTH_LONG).show(); return }
        imagemPendente = arquivo
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/png"
            putExtra(Intent.EXTRA_TITLE, nomeOriginalMapaEstoque(arquivo) + ".png")
        }, 304)
    }

    private fun novaMovimentacao() {
        pausarSincronizacao()
        val corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val tipo = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("Entrada", "Saída"))
        }
        val turno = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("A", "B", "C"))
        }
        turno.setSelection(TeamPolicy.shifts.indexOf(teamStore!!.team.substringAfterLast('_')))
        turno.isEnabled = false
        val quantidade = EditText(this).apply {AppTheme.field(this)

            hint = "Quantidade em toneladas"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val os = EditText(this).apply {AppTheme.field(this)
 hint = "Número da O.S. (opcional)" }
        val obs = EditText(this).apply {AppTheme.field(this)
 hint = "Talhão / observação" }
        corpo.addView(TextView(this).apply { text = "Tipo de movimentação" })
        corpo.addView(tipo)
        corpo.addView(TextView(this).apply { text = "" })
        turno.visibility=View.GONE
        corpo.addView(quantidade)
        corpo.addView(os)
        corpo.addView(obs)
        AlertDialog.Builder(this).setTitle("Nova movimentação").setView(corpo)
            .setPositiveButton("Salvar") { _, _ ->
                val valor = quantidade.text.toString().replace(',', '.').toDoubleOrNull()
                if (valor == null || valor <= 0) {
                    Toast.makeText(this, "Informe uma quantidade válida", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val objeto = JSONObject().apply {
                    put("tipo", tipo.selectedItem.toString())
                    put("turno", teamStore!!.team.substringAfterLast('_'))
                    put("quantidade", valor)
                    put("os", os.text.toString())
                    put("observacao", obs.text.toString())
                    put("data", java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(java.util.Date()))
                }
                val dados = registros()
                dados.put(objeto)
                guardar("movimentos",dados)
                estoque()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun dataHoje(): String =
        java.text.SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(java.util.Date())

    private fun dataRegistro(obj: JSONObject): String {
        val cadastrada = obj.optString("dataCadastro")
        if (cadastrada.isNotBlank()) return cadastrada.take(10)
        // Compatibilidade com registros anteriores: usar a data do identificador,
        // quando ele representa o instante de criação em milissegundos.
        val timestamp = obj.optString("id").toLongOrNull()
        return if (timestamp != null && timestamp > 946684800000L && timestamp < 4102444800000L)
            java.text.SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(java.util.Date(timestamp))
        else obj.optString("data").take(10).ifBlank { "Sem data" }
    }

    private fun calendario(dataInicial: String = dataHoje(), parent: () -> Unit = { inicio() }) {
        if (!exigirGestor()) return
        val coluna = pagina("Calendário", parent)
        themeScreen={calendario(dataInicial,parent)}
        refreshList = { calendario(dataInicial, parent) }
        coluna.addView(botao("📅 Escolher data: $dataInicial") {
            val partes = dataInicial.split("/")
            val hoje = java.util.Calendar.getInstance()
            val dia = partes.getOrNull(0)?.toIntOrNull() ?: hoje.get(java.util.Calendar.DAY_OF_MONTH)
            val mes = partes.getOrNull(1)?.toIntOrNull()?.minus(1) ?: hoje.get(java.util.Calendar.MONTH)
            val ano = partes.getOrNull(2)?.toIntOrNull() ?: hoje.get(java.util.Calendar.YEAR)
            android.app.DatePickerDialog(this, { _, a, m, d ->
                calendario(String.format(Locale("pt", "BR"), "%02d/%02d/%04d", d, m + 1, a), parent)
            }, ano, mes, dia).show()
        })
        coluna.addView(texto("Registros de $dataInicial",18f,palette.text))
        val estoques = listaEstoques()
        var encontrados = 0
        coluna.addView(texto("ESTOQUES", 16f, palette.accent))
        for (i in estoques.length() - 1 downTo 0) {
            val item = estoques.optJSONObject(i) ?: continue
            if (dataRegistro(item) != dataInicial) continue
            encontrados++
            val lote = item.optString("os").ifBlank { "Sem lote" }
            coluna.addView(cartao(lote, "Talhões: ${item.optString("talhoes")} • Área: ${StockBatch.quantity(item.optString("areaRestante"),"ha")}") {
                abrirEstoqueSalvo(item)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        coluna.addView(texto("PENDÊNCIAS", 16f, palette.accent))
        val pend = dados("pendencias")
        for (i in pend.length() - 1 downTo 0) {
            val item = pend.optJSONObject(i) ?: continue
            if (dataRegistro(item) != dataInicial) continue
            encontrados++
            coluna.addView(cartao(item.optString("equipamento", "Pendência") +
                if (MaintenanceRecords.isArchived(item)) " • Excluída" else "", item.optString("descricao")) {
                comRegistroAtual("pendencias", item.optString("id")) { opcoesPendencia(it) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        coluna.addView(texto("OCORRÊNCIAS DE CAMPO", 16f, palette.accent))
        val ocorrencias = dados("ocorrencias_campo")
        for (i in ocorrencias.length() - 1 downTo 0) {
            val item = ocorrencias.optJSONObject(i) ?: continue
            if (RainRecords.isRain(item)) continue
            if (dataRegistro(item) != dataInicial) continue
            encontrados++
            val idx = i
            coluna.addView(cartao(item.optString("tipo"), item.optString("localizacao")) { comRegistroAtual("ocorrencias_campo", item.optString("id")) { opcoesOcorrencia(it) } },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        coluna.addView(texto("CHUVA DO TURNO", 16f, palette.accent))
        for (item in RainRecords.readings(ocorrencias).filter { it.optString("dataCadastro") == dataInicial }) {
            encontrados++
            coluna.addView(cartao("Chuva • ${RainRecords.label(item)}", item.optString("observacaoChuva")) {
                comRegistroAtual(RainRecords.GROUP, item.optString("id")) { index ->
                    dados(RainRecords.GROUP).optJSONObject(index)?.let { detalhesChuva(it) }
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val day=RainRecords.date(dataInicial)
        val calendarTrucks=if(day==null) dados("caminhoes") else TruckRecords.until(dados("caminhoes"),java.time.LocalDateTime.of(day,java.time.LocalTime.MAX))
        val trucks=if(day==null) emptyList() else TruckRecords.rows(calendarTrucks,day)
        coluna.addView(texto("CAMINHÕES",16f,palette.accent))
        for(item in trucks) {
            encontrados++
            coluna.addView(cartao("Caminhão ${item.optString("numero")}",TruckRecords.details(item)) {
                comRegistroAtual("caminhoes",item.optString("id")) {editarCaminhao(it)}
            },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(8)})
        }
        relatorioAtual={
            val groups=listOf("estoques_salvos","pendencias","ocorrencias_campo","movimentos")
            val sections=groups.map {group->FieldReports.group(RecordArchive.labels[group]?:group,group,FieldReports.rows(dados(group)).filter {dataRegistro(it)==dataInicial})}+
                FieldReports.trucks(TeamPolicy.label(teamStore!!.team),dataInicial,trucks,TruckRecords.summary(calendarTrucks,day)).sections
            FieldReport("Registros do dia",TeamPolicy.label(teamStore!!.team),dataInicial,sections)
        }
        coluna.addView(botao("Compartilhar o dia por imagem") {relatorioAtual?.invoke()?.let(::compartilharRelatorio)})
        if (encontrados == 0) coluna.addView(texto("Nenhum registro nesta data.", 14f))
    }

    private fun fotosPendencia(obj: JSONObject): List<File> {
        val arr = obj.optJSONArray("fotos")
        val caminhos = if (arr != null && arr.length() > 0)
            (0 until arr.length()).map { arr.optString(it) }
        else listOf(obj.optString("foto"))
        return caminhos.filter { it.isNotBlank() }.map { File(it) }.filter { it.isFile }
    }

    private fun compartilharPendenciaMenu(obj:JSONObject) {
        val id=obj.optString("id")
        escolherEnvioPendencias(false) {
            val all=maintenanceCatalog();FieldWorkflow.enrich(all,FieldReports.rows(all).filter {MaintenanceShareData.issue(it)&&it.optString("id")==id})
        }
    }
    private fun compartilharPendenciasAbertas(imagem:Boolean=false,equipamento:String?=null) {
        escolherEnvioPendencias(imagem) {val all=maintenanceCatalog();FieldWorkflow.enrich(all,MaintenanceShareData.open(all,equipamento).filter {!filtroParadaChuva||it.optBoolean("paradaChuva")})}
    }
    private fun escolherEnvioPendencias(imagem:Boolean,ler:()->List<JSONObject>) {
        val store=teamStore?:return;val uid=teamAccess?.uid?:return
        fun allowed()=acessoConfirmado&&teamStore?.team==store.team&&teamAccess?.uid==uid
        if(!allowed()) return
        val rows=ler()
        if(rows.isEmpty()) {Toast.makeText(this,"Nenhuma pendência disponível para compartilhar.",Toast.LENGTH_LONG).show();return}
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(12))}
        body.addView(texto("${TeamPolicy.label(store.team)}\n${rows.size} pendência${if(rows.size==1) "" else "s"}",15f))
        val format=RadioGroup(this).apply {orientation=RadioGroup.VERTICAL;tag="formatoEnvioPendencias"}
        for((index,label) in listOf("Mensagem para WhatsApp","Imagem").withIndex()) format.addView(RadioButton(this).apply {
            id=if(index==0) 5101 else 5102;text=label;setTextColor(palette.text);textSize=16f;minHeight=dp(48)
            buttonTintList=ColorStateList.valueOf(palette.accent)
        })
        format.check(if(imagem) 5102 else 5101);body.addView(format,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(12)})
        val photosAvailable=rows.any {MaintenanceShareData.photos(store.files,it).isNotEmpty()}
        val photos=CheckBox(this).apply {
            text="Incluir fotos disponíveis neste celular";tag="incluirFotosPendencias";isChecked=photosAvailable;isEnabled=photosAvailable
            textSize=15f;setTextColor(palette.text);minHeight=dp(48);buttonTintList=ColorStateList.valueOf(palette.accent)
        }
        body.addView(photos)
        body.addView(texto(if(photosAvailable) "Desmarque para enviar sem fotos. Na imagem, descrição e fotos ficam juntas." else "Sem fotos neste celular. Todas as informações podem ser enviadas normalmente.",13f,palette.muted))
        AlertDialog.Builder(this).setTitle(if(rows.size==1) "Compartilhar pendência" else "Compartilhar pendências")
            .setView(ScrollView(this).apply {addView(body)}).setNegativeButton("Cancelar",null).setPositiveButton("Compartilhar") {_,_->
                if(allowed()) {
                    // Refresh the team list now: completed/deleted issues must not enter an open-issues shipment.
                    val current=ler()
                    MaintenanceSharing.share(this,store,current,format.checkedRadioButtonId==5102,photos.isChecked,::allowed)
                }
            }.show()
    }

    private fun maintenanceCatalog(): JSONArray = synchronized(teamStore?.lock ?: this) {
        val prefs = getSharedPreferences("registros_v3", 0)
        val raw = try { JSONArray(prefs.getString("pendencias", "[]")) } catch (_: Exception) { JSONArray() }
        val merged = MaintenanceRecords.merge(MaintenanceRecords.issues(raw), raw)
        if (merged.toString() != raw.toString()) prefs.edit().putString("pendencias", merged.toString()).apply()
        merged
    }
    private fun arquivarManutencao(item: JSONObject) = MaintenanceRecords.archive(item,
        teamAccess!!.uid, teamAccess!!.profile["nome"]?.toString().orEmpty(),
        java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(java.util.Date()))
    private fun archiveDate()=java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",Locale("pt","BR")).format(java.util.Date())
    private fun restaurarEquipamento(number:String) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val all=maintenanceCatalog()
        val catalog=(0 until all.length()).mapNotNull {all.optJSONObject(it)}.firstOrNull {MaintenanceRecords.isEquipment(it)&&MaintenanceRecords.number(it.optString("equipamento"))==number&&RecordArchive.archived(it)}?:return
        val legacy=catalog.optString("exclusaoEquipamentoId").isBlank()
        val options=CheckBox(this).apply {
            text=if(legacy) "Restaurar também todas as pendências excluídas deste equipamento" else "Restaurar também as pendências excluídas junto com ele"
            isChecked=!legacy;setPadding(dp(18),dp(8),dp(18),dp(12))
        }
        AlertDialog.Builder(this).setTitle("Restaurar equipamento $number?")
            .setMessage("O equipamento voltará à lista ativa desta equipe. Informações, fotos locais e histórico serão preservados. Pendências já concluídas continuarão concluídas."+
                if(legacy) "\n\nNesta exclusão antiga, não é possível separar quais pendências foram excluídas junto. Marque a opção somente se quiser trazer todas as excluídas." else "")
            .setView(options).setNegativeButton("Cancelar",null).setPositiveButton("Restaurar") { _,_->
                if(!exigirGestor()) return@setPositiveButton
                try {
                    synchronized(teamStore!!.lock) {
                        val current=todosRegistros("pendencias")
                        val restored=MaintenanceRecords.restoreEquipment(current,number,options.isChecked,teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate())
                        getSharedPreferences("registros_v3",0).edit().putString("pendencias",restored.toString()).commit()
                    }
                    pendenciasEquipamento(number)
                } catch(error:Exception) {Toast.makeText(this,error.message?:"Não foi possível restaurar. Atualize a lista.",Toast.LENGTH_LONG).show()}
            }.show()
    }
    private fun registrosExcluidos() {
        if(!exigirGestor()) return
        val column=pagina("Registros excluídos")
        themeScreen={registrosExcluidos()}
        refreshList={registrosExcluidos()}
        column.addView(texto("${TeamPolicy.label(teamStore!!.team)}\nRestaure um item para voltar a editá-lo. Dados e fotos locais permanecem preservados.",14f))
        var count=0
        for((group,label) in RecordArchive.labels) {
            val all=todosRegistros(group)
            for(i in all.length()-1 downTo 0) {
                val record=all.optJSONObject(i)?:continue
                if(!RecordArchive.archived(record)) continue
                count++
                column.addView(cartao(RecordArchive.title(group,record),"$label • ${record.optString("arquivadoEm","Data não registrada")}\nToque para consultar e restaurar") {
                    detalhesExcluido(group,record.optString("id"))
                },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
            }
        }
        if(count==0) column.addView(texto("Nenhum registro excluído preservado nesta equipe.",15f))
    }
    private fun detalhesExcluido(group:String,id:String) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val all=todosRegistros(group)
        val record=(0 until all.length()).mapNotNull {all.optJSONObject(it)}.firstOrNull {it.optString("id")==id&&RecordArchive.archived(it)}?:return
        AlertDialog.Builder(this).setTitle(RecordArchive.title(group,record)).setMessage(RecordArchive.description(record).ifBlank {"Registro preservado no histórico."})
            .setNegativeButton("Fechar",null)
            .setNeutralButton("Ver fotos") { _,_->
                val photo=StockShareFiles.photo(filesDir,record)
                if(photo!=null) AlertDialog.Builder(this).setView(ImageView(this).apply {setImageBitmap(StockShareFiles.decode(photo,1200));adjustViewBounds=true}).setPositiveButton("Fechar",null).show()
                else mostrarFotos(record)
            }
            .setPositiveButton("Restaurar") { _,_->
                if(group=="pendencias"&&MaintenanceRecords.isEquipment(record)) restaurarEquipamento(MaintenanceRecords.number(record.optString("equipamento")))
                else if(group=="historico_os") restaurarOrdemServico(id)
                else confirmarRestauracao(group,id)
            }.show()
    }
    private fun confirmarRestauracao(group:String,id:String) {
        if(!exigirGestor()) return
        AlertDialog.Builder(this).setTitle("Restaurar registro?").setMessage("O item voltará à lista correspondente desta equipe. O estado de conclusão e o histórico serão preservados. Se for uma pendência de equipamento excluído, o equipamento também voltará à lista.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Restaurar") { _,_->
                if(!exigirGestor()) return@setPositiveButton
                synchronized(teamStore!!.lock) {
                    var all=todosRegistros(group)
                    val target=(0 until all.length()).mapNotNull {all.optJSONObject(it)}.firstOrNull {it.optString("id")==id&&RecordArchive.archived(it)}?:return@setPositiveButton
                    if(group=="pendencias"&&!PartsRecords.isPart(target)) {
                        val number=MaintenanceRecords.number(target.optString("equipamento"))
                        if(MaintenanceRecords.archivedEquipment(all).contains(number)) all=MaintenanceRecords.restoreEquipment(all,number,false,teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate())
                    }
                    for(i in 0 until all.length()) all.optJSONObject(i)?.takeIf {it.optString("id")==id}?.let {
                        all.put(i,RecordArchive.restore(it,teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate()))
                    }
                    getSharedPreferences(if(group=="movimentos") "controle_colheita" else "registros_v3",0).edit().putString(group,all.toString()).commit()
                }
                registrosExcluidos()
            }.show()
    }

    private fun opcoesEquipamento(equipamento: String, historico: Boolean = false) {
        val number=MaintenanceRecords.number(equipamento)
        val actions=mutableListOf<Pair<String,()->Unit>>(
            (if(historico) "Ver histórico do equipamento" else "Abrir pendências") to {pendenciasEquipamento(number,historico)},
            "Histórico de pendências" to {pendenciasEquipamento(number,true)})
        if(podeGerenciar()) {
            if(historico) actions.add("Restaurar equipamento" to {restaurarEquipamento(number)})
            else actions.addAll(listOf(
                "Excluir só pendências" to {excluirPendenciasEquipamento(number)},
                "Corrigir número do equipamento" to {corrigirEquipamento(number)},
                "Excluir equipamento e suas pendências" to {excluirEquipamento(number)},
                "Manutenção preventiva / horímetro" to {programarPreventiva(number)},
                "Histórico de correções do equipamento" to {historicoCorrecoes("pendencias",MaintenanceRecords.equipmentId(number))}))
        }
        AlertDialog.Builder(this).setTitle("Equipamento $number").setItems(actions.map {it.first}.toTypedArray()) {_,i->actions[i].second()}.show()
    }

    private fun excluirPendenciasEquipamento(equipamento:String) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val number=MaintenanceRecords.number(equipamento);val session=chaveSessao()
        val rows=FieldReports.rows(maintenanceCatalog()).filter {
            MaintenanceShareData.issue(it)&&!RecordArchive.archived(it)&&MaintenanceRecords.number(it.optString("equipamento"))==number
        }
        if(rows.isEmpty()) {AlertDialog.Builder(this).setTitle("Equipamento $number").setMessage("Não há pendências para excluir. O equipamento continua cadastrado.").setPositiveButton("Entendi",null).show();return}
        val selected=BooleanArray(rows.size)
        val options=rows.map {it.optString("descricao").ifBlank {"Sem descrição"}+" • "+MaintenanceShareData.status(it)}.toTypedArray()
        val dialog=AlertDialog.Builder(this).setTitle("Excluir só pendências • $number")
            .setMultiChoiceItems(options,selected) {_,i,checked->selected[i]=checked}
            .setNeutralButton("Selecionar todas",null).setNegativeButton("Cancelar",null).setPositiveButton("Continuar",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val checked=!selected.all {it}
                for(i in selected.indices) {selected[i]=checked;dialog.listView.setItemChecked(i,checked)}
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text=if(checked) "Desmarcar todas" else "Selecionar todas"
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ids=rows.indices.filter {selected[it]}.map {rows[it].optString("id")}.toSet()
                if(ids.isEmpty()) {Toast.makeText(this,"Selecione ao menos uma pendência.",Toast.LENGTH_SHORT).show();return@setOnClickListener}
                if(chaveSessao()!=session||!exigirGestor()) {dialog.dismiss();return@setOnClickListener}
                dialog.dismiss()
                AlertDialog.Builder(this).setTitle("Excluir ${ids.size} pendência(s)?")
                    .setMessage("Somente as pendências selecionadas do equipamento $number sairão da lista ativa. O equipamento continuará cadastrado. Informações e fotos permanecerão no histórico.")
                    .setNegativeButton("Cancelar",null).setPositiveButton("Excluir pendências") {_,_->
                        if(chaveSessao()!=session||!exigirGestor()) return@setPositiveButton
                        synchronized(teamStore!!.lock) {
                            val all=todosRegistros("pendencias")
                            guardarCatalogoManutencao(MaintenanceRecords.archiveIssues(all,number,ids,teamAccess!!.uid,
                                teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate()))
                        }
                        pendenciasEquipamento(number)
                    }.show()
            }
        };dialog.show()
    }

    private fun corrigirEquipamento(number: String) {
        if (!exigirGestor()) return
        pausarSincronizacao()
        val input = campo("Número correto do equipamento", number)
        val dialog = AlertDialog.Builder(this).setTitle("Corrigir equipamento $number").setView(input)
            .setMessage("As pendências e fotos continuarão vinculadas ao equipamento. A correção ficará registrada no histórico.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Salvar correção", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    synchronized(teamStore!!.lock) {
                        val all = maintenanceCatalog()
                        for (i in 0 until all.length()) all.optJSONObject(i)?.let { item ->
                            item.put("__syncBase", teamSync?.baseRevision("pendencias", item.optString("id")) ?: 0L)
                        }
                        val updated = MaintenanceRecords.correctNumber(all, number, input.text.toString(), teamAccess!!.uid,
                            teamAccess!!.profile["nome"]?.toString().orEmpty(),
                            java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(java.util.Date()))
                        getSharedPreferences("registros_v3", 0).edit().putString("pendencias", updated.toString()).apply()
                    }
                    dialog.dismiss(); pendenciasEquipamento(MaintenanceRecords.number(input.text.toString()))
                } catch (error: IllegalArgumentException) { input.error = error.message }
            }
        }
        dialog.show()
    }

    private fun excluirEquipamento(equipamento: String) {
        if (!exigirGestor()) return
        pausarSincronizacao()
        val number = MaintenanceRecords.number(equipamento)
        val related = MaintenanceRecords.issues(maintenanceCatalog())
        val count = (0 until related.length()).mapNotNull { related.optJSONObject(it) }
            .count { MaintenanceRecords.number(it.optString("equipamento")) == number && !MaintenanceRecords.isArchived(it) }
        AlertDialog.Builder(this).setTitle("Excluir equipamento $number?")
            .setMessage("O equipamento e suas $count pendência(s) sairão da lista ativa de ${TeamPolicy.label(teamStore!!.team)}.\n\nTudo permanecerá disponível no histórico, com as informações e fotos deste aparelho.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Excluir e manter no histórico") { _, _ ->
                if (!exigirGestor()) return@setPositiveButton
                synchronized(teamStore!!.lock) {
                    val all = maintenanceCatalog()
                    for (i in 0 until all.length()) all.optJSONObject(i)?.let { item ->
                        if (MaintenanceRecords.number(item.optString("equipamento")) == number)
                            item.put("__syncBase", teamSync?.baseRevision("pendencias", item.optString("id")) ?: 0L)
                    }
                    val updated = MaintenanceRecords.archiveEquipment(all, number, teamAccess!!.uid,
                        teamAccess!!.profile["nome"]?.toString().orEmpty(),
                        java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(java.util.Date()))
                    getSharedPreferences("registros_v3", 0).edit().putString("pendencias", updated.toString()).apply()
                }
                pendencias()
            }.show()
    }

    private fun historicoEquipamentos() {
        val coluna = pagina("Equipamentos excluídos", parent = { pendencias() })
        themeScreen={historicoEquipamentos()}
        refreshList = { historicoEquipamentos() }
        val equipment = MaintenanceRecords.archivedEquipment(maintenanceCatalog())
        for (number in equipment) coluna.addView(cartao("Equipamento $number", if(podeGerenciar()) "Excluído • consultar ou restaurar" else "Excluído • toque para consultar o histórico") {
            opcoesEquipamento(number, true)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        if (equipment.isEmpty()) coluna.addView(texto("Nenhum equipamento excluído nesta equipe.", 15f))
    }
    private fun cadastrarEquipamento() {
        if (!exigirGestor()) return
        pausarSincronizacao()
        val input = campo("Número do equipamento (ex.: 21569)")
        AlertDialog.Builder(this).setTitle("Cadastrar equipamento da equipe").setView(input)
            .setNegativeButton("Cancelar", null).setPositiveButton("Salvar") { _, _ ->
                val number = MaintenanceRecords.number(input.text.toString())
                if (number.isBlank() || number.length > 80) {
                    Toast.makeText(this, "Informe um equipamento com até 80 caracteres.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                synchronized(teamStore?.lock ?: this) {
                    val all = maintenanceCatalog()
                    if(MaintenanceRecords.archivedEquipment(all).contains(number)) {
                        if(podeGerenciar()) restaurarEquipamento(number) else Toast.makeText(this,"Equipamento excluído. Peça ao supervisor para restaurar.",Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    if (MaintenanceRecords.ensureEquipment(all, number)) getSharedPreferences("registros_v3", 0).edit().putString("pendencias", all.toString()).apply()
                }
                pendenciasEquipamento(number)
            }.show()
    }

    private fun equipamentos() {
        val column=pagina("Equipamentos")
        themeScreen={equipamentos()};refreshList={equipamentos()}
        column.addView(texto(TeamPolicy.label(teamStore!!.team),15f,palette.muted).apply {setPadding(0,dp(14),0,dp(8))})
        if(podeGerenciar()) column.addView(botao("Cadastrar equipamento",true) {cadastrarEquipamento()})
        val results=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        fun render() {
            results.removeAllViews()
            val rows=MaintenanceRecords.search(maintenanceCatalog(),buscaEquipamento)
            for(row in rows) results.addView(cartao("Equipamento ${row.number}","${row.open} em aberto • ${row.completed} concluídas") {
                pendenciasEquipamento(row.number)
            },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
            if(rows.isEmpty()) results.addView(texto("Nenhum equipamento encontrado nesta equipe.",14f,palette.muted))
        }
        column.addView(campoBusca("Buscar equipamento",buscaEquipamento) {buscaEquipamento=it;render()})
        column.addView(results)
        render()
    }
    private fun pendencias() {
        val coluna=pagina("Pendências de manutenção")
        themeScreen={pendencias()}
        compartilharImagemAtual={compartilharPendenciasAbertas(imagem=true)}
        val actions = mutableListOf(Triple("Nova pendência",FieldIcon.PENDING,{editarPendencia(-1)}))
        if (podeGerenciar()) actions.add(Triple("Cadastrar equipamento",FieldIcon.EQUIPMENT,{cadastrarEquipamento()}))
        atalhos(coluna,*actions.toTypedArray())
        coluna.addView(CheckBox(this).apply {
            text="Serviços para a parada de chuva";setTextColor(palette.text);minHeight=dp(48);isChecked=filtroParadaChuva
            setOnCheckedChangeListener {_,checked->filtroParadaChuva=checked;pendencias()}
        })
        coluna.addView(botao(if(filtroParadaChuva) "Compartilhar serviços para a parada" else "Compartilhar todas as abertas") {compartilharPendenciasAbertas()})
        coluna.addView(secao("Equipamentos da equipe"))
        val results=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;tag="resultadosEquipamentos"}
        fun render() {
            results.removeAllViews()
            val all=maintenanceCatalog()
            val selectedNumbers=MaintenanceShareData.open(all).filter {it.optBoolean("paradaChuva")}.map {MaintenanceRecords.number(it.optString("equipamento"))}.toSet()
            val equipment=MaintenanceRecords.search(all,buscaEquipamento).filter {!filtroParadaChuva||it.number in selectedNumbers}
            for(summary in equipment) {
                val equipmentRecord=FieldReports.rows(all).firstOrNull {MaintenanceRecords.isEquipment(it)&&MaintenanceRecords.number(it.optString("equipamento"))==summary.number&&!RecordArchive.archived(it)}
                val preventive=PreventiveMaintenance.status(equipmentRecord)
                val rainIssues=if(filtroParadaChuva) MaintenanceShareData.open(all,summary.number).filter {it.optBoolean("paradaChuva")} else emptyList()
                val item=if(filtroParadaChuva) summary.copy(open=rainIssues.size,urgent=rainIssues.count {MaintenanceRecords.urgent(it)}) else summary
                val card=LinearLayout(this).apply {
                    orientation=if(resources.configuration.fontScale>=1.3f||resources.configuration.screenWidthDp<360) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                    gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(76);setPadding(dp(16),dp(14),dp(16),dp(14));isFocusable=true
                    background=GradientDrawable().apply {setColor(palette.surface);cornerRadius=dp(14).toFloat();setStroke(dp(1).coerceAtLeast(1),palette.border)}
                    setOnClickListener {opcoesEquipamento(item.number)}
                }
                val info=LinearLayout(this).apply {
                    orientation=LinearLayout.VERTICAL
                    addView(texto("Equipamento ${item.number}",17f).apply {setTypeface(null,Typeface.BOLD)})
                    addView(texto(if(filtroParadaChuva) "Serviços para parada • Opções ›" else "${item.completed} concluída${if(item.completed==1) "" else "s"} • Opções ›",13f,palette.muted).apply {setPadding(0,dp(5),0,0)})
                    if(preventive.state!=PreventiveMaintenance.State.NONE) addView(texto(preventive.text.lineSequence().first(),13f,when(preventive.state) {PreventiveMaintenance.State.DUE->palette.danger;PreventiveMaintenance.State.SOON->palette.favorite;else->palette.muted}).apply {setPadding(0,dp(6),0,0);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})
                }
                card.addView(info,if(card.orientation==LinearLayout.HORIZONTAL) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2))
                card.addView(TextView(this).apply {
                    val abertas="${item.open} aberta${if(item.open==1) "" else "s"}"
                    text=if(item.urgent>0) "● $abertas\nURGENTE: ${item.urgent}" else if(item.open>0) "● $abertas" else if(preventive.state in setOf(PreventiveMaintenance.State.DUE,PreventiveMaintenance.State.SOON)) "● Revisão" else "✓ Sem pendências"
                    contentDescription=if(item.urgent>0) "Alerta: equipamento ${item.number} tem ${item.urgent} pendências urgentes" else if(item.open>0) "Alerta: equipamento ${item.number} tem ${item.open} pendências abertas" else "Equipamento ${item.number} sem pendências abertas"
                    textSize=13f;setTypeface(null,Typeface.BOLD);setTextColor(if(item.open>0||preventive.state==PreventiveMaintenance.State.DUE) palette.danger else if(preventive.state==PreventiveMaintenance.State.SOON) palette.favorite else palette.accent)
                    gravity=Gravity.CENTER;setPadding(dp(8),dp(6),dp(8),dp(6))
                    background=GradientDrawable().apply {setColor(palette.alternate);cornerRadius=dp(8).toFloat()}
                },LinearLayout.LayoutParams(-2,-2).apply {if(card.orientation==LinearLayout.HORIZONTAL) marginStart=dp(8) else topMargin=dp(8)})
                results.addView(card,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
            }
            if(equipment.isEmpty()) results.addView(texto(if(MaintenanceRecords.summaries(all).isEmpty()) "Cadastre um equipamento para acompanhar as pendências desta equipe." else "Nenhum equipamento encontrado. Altere ou apague a busca.",14f))
        }
        coluna.addView(campoBusca("Buscar equipamento, pendência ou O.S.",buscaEquipamento) {buscaEquipamento=it;render()},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        coluna.addView(results)
        coluna.addView(secao("Histórico"))
        acoes(coluna,"✓ Histórico de concluídas e excluídas" to {historicoPendencias()},"Equipamentos excluídos" to {historicoEquipamentos()})
        refreshList={render()};render()
    }
    private fun pendenciasEquipamento(equipamento: String, concluidas: Boolean = false) {
        val number = MaintenanceRecords.number(equipamento)
        val catalog = maintenanceCatalog()
        val archivedEquipment = (0 until catalog.length()).mapNotNull { catalog.optJSONObject(it) }
            .any { MaintenanceRecords.isEquipment(it) && MaintenanceRecords.number(it.optString("equipamento")) == number && MaintenanceRecords.isArchived(it) }
        val coluna = pagina(if (concluidas) "Histórico $number" else "Equipamento $number",
            parent = { if (concluidas && archivedEquipment) historicoEquipamentos() else if (concluidas) pendenciasEquipamento(number) else pendencias() })
        themeScreen={pendenciasEquipamento(number,concluidas)}
        refreshList = { pendenciasEquipamento(number, concluidas) }
        compartilharImagemAtual={
            escolherEnvioPendencias(true) {
                FieldReports.rows(maintenanceCatalog()).filter {MaintenanceShareData.issue(it)&&MaintenanceRecords.number(it.optString("equipamento"))==number&&
                    (if(concluidas) RecordArchive.archived(it)||it.optBoolean("concluida") else !RecordArchive.archived(it)&&!it.optBoolean("concluida")&&(!filtroParadaChuva||it.optBoolean("paradaChuva")))}
            }
        }
        relatorioAtual={relatorioGrupo(if(concluidas) "Histórico do equipamento $number" else "Pendências do equipamento $number","pendencias",FieldReports.rows(dados("pendencias")).filter {
            MaintenanceRecords.number(it.optString("equipamento"))==number&&(if(concluidas) RecordArchive.archived(it)||it.optBoolean("concluida") else !RecordArchive.archived(it)&&!it.optBoolean("concluida")&&(!filtroParadaChuva||it.optBoolean("paradaChuva")))
        })}
        if(filtroParadaChuva&&!concluidas) {
            coluna.addView(texto("Filtro ativo: serviços para a parada de chuva",14f,palette.accent))
            coluna.addView(botao("Mostrar todas as pendências deste equipamento") {filtroParadaChuva=false;pendenciasEquipamento(number)})
        }
        if (archivedEquipment) coluna.addView(texto("Equipamento excluído • registros preservados no histórico", 15f, palette.muted))
        if(archivedEquipment&&podeGerenciar()) coluna.addView(botao("Restaurar equipamento") {restaurarEquipamento(number)})
        val equipmentRecord=FieldReports.rows(catalog).firstOrNull {MaintenanceRecords.isEquipment(it)&&MaintenanceRecords.number(it.optString("equipamento"))==number}
        val preventive=PreventiveMaintenance.status(equipmentRecord)
        if(preventive.state!=PreventiveMaintenance.State.NONE) coluna.addView(cartao("Manutenção preventiva",preventive.text) {
            if(podeGerenciar()&&!archivedEquipment) programarPreventiva(number)
        },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(12)})
        else if(podeGerenciar()&&!concluidas&&!archivedEquipment) coluna.addView(botao("Programar revisão preventiva") {programarPreventiva(number)})
        if (!concluidas && !archivedEquipment) coluna.addView(botao("+ Adicionar pendência",true) {
            editarPendencia(-1,equipamentoInicial=number)
        })
        val arr = dados("pendencias")
        var total = 0
        val ordered=(arr.length()-1 downTo 0).mapNotNull {arr.optJSONObject(it)}.sortedByDescending {MaintenanceRecords.urgent(it)}
        for (obj in ordered) {
            val archived = MaintenanceRecords.isArchived(obj)
            if ((if (concluidas) !obj.optBoolean("concluida", false) && !archived else obj.optBoolean("concluida", false) || archived) ||
                MaintenanceRecords.number(obj.optString("equipamento")) != number) continue
            if(!concluidas&&filtroParadaChuva&&!obj.optBoolean("paradaChuva")) continue
            total++
            coluna.addView(cartao((if(MaintenanceRecords.urgent(obj)) "🔴 URGENTE • " else "• ") + obj.optString("descricao").ifBlank { "Sem descrição" },
                (if (archived) "Excluída • toque para consultar" else if (concluidas) "Toque para consultar ou reabrir" else "Toque para ver opções")+
                    (if(obj.optBoolean("paradaChuva")) "\nServiço para parada de chuva" else "")+FieldWorkflow.partsLabel(catalog,obj.optString("id")).takeIf {it.isNotBlank()}?.let {"\n$it"}.orEmpty()) {
                comRegistroAtual("pendencias", obj.optString("id")) { opcoesPendencia(it) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        if (total == 0) coluna.addView(texto(if (concluidas) "Nenhuma pendência concluída ou excluída neste equipamento." else if (archivedEquipment) "Nenhuma pendência ativa neste equipamento excluído." else if(filtroParadaChuva) "Nenhum serviço marcado para a parada de chuva neste equipamento." else "Nenhuma pendência aberta. O equipamento continua salvo para novos registros.", 14f))
        coluna.addView(botao(if (concluidas) "Voltar às pendências abertas" else "✓ Histórico deste equipamento") {
            pendenciasEquipamento(number, !concluidas)
        })
        if (!concluidas && !archivedEquipment && podeGerenciar()) coluna.addView(botao("Excluir só pendências") { excluirPendenciasEquipamento(number) })
    }
    private fun historicoPendencias() {
        val coluna = pagina("Histórico de pendências", parent = { pendencias() })
        themeScreen={historicoPendencias()}
        compartilharImagemAtual={escolherEnvioPendencias(true) {
            FieldReports.rows(maintenanceCatalog()).filter {MaintenanceShareData.issue(it)&&(RecordArchive.archived(it)||it.optBoolean("concluida"))}
        }}
        refreshList = { historicoPendencias() }
        val arr = dados("pendencias")
        var total = 0
        for (i in arr.length() - 1 downTo 0) {
            val obj = arr.optJSONObject(i) ?: continue
            if (!obj.optBoolean("concluida", false) && !MaintenanceRecords.isArchived(obj)) continue
            total++
            coluna.addView(cartao(obj.optString("equipamento", "Equipamento"),
                obj.optString("descricao") + if (MaintenanceRecords.isArchived(obj)) " • Excluída em ${obj.optString("arquivadoEm", "data não registrada")}" else " • Concluída em " + obj.optString("dataConclusao", "data não registrada")) {
                comRegistroAtual("pendencias", obj.optString("id")) { opcoesPendencia(it) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        if (total == 0) coluna.addView(texto("Nenhuma pendência concluída ou excluída.", 14f))
    }

    private fun mudarSituacaoPendencia(idx: Int) {
        pausarSincronizacao()
        val arr = dados("pendencias")
        val obj = arr.optJSONObject(idx) ?: return
        if (!exigirGestor() || !exigirEdicao("pendencias", obj)) return
        val concluida = obj.optBoolean("concluida", false)
        AlertDialog.Builder(this)
            .setTitle(if (concluida) "Reabrir pendência?" else "Concluir pendência?")
            .setMessage(if (concluida) "A pendência voltará à lista de pendentes. Fotos e informações serão preservadas."
                else "Confirmar que a manutenção foi concluída? O registro ficará no histórico, com as fotos e informações.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton(if (concluida) "Reabrir" else "Concluir") { _, _ ->
                obj.put("concluida", !concluida)
                if (concluida) {obj.remove("dataConclusao");obj.remove("concluidoPorUid");obj.remove("concluidoPorNome")}
                else obj.put("dataConclusao", java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(java.util.Date())).put("concluidoPorUid",teamAccess!!.uid).put("concluidoPorNome",teamAccess!!.profile["nome"]?.toString().orEmpty())
                guardar("pendencias", arr)
                pendenciasEquipamento(obj.optString("equipamento"))
            }.show()
    }

    private fun opcoesPendencia(idx: Int) {
        pausarSincronizacao()
        val arr = dados("pendencias")
        val obj = arr.optJSONObject(idx) ?: return
        val concluida = obj.optBoolean("concluida", false)
        if (MaintenanceRecords.isArchived(obj)) {
            val dialog=AlertDialog.Builder(this).setTitle("Pendência excluída • ${obj.optString("equipamento")}")
                .setMessage("${obj.optString("descricao")}\n\nExcluída em: ${obj.optString("arquivadoEm", "data não registrada")}\nPor: ${obj.optString("arquivadoPorNome", "gestor da equipe")}")
                .setNegativeButton("Fechar",null)
            if(podeGerenciar()) dialog.setPositiveButton("Restaurar pendência") { _,_->confirmarRestauracao("pendencias",obj.optString("id")) }
                .setNeutralButton("Compartilhar / fotos") { _,_->AlertDialog.Builder(this).setItems(arrayOf("Compartilhar","Ver fotos")) { _,index->if(index==0) compartilharPendenciaMenu(obj) else mostrarFotos(obj)}.show()}
            else dialog.setPositiveButton("Compartilhar") { _,_->compartilharPendenciaMenu(obj)}.setNeutralButton("Ver fotos") { _,_->mostrarFotos(obj)}
            dialog.show()
            return
        }
        if (teamSync?.canEdit("pendencias", obj.optString("id")) == false) {
            AlertDialog.Builder(this).setTitle(obj.optString("equipamento", "Pendência"))
                .setItems(arrayOf("Compartilhar", "Ver fotos")) { _, option ->
                    if (option == 0) compartilharPendenciaMenu(obj) else mostrarFotos(obj)
                }.show()
            return
        }
        val opcoes = listOf("Editar pendência", if (concluida) "↩ Reabrir pendência" else "✓ Concluir pendência",
            "Excluir pendência", "Compartilhar", "Adicionar foto", "Ver fotos", "Peças vinculadas", "Histórico de correções")
            .mapIndexed { index, label -> label to index }.filter { it.second !in setOf(1, 2) || podeGerenciar() }
        AlertDialog.Builder(this).setTitle(obj.optString("equipamento", "Pendência"))
            .setItems(opcoes.map { it.first }.toTypedArray()) { _, escolha ->
                when (opcoes[escolha].second) {
                    0 -> editarPendencia(idx)
                    1 -> mudarSituacaoPendencia(idx)
                    2 -> remover("pendencias", idx) { pendenciasEquipamento(obj.optString("equipamento"), concluida) }
                    3 -> compartilharPendenciaMenu(obj)
                    4 -> {
                        fotoPendente = obj.optString("id")
                        escolherFonteFoto(301)
                    }
                    6 -> {
                        val parts=FieldWorkflow.parts(maintenanceCatalog(),obj.optString("id"))
                        if(parts.isEmpty()) Toast.makeText(this,"Nenhuma peça vinculada. Vincule pelo cadastro de peças.",Toast.LENGTH_LONG).show()
                        else AlertDialog.Builder(this).setTitle("Peças desta pendência").setItems(parts.map {"${it.optString("codigoPeca")} • ${PartsRecords.states[it.optString("situacaoPeca")]}"}.toTypedArray()) {_,i->opcoesPeca(parts[i],PartsRecords.historical(parts[i]))}.show()
                    }
                    7 -> historicoCorrecoes("pendencias",obj.optString("id"))
                    5 -> mostrarFotos(obj)
                }
            }.show()
    }
    private fun dadosPecas():JSONArray = synchronized(teamStore?.lock ?: this) {
        PartsRecords.rows(maintenanceCatalog()).apply {
            for(i in 0 until length()) optJSONObject(i)?.let { it.put("__syncBase",teamSync?.baseRevision("pendencias",it.optString("id")) ?: 0L) }
        }
    }
    private fun guardarPecas(parts:JSONArray) = synchronized(teamStore?.lock ?: this) {
        val old=maintenanceCatalog();val merged=PartsRecords.merge(parts,old)
        val audited=RecordEdits.stamp(old,merged,teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate())
        getSharedPreferences("registros_v3",0).edit().putString("pendencias",audited.toString()).apply()
    }
    private fun rascunhoPecaPrefs()=getSharedPreferences("rascunho_peca_${teamStore!!.team}_${teamAccess!!.uid}",0)
    private fun lerRascunhoPeca():JSONObject?=try { rascunhoPecaPrefs().getString("json",null)?.let(::JSONObject)?.also { draft ->
        val pending=draft.optString("cameraPeca")
        val file=File(pending)
        if(pending.isNotBlank()&&file.isFile&&file.length()>0&&file.canonicalPath.startsWith(filesDir.canonicalPath+File.separator)) {
            val photos=draft.optJSONArray("fotos") ?: JSONArray()
            if((0 until photos.length()).none { photos.optString(it)==pending }) photos.put(pending)
            draft.put("fotos",photos); draft.remove("cameraPeca")
        }
    } } catch(_:Exception) { null }
    private fun pecas(historico:Boolean=false) {
        val coluna=pagina(if(historico) "Histórico de peças" else "Peças a pedir",parent={if(historico) pecas() else inicio()})
        themeScreen={pecas(historico)}
        refreshList={pecas(historico)}
        coluna.addView(texto(TeamPolicy.label(teamStore!!.team),16f,palette.accent))
        if(!historico) {
            coluna.addView(botao("+ Cadastrar peça a pedir",true) { editarPeca() })
            if(lerRascunhoPeca()!=null) coluna.addView(botao("Continuar rascunho de peça") { editarPeca(retomar=true) })
        }
        coluna.addView(texto("Códigos e pedidos são compartilhados com a equipe. As fotos ficam no celular e podem ser enviadas pelo botão Compartilhar.",14f,palette.muted))
        val all=dadosPecas(); var count=0
        for(i in all.length()-1 downTo 0) {
            val item=all.optJSONObject(i) ?: continue
            if(PartsRecords.historical(item)!=historico) continue
            count++
            val title=item.optString("codigoPeca").ifBlank { "Peça sem código" }+" • ${item.optInt("quantidadePeca",1)} un."
            val state=if(MaintenanceRecords.isArchived(item)) "Excluída, mantida no histórico" else PartsRecords.states[item.optString("situacaoPeca")] ?: "A pedir"
            val reference=item.optString("equipamentoReferencia").takeIf { it.isNotBlank() }?.let { "\nEquipamento: $it" }.orEmpty()
            coluna.addView(cartao(title,item.optString("nomePeca",item.optString("descricao"))+reference+"\n$state") {
                pausarSincronizacao()
                val current=dadosPecas(); val selected=(0 until current.length()).mapNotNull { current.optJSONObject(it) }.firstOrNull { it.optString("id")==item.optString("id") }
                if(selected!=null) opcoesPeca(selected,historico) else pecas(historico)
            },LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        }
        if(count==0) coluna.addView(texto(if(historico) "Nenhuma peça recebida ou excluída." else "Nenhuma peça a pedir nesta equipe.",15f))
        if(!historico) coluna.addView(botao("Histórico de peças recebidas e excluídas") { pecas(true) })
    }
    private fun podeEditarPeca(item:JSONObject)= !MaintenanceRecords.isArchived(item) &&
        (podeGerenciar()||item.optString("autorPecaUid")==teamAccess?.uid) && teamSync?.canEdit("pendencias",item.optString("id"))!=false
    private fun opcoesPeca(item:JSONObject,historico:Boolean) {
        val actions=mutableListOf<Pair<String,()->Unit>>()
        if(podeGerenciar()&&MaintenanceRecords.isArchived(item)) actions.add("Restaurar pedido de peça" to {confirmarRestauracao("pendencias",item.optString("id"))})
        if(podeEditarPeca(item)) actions.add("Editar peça / situação" to { editarPeca(item.optString("id")) })
        actions.add("Histórico de correções" to {historicoCorrecoes("pendencias",item.optString("id"))})
        actions.add("Ver fotos" to { verFotosPeca(item) })
        actions.add("Compartilhar pedido por imagem" to { compartilharPeca(item) })
        if(podeGerenciar()&&!MaintenanceRecords.isArchived(item)) actions.add("Excluir e manter no histórico" to {
            AlertDialog.Builder(this).setTitle("Excluir pedido de peça?").setMessage("A peça sairá da lista ativa e permanecerá no histórico com suas informações e fotos locais.")
                .setNegativeButton("Cancelar",null).setPositiveButton("Excluir") { _,_->
                    if(!exigirGestor()) return@setPositiveButton
                    val parts=dadosPecas()
                    for(i in 0 until parts.length()) parts.optJSONObject(i)?.let { if(it.optString("id")==item.optString("id")) parts.put(i,arquivarManutencao(it)) }
                    guardarPecas(parts); pecas(historico)
                }.show()
        })
        AlertDialog.Builder(this).setTitle(item.optString("codigoPeca").ifBlank { "Pedido de peça" })
            .setItems(actions.map { it.first }.toTypedArray()) { _,index->actions[index].second() }.show()
    }
    private fun editarPeca(id:String?=null,retomar:Boolean=false) {
        pausarSincronizacao()
        val formSession=chaveSessao()
        val all=dadosPecas()
        val existing=id?.let { key->(0 until all.length()).mapNotNull { all.optJSONObject(it) }.firstOrNull { it.optString("id")==key } }
        if(id!=null&&(existing==null||!podeEditarPeca(existing))) { Toast.makeText(this,"Somente o autor ou o gestor pode editar esta peça ativa.",Toast.LENGTH_LONG).show(); return }
        if(!retomar&&id==null&&lerRascunhoPeca()!=null) {
            AlertDialog.Builder(this).setTitle("Existe um rascunho de peça")
                .setPositiveButton("Continuar rascunho") { _,_->assistedDraft=null;editarPeca(retomar=true) }
                .setNegativeButton("Descartar e criar outro") { _,_->rascunhoPecaPrefs().edit().clear().apply(); editarPeca() }.show(); return
        }
        val draft=if(retomar) lerRascunhoPeca() ?: return else existing?.let { JSONObject(it.toString()).put("_novo",false) }
            ?: JSONObject().put("id",java.util.UUID.randomUUID().toString()).put("categoriaRegistro","peca").put("_novo",true)
                .put("autorPecaUid",teamAccess!!.uid).put("autorPecaNome",teamAccess!!.profile["nome"]?.toString().orEmpty()).put("dataCadastro",dataHoje())
        if(id==null&&!retomar) takeAssistance(OperationalAssistant.Module.PART)?.fields?.let {seed->
            for(key in seed.keys()) draft.put(key,seed.get(key))
        }
        if(MaintenanceRecords.isArchived(draft)) return
        pecaRascunho=draft
        val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(10)) }
        fun input(label:String,value:String,multi:Boolean=false):EditText {
            body.addView(texto(label,14f,palette.text).apply { setPadding(0,dp(10),0,dp(4)) })
            return campo(label,value).apply {
                setSingleLine(!multi); setTextColor(palette.text); setHintTextColor(palette.muted); textSize=16f
                backgroundTintList=null
                body.addView(this)
            }
        }
        val code=input("Código / número da peça",draft.optString("codigoPeca"))
        val description=input("Nome ou descrição da peça",draft.optString("nomePeca",draft.optString("descricao")),true)
        val quantity=input("Quantidade",draft.optString("quantidadePeca","1")).apply { inputType=android.text.InputType.TYPE_CLASS_NUMBER }
        val reference=input("Equipamento de referência (opcional)",draft.optString("equipamentoReferencia"))
        val state=if(podeGerenciar()) Spinner(this).apply {
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,PartsRecords.states.values.toList())
            setSelection(PartsRecords.states.keys.indexOf(draft.optString("situacaoPeca","a_pedir")).coerceAtLeast(0))
            body.addView(texto("Situação do pedido",14f,palette.text)); body.addView(this)
        } else null
        val linkLabel=texto("",13f,palette.muted)
        fun showLink() {linkLabel.text=if(draft.optString("pendenciaId").isBlank()) "Sem pendência vinculada" else "Pendência vinculada: ${draft.optString("pendenciaDescricao")}"}
        body.addView(botao("Vincular a uma pendência") {
            val open=MaintenanceShareData.open(maintenanceCatalog())
            AlertDialog.Builder(this).setTitle("Pendência da peça").setItems((open.map {"${it.optString("equipamento")} • ${it.optString("descricao")}"}+"Retirar vínculo").toTypedArray()) {_,i->
                val issue=open.getOrNull(i)
                draft.put("pendenciaId",issue?.optString("id").orEmpty()).put("pendenciaDescricao",issue?.optString("descricao").orEmpty())
                if(issue!=null) reference.setText(issue.optString("equipamento"));showLink();salvarRascunhoAtivo?.invoke()
            }.setNegativeButton("Cancelar",null).show()
        });body.addView(linkLabel);showLink()
        val photoCount=texto("",14f,palette.text); body.addView(photoCount)
        fun capture() {
            if(chaveSessao()!=formSession) return
            draft.put("codigoPeca",code.text.toString()).put("nomePeca",description.text.toString()).put("descricao",description.text.toString()).put("quantidadePeca",quantity.text.toString()).put("equipamentoReferencia",reference.text.toString())
                .put("situacaoPeca",state?.let { PartsRecords.states.keys.elementAt(it.selectedItemPosition) } ?: draft.optString("situacaoPeca","a_pedir"))
            pecaRascunho=draft; rascunhoPecaPrefs().edit().putString("json",draft.toString()).apply()
        }
        FieldDrafts.watch(listOf(code,description,quantity,reference)) {capture()}
        salvarRascunhoAtivo={capture()}
        if(state!=null) state.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long) {capture()}
        }
        atualizarFotosPeca={photoCount.text="Fotos neste celular: ${draft.optJSONArray("fotos")?.length() ?: 0} (até 6)"}; atualizarFotosPeca?.invoke()
        body.addView(botao("Escolher fotos no celular") {
            capture()
            if((draft.optJSONArray("fotos")?.length() ?: 0)>=6) { Toast.makeText(this,"Limite de 6 fotos por peça.",Toast.LENGTH_LONG).show(); return@botao }
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply { type="image/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true) },8801)
        })
        body.addView(botao("Tirar foto da peça") {
            capture()
            if((draft.optJSONArray("fotos")?.length() ?: 0)>=6) { Toast.makeText(this,"Limite de 6 fotos por peça.",Toast.LENGTH_LONG).show(); return@botao }
            val file=File(filesDir,"pecas/${java.util.UUID.randomUUID()}.jpg").apply { parentFile?.mkdirs(); createNewFile() }
            try {
                val uri=androidx.core.content.FileProvider.getUriForFile(applicationContext,"$packageName.files",file)
                fotoCameraPeca=file; draft.put("cameraPeca",file.absolutePath); rascunhoPecaPrefs().edit().putString("json",draft.toString()).apply()
                startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(android.provider.MediaStore.EXTRA_OUTPUT,uri); addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData=ClipData.newRawUri("Foto de peça",uri)
                },8802)
            } catch(_:Exception) { file.delete(); Toast.makeText(this,"Câmera indisponível. Você pode escolher uma foto do celular.",Toast.LENGTH_LONG).show() }
        })
        body.addView(botao("Ver / remover foto do rascunho") {
            val photos=draft.optJSONArray("fotos") ?: JSONArray()
            if(photos.length()==0) { Toast.makeText(this,"Nenhuma foto anexada.",Toast.LENGTH_SHORT).show(); return@botao }
            AlertDialog.Builder(this).setTitle("Fotos anexadas").setItems((0 until photos.length()).map { "Foto ${it+1}" }.toTypedArray()) { _,index->
                AlertDialog.Builder(this).setTitle("Foto ${index+1}").setPositiveButton("Ver") { _,_->mostrarFotoPeca(File(photos.optString(index))) }
                    .setNeutralButton("Remover do pedido") { _,_->draft.put("fotos",JSONArray().apply { for(i in 0 until photos.length()) if(i!=index) put(photos.get(i)) }); capture(); atualizarFotosPeca?.invoke() }.setNegativeButton("Voltar",null).show()
            }.show()
        })
        val dialog=AlertDialog.Builder(this).setTitle(if(draft.optBoolean("_novo",true)) "Cadastrar peça a pedir" else "Editar peça")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("Fechar e guardar rascunho") {_,_->capture();salvarRascunhoAtivo=null;pecaRascunho=null;atualizarFotosPeca=null}
            .setPositiveButton("Salvar",null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(!acessoConfirmado||chaveSessao()!=formSession) return@setOnClickListener
            try {
                capture()
                val linked=FieldReports.rows(maintenanceCatalog()).firstOrNull {MaintenanceShareData.issue(it)&&it.optString("id")==draft.optString("pendenciaId")}
                if(draft.optString("pendenciaId").isNotBlank()) require(linked!=null&&MaintenanceRecords.number(reference.text.toString())==MaintenanceRecords.number(linked.optString("equipamento"))&&
                    (existing?.optString("pendenciaId")==draft.optString("pendenciaId")||(!RecordArchive.archived(linked)&&!linked.optBoolean("concluida")))) {"O equipamento precisa ser o mesmo da pendência vinculada. Confira o vínculo."}
                val clean=JSONObject(draft.toString()).apply { remove("_novo"); remove("cameraPeca") }
                val item=PartsRecords.build(clean,code.text.toString(),description.text.toString(),quantity.text.toString(),reference.text.toString(),draft.optString("situacaoPeca","a_pedir"),teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),dataHoje())
                val parts=dadosPecas()
                if(!draft.optBoolean("_novo",true)&&!podeEditarPeca(item)) return@setOnClickListener
                if(!colocarRegistro(parts,if(draft.optBoolean("_novo",true)) -1 else 0,item)) return@setOnClickListener
                guardarPecas(parts); rascunhoPecaPrefs().edit().clear().apply(); salvarRascunhoAtivo=null;pecaRascunho=null; atualizarFotosPeca=null
                dialog.dismiss(); pecas()
            } catch(error:IllegalArgumentException) { Toast.makeText(this,error.message,Toast.LENGTH_LONG).show() }
        } }
        dialog.setOnDismissListener {if(pecaRascunho===draft) {capture();salvarRascunhoAtivo=null;pecaRascunho=null;atualizarFotosPeca=null}}
        dialog.show()
    }
    private fun fotosPeca(item:JSONObject):List<File> {
        val all=item.optJSONArray("fotos") ?: JSONArray()
        return (0 until all.length()).map { File(all.optString(it)) }.filter { it.isFile&&it.length()>0&&it.canonicalPath.startsWith(filesDir.canonicalPath+File.separator) }
    }
    private fun mostrarFotoPeca(file:File) {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeFile(file.absolutePath,bounds)
        var sample=1; while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1600) sample*=2
        val bitmap=BitmapFactory.decodeFile(file.absolutePath,BitmapFactory.Options().apply { inSampleSize=sample }) ?: return
        AlertDialog.Builder(this).setView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds=true }).setPositiveButton("Fechar",null).show()
    }
    private fun verFotosPeca(item:JSONObject) {
        val photos=fotosPeca(item)
        if(photos.isEmpty()) { Toast.makeText(this,"Fotos ficam no celular de quem anexou. Peça o compartilhamento ao autor.",Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this).setTitle("Fotos da peça").setItems(photos.indices.map { "Foto ${it+1}" }.toTypedArray()) { _,index->mostrarFotoRegistro(item,"pendencias",photos[index]) }.show()
    }
    private fun compartilharPeca(item:JSONObject) {
        compartilharRelatorio(relatorioGrupo("Pedido de peça","pendencias",listOf(item)))
    }
    private fun resultadoFotoPeca(code:Int,result:Int,data:Intent?) {
        if(teamStore==null||teamAccess==null) return
        val draft=pecaRascunho ?: lerRascunhoPeca() ?: return
        val photos=draft.optJSONArray("fotos") ?: JSONArray()
        if(result==RESULT_OK) try {
            if(code==8802) {
                val file=fotoCameraPeca ?: draft.optString("cameraPeca").takeIf { it.isNotBlank() }?.let(::File)
                if(file!=null&&file.isFile&&file.length()>0&&(0 until photos.length()).none { photos.optString(it)==file.absolutePath }) photos.put(file.absolutePath)
            } else {
                val uris=mutableListOf<Uri>()
                data?.clipData?.let { clip->for(i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri) } ?: data?.data?.let { uris.add(it) }
                for(uri in uris.take((6-photos.length()).coerceAtLeast(0))) {
                    val extension=contentResolver.getType(uri)?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                        ?.takeIf { it in setOf("jpg","jpeg","png","webp","gif","heic","heif") } ?: "jpg"
                    val file=File(filesDir,"pecas/${java.util.UUID.randomUUID()}.$extension").apply { parentFile?.mkdirs() }
                    try {
                        contentResolver.openInputStream(uri)?.use { input->file.outputStream().use { output->
                            val buffer=ByteArray(8192); var total=0
                            while(true) { val count=input.read(buffer); if(count<0) break; total+=count; require(total<=20*1024*1024) { "A foto excede 20 MB." }; output.write(buffer,0,count) }
                        } }
                        if(file.isFile&&file.length()>0) photos.put(file.absolutePath)
                    } catch(error:Exception) { file.delete(); throw error }
                }
            }
        } catch(error:Exception) { Toast.makeText(this,error.message ?: "Não foi possível anexar a foto.",Toast.LENGTH_LONG).show() }
        draft.put("fotos",photos); draft.remove("cameraPeca"); pecaRascunho=draft
        rascunhoPecaPrefs().edit().putString("json",draft.toString()).apply(); atualizarFotosPeca?.invoke()
    }

    private fun chuvas() {
        val store = teamStore ?: return
        val coluna = pagina("Registro de chuva")
        themeScreen={chuvas()}
        refreshList = { chuvas() }
        coluna.addView(texto(TeamPolicy.label(store.team), 17f, palette.accent).apply {
            setPadding(0, dp(16), 0, dp(8))
        })
        val leituras = RainRecords.readings(dados(RainRecords.GROUP))
        val hoje = leituras.firstOrNull { it.optString("dataCadastro") == dataHoje() }
        coluna.addView(cartao("HOJE • ${dataHoje()}", hoje?.let(RainRecords::label) ?: "Chuva ainda não registrada") {
            formularioChuva(dataHoje())
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        coluna.addView(botao("+ Registrar chuva por data",true) {
            val hojeData = java.util.Calendar.getInstance()
            DatePickerDialog(this, { _, ano, mes, dia ->
                formularioChuva(String.format(Locale.ROOT, "%02d/%02d/%04d", dia, mes + 1, ano))
            }, hojeData.get(java.util.Calendar.YEAR), hojeData.get(java.util.Calendar.MONTH),
                hojeData.get(java.util.Calendar.DAY_OF_MONTH)).apply {
                datePicker.maxDate = System.currentTimeMillis()
            }.show()
        })
        coluna.addView(texto("Um acumulado por dia. Informe 0 quando não chover. Ao corrigir, substitua pelo acumulado completo do dia.",
            14f, palette.muted).apply { setPadding(0, dp(8), 0, dp(16)) })
        coluna.addView(secao("Histórico"))
        if (leituras.isEmpty()) coluna.addView(texto("Nenhum registro de chuva nesta equipe.", 15f))
        for (leitura in leituras) {
            coluna.addView(cartao("${leitura.optString("dataCadastro")} • ${RainRecords.label(leitura)}",
                leitura.optString("observacaoChuva").ifBlank { "Sem observação" } +
                    "\nRegistrado por: " + leitura.optString("registradoPorNome", "Usuário")) {
                comRegistroAtual(RainRecords.GROUP, leitura.optString("id")) { index ->
                    dados(RainRecords.GROUP).optJSONObject(index)?.let { registro -> detalhesChuva(registro) }
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun podeEditarChuva(registro: JSONObject) =
        (teamAccess?.manages == true || registro.optString("registradoPorUid") == teamAccess?.uid) &&
            teamSync?.canEdit(RainRecords.GROUP, registro.optString("id")) != false

    private fun detalhesChuva(registro: JSONObject) {
        val dialogo = AlertDialog.Builder(this).setTitle("Chuva • ${registro.optString("dataCadastro")}")
            .setMessage("${TeamPolicy.label(teamStore!!.team)}\nAcumulado do dia: ${RainRecords.label(registro)}\n" +
                "Registrado por: ${registro.optString("registradoPorNome")}\n\n" +
                registro.optString("observacaoChuva").ifBlank { "Sem observação" })
            .setView(botao("Histórico de correções") {historicoCorrecoes(RainRecords.GROUP,registro.optString("id"))})
            .setNegativeButton("Fechar", null)
        val editavel = podeEditarChuva(registro)
        if (editavel) dialogo.setPositiveButton("Corrigir registro", null)
        if(podeGerenciar()) dialogo.setNeutralButton("Excluir") { _,_->comRegistroAtual(RainRecords.GROUP,registro.optString("id")) {index->remover(RainRecords.GROUP,index) {chuvas()}}}
        val exibido = dialogo.show()
        exibido.setOnDismissListener { teamSync?.available(hasWindowFocus() && mapa == null) }
        if (editavel) exibido.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            exibido.setOnDismissListener(null)
            exibido.dismiss()
            formularioChuva(registro.optString("dataCadastro"))
        }
    }

    private fun formularioChuva(data: String) {
        val store = teamStore ?: return
        val access = teamAccess ?: return
        val dia = RainRecords.date(data) ?: return
        pausarSincronizacao()
        val all=todosRegistros(RainRecords.GROUP)
        val deleted=(0 until all.length()).mapNotNull {all.optJSONObject(it)}.firstOrNull {it.optString("id")==RainRecords.id(dia)&&RecordArchive.archived(it)}
        if(deleted!=null) {
            if(podeGerenciar()) detalhesExcluido(RainRecords.GROUP,deleted.optString("id"))
            else Toast.makeText(this,"Esse registro de chuva foi excluído. Peça ao supervisor para restaurar.",Toast.LENGTH_LONG).show()
            return
        }
        val atual = RainRecords.readings(dados(RainRecords.GROUP)).firstOrNull { it.optString("id") == RainRecords.id(dia) }
        if (atual != null && !podeEditarChuva(atual)) {
            detalhesChuva(atual)
            return
        }
        val corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(12))
        }
        corpo.addView(texto("${TeamPolicy.label(store.team)}\nData: $data", 16f, palette.accent))
        corpo.addView(texto("Chuva acumulada do dia (mm)", 16f).apply { setPadding(0, dp(18), 0, dp(4)) })
        val assistance=takeAssistance(OperationalAssistant.Module.RAIN)
        val volume = campo("Ex.: 12,5 ou 0", assistance?.fields?.optString("chuvaMm")?:atual?.optString("chuvaMm")?.replace('.', ',') ?: "").apply {
            setTextColor(palette.text);setHintTextColor(palette.muted)
            backgroundTintList=null
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters = arrayOf(android.text.InputFilter.LengthFilter(7))
        }
        corpo.addView(volume)
        corpo.addView(texto("Observação (opcional)", 16f).apply { setPadding(0, dp(14), 0, dp(4)) })
        val observacao = campo("Ex.: chuva durante a madrugada", atual?.optString("observacaoChuva") ?: "").apply {
            setTextColor(palette.text);setHintTextColor(palette.muted)
            backgroundTintList=null
            filters = arrayOf(android.text.InputFilter.LengthFilter(1000))
        }
        corpo.addView(observacao)
        corpo.addView(texto("Registre o total do dia. Não some novamente o que já foi informado.", 14f,
            palette.muted).apply { setPadding(0, dp(14), 0, 0) })
        val dialogo = AlertDialog.Builder(this)
            .setCustomTitle(texto(if (atual == null) "Registrar chuva" else "Corrigir chuva", 22f).apply {
                setPadding(dp(22), dp(22), dp(22), dp(12)); setTypeface(null, Typeface.BOLD)
            })
            .setView(ScrollView(this).apply { addView(corpo) })
            .setNegativeButton("Cancelar", null).setPositiveButton("Salvar", null).create()
        dialogo.setOnShowListener {
            dialogo.window?.setBackgroundDrawable(GradientDrawable().apply {
                setColor(palette.surface); cornerRadius = dp(22).toFloat()
            })
            dialogo.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(palette.muted)
            dialogo.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                setTextColor(palette.accent)
                setOnClickListener {
                    if (RainRecords.amount(volume.text.toString()) == null) {
                        volume.error = "Informe de 0 a 9999,99 mm, com até duas casas decimais."
                        volume.requestFocus()
                        return@setOnClickListener
                    }
                    val novo = RainRecords.create(data, volume.text.toString(), observacao.text.toString(), store.team,
                        atual?.optString("registradoPorUid") ?: access.uid,
                        atual?.optString("registradoPorNome") ?: access.profile["nome"]?.toString().orEmpty())
                    val registro = atual?.let { JSONObject(it.toString()) } ?: JSONObject()
                    novo.keys().forEach { key -> registro.put(key, novo.get(key)) }
                    val registros = dados(RainRecords.GROUP)
                    if (!colocarRegistro(registros, if (atual == null) -1 else 0, registro)) return@setOnClickListener
                    guardar(RainRecords.GROUP, registros)
                    dialogo.dismiss()
                    chuvas()
                    Toast.makeText(this@MainActivity, "Chuva salva. O envio à equipe ocorrerá quando houver conexão.", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialogo.setOnDismissListener { teamSync?.available(hasWindowFocus() && mapa == null) }
        dialogo.show()
    }

    private fun ocorrenciasCampo(concluidas: Boolean = false) {
        val coluna = pagina(if (concluidas) "Histórico de ocorrências" else "Ocorrências de campo", parent = { if (concluidas) ocorrenciasCampo() else inicio() })
        themeScreen={ocorrenciasCampo(concluidas)}
        refreshList = { ocorrenciasCampo(concluidas) }
        if (!concluidas) coluna.addView(botao("+ Nova ocorrência",true) {editarOcorrencia(-1)})
        val arr = dados("ocorrencias_campo")
        var quantidade = 0
        for (i in arr.length() - 1 downTo 0) {
            val obj = arr.optJSONObject(i) ?: continue
            if (RainRecords.isRain(obj)) continue
            if (obj.optBoolean("concluida", false) != concluidas) continue
            quantidade++
            val idx = i
            coluna.addView(cartao(obj.optString("tipo", "Ocorrência"),
                obj.optString("localizacao") + " • " + obj.optString("descricao")) { comRegistroAtual("ocorrencias_campo", obj.optString("id")) { opcoesOcorrencia(it) } },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        if (quantidade == 0) coluna.addView(texto("Nenhum registro nesta lista.", 14f))
        coluna.addView(botao(if (concluidas) "Voltar às abertas" else "✓ Histórico de concluídas") {
            ocorrenciasCampo(!concluidas)
        })
    }

    private fun editarOcorrencia(idx: Int) {
        pausarSincronizacao()
        val previous = if (idx >= 0) dados("ocorrencias_campo").optJSONObject(idx) else null
        if (!exigirEdicao("ocorrencias_campo", previous)) return
        val atual = previous?:takeAssistance(OperationalAssistant.Module.OCCURRENCE)?.fields
        val corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val baseTipos=arrayOf("Buraco","Erosão","Problema em curva","Obstáculo","Outro")
        val previousType=atual?.optString("tipo").orEmpty()
        val tipos=if(previousType.isNotBlank()&&previousType !in baseTipos) baseTipos+previousType else baseTipos
        val tipo = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, tipos)
            setSelection(tipos.indexOf(atual?.optString("tipo")).coerceAtLeast(0))
        }
        corpo.addView(texto("Tipo de ocorrência", 15f))
        corpo.addView(tipo)
        val localizacao = campo("Ex.: Estrada 5, carreador 2, talhão 10, curva 3", atual?.optString("localizacao") ?: "")
        val descricao = campo("Descreva o problema encontrado", atual?.optString("descricao") ?: "")
        corpo.addView(texto("Localização (digitação livre)", 15f))
        corpo.addView(localizacao)
        corpo.addView(texto("Descrição", 15f))
        corpo.addView(descricao)
        val gps = atual?.optString("gps") ?: ""
        val coordenadas = campo("Coordenadas GPS (opcional)", gps)
        corpo.addView(coordenadas)
        corpo.addView(botao("📍 Usar minha localização GPS") {
            val pos = local
            if (pos != null) coordenadas.setText("${pos.latitude}, ${pos.longitude}")
            else Toast.makeText(this, "GPS ainda não disponível", Toast.LENGTH_SHORT).show()
        })
        fotosFormulario = mutableListOf<String>().apply {
            atual?.optJSONArray("fotos")?.let { fotos -> for (i in 0 until fotos.length()) add(fotos.optString(i)) }
        }
        val resumo = texto("Fotos anexadas: ${fotosFormulario.size}", 14f)
        corpo.addView(resumo)
        atualizarFotosFormulario = { resumo.text = "Fotos anexadas: ${fotosFormulario.size}" }
        corpo.addView(botao("📷 Tirar foto") {
            tirarFoto(307)
        })
        corpo.addView(botao("🖼 Escolher fotos da galeria") {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, 307)
        })
        corpo.addView(botao("Remover foto selecionada") {
            if (fotosFormulario.isNotEmpty()) AlertDialog.Builder(this).setTitle("Remover foto")
                .setItems(fotosFormulario.mapIndexed { i, _ -> "Foto ${i + 1}" }.toTypedArray()) { _, pos ->
                    fotosFormulario.removeAt(pos); atualizarFotosFormulario?.invoke()
                }.show()
        })
        AlertDialog.Builder(this).setTitle(if (idx < 0) "Nova ocorrência de campo" else "Editar ocorrência")
            .setView(ScrollView(this).apply { addView(corpo) })
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar") { _, _ ->
                val arr = dados("ocorrencias_campo")
                val obj = atual ?: JSONObject().apply { put("id", System.currentTimeMillis().toString()) }
                obj.put("tipo", tipos[tipo.selectedItemPosition])
                obj.put("localizacao", localizacao.text.toString())
                obj.put("descricao", descricao.text.toString())
                obj.put("gps", coordenadas.text.toString())
                obj.put("fotos", JSONArray().apply { fotosFormulario.filter { File(it).isFile }.forEach { put(it) } })
                if (obj.optString("dataCadastro").isBlank()) obj.put("dataCadastro", dataHoje())
                if (!colocarRegistro(arr, idx, obj)) return@setPositiveButton
                guardar("ocorrencias_campo", arr)
                atualizarFotosFormulario = null
                ocorrenciasCampo()
                AlertDialog.Builder(this).setTitle("Ocorrência salva")
                    .setMessage("Deseja compartilhar agora?")
                    .setNegativeButton("Agora não", null)
                    .setPositiveButton("Compartilhar") { _, _ -> compartilharOcorrencia(obj) }.show()
            }.show()
    }

    private fun opcoesOcorrencia(idx: Int) {
        pausarSincronizacao()
        val obj = dados("ocorrencias_campo").optJSONObject(idx) ?: return
        val concluida = obj.optBoolean("concluida", false)
        if (teamSync?.canEdit("ocorrencias_campo", obj.optString("id")) == false) {
            AlertDialog.Builder(this).setTitle(obj.optString("tipo"))
                .setItems(arrayOf("Compartilhar", "Ver fotos")) { _, option ->
                    if (option == 0) compartilharOcorrencia(obj) else mostrarFotosRegistro(obj,"ocorrencias_campo")
                }.show()
            return
        }
        val actions=listOf("Visualizar / compartilhar", "Editar", "Adicionar foto", "Ver fotos",
            if (concluida) "↩ Reabrir ocorrência" else "✓ Concluir ocorrência", "Excluir", "Histórico de correções")
            .mapIndexed {index,label->label to index}.filter {it.second!=5||podeGerenciar()}
        AlertDialog.Builder(this).setTitle(obj.optString("tipo"))
            .setItems(actions.map {it.first}.toTypedArray()) { _, selected ->
                val opcao=actions[selected].second
                when (opcao) {
                    0 -> compartilharOcorrencia(obj)
                    1 -> editarOcorrencia(idx)
                    2 -> {
                        fotoPendente = obj.optString("id")
                        escolherFonteFoto(309)
                    }
                    3 -> mostrarFotosRegistro(obj,"ocorrencias_campo")
                    4 -> AlertDialog.Builder(this)
                        .setTitle(if (concluida) "Reabrir ocorrência?" else "Concluir ocorrência?")
                        .setMessage("O registro e suas fotos continuarão salvos no histórico.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Confirmar") { _, _ ->
                            val arr = dados("ocorrencias_campo")
                            val item = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optString("id") == obj.optString("id") } ?: return@setPositiveButton
                            item.put("concluida", !concluida)
                            if (concluida) item.remove("dataConclusao") else item.put("dataConclusao",
                                java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(java.util.Date()))
                            guardar("ocorrencias_campo", arr)
                            ocorrenciasCampo(concluida)
                        }.show()
                    6 -> historicoCorrecoes("ocorrencias_campo",obj.optString("id"))
                    5 -> remover("ocorrencias_campo", idx) { ocorrenciasCampo(concluida) }
                }
            }.show()
    }

    private fun textoOcorrencia(obj: JSONObject): String = buildString {
        append("DM AGRO • OCORRÊNCIA DE CAMPO\n")
        append("Data: ").append(dataRegistro(obj)).append("\n")
        append("Tipo: ").append(obj.optString("tipo")).append("\n")
        append("Localização: ").append(obj.optString("localizacao")).append("\n")
        append("Descrição: ").append(obj.optString("descricao")).append("\n")
        if (obj.optString("gps").isNotBlank()) append("GPS: ").append(obj.optString("gps")).append("\n")
        append("Situação: ").append(if (obj.optBoolean("concluida", false)) "Concluída" else "Pendente")
        if (obj.optBoolean("concluida", false)) append("\nConcluída em: ").append(obj.optString("dataConclusao"))
    }

    private fun compartilharOcorrencia(obj: JSONObject) {
        compartilharRelatorio(relatorioGrupo("Ocorrência de campo","ocorrencias_campo",listOf(obj)))
    }

    private fun editarPendencia(idx:Int,equipamentoInicial:String="") {
        val key="pendencias"
        pausarSincronizacao()
        val formSession=chaveSessao()
        val server=if(idx>=0) dados(key).optJSONObject(idx) else null
        if(!exigirEdicao(key,server)) return
        val assistance=if(idx<0) takeAssistance(OperationalAssistant.Module.PENDING) else null
        val draftKey=assistance?.let {"pendencia_assistida_${it.key}"}?:"pendencia_${server?.optString("id")?:"nova_$equipamentoInicial"}"
        val atual=assistance?.fields?:rascunhos().read(draftKey)?:server
        val corpo=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(8))}
        if(rascunhos().read(draftKey)!=null) corpo.addView(texto("Rascunho recuperado • confira antes de salvar",13f,palette.accent))
        val equipamento=campo("Equipamento",atual?.optString("equipamento")?:equipamentoInicial)
        if(equipamentoInicial.isNotBlank()||idx>=0) equipamento.isEnabled=false
        if(equipamentoInicial.isBlank()&&atual==null) corpo.addView(botao("Escolher equipamento salvo") {
            val equipment=MaintenanceRecords.summaries(maintenanceCatalog())
            if(equipment.isEmpty()) Toast.makeText(this,"Nenhum equipamento salvo. Informe o número no campo.",Toast.LENGTH_LONG).show()
            else AlertDialog.Builder(this).setTitle("Equipamentos da equipe").setItems(equipment.map {it.number}.toTypedArray()) {_,position->equipamento.setText(equipment[position].number)}.show()
        })
        val descricao=campo("Defeito e localização",atual?.optString("descricao")?:"")
        val osPendencia=campo("O.S. da pendência (ex.: 12345)",atual?.optString("osPendencia")?:"")
        corpo.addView(equipamento);corpo.addView(osPendencia);corpo.addView(descricao)
        val urgency=CheckBox(this).apply {text="Marcar como urgente";isChecked=atual?.optBoolean("urgente")==true;minHeight=dp(48);setTextColor(palette.text)}
        corpo.addView(urgency)
        val rainWork=CheckBox(this).apply {text="Pode ser feito na parada de chuva";isChecked=atual?.optBoolean("paradaChuva")==true;minHeight=dp(48);setTextColor(palette.text)}
        corpo.addView(rainWork)
        fotosFormulario=mutableListOf<String>().apply {
            atual?.optJSONArray("fotos")?.let {arr->for(i in 0 until arr.length()) add(arr.optString(i))}
            if(isEmpty()) atual?.optString("foto")?.takeIf {it.isNotBlank()}?.let {add(it)}
        }
        val resumo=texto("Fotos anexadas: ${fotosFormulario.size}",14f);corpo.addView(resumo)
        val saveDraft=registrarRascunho(draftKey,listOf(equipamento,osPendencia,descricao)) {
            JSONObject(atual?.toString()?:"{}").put("equipamento",equipamento.text.toString()).put("descricao",descricao.text.toString())
                .put("osPendencia",osPendencia.text.toString()).put("urgente",urgency.isChecked).put("paradaChuva",rainWork.isChecked).put("fotos",JSONArray(fotosFormulario))
        }
        urgency.setOnCheckedChangeListener {_,_->saveDraft()};rainWork.setOnCheckedChangeListener {_,_->saveDraft()}
        atualizarFotosFormulario={resumo.text="Fotos anexadas: ${fotosFormulario.size}";saveDraft()}
        corpo.addView(botao("📷 Tirar foto") {tirarFoto(307)})
        corpo.addView(botao("🖼 Adicionar fotos da galeria") {
            escolherFonteFoto(307)
        })
        corpo.addView(botao("Remover foto selecionada") {
            if(fotosFormulario.isNotEmpty()) AlertDialog.Builder(this).setTitle("Remover foto")
                .setItems(fotosFormulario.mapIndexed {i,_->"Foto ${i+1}"}.toTypedArray()) {_,pos->fotosFormulario.removeAt(pos);atualizarFotosFormulario?.invoke()}.show()
        })
        val dialog=AlertDialog.Builder(this).setTitle(if(idx<0) "Novo registro" else "Editar registro")
            .setView(ScrollView(this).apply {addView(corpo)}).setNegativeButton("Fechar e guardar rascunho") {_,_->saveDraft();salvarRascunhoAtivo=null}.setPositiveButton("Salvar",null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if(!acessoConfirmado||chaveSessao()!=formSession) return@setOnClickListener
                val number=MaintenanceRecords.number(equipamento.text.toString())
                if(number.isBlank()||equipamento.text.length>80||descricao.text.isBlank()) {
                    Toast.makeText(this,"Informe o equipamento (até 80 caracteres) e descreva a pendência.",Toast.LENGTH_LONG).show();return@setOnClickListener
                }
                if(idx<0) {
                    val catalog=maintenanceCatalog()
                    if((0 until catalog.length()).mapNotNull {catalog.optJSONObject(it)}.any {
                        MaintenanceRecords.isEquipment(it)&&MaintenanceRecords.number(it.optString("equipamento"))==number&&MaintenanceRecords.isArchived(it)
                    }) {
                        Toast.makeText(this,"Este equipamento foi excluído e está no histórico. Peça ao supervisor para restaurar o equipamento para novos registros.",Toast.LENGTH_LONG).show();return@setOnClickListener
                    }
                }
                val arr=dados(key)
                val obj=atual?:JSONObject().put("id",System.currentTimeMillis().toString())
                obj.put("equipamento",number).put("descricao",descricao.text.toString()).put("osPendencia",osPendencia.text.toString()).put("urgente",urgency.isChecked).put("paradaChuva",rainWork.isChecked)
                val photos=JSONArray();fotosFormulario.filter {File(it).exists()}.forEach {photos.put(it)}
                obj.put("fotos",photos).put("foto",if(photos.length()>0) photos.optString(0) else "")
                if(obj.optString("dataCadastro").isBlank()) obj.put("dataCadastro",dataHoje())
                if(!colocarRegistro(arr,idx,obj)) return@setOnClickListener
                guardar(key,arr);rascunhos().clear(draftKey);salvarRascunhoAtivo=null;atualizarFotosFormulario=null
                dialog.dismiss();pendenciasEquipamento(number)
                AlertDialog.Builder(this).setTitle("Pendência salva").setMessage("Deseja compartilhar esta pendência agora?")
                    .setNegativeButton("Agora não",null).setPositiveButton("Compartilhar") {_,_->compartilharPendenciaMenu(obj)}.show()
            }
        dialog.setOnDismissListener {if(salvarRascunhoAtivo===saveDraft) {saveDraft();salvarRascunhoAtivo=null;atualizarFotosFormulario=null}}
    }
    private var diaCaminhoes=""
    private var corteCaminhoes:java.time.LocalTime?=null
    private var relogioCaminhoes:java.time.Clock=java.time.Clock.systemDefaultZone()
    private var periodoCaminhoesMostrado=""
    private val atualizarTurnoCaminhoes=object:Runnable {
        override fun run() {
            if(telaAtual!="caminhoes"||diaCaminhoes.isNotBlank()||!acessoConfirmado||isFinishing||isDestroyed) return
            val now=java.time.LocalDateTime.now(relogioCaminhoes)
            if(salvarRascunhoAtivo!=null) {agendarViradaCaminhoes(now);return}
            if(now.toLocalDate().toString()!=periodoCaminhoesMostrado) corteCaminhoes=null
            caminhoes()
        }
    }
    private fun agendarViradaCaminhoes(now:java.time.LocalDateTime) {
        syncUiHandler.removeCallbacks(atualizarTurnoCaminhoes)
        val delay=java.time.Duration.between(now,now.toLocalDate().plusDays(1).atStartOfDay()).toMillis().coerceIn(1L,60_000L)
        syncUiHandler.postDelayed(atualizarTurnoCaminhoes,minOf(delay,60000L))
    }
    private fun abrirCaminhoes() {diaCaminhoes="";corteCaminhoes=null;caminhoes()}
    private fun escolherDiaCaminhao(initial:java.time.LocalDate,selected:(java.time.LocalDate)->Unit) {
        DatePickerDialog(this,{_,year,month,day->selected(java.time.LocalDate.of(year,month+1,day))},initial.year,initial.monthValue-1,initial.dayOfMonth).show()
    }
    private fun historicoCaminhoes() {
        val now=java.time.LocalDateTime.now(relogioCaminhoes)
        AlertDialog.Builder(this).setTitle("Histórico de caminhões")
            .setItems(arrayOf("Escolher data","Todos os registros")) {_,option->
                if(option==1) {diaCaminhoes="todos";corteCaminhoes=null;caminhoes()}
                else escolherDiaCaminhao(RainRecords.date(diaCaminhoes)?:now.toLocalDate()) {date->diaCaminhoes=TruckRecords.label(date);corteCaminhoes=null;caminhoes()}
            }.setNegativeButton("Cancelar",null).show()
    }
    private fun caminhoes() {
        if(!exigirGestor()) return
        val column=pagina("Controle de caminhões")
        themeScreen={caminhoes()};telaAtual="caminhoes";refreshList={caminhoes()}
        val now=java.time.LocalDateTime.now(relogioCaminhoes)
        val live=diaCaminhoes.isBlank()
        val day=if(diaCaminhoes=="todos") null else RainRecords.date(diaCaminhoes)?:now.toLocalDate()
        val cutoff=if(day!=null&&corteCaminhoes!=null) java.time.LocalDateTime.of(day,corteCaminhoes) else null
        val period=if(day==null) "Todos os registros" else "Data: ${TruckRecords.label(day)}"+(cutoff?.let {" • até ${it.toLocalTime()}"}.orEmpty())
        column.addView(texto(period,17f,palette.accent))
        acoes(column,"Hoje" to {abrirCaminhoes()},"Histórico" to {historicoCaminhoes()})
        if(day!=null) column.addView(botao("Até que horas: ${corteCaminhoes?.toString()?:"dia inteiro"}") {
            val initial=corteCaminhoes?:now.toLocalTime()
            TimePickerDialog(this,{_,hour,minute->corteCaminhoes=java.time.LocalTime.of(hour,minute);caminhoes()},initial.hour,initial.minute,true).show()
        })
        if(corteCaminhoes!=null) column.addView(botao("Remover horário de corte") {corteCaminhoes=null;caminhoes()})
        column.addView(botao("+ Registrar entrada",true) {editarCaminhao(-1)})
        val all=if(cutoff==null) dados("caminhoes") else TruckRecords.until(dados("caminhoes"),cutoff)
        val rows=TruckRecords.rows(all,day,includeOldPending=live)
        val baseSummary=TruckRecords.summary(all,day)
        val summary=baseSummary.copy(pending=rows.count {it.optString("saida").isBlank()})
        column.addView(texto("Entradas: ${summary.entries} • Saídas: ${summary.exits}\nAguardando saída: ${summary.pending}",16f))
        column.addView(texto("As entradas sem saída continuam visíveis, mesmo ao virar o dia. O histórico permanece salvo.",14f))
        val waitAt=cutoff?:now
        for(record in rows) column.addView(cartao("Caminhão ${record.optString("numero")}",TruckRecords.details(record)+
            FieldWorkflow.waitMinutes(record,waitAt)?.let {"\nPermanência: ${FieldWorkflow.waitLabel(it)}"}.orEmpty()) {
            AlertDialog.Builder(this).setTitle("Caminhão ${record.optString("numero")}")
                .setItems(arrayOf("Registrar saída / editar entrada","Excluir e manter no histórico","Histórico de correções")) {_,option->
                    if(option==2) historicoCorrecoes("caminhoes",record.optString("id")) else comRegistroAtual("caminhoes",record.optString("id")) {index->if(option==0) editarCaminhao(index) else remover("caminhoes",index) {caminhoes()}}
                }.show()
        },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        if(rows.isEmpty()) column.addView(texto("Nenhum caminhão neste período.",15f))
        val report=FieldReports.trucks("",period,rows,summary)
        relatorioAtual={report}
        column.addView(botao("Compartilhar caminhões") {compartilharRelatorio(report)})
        periodoCaminhoesMostrado=now.toLocalDate().toString()
        if(live) agendarViradaCaminhoes(now)
    }
    private fun editarCaminhao(idx:Int) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        val formSession=chaveSessao()
        val current=if(idx>=0) dados("caminhoes").optJSONObject(idx) else null
        if(!exigirEdicao("caminhoes",current)) return
        val selectedStart=RainRecords.date(diaCaminhoes)
        val shift=teamStore!!.team.substringAfterLast('_')
        val assistance=takeAssistance(OperationalAssistant.Module.TRUCK)
        val draftKey=assistance?.let {"caminhao_assistido_${it.key}"}?:"caminhao_${current?.optString("id")?:"novo"}"
        val draft=assistance?.fields?.let {seed->JSONObject(current?.toString()?:"{}").apply {
            for(key in seed.keys()) put(key,seed.get(key))
            put("dataManual",true)
        }}?:rascunhos().read(draftKey)
        var manualDate=draft?.optBoolean("dataManual")==true
        var entryDay=draft?.optString("dataEntrada")?.let(RainRecords::date)?:current?.let(TruckRecords::entryDay)?:selectedStart?:java.time.LocalDate.now(relogioCaminhoes)
        var exitDay=draft?.optString("dataSaida")?.let(RainRecords::date)?:current?.let {if(it.optString("saida").isNotBlank()) TruckRecords.exitDay(it) else null}
        val ui=AccessUi(this,attach=false)
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(12))}
        ui.add(body,ui.text(TeamPolicy.label(teamStore!!.team),15f,ui.green,true),0)
        val number=ui.field(body,"Número do caminhão").apply {setText(draft?.optString("numero")?:current?.optString("numero").orEmpty())}
        val entryButton=ui.button(body,"Data da entrada: ${TruckRecords.label(entryDay)}",true) {}
        entryButton.setOnClickListener {escolherDiaCaminhao(entryDay) {day->manualDate=true;entryDay=day;entryButton.text="Data da entrada: ${TruckRecords.label(day)}"}}
        val arrival=ui.field(body,"Entrada (HH:mm)").apply {setText(draft?.optString("chegada")?:current?.optString("chegada").orEmpty());inputType=android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_TIME}
        ui.add(body,ui.text("Informe a data e os horários reais de entrada e saída.",13f),5)
        val departure=ui.field(body,"Saída (HH:mm), opcional").apply {setText(draft?.optString("saida")?:current?.optString("saida").orEmpty());inputType=android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_TIME}
        val exitButton=ui.button(body,"Data da saída: ${exitDay?.let(TruckRecords::label)?:"automática"}",true) {}
        exitButton.setOnClickListener {escolherDiaCaminhao(exitDay?:entryDay) {day->exitDay=day;exitButton.text="Data da saída: ${TruckRecords.label(day)}"}}
        ui.add(body,ui.text("Sem data de saída escolhida, um horário menor que a entrada será registrado no dia seguinte. Deixe a saída vazia enquanto o caminhão estiver no local.",13f),8)
        ui.button(body,"Preencher entrada agora",true) {
            manualDate=true;entryDay=java.time.LocalDate.now(relogioCaminhoes);entryButton.text="Data da entrada: ${TruckRecords.label(entryDay)}"
            arrival.setText(java.time.LocalTime.now(relogioCaminhoes).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")))
        }
        ui.button(body,"Preencher saída agora",true) {
            exitDay=java.time.LocalDate.now(relogioCaminhoes);exitButton.text="Data da saída: ${TruckRecords.label(exitDay!!)}"
            departure.setText(java.time.LocalTime.now(relogioCaminhoes).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")))
        }
        val saveDraft=registrarRascunho(draftKey,listOf(number,arrival,departure)) {
            JSONObject().apply {if(current!=null) put("registroBase",draft?.optJSONObject("registroBase")?:current)}.put("numero",number.text.toString()).put("chegada",arrival.text.toString()).put("saida",departure.text.toString())
                .put("dataEntrada",TruckRecords.label(entryDay)).put("dataSaida",exitDay?.let(TruckRecords::label).orEmpty()).put("dataManual",manualDate)
        }
        if(draft!=null) ui.add(body,ui.text("Rascunho recuperado • confira antes de salvar",13f,ui.green))
        val dialog=AlertDialog.Builder(this).setTitle(if(current==null) "Registrar entrada de caminhão" else "Entrada e saída do caminhão")
            .setView(ScrollView(this).apply {addView(body)}).setNegativeButton("Fechar e guardar rascunho",null).setPositiveButton("Salvar",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(!acessoConfirmado||chaveSessao()!=formSession||!exigirGestor()) return@setOnClickListener
            if(TruckRecords.time(arrival.text.toString())==null) {arrival.error="Informe um horário válido (HH:mm).";return@setOnClickListener}
            val record=try {TruckRecords.build(draft?.optJSONObject("registroBase")?:current,number.text.toString(),arrival.text.toString(),departure.text.toString(),entryDay,exitDay,teamStore!!.team)}
                catch(error:IllegalArgumentException) {noticeCaminhao(error.message?:"Confira os dados do caminhão.");return@setOnClickListener}
            val all=dados("caminhoes")
            if(!colocarRegistro(all,if(current==null) -1 else 0,record)) return@setOnClickListener
            guardar("caminhoes",all);rascunhos().clear(draftKey);salvarRascunhoAtivo=null;dialog.dismiss();caminhoes()
        }}
        dialog.setOnDismissListener {salvarRascunhoAtivo?.invoke();salvarRascunhoAtivo=null;teamSync?.available(hasWindowFocus()&&mapa==null)}
        dialog.show()
    }
    private fun noticeCaminhao(message:String) {Toast.makeText(this,message,Toast.LENGTH_LONG).show()}

    private fun biblioteca() {
        val opened=mapa
        if(opened!=null) {
            if(!opened.salvar()) {Toast.makeText(this,"Não foi possível salvar a pintura. Confira o espaço do celular e tente novamente.",Toast.LENGTH_LONG).show();return}
            Toast.makeText(this,"Pintura salva neste celular",Toast.LENGTH_SHORT).show()
        }
        themeScreen={biblioteca()}
        refreshList = { biblioteca() }
        telaAtual = "biblioteca"
        returnToParent = { inicio() }
        mapa = null
        if(opened!=null) gpsWarmupDeadline=SystemClock.elapsedRealtime()+30_000
        prepararGps()
        chaveAtual = ""
        status = null
        teamSync?.available(hasWindowFocus())

        val base = tela()
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val cab = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16),dp(12),dp(16),dp(6))
        }
        val mapHeader=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))
            background=GradientDrawable().apply {setColor(palette.header);cornerRadius=dp(16).toFloat()}
        }
        mapHeader.addView(botaoVoltar {inicio()},LinearLayout.LayoutParams(dp(48),dp(48)))
        mapHeader.addView(texto("Mapas",20f,Color.WHITE).apply {setTypeface(null,Typeface.BOLD);setPadding(dp(12),0,0,0)})
        cab.addView(mapHeader)
        cab.addView(texto("Importe seu mapa pelo botão +. Se precisar, busque o arquivo no Drive.",14f,palette.muted).apply {setPadding(0,dp(12),0,0)})
        coluna.addView(cab)

        val lista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL;tag="resultadosMapas"
            setPadding(dp(15), dp(12), dp(15), dp(100))
        }

        val favorites=teamStore?.let {store->teamAccess?.uid?.let {uid->MapFavorites(applicationContext,store.team,uid)}}
        fun renderMaps() {
        lista.removeAllViews()
        val stars=favorites?.ids().orEmpty()
        val todos=arquivos().filter {QuickFind.matches(buscaMapas,nome(it.nameWithoutExtension))}
            .sortedWith(compareBy<File> {it.nameWithoutExtension !in stars}.thenBy(String.CASE_INSENSITIVE_ORDER) {nome(it.nameWithoutExtension)})
        if (todos.isEmpty()) {
            lista.addView(
                texto(if(buscaMapas.isBlank()) "Toque em + para importar seu mapa PDF." else "Nenhum mapa encontrado. Altere ou apague a busca.", 16f).apply {
                    setPadding(dp(10), dp(50), dp(10), dp(20))
                }
            )
        }

        for (f in todos) {
            val id = f.nameWithoutExtension
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(10), dp(12))
                background = GradientDrawable().apply {
                    setColor(palette.surface)
                    cornerRadius = dp(14).toFloat()
                }
                elevation = 0f
            }

            item.addView(
                texto(if(id in stars) "★" else "☆",26f,if(id in stars) palette.favorite else palette.muted).apply {
                    gravity=Gravity.CENTER;isFocusable=true
                    contentDescription=if(id in stars) "Remover ${nome(id)} dos favoritos" else "Marcar ${nome(id)} como favorito"
                    setOnClickListener {
                        try {favorites?.toggle(id);renderMaps()} catch(_:Exception) {Toast.makeText(this@MainActivity,"Não foi possível salvar o favorito. Tente novamente.",Toast.LENGTH_LONG).show()}
                    }
                },
                LinearLayout.LayoutParams(dp(48), dp(58))
            )

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            info.addView(texto(nome(id), 16f).apply {maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})
            val paintDate=getSharedPreferences("datas_mapas_${teamStore!!.team}_${teamAccess!!.uid}",0).getString(id,"").orEmpty()
            info.addView(texto(if(paintDate.isBlank()) "Abrir mapa e opções ›" else "Pintura: $paintDate",13f,palette.muted))

            item.addView(ImageView(this).apply {
                contentDescription="Miniatura de ${nome(id)}";scaleType=ImageView.ScaleType.FIT_CENTER
                MapThumbnail.load(this,f,File(filesDir,"mapa_relatorio_$id.png"),"${teamStore!!.team}_${teamAccess!!.uid}_$id")
            },LinearLayout.LayoutParams(dp(54),dp(74)).apply {marginEnd=dp(10)})
            item.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            item.addView(
                texto("Opções", 12f).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener { opcoesMapa(id) }
                },
                LinearLayout.LayoutParams(dp(64), dp(54))
            )

            item.setOnClickListener { opcoesMapa(id) }
            item.setOnLongClickListener { opcoesMapa(id); true }
            lista.addView(
                item,
                LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(11)
                }
            )
        }

        }
        cab.addView(campoBusca("Buscar mapa ou lote",buscaMapas) {buscaMapas=it;renderMaps()},LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(12)})
        refreshList={renderMaps()};renderMaps()

        val scroll = ScrollView(this).apply {
            addView(lista)
        }
        coluna.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val driveFooter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Reserve the right side for the existing floating + button.
            setPadding(dp(15), dp(6), dp(92), dp(18))
            addView(texto("Não tem o PDF neste celular?", 13f, palette.muted))
            addView(botao("Buscar mapas no Google Drive") {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://drive.google.com/drive/folders/1goZtocxdT1tgmjcNzpy3CoQHkeN4WLX4"))
                        .addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this@MainActivity, "Não foi possível abrir o link. Confira se há um navegador instalado.", Toast.LENGTH_LONG).show()
                }
            }.apply {
                textSize = 14f
                minimumHeight = dp(54)
                contentDescription = "Abrir a pasta pública de mapas no Google Drive"
            }, LinearLayout.LayoutParams(-1, -2))
        }
        coluna.addView(driveFooter, LinearLayout.LayoutParams(-1, -2))
        base.addView(coluna, FrameLayout.LayoutParams(-1, -1))

        base.addView(
            redondo("+") { importar() },
            FrameLayout.LayoutParams(
                dp(62), dp(62), Gravity.BOTTOM or Gravity.END
            ).apply {
                bottomMargin = dp(146)
                rightMargin = dp(22)
            }
        )

        setContentView(base)
        base.requestApplyInsets()
    }

    private fun opcoesMapa(id: String) {
        pausarSincronizacao()
        if (!prefs().contains(id)) { biblioteca(); return }
        AlertDialog.Builder(this)
            .setTitle(nome(id))
            .setItems(
                arrayOf("Abrir", "Renomear", "Excluir", "Compartilhar imagem do mapa")
            ) { _, i ->
                when (i) {
                    0 -> abrir(id)
                    1 -> renomear(id)
                    2 -> excluir(id)
                    3 -> compartilharImagemMapa(id)
                }
            }.show()
    }

    private fun compartilharImagemMapa(id:String) {
        val store=teamStore?:return;val uid=teamAccess?.uid?:return
        if(!acessoConfirmado||!prefs().contains(id)) return
        if(mapa!=null&&chaveAtual==id&&mapa!!.pinturaEmAndamento()) {
            Toast.makeText(this,"Conclua ou cancele a pintura em edição antes de compartilhar.",Toast.LENGTH_LONG).show()
            return
        }
        if(mapa!=null&&chaveAtual==id&&!mapa!!.salvar()) {
            Toast.makeText(this,"Não foi possível preparar o mapa pintado. Suas pinturas continuam salvas. Tente novamente.",Toast.LENGTH_LONG).show()
            return
        }
        val original=File(pasta(),"$id.pdf")
        val name=nome(id)
        val painted=File(filesDir,"mapa_relatorio_$id.png").takeIf {it.isFile}
        if(painted==null&&!original.isFile) return
        val report=FieldReport(name,TeamPolicy.label(store.team),sections=emptyList())
        FieldReportSharing.prepareImages(this,report,
            {acessoConfirmado&&teamStore?.team==store.team&&teamAccess?.uid==uid&&prefs().contains(id)}) {
            val images=mutableListOf<File>();val folder=File(store.cache,"relatorios/${java.util.UUID.randomUUID()}").apply {mkdirs()}
            if(painted!=null) {
                val copy=File(folder,"Mapa-pintado.png");painted.copyTo(copy);images.add(copy)
            } else ParcelFileDescriptor.open(original,ParcelFileDescriptor.MODE_READ_ONLY).use {descriptor->PdfRenderer(descriptor).use {renderer->
                for(index in 0 until renderer.pageCount) renderer.openPage(index).use {page->
                    val scale=minOf(1600f/page.width,2200f/page.height)
                    val bitmap=Bitmap.createBitmap(maxOf(1,(page.width*scale).toInt()),maxOf(1,(page.height*scale).toInt()),Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        val file=File(folder,"Mapa-pagina-${index+1}.png");file.outputStream().use {check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))};images.add(file)
                    } finally {bitmap.recycle()}
                }
            }}
            images
        }
    }
    private fun renomear(id: String) {
        pausarSincronizacao()
        if (teamAccess?.manages == true && teamSync?.canEditMap(id) == false) { teamSync?.available(hasWindowFocus() && mapa == null); Toast.makeText(this, "Somente o responsável pelo mapa ou o supervisor pode renomeá-lo.", Toast.LENGTH_LONG).show(); return }
        val entrada = EditText(this).apply {AppTheme.field(this)

            setText(nome(id))
            setSingleLine(true)
        }

        AlertDialog.Builder(this)
            .setTitle("Renomear mapa")
            .setView(entrada)
            .setPositiveButton("Salvar") { _, _ ->
                val s = entrada.text.toString().trim()
                if (s.isNotEmpty()) {
                    prefs().edit().putString(id, s).apply()
                    biblioteca()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun excluir(id: String) {
        pausarSincronizacao()
        if (teamAccess?.manages == true && teamSync?.canEditMap(id) == false) { teamSync?.available(hasWindowFocus() && mapa == null); Toast.makeText(this, "Somente o responsável pelo mapa ou o supervisor pode excluí-lo.", Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Excluir mapa?")
            .setMessage(
                "Isso também apaga as pinturas e os números de O.S. deste mapa."
            )
            .setPositiveButton("Excluir") { _, _ ->
                // The PDF may also be used by another local profile. Remove only this profile/catalog reference.
                prefs().edit().remove(id).apply()
                getSharedPreferences("pinturas", 0)
                    .edit().remove(id).apply()
                getSharedPreferences("ordens_servico", 0)
                    .edit().remove(id).apply()
                biblioteca()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // Talhões da O.S. são texto livre, seguindo o mesmo padrão do Estoque.
    // Preserva exatamente o que foi digitado, sem expandir ou reformatar intervalos.
    private fun validarTalhoes(entrada: String): String? = entrada.takeIf { it.isNotBlank() }

    private fun ordens(id: String) {
        pausarSincronizacao()
        if (!exigirGestor()) return
        val pref = getSharedPreferences("ordens_servico", 0)

        fun lista(): MutableList<String> {
            val a = mutableListOf<String>()
            try {
                val j = JSONArray(pref.getString(id, "[]"))
                for (i in 0 until j.length()) {
                    a.add(j.getString(i))
                }
            } catch (_: Exception) {}
            return a
        }

        fun guardar(a: List<String>) {
            pref.edit()
                .putString(id, JSONArray(a).toString())
                .apply()
        }

        val dados = lista()
        val prefTalhoes = getSharedPreferences("talhoes_por_os", 0)
        val itens = (
            dados.map { "O.S. $it • Talhões: ${prefTalhoes.getString(id + "_" + it, "Não informados")}" } +
                listOf("Adicionar número","O.S. encerradas / histórico")
            ).toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("O.S. • ${nome(id)}")
            .setItems(itens) { _, pos ->
                if(pos==dados.size+1) {historicoOrdensEncerradas(id);return@setItems}
                val novo = pos == dados.size

                val campo = EditText(this).apply {AppTheme.field(this)

                    inputType = android.text.InputType.TYPE_CLASS_TEXT
                    setSingleLine(true)
                    if (!novo) setText(dados[pos])
                    hint = "Número da O.S."
                }

                val corpoOs = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(8), dp(18), dp(8))
                }
                val talhoesOs = EditText(this).apply {AppTheme.field(this)

                    hint = "Talhões (ex.: 1 ao 10, 1 a 10, 1,2,3,4,5)"
                    setSingleLine(false)
                    minLines = 2
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    setText(if (novo) "" else prefTalhoes.getString(id + "_" + dados[pos], "") ?: "")
                }
                corpoOs.addView(campo)
                corpoOs.addView(talhoesOs)
                val closeButton=if(!novo) botao("Encerrar O.S.") {}.also {corpoOs.addView(it)} else null
                val dialogo = AlertDialog.Builder(this)
                    .setTitle(if (novo) "Nova O.S." else "Editar O.S.")
                    .setView(corpoOs)
                    .setPositiveButton("Salvar") { _, _ ->
                        val numero = campo.text.toString().trim()
                        val selecao = validarTalhoes(talhoesOs.text.toString())
                        if (numero.isNotEmpty() && selecao != null) {
                            if(numero in dados&&(novo||numero!=dados[pos])) {
                                Toast.makeText(this,"Essa O.S. já existe. Edite o cadastro existente para preservar os talhões.",Toast.LENGTH_LONG).show();ordens(id);return@setPositiveButton
                            }
                            if (!novo) prefTalhoes.edit().remove(id + "_" + dados[pos]).apply()
                            prefTalhoes.edit().putString(id + "_" + numero, selecao).apply()
                            if (novo) {
                                dados.add(numero)
                            } else {
                                dados[pos] = numero
                            }
                            guardar(dados)
                            ordens(id)
                        } else Toast.makeText(this, "Informe o número da O.S. e os talhões", Toast.LENGTH_LONG).show()
                    }
                    .setNegativeButton("Cancelar") { _, _ ->
                        ordens(id)
                    }

                if (!novo) {
                    dialogo.setNeutralButton("Excluir") { _, _ ->
                        excluirOrdemServico(id,dados[pos])
                    }
                }
                val opened=dialogo.create()
                closeButton?.setOnClickListener {
                    if(campo.text.toString().trim()!=dados[pos]||talhoesOs.text.toString()!=prefTalhoes.getString(id+"_"+dados[pos],"").orEmpty()) {
                        campo.error="Salve as alterações antes de encerrar a O.S.";return@setOnClickListener
                    }
                    opened.dismiss();encerrarOrdemServico(id,dados[pos])
                }
                opened.show()
            }
            .setNeutralButton("Imagem") {_,_->compartilharRelatorio(FieldReport("Ordens de serviço",TeamPolicy.label(teamStore!!.team),nome(id),listOf(secoesOrdens(id))))}
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun encerrarOrdemServico(mapId:String,number:String) {
        if(!exigirGestor()) return
        pausarSincronizacao()
        AlertDialog.Builder(this).setTitle("Encerrar O.S. $number?")
            .setMessage("A O.S. sairá da lista em andamento. Número, mapa, talhões, data e responsável ficarão no histórico da equipe, com sincronização quando houver conexão.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Encerrar e guardar") {_,_->
                if(!exigirGestor()) return@setPositiveButton
                try {
                    synchronized(teamStore!!.lock) {
                        val prefs=getSharedPreferences("ordens_servico",0)
                        val current=JSONArray(prefs.getString(mapId,"[]"))
                        if((0 until current.length()).none {current.optString(it)==number}) return@setPositiveButton
                        val plots=getSharedPreferences("talhoes_por_os",0)
                        val fields=plots.getString(mapId+"_"+number,"").orEmpty()
                        val history=todosRegistros(OrderRecords.GROUP)
                        // If removing the active list failed earlier, reuse the preserved snapshot.
                        val existing=(0 until history.length()).mapNotNull {history.optJSONObject(it)}.any {
                            OrderRecords.closed(it)&&it.optString("mapaId")==mapId&&it.optString("numeroOs")==number&&it.optString("talhoes")==fields
                        }
                        if(!existing) history.put(OrderRecords.close(mapId,nome(mapId),number,fields,teamAccess!!.uid,
                            DashboardUi.name(teamAccess,sessionName),archiveDate(),System.currentTimeMillis()))
                        check(getSharedPreferences("registros_v3",0).edit().putString(OrderRecords.GROUP,history.toString()).commit()) {"Não foi possível guardar o histórico. A O.S. foi mantida."}
                        val remaining=JSONArray();for(i in 0 until current.length()) if(current.optString(i)!=number) remaining.put(current.optString(i))
                        check(prefs.edit().putString(mapId,remaining.toString()).commit()) {"O histórico foi salvo. Tente encerrar novamente para atualizar a lista ativa."}
                        plots.edit().remove(mapId+"_"+number).commit()
                    }
                    historicoOrdensEncerradas(mapId);teamSync?.retry()
                    Toast.makeText(this,"O.S. encerrada e preservada no histórico. Confira a sincronização da equipe.",Toast.LENGTH_LONG).show()
                } catch(error:Exception) {Toast.makeText(this,error.message?:"Não foi possível encerrar a O.S.",Toast.LENGTH_LONG).show()}
            }.show()
    }
    private fun historicoOrdensEncerradas(mapId:String?=null) {
        if(!exigirGestor()) return
        val column=pagina("O.S. encerradas",parent={if(mapId==null) paginaOrdens() else ordens(mapId)})
        themeScreen={historicoOrdensEncerradas(mapId)}
        refreshList={historicoOrdensEncerradas(mapId)}
        val records=FieldReports.rows(dados(OrderRecords.GROUP)).filter {OrderRecords.historical(it)&&(mapId==null||it.optString("mapaId")==mapId)}.sortedByDescending {it.optLong("encerradaTimestamp")}
        relatorioAtual={relatorioGrupo("Histórico de O.S. encerradas",OrderRecords.GROUP,records)}
        column.addView(texto(TeamPolicy.label(teamStore!!.team),16f,palette.accent))
        for(item in records) column.addView(cartao("O.S. ${item.optString("numeroOs")} • "+if(OrderRecords.closed(item)) "Encerrada" else "Reaberta",
            "${item.optString("nomeMapa")}\nTalhões: ${item.optString("talhoes")}\nEncerrada em: ${item.optString("encerradaEm")}\nPor: ${item.optString("encerradaPorNome")}") {
                val actions=mutableListOf<Pair<String,()->Unit>>()
                actions.add("Ver informações" to {AlertDialog.Builder(this).setTitle("O.S. ${item.optString("numeroOs")}")
                    .setMessage(RecordArchive.description(item)+"\nMapa: ${item.optString("nomeMapa")}").setPositiveButton("Fechar",null).show()})
                actions.add("Compartilhar imagem" to {compartilharRelatorio(relatorioGrupo("O.S. ${item.optString("numeroOs")}",OrderRecords.GROUP,listOf(item)))})
                if(OrderRecords.closed(item)) actions.add("Reabrir O.S." to {restaurarOrdemServico(item.optString("id"))})
                AlertDialog.Builder(this).setTitle("O.S. ${item.optString("numeroOs")}").setItems(actions.map {it.first}.toTypedArray()) {_,i->actions[i].second()}.show()
            },LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        if(records.isEmpty()) column.addView(texto("Nenhuma O.S. encerrada nesta equipe.",15f))
        column.addView(botao("Compartilhar histórico por imagem") {relatorioAtual?.invoke()?.let(::compartilharRelatorio)})
    }

    private fun excluirOrdemServico(mapId:String,number:String) {
        if(!exigirGestor()) return
        AlertDialog.Builder(this).setTitle("Excluir O.S. $number?").setMessage("A ordem e seus talhões sairão da lista ativa e serão preservados em Registros excluídos.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Excluir e manter no histórico") { _,_->
                if(!exigirGestor()) return@setPositiveButton
                synchronized(teamStore!!.lock) {
                    val prefs=getSharedPreferences("ordens_servico",0)
                    val current=try {JSONArray(prefs.getString(mapId,"[]"))} catch(_:Exception) {JSONArray()}
                    if((0 until current.length()).none {current.optString(it)==number}) return@setPositiveButton
                    val fields=getSharedPreferences("talhoes_por_os",0)
                    val snapshot=arquivarManutencao(JSONObject().put("id",java.util.UUID.randomUUID().toString())
                        .put("categoriaRegistro","ordem_servico").put("mapaId",mapId).put("nomeMapa",nome(mapId))
                        .put("numeroOs",number).put("talhoes",fields.getString(mapId+"_"+number,"").orEmpty()))
                    val history=todosRegistros("historico_os").put(snapshot)
                    if(!getSharedPreferences("registros_v3",0).edit().putString("historico_os",history.toString()).commit()) {
                        Toast.makeText(this,"Não foi possível preservar o histórico. A O.S. não foi removida.",Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    val remaining=JSONArray();for(i in 0 until current.length()) if(current.optString(i)!=number) remaining.put(current.optString(i))
                    prefs.edit().putString(mapId,remaining.toString()).commit()
                    fields.edit().remove(mapId+"_"+number).commit()
                }
                ordens(mapId)
            }.show()
    }
    private fun restaurarOrdemServico(id:String) {
        if(!exigirGestor()) return
        val all=todosRegistros("historico_os")
        val snapshot=(0 until all.length()).mapNotNull {all.optJSONObject(it)}.firstOrNull {it.optString("id")==id&&(RecordArchive.archived(it)||OrderRecords.closed(it))}?:return
        val reopening=OrderRecords.closed(snapshot)
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(12))}
        val number=campo("Número da O.S.",snapshot.optString("numeroOs"));body.addView(number)
        val fields=campo("Talhões",snapshot.optString("talhoes"));body.addView(fields)
        val dialog=AlertDialog.Builder(this).setTitle(if(reopening) "Reabrir ordem de serviço" else "Restaurar ordem de serviço").setMessage("${snapshot.optString("nomeMapa")}\nSe esse número já existir com outros talhões, escolha um número diferente para preservar os dois registros.")
            .setView(body).setNegativeButton("Cancelar",null).setPositiveButton(if(reopening) "Reabrir" else "Restaurar",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(!exigirGestor()) return@setOnClickListener
            val value=number.text.toString().trim();if(value.isBlank()||fields.text.isBlank()) {number.error="Informe a O.S. e os talhões";return@setOnClickListener}
            synchronized(teamStore!!.lock) {
                val history=todosRegistros("historico_os")
                val index=(0 until history.length()).firstOrNull {history.optJSONObject(it)?.optString("id")==id&&(RecordArchive.archived(history.getJSONObject(it))||OrderRecords.closed(history.getJSONObject(it)))}?:return@setOnClickListener
                val item=history.getJSONObject(index);val mapId=item.optString("mapaId")
                val prefs=getSharedPreferences("ordens_servico",0);val areas=getSharedPreferences("talhoes_por_os",0)
                val current=try {JSONArray(prefs.getString(mapId,"[]"))} catch(_:Exception) {JSONArray()}
                val exists=(0 until current.length()).any {current.optString(it)==value}
                if(exists&&areas.getString(mapId+"_"+value,"")!=fields.text.toString()) {number.error="Essa O.S. já existe. Use outro número para preservar os dados atuais.";return@setOnClickListener}
                if(!exists) current.put(value)
                areas.edit().putString(mapId+"_"+value,fields.text.toString()).commit();prefs.edit().putString(mapId,current.toString()).commit()
                history.put(index,if(reopening) OrderRecords.reopen(item,value,fields.text.toString(),teamAccess!!.uid,DashboardUi.name(teamAccess,sessionName),archiveDate())
                    else RecordArchive.restore(item,teamAccess!!.uid,teamAccess!!.profile["nome"]?.toString().orEmpty(),archiveDate()).put("restauradaComo",value))
                guardar("historico_os",history)
            }
            dialog.dismiss();if(reopening) historicoOrdensEncerradas() else registrosExcluidos()
        } }
        dialog.show()
    }
    private fun importar() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "application/pdf"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(i, 10)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if(requestCode==PhotoCapture.REQUEST) {PhotoCapture.complete(applicationContext,resultCode==RESULT_OK);processarFotoCamera();return}
        if(requestCode==8820) {
            val input=assistantVoiceInput;val session=assistantVoiceSession
            assistantVoiceInput=null;assistantVoiceSession=""
            if(resultCode==RESULT_OK&&acessoConfirmado&&chaveSessao()==session&&telaAtual=="assistente"&&input?.isAttachedToWindow==true) {
                data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull {it.isNotBlank()}?.let {input.setText(it.take(2000))}
            }
            return
        }
        if(requestCode==8810) {
            if(resultCode==RESULT_OK&&data!=null) {photoEditResult=data;processarFotoMarcada()} else {photoEditTarget=null;photoEditResult=null}
            return
        }
        if(requestCode==8801||requestCode==8802) { resultadoFotoPeca(requestCode,resultCode,data); return }
        tratarResultadoFoto(requestCode, resultCode, data)
        if (requestCode == 310) {
            if (resultCode == RESULT_OK) {
                try {
                    val origem = data?.data ?: throw IOException("Backup não selecionado")
                    restaurarBackupZip(origem)
                    Toast.makeText(this, "Backup restaurado", Toast.LENGTH_LONG).show()
                    inicio()
                } catch (e: Exception) {
                    Toast.makeText(this, "Erro ao restaurar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        if (requestCode == 305) {
            if (resultCode == RESULT_OK) {
                try {
                    val destino = data?.data ?: throw IOException("Destino não selecionado")
                    escreverBackup(destino)
                    Toast.makeText(this, "Backup exportado", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Falha no backup: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        if (requestCode != 10 || resultCode != RESULT_OK) return

        val uri = data?.data ?: return

        try {
            var titulo = "Mapa.pdf"

            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (n >= 0 && c.moveToFirst()) {
                    titulo = c.getString(n) ?: titulo
                }
            }

            val tmp = File(cacheDir, "importando.pdf")
            val hash = MessageDigest.getInstance("SHA-256")

            contentResolver.openInputStream(uri)!!.use { entrada ->
                FileOutputStream(tmp).use { saida ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = entrada.read(buf)
                        if (n < 0) break
                        hash.update(buf, 0, n)
                        saida.write(buf, 0, n)
                    }
                }
            }

            val id = hash.digest().joinToString("") {
                "%02x".format(it)
            }

            val destino = File(pasta(), "$id.pdf")
            if (!destino.exists()) tmp.copyTo(destino)
            tmp.delete()

            prefs().edit().putString(id, titulo).apply()
            biblioteca()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Erro ao importar: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun abrir(id: String) {
        try {
            val arquivo = File(pasta(), "$id.pdf")
            val fd = ParcelFileDescriptor.open(
                arquivo, ParcelFileDescriptor.MODE_READ_ONLY
            )
            val imagem: Bitmap
            val renderer = PdfRenderer(fd)

            try {
                val pagina: PdfRenderer.Page = renderer.openPage(0)
                try {
                    val fator = minOf(
                        3.0,
                        4000.0 / maxOf(pagina.width, pagina.height)
                    )
                    val limite = minOf(
                        1.0,
                        sqrt(
                            16000000.0 /
                                (
                                    pagina.width.toDouble() *
                                        pagina.height * fator * fator
                                    )
                        )
                    )

                    val w = maxOf(
                        1, (pagina.width * fator * limite).toInt()
                    )
                    val h = maxOf(
                        1, (pagina.height * fator * limite).toInt()
                    )

                    imagem = Bitmap.createBitmap(
                        w, h, Bitmap.Config.ARGB_8888
                    )
                    imagem.eraseColor(Color.WHITE)

                    pagina.render(
                        imagem, null, null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                    )
                } finally {
                    pagina.close()
                }
            } finally {
                renderer.close()
            }

            chaveAtual = id
            getSharedPreferences("controle_colheita", 0).edit().putString("ultimo_mapa", id).apply()
            nomeAtual = nome(id)
            mostrarMapa(imagem, id, GeoPdf.ler(arquivo))
        } catch (e: Exception) {
            chaveAtual = ""
            Toast.makeText(
                this,
                "Erro ao abrir: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private var atualizarControlesMapa: (() -> Unit)? = null

    private fun mostrarMapa(
        imagem: Bitmap,
        id: String,
        geo: GeoPdf?
    ) {
        val base = tela()
        val visual = MapaView(this).apply {
            keepScreenOn = true
            carregar(imagem, id, geo)
        }
        val savedTeam=teamStore!!.team;val savedUid=teamAccess!!.uid
        visual.aoSalvar={changed->if(changed&&teamStore?.team==savedTeam&&teamAccess?.uid==savedUid) getSharedPreferences("datas_mapas_${savedTeam}_${savedUid}",0).edit().putString(id,archiveDate()).apply()}
        mapa = visual
        telaAtual = "mapa"
        returnToParent = { biblioteca() }
        pausarSincronizacao()
        visual.aoEditarArea = { ferramenta(7, manterPontos = true) }

        base.addView(
            visual,
            FrameLayout.LayoutParams(-1, -1)
        )

        val cab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setBackgroundColor(escuro)
        }

        cab.addView(
            botaoVoltar { biblioteca() },
            LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                rightMargin = dp(8)
            }
        )

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        info.addView(
            texto(nomeAtual, 16f, Color.WHITE).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )

        status = texto(
            if (geo != null) {
                "GeoPDF reconhecido • conferir posição"
            } else {
                "Georreferência não reconhecida"
            },
            11f,
            0xFFB9D7C4.toInt()
        )
        status?.setOnClickListener {estadoGps()}
        status?.contentDescription="Estado do sinal GPS; toque para detalhes"
        status?.maxLines = 2
        status?.ellipsize = android.text.TextUtils.TruncateAt.END
        info.addView(status)

        cab.addView(
            info,
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        val gpsButton = texto("GPS", 14f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            contentDescription = "Acompanhar minha posição no mapa"
            setOnClickListener { alternarAcompanhamentoGps() }
        }
        visual.aoAcompanharGps = { seguindo ->
            gpsButton.text = if (seguindo) "Seguindo" else "GPS"
            gpsButton.setTextColor(if (seguindo) 0xFFB7E394.toInt() else Color.WHITE)
            gpsButton.contentDescription = if (seguindo) "Pausar acompanhamento GPS" else "Acompanhar minha posição no mapa"
        }
        cab.addView(gpsButton, LinearLayout.LayoutParams(dp(80), dp(52)))

        cab.addView(texto("0°",15f,Color.WHITE).apply {
            gravity=Gravity.CENTER;contentDescription="Repor orientação original do mapa";setOnClickListener {visual.reporOrientacao()}
        },LinearLayout.LayoutParams(dp(48),dp(52)))
        val resumoArea = texto("Destaque: —    •    Total: —", 14f, Color.WHITE).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(0xEE173A2A.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }
        val atualizarArea = {
            val destaque = visual.hectaresEmDestaque()?.let {
                String.format(Locale("pt", "BR"), "%.2f ha", it)
            } ?: "—"
            val total = visual.hectaresPintados()?.let {
                String.format(Locale("pt", "BR"), "%.2f ha", it)
            } ?: "—"
            resumoArea.text = if(visual.modo==7) "Contorno: ${visual.quantidadePontos()} pontos • $destaque | Total: $total" else "Área: $destaque • Total: $total"
        }
        visual.aoAtualizarArea = atualizarArea
        // Recalcular após a criação da tela e após restaurar as pinturas.
        resumoArea.post { atualizarArea() }
        base.addView(resumoArea, FrameLayout.LayoutParams(-1, dp(40), Gravity.TOP).apply {
            topMargin = dp(69)
        })
        atualizarArea()

        val bar=LinearLayout(this).apply {
            tag="barraMapa";orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(4),dp(4),dp(4),dp(4))
            background=GradientDrawable().apply {setColor(palette.surface);cornerRadius=dp(16).toFloat();setStroke(dp(1),palette.border)}
        }
        fun control(label:String,description:String,action:()->Unit)=TextView(this).apply {
            text=label;textSize=13f;gravity=Gravity.CENTER;setTypeface(null,Typeface.BOLD);setTextColor(palette.accent)
            contentDescription=description;isFocusable=true;minimumHeight=dp(48)
            setBackgroundResource(android.R.drawable.list_selector_background);setOnClickListener {action()}
            bar.addView(this,LinearLayout.LayoutParams(0,dp(48),1f))
        }
        val first=control("Pintar","Pintar contorno") {if(visual.modo in 7..9) visual.adicionarPontoCentral() else ferramenta(7)}
        val back=control("Desfazer","Desfazer última alteração") {visual.desfazer()}
        val done=control("Refazer","Refazer última alteração") {
            when(visual.modo) {
                7->if(visual.fecharArea()) escolherCor()
                8,9->visual.concluirMedida()
                else->visual.refazer()
            }
        }
        control("⋯","Mais ferramentas do mapa") {menu()}.textSize=25f
        atualizarControlesMapa={
            val drawing=visual.modo in 7..9
            first.text=if(drawing) "+ Ponto" else "Pintar"
            first.contentDescription=if(drawing) "Adicionar ponto no centro do mapa" else "Pintar contorno"
            back.text=if(drawing) "Voltar" else "Desfazer"
            done.text=if(drawing) "Concluir" else "Refazer"
            done.contentDescription=if(drawing) "Concluir contorno ou medição" else "Refazer última alteração"
            if(visual.modo==7) resumoArea.contentDescription="Contorno em edição, ${visual.quantidadePontos()} pontos"
        }
        visual.aoAtualizarFerramenta={atualizarControlesMapa?.invoke()}
        atualizarControlesMapa?.invoke()
        base.addView(bar,FrameLayout.LayoutParams(-1,dp(56),Gravity.BOTTOM).apply {setMargins(dp(12),0,dp(12),dp(12))})
        base.addView(cab,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))

        setContentView(base)
        base.requestApplyInsets()

        iniciarGps()
    }

    private fun menu() {
        val v=mapa?:return
        val actions=mutableListOf<Pair<String,()->Unit>>()
        if(v.modo!=0) actions.add((if(v.modo==7) "Cancelar contorno" else "Mover mapa") to {
            if(v.pinturaEmAndamento()) AlertDialog.Builder(this).setTitle("Descartar o contorno em edição?")
                .setMessage("As pinturas já salvas serão mantidas.").setNegativeButton("Continuar editando",null)
                .setPositiveButton("Descartar") {_,_->v.cancelarFerramenta();atualizarControlesMapa?.invoke()}.show()
            else {v.cancelarFerramenta();atualizarControlesMapa?.invoke()}
        })
        if(v.modo in 7..9) actions.add("Refazer ponto" to {v.refazer()})
        actions.addAll(listOf(
            "Medir área" to {ferramenta(8)},"Medir distância" to {ferramenta(9)},
            "Pincel livre" to {ferramenta(1)},"Borracha" to {ferramenta(2)},
            "Cor da pintura" to {escolherCor()},"Sinal GPS" to {estadoGps()},
            "Enviar mapa pintado" to {compartilharImagemMapa(chaveAtual)},
            "Salvar imagem do mapa" to {v.salvar();salvarImagemMapa()},
            "Repor orientação original" to {v.reporOrientacao()},
            "Excluir última pintura" to {AlertDialog.Builder(this).setTitle("Excluir a última pintura?").setMessage("Você poderá usar Desfazer enquanto este mapa estiver aberto.").setNegativeButton("Cancelar",null).setPositiveButton("Excluir") {_,_->v.excluirUltimaPintura()}.show()},
            "Ajuda" to {AlertDialog.Builder(this).setTitle("Como usar o mapa").setMessage(ScreenHelp.text("Mapas")).setPositiveButton("Entendi",null).show()}
        ))
        AlertDialog.Builder(this).setTitle("Outras ferramentas").setItems(actions.map {it.first}.toTypedArray()) {_,i->actions[i].second()}.show()
    }

    private fun ferramenta(tipo: Int, manterPontos: Boolean = false) {
        val v = mapa ?: return
        if(!manterPontos&&v.pinturaEmAndamento()) {
            if(tipo==v.modo) return
            AlertDialog.Builder(this).setTitle("Trocar de ferramenta?").setMessage("O contorno em edição será descartado; as pinturas salvas permanecem.").setNegativeButton("Continuar editando",null)
                .setPositiveButton("Trocar") {_,_->v.cancelarFerramenta();v.iniciar(tipo);atualizarControlesMapa?.invoke()}.show();return
        }
        if (!manterPontos) v.iniciar(tipo)
        raiz?.findViewWithTag<View>("painel")?.let { raiz?.removeView(it) }
        atualizarControlesMapa?.invoke()
    }

    private fun escolherCor() {
        val visual=mapa?:return
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(10))}
        val names=listOf("Amarelo","Verde","Azul","Vermelho","Laranja","Roxo","Rosa","Ciano")
        val colors=listOf(0xFFFACC15.toInt(),0xFF22C55E.toInt(),0xFF3B82F6.toInt(),0xFFEF4444.toInt(),0xFFF97316.toInt(),0xFFA855F7.toInt(),0xFFEC4899.toInt(),0xFF06B6D4.toInt())
        var chosen=visual.corPintura
        val selected=texto("Cor: ${names.getOrElse(colors.indexOf(chosen)) {"personalizada"}}",16f)
        body.addView(selected)
        for(indices in colors.indices.chunked(4)) {
            val row=LinearLayout(this)
            for(i in indices) row.addView(Button(this).apply {
                text=names[i];textSize=11f;isAllCaps=false;minHeight=dp(52);setTextColor(Color.BLACK)
                background=GradientDrawable().apply {setColor(colors[i]);cornerRadius=dp(10).toFloat();setStroke(dp(2),palette.border)}
                contentDescription="Cor ${names[i]}";setOnClickListener {chosen=colors[i];selected.text="Cor: ${names[i]}"}
            },LinearLayout.LayoutParams(0,dp(52),1f).apply {setMargins(dp(3),dp(4),dp(3),dp(4))})
            body.addView(row)
        }
        val label=texto("",15f);body.addView(label)
        val alpha=SeekBar(this).apply {max=60;progress=(visual.opacidade*100/255-20).coerceIn(0,60)}
        fun percent()=alpha.progress+20
        fun update() {label.text="Intensidade da cor: ${percent()}% • o mapa continua visível"}
        alpha.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(v:SeekBar?,value:Int,user:Boolean) {update()}
            override fun onStartTrackingTouch(v:SeekBar?) {}
            override fun onStopTrackingTouch(v:SeekBar?) {}
        });body.addView(alpha);update()
        val area=visual.hectaresEmDestaque()
        if(visual.modo==7&&visual.areaFechada) body.addView(texto(area?.let {String.format(Locale("pt","BR"),"Área aproximada: %.4f ha",it)}?:"O PDF não permite calcular hectares; o contorno poderá ser salvo.",14f))
        val dialog=AlertDialog.Builder(this).setTitle(if(visual.areaFechada) "Salvar pintura" else "Cor da pintura").setView(ScrollView(this).apply {addView(body)})
            .setNegativeButton("Voltar ao contorno",null).setPositiveButton("Salvar",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            visual.corPintura=chosen;visual.opacidade=percent()*255/100
            getSharedPreferences("estilo_pintura",0).edit().putInt("cor",chosen).putInt("opacidade",visual.opacidade).apply()
            if(visual.modo==7&&visual.areaFechada&&!visual.salvarArea()) {Toast.makeText(this,"Confira os pontos antes de salvar.",Toast.LENGTH_LONG).show();return@setOnClickListener}
            dialog.dismiss();visual.invalidate();atualizarControlesMapa?.invoke()
        }};dialog.show()
    }

    private fun alternarAcompanhamentoGps() {
        val visual = mapa ?: return
        iniciarGps()
        if (visual.modo == 0) visual.acompanharGps(!visual.seguindoGps)
        else if (local != null) visual.centrarGps()
    }

    private fun iniciarGps(solicitarPermissao: Boolean = true) {
        if(mapa==null&&!foregroundGps) return
        if(mapa!=null) syncUiHandler.removeCallbacks(encerrarPreparoGps)
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            gpsTracker?.stop()
            mapa?.gpsDesatualizado()
            local = null
            status?.text = "Permita a localização precisa do aplicativo"
            if (solicitarPermissao) requestPermissions(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
            ), 100)
            return
        }
        val tracker = gpsTracker ?: MapLocationTracker(this) { location, fresh, message ->
            local = location?.takeIf { fresh&&it.accuracy<=50f }
            gpsMessage=message
            gpsDialogStatus?.text=message+"\n\nBusca por satélite, independente da internet. A precisão melhora com céu aberto."
            location?.let { mapa?.atualizarGps(it.latitude, it.longitude, fresh, it.accuracy) }
            status?.text = mapa?.statusLocalizacao(message) ?: message
        }.also { gpsTracker = it }
        tracker.start()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )
        if (
            requestCode == 100 &&
            grantResults.firstOrNull() ==
            PackageManager.PERMISSION_GRANTED
        ) {
            iniciarGps()
        }
    }

    private fun sairDaConta() {
        gpsTracker?.stop()
        profileWatch?.remove(); profileWatch = null
        mapa?.salvar()
        teamSync?.stop()
        teamSync = null
        acessoConfirmado = false
        podeAprovarUsuarios = false
        papelAtual = ""
        AccessRepository.logout(this)
    }

    private fun voltarTela() {
        returnToParent?.let { it(); return }
        when {
            telaAtual == "inicio" -> moveTaskToBack(true)
            chaveAtual.isNotEmpty() -> biblioteca()
            else -> inicio()
        }
    }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { voltarTela() }

    override fun onPause() {
        foregroundGps=false;local=null
        syncUiHandler.removeCallbacks(encerrarPreparoGps)
        gpsTracker?.stop()
        salvarRascunhoAtivo?.invoke()
        super.onPause()
        syncUiHandler.removeCallbacks(verificarAcessoOffline)
        syncUiHandler.removeCallbacks(atualizarTurnoCaminhoes)
        mapa?.salvar()
    }

    override fun onDestroy() {
        profileWatch?.remove()
        teamSync?.stop()
        syncUiHandler.removeCallbacksAndMessages(null)
        gpsTracker?.stop()
        super.onDestroy()
    }
}

class MapaView(context: Context) : View(context) {
    init {keepScreenOn=true}
    var aoSalvar:((Boolean)->Unit)?=null
    private var dataPinturaPendente=false
    var modo = 0
        set(value) {
            field = value
            if (value != 0) acompanharGps(false)
        }
    var areaFechada = false
        private set

    var aoEditarArea: (() -> Unit)? = null
    var aoAtualizarArea: (() -> Unit)? = null
    var aoAcompanharGps: ((Boolean) -> Unit)? = null
    var seguindoGps = false
        private set
    private var inicioToqueX = 0f
    private var inicioToqueY = 0f
    private var arrastou = false
    private var verticeSelecionado = -1
    private var areaEmEdicao = -1
    private var originalEdicao: List<PointF>? = null
    private var corOriginalEdicao = 0
    var corPintura = 0xFFFACC15.toInt()
    var opacidade = 102

    private var imagem: Bitmap? = null
    private var id = ""
    private var geo: GeoPdf? = null

    private val viewport=MapViewport()
    private val gestos=MapGestureController(viewport,20f*resources.displayMetrics.density)
    private val escala get()=viewport.scale
    private var anteriorX=0f
    private var anteriorY=0f
    private var inicioPincel:PointF?=null

    private var gpsLat: Double? = null
    private var gpsLon: Double? = null
    private var gpsFresh = true
    private var gpsAccuracyMeters = 0f

    private val pontos = mutableListOf<PointF>()
    private val areas = mutableListOf<MutableList<PointF>>()
    private val coresAreas = mutableListOf<Int>()
    private val linhas = mutableListOf<MutableList<PointF>>()
    private val coresLinhas = mutableListOf<Int>()

    private var linhaAtual: MutableList<PointF>? = null
    private data class Snapshot(val areas:List<List<PointF>>,val colors:List<Int>,val lines:List<List<PointF>>,val lineColors:List<Int>)
    private fun snapshot()=Snapshot(areas.map {line->line.map {PointF(it.x,it.y)}},coresAreas.toList(),linhas.map {line->line.map {PointF(it.x,it.y)}},coresLinhas.toList())
    private val history=DrawingHistory<Snapshot>({state->state.areas.sumOf {it.size}+state.lines.sumOf {it.size}})
    private var beforeEdit:Snapshot?=null
    private var beforeStroke:Snapshot?=null
    private val redoPoints=mutableListOf<PointF>()
    var aoAtualizarFerramenta:(()->Unit)?=null
    private fun restore(state:Snapshot) {
        areas.clear();areas.addAll(state.areas.map {line->line.map {PointF(it.x,it.y)}.toMutableList()});coresAreas.clear();coresAreas.addAll(state.colors)
        linhas.clear();linhas.addAll(state.lines.map {line->line.map {PointF(it.x,it.y)}.toMutableList()});coresLinhas.clear();coresLinhas.addAll(state.lineColors)
    }
    private fun draftFile()=File(context.filesDir,"rascunhos_pintura/${id.replace(Regex("[^A-Za-z0-9_-]"),"_")}.json")
    private fun saveDraft() {
        if(id.isBlank()) return
        val file=draftFile()
        if(modo!=7||pontos.isEmpty()||areaEmEdicao>=0) {file.delete();return}
        try {
            val raw=JSONObject().put("width",imagem?.width).put("height",imagem?.height)
                .put("points",JSONArray(pontos.map {JSONObject().put("x",it.x).put("y",it.y)}))
            file.parentFile?.mkdirs();val temp=File(file.parentFile,file.name+".tmp");temp.writeText(raw.toString());check(temp.renameTo(file))
        } catch(_:Exception) { }
    }
    private fun restoreDraft() {
        try {
            val raw=JSONObject(draftFile().readText());val image=imagem?:return
            if(raw.optInt("width")!=image.width||raw.optInt("height")!=image.height) return
            val values=raw.getJSONArray("points");if(values.length() !in 1..500) return
            val recovered=(0 until values.length()).map {i->val p=values.getJSONObject(i);PointF(p.getDouble("x").toFloat(),p.getDouble("y").toFloat())}
            if(recovered.any {!it.x.isFinite()||!it.y.isFinite()||it.x !in 0f..image.width.toFloat()||it.y !in 0f..image.height.toFloat()}) return
            pontos.addAll(recovered);modo=7;areaFechada=false
        } catch(_:Exception) { }
    }
    fun quantidadePontos()=pontos.size
    private fun appendPoint(point:PointF) {
        val image=imagem?:return
        if(point.x !in 0f..image.width.toFloat()||point.y !in 0f..image.height.toFloat()) return
        if(pontos.size>=500) {aviso("Limite de 500 pontos por contorno. Divida a área em partes.");return}
        if(pontos.lastOrNull()?.let {hypot(it.x-point.x,it.y-point.y)<0.25f}==true) return
        pontos.add(point);redoPoints.clear();saveDraft();invalidate();aoAtualizarArea?.invoke();aoAtualizarFerramenta?.invoke()
    }


    fun carregar(
        b: Bitmap,
        chave: String,
        referencia: GeoPdf?
    ) {
        imagem = b
        corPintura=context.getSharedPreferences("estilo_pintura",0).getInt("cor",corPintura)
        opacidade=context.getSharedPreferences("estilo_pintura",0).getInt("opacidade",opacidade).coerceIn(20,204)
        id = chave
        geo = referencia
        acompanharGps(false)
        gpsLat = null
        gpsLon = null
        gpsFresh = false

        modo=0;areaFechada=false;areaEmEdicao=-1;originalEdicao=null
        areas.clear()
        coresAreas.clear()
        linhas.clear()
        coresLinhas.clear()
        pontos.clear();redoPoints.clear();history.clear();beforeEdit=null
        restaurar()
        restoreDraft()
        aoAtualizarArea?.invoke()
        post { aoAtualizarArea?.invoke() }

        post {
            if (width > 0 && height > 0) {
                viewport.fit(b.width,b.height,width,height)
                acompanharPosicaoAtual()
                invalidate()
            }
        }
    }

    fun iniciar(tipo: Int) {
        if(areaEmEdicao>=0) cancelarFerramenta()
        modo = tipo
        pontos.clear();redoPoints.clear();saveDraft()
        areaFechada = false
        invalidate()
        aoAtualizarArea?.invoke()
    }

    fun cancelarFerramenta() {
        val wasEditing=areaEmEdicao>=0
        if (areaEmEdicao >= 0) {
            // Restaura a pintura anterior caso o usuário cancele a edição.
            originalEdicao?.let { original ->
                areas.add(areaEmEdicao.coerceIn(0, areas.size), original.map { PointF(it.x, it.y) }.toMutableList())
                coresAreas.add((areaEmEdicao).coerceIn(0, coresAreas.size), corOriginalEdicao)
            }
            areaEmEdicao = -1
            originalEdicao = null
        }
        beforeEdit=null
        modo = 0
        pontos.clear();redoPoints.clear();saveDraft()
        areaFechada = false
        linhaAtual = null
        if(wasEditing) salvar()
        invalidate()
    }

    fun adicionarPontoCentral() {
        if (
            modo in 7..9 &&
            !areaFechada &&
            imagem != null
        ) {
            appendPoint(viewport.toMap(width/2f,height/2f))
            invalidate()
            aoAtualizarArea?.invoke()
        }
    }

    fun fecharArea(): Boolean {
        if (modo != 7 || pontos.size < 3) {
            aviso("Adicione pelo menos 3 pontos")
            return false
        }
        if(!PaintGeometry.valid(pontos)) {aviso("O contorno precisa formar uma área sem cruzar suas próprias linhas. Confira os pontos e tente novamente.");return false}
        areaFechada = true
        invalidate()
        aoAtualizarArea?.invoke()
        return true
    }

    private fun corAtual() =
        Color.argb(
            opacidade,
            Color.red(corPintura),
            Color.green(corPintura),
            Color.blue(corPintura)
        )

    fun salvarArea(): Boolean {
        if (
            modo != 7 ||
            !areaFechada ||
            pontos.size < 3
        ) return false

        if(!PaintGeometry.valid(pontos)) return false
        history.record(beforeEdit?:snapshot())
        val at=if(areaEmEdicao>=0) areaEmEdicao.coerceAtMost(areas.size) else areas.size
        areas.add(at,pontos.map {PointF(it.x,it.y)}.toMutableList());coresAreas.add(at,corAtual())
        areaEmEdicao=-1;originalEdicao=null;beforeEdit=null
        pontos.clear();redoPoints.clear();modo=0;saveDraft()
        areaFechada = false
        salvar()
        invalidate()
        return true
    }

    fun desfazer() {
        if(modo in 7..9) {if(pontos.isEmpty()) return;redoPoints.add(pontos.removeAt(pontos.lastIndex));areaFechada=false;saveDraft()}
        else {
            val state=history.undo(snapshot())?:return
            restore(state);salvar()
        }
        invalidate();aoAtualizarArea?.invoke();aoAtualizarFerramenta?.invoke()
    }
    fun refazer() {
        if(modo in 7..9) {if(redoPoints.isEmpty()) return;pontos.add(redoPoints.removeAt(redoPoints.lastIndex));saveDraft()}
        else {val state=history.redo(snapshot())?:return;restore(state);salvar()}
        invalidate();aoAtualizarArea?.invoke();aoAtualizarFerramenta?.invoke()
    }
    fun excluirUltimaPintura() {
        if(linhas.isEmpty()&&areas.isEmpty()) return
        history.record(snapshot())
        if(linhas.isNotEmpty()) {linhas.removeAt(linhas.lastIndex);coresLinhas.removeAt(coresLinhas.lastIndex)}
        else {areas.removeAt(areas.lastIndex);coresAreas.removeAt(coresAreas.lastIndex)}
        salvar();invalidate();aoAtualizarArea?.invoke()
    }

    fun concluirMedida() {
        val g = geo
        val b = imagem

        if (g == null || b == null) {
            aviso(
                "Georreferência não reconhecida: não é possível medir em metros ou hectares."
            )
            return
        }

        val m = pontos.map {
            g.pixelParaMetros(it.x, it.y, b.width, b.height)
        }

        if (m.any { it == null }) {
            aviso("Pontos fora da região georreferenciada.")
            return
        }

        val xy = m.filterNotNull()

        if (modo == 8) {
            if (xy.size < 3) {
                aviso("Adicione 3 pontos ou mais")
                return
            }

            areaFechada = true
            invalidate()
            var soma = 0.0

            for (i in xy.indices) {
                val j = (i + 1) % xy.size
                soma +=
                    xy[i].first * xy[j].second -
                    xy[j].first * xy[i].second
            }

            aviso(
                String.format(
                    Locale("pt", "BR"),
                    "Área aproximada: %.4f ha",
                    abs(soma) / 20000.0
                )
            )
        } else if (modo == 9) {
            if (xy.size < 2) {
                aviso("Adicione pelo menos 2 pontos")
                return
            }

            var d = 0.0
            for (i in 1 until xy.size) {
                d += hypot(
                    xy[i].first - xy[i - 1].first,
                    xy[i].second - xy[i - 1].second
                )
            }

            aviso(
                String.format(
                    Locale("pt", "BR"),
                    "Distância aproximada: %.2f m",
                    d
                )
            )
        }
    }

    private fun aviso(s: String) {
        AlertDialog.Builder(context)
            .setMessage(s)
            .setPositiveButton("OK", null)
            .show()
    }

    fun atualizarGps(lat: Double, lon: Double, fresh: Boolean = true, accuracyMeters: Float = 0f) {
        gpsLat = lat
        gpsLon = lon
        gpsFresh = fresh
        gpsAccuracyMeters = accuracyMeters
        acompanharPosicaoAtual()
        invalidate()
    }

    fun gpsDesatualizado() { gpsFresh = false; invalidate() }

    fun statusLocalizacao(gpsStatus: String): String = when {
        geo == null -> "Mapa sem georreferência • $gpsStatus"
        gpsFresh && gpsLat != null && gpsPixel() == null -> "GPS fora da área deste mapa • $gpsStatus"
        else -> gpsStatus
    }

    fun acompanharGps(ativo: Boolean) {
        val seguir = ativo && modo == 0
        if (seguindoGps != seguir) {
            seguindoGps = seguir
            aoAcompanharGps?.invoke(seguir)
        }
        acompanharPosicaoAtual()
        invalidate()
    }

    private fun acompanharPosicaoAtual() {
        // Keep the original scale/rotation and never move the editing crosshair.
        if (!seguindoGps || !gpsFresh || modo != 0 || width <= 0 || height <= 0) return
        val p = gpsPixel() ?: return
        viewport.centerOn(p.x, p.y, width / 2f, height / 2f)
    }

    private fun gpsPixel(): PointF? {
        val b = imagem ?: return null
        val lat = gpsLat ?: return null
        val lon = gpsLon ?: return null

        return geo?.gpsParaPixel(
            lat, lon, b.width, b.height
        )
    }

    fun centrarGps() {
        val p = gpsPixel()

        if (p == null) {
            aviso(
                "Posição fora do mapa ou georreferência não reconhecida."
            )
            return
        }

        viewport.centerOn(p.x,p.y,width/2f,height/2f)
        invalidate()
    }

    fun reporOrientacao() {viewport.resetRotation(width/2f,height/2f);invalidate()}

    private fun caminho(
        lista: List<PointF>,
        fechar: Boolean
    ): Path {
        val p = Path()
        if (lista.isEmpty()) return p

        p.moveTo(lista[0].x, lista[0].y)

        for (i in 1 until lista.size) {
            p.lineTo(lista[i].x, lista[i].y)
        }

        if (fechar) p.close()
        return p
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        c.drawColor(0xFF18231D.toInt())

        c.save()
        viewport.apply(c)

        imagem?.let {
            c.drawBitmap(it, 0f, 0f, null)
        }

        for (i in areas.indices) {
            c.drawPath(
                caminho(areas[i], true),
                Paint(3).apply {
                    color = coresAreas.getOrElse(i) {
                        0x66FACC15
                    }
                    style = Paint.Style.FILL
                }
            )

            c.drawPath(
                caminho(areas[i], true),
                Paint(3).apply {
                    color = 0xFF17804D.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 2f / escala
                }
            )
        }


        for (i in areas.indices) {
            val ha = hectaresDaArea(areas[i]) ?: continue
            val p = areas[i]
            if (p.isEmpty()) continue
            val centroX = p.map { it.x }.average().toFloat()
            val centroY = p.map { it.y }.average().toFloat()
            val legenda = String.format(Locale("pt", "BR"), "%.2f ha", ha)
            val tinta = Paint(3).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                textSize = 25f / escala
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(3f / escala, 1f / escala, 1f / escala, Color.BLACK)
            }
            c.drawText(legenda, centroX, centroY, tinta)
        }

        for (i in linhas.indices) {
            c.drawPath(
                caminho(linhas[i], false),
                Paint(3).apply {
                    color = coresLinhas.getOrElse(i) {
                        0x66FACC15
                    }
                    style = Paint.Style.STROKE
                    strokeWidth = 17f / escala
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
            )
        }

        if (pontos.isNotEmpty()) {
            c.drawPath(
                caminho(pontos, areaFechada),
                Paint(3).apply {
                    color = 0xFF087CDE.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 3f / escala
                }
            )

            if (!areaFechada && pontos.isNotEmpty() && modo in 7..9) {
                val ultimo = pontos.last()
                val centro = viewport.toMap(width/2f,height/2f)
                val referencia = Paint(3).apply {
                    color = 0xFF22A8FF.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f / escala
                    pathEffect = DashPathEffect(floatArrayOf(12f / escala, 7f / escala), 0f)
                }
                c.drawLine(ultimo.x, ultimo.y, centro.x, centro.y, referencia)
                // Sem fechamento antecipado: apenas a linha guia até o próximo ponto.
            }
            if (areaFechada) {
                c.drawPath(
                    caminho(pontos, true),
                    Paint(3).apply {
                        color = 0x3322C55E
                        style = Paint.Style.FILL
                    }
                )
            }

            for (p in pontos) {
                c.drawCircle(
                    p.x, p.y, 6f / escala,
                    Paint(3).apply {
                        color = Color.WHITE
                    }
                )

                c.drawCircle(
                    p.x, p.y, 6f / escala,
                    Paint(3).apply {
                        color = 0xFF087CDE.toInt()
                        style = Paint.Style.STROKE
                        strokeWidth = 2f / escala
                    }
                )
            }
        }

        gpsPixel()?.let { p ->
            c.drawCircle(
                p.x, p.y, max(16f, 8f * resources.displayMetrics.density) / escala,
                Paint(3).apply { color = Color.WHITE }
            )
            c.drawCircle(
                p.x, p.y, max(12f, 6f * resources.displayMetrics.density) / escala,
                Paint(3).apply {
                    color = when {
                        !gpsFresh -> 0xFF7D8B98.toInt()
                        gpsAccuracyMeters > MapLocationFixes.PRECISE_ACCURACY_M -> 0xFFD48612.toInt()
                        else -> 0xFF1674E8.toInt()
                    }
                }
            )
        }

        c.restore()

        /* Indicador duplicado removido; a faixa única fica acima do mapa.
        hectaresPintados()?.let { ha ->
            val legenda = String.format(Locale("pt", "BR"), "TOTAL PINTADO: %.2f ha", ha)
            val fundo = Paint(3).apply { color = 0xDD143C2A.toInt() }
            c.drawRoundRect(RectF(12f, 94f * resources.displayMetrics.density, minOf(width.toFloat() - 12f, 330f * resources.displayMetrics.density), 142f * resources.displayMetrics.density), 12f, 12f, fundo)
            c.drawText(legenda, 24f, 124f * resources.displayMetrics.density, Paint(3).apply {
                color = Color.WHITE; textSize = 19f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            })
        }

        */

        if (modo in 7..9) {
            val x = width / 2f
            val y = height / 2f

            val p = Paint(3).apply {
                color = 0xFF087CDE.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }

            c.drawCircle(x, y, 10f, p)
            c.drawLine(x - 30, y, x - 14, y, p)
            c.drawLine(x + 14, y, x + 30, y, p)
            c.drawLine(x, y - 30, x, y - 14, p)
            c.drawLine(x, y + 14, x, y + 30, p)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (imagem == null) return true
        // A touch gives control back immediately, including during signal recovery.
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.pointerCount > 1) acompanharGps(false)

        if(e.pointerCount>1||gestos.active) {
            // Finish an existing stroke, but never paint/erase just because the first finger landed.
            if(linhaAtual!=null) salvar()
            linhaAtual=null;inicioPincel=null;verticeSelecionado=-1;arrastou=true
        }
        if(gestos.onTouch(e)) {invalidate();return true}
        val point=viewport.toMap(e.x,e.y)
        val x=point.x;val y=point.y

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(modo in 1..2) beforeStroke=snapshot()
                anteriorX = e.x
                anteriorY = e.y
                inicioToqueX = e.x
                inicioToqueY = e.y
                arrastou = false
                verticeSelecionado = -1
                if (modo == 7 && areaEmEdicao >= 0) {
                    val raio = 28f * resources.displayMetrics.density / escala
                    verticeSelecionado = pontos.indexOfFirst { hypot(it.x - x, it.y - y) <= raio }
                }

                if (modo == 1) {
                    inicioPincel=PointF(x,y)
                }


            }

            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - inicioToqueX, e.y - inicioToqueY) > 12f * resources.displayMetrics.density) arrastou = true
                if (modo == 7 && verticeSelecionado in pontos.indices) {
                    pontos[verticeSelecionado] = PointF(x, y)
                    anteriorX = e.x
                    anteriorY = e.y
                    invalidate()
                    return true
                }
                when (modo) {
                    0, 7, 8, 9 -> {
                        viewport.pan(e.x-anteriorX,e.y-anteriorY)
                    }
                    1 -> if(arrastou) {
                        if(linhaAtual==null) {linhaAtual=mutableListOf(inicioPincel?:PointF(x,y));linhas.add(linhaAtual!!);coresLinhas.add(corAtual())}
                        linhaAtual?.add(PointF(x,y))
                    }
                    2 -> if(arrastou) apagar(x,y)
                }
                anteriorX = e.x
                anteriorY = e.y
            }

            MotionEvent.ACTION_CANCEL -> {verticeSelecionado=-1;inicioPincel=null;linhaAtual=null}
            MotionEvent.ACTION_UP -> {
                if(modo in 7..9&&!arrastou&&!areaFechada&&verticeSelecionado<0) appendPoint(PointF(x,y))
                if (modo == 0 && !arrastou && hypot(e.x - inicioToqueX, e.y - inicioToqueY) < 14f * resources.displayMetrics.density) {
                    abrirAreaPintada(x, y)
                }
                if(modo==1&&linhaAtual==null) inicioPincel?.let {first->
                    if(hypot(first.x-x,first.y-y)>0.5f) {linhas.add(mutableListOf(first,PointF(x,y)));coresLinhas.add(corAtual())}
                }
                verticeSelecionado=-1;inicioPincel=null;linhaAtual=null
                if(modo==2&&!arrastou) apagar(x,y)
                if(modo==1||modo==2) {beforeStroke?.takeIf {it!=snapshot()}?.let(history::record);beforeStroke=null;salvar()}
            }
        }

        invalidate()
        return true
    }

    private fun apagar(x: Float, y: Float) {
        val raio = 25f / escala

        for (i in linhas.indices.reversed()) {
            if (
                linhas[i].any {
                    hypot(it.x - x, it.y - y) < raio
                }
            ) {
                linhas.removeAt(i)
                coresLinhas.removeAt(i)
            }
        }

        val hit=areaSelecionada(x,y)
        for (i in areas.indices.reversed()) {
            if (i==hit||
                areas[i].any {
                    hypot(it.x - x, it.y - y) < raio
                }
            ) {
                areas.removeAt(i)
                coresAreas.removeAt(i)
            }
        }
    }


    private fun hectaresDaArea(poligono: List<PointF>): Double? {
        val g = geo ?: return null
        val b = imagem ?: return null
        if (poligono.size < 3) return null
        val xy = poligono.map { g.pixelParaMetros(it.x, it.y, b.width, b.height) }
        if (xy.any { it == null }) return null
        val metros = xy.filterNotNull()
        var soma = 0.0
        for (i in metros.indices) {
            val j = (i + 1) % metros.size
            soma += metros[i].first * metros[j].second - metros[j].first * metros[i].second
        }
        return abs(soma) / 20000.0
    }

    private fun areaSelecionada(x: Float, y: Float): Int {
        for (i in areas.indices.reversed()) {
            val poligono = areas[i]
            if (poligono.size < 3) continue
            val p = caminho(poligono, true)
            val limites = RectF()
            p.computeBounds(limites, true)
            val regiao = Region()
            regiao.setPath(p, Region(
                kotlin.math.floor(limites.left).toInt() - 1,
                kotlin.math.floor(limites.top).toInt() - 1,
                kotlin.math.ceil(limites.right).toInt() + 1,
                kotlin.math.ceil(limites.bottom).toInt() + 1
            ))
            if (regiao.contains(x.toInt(), y.toInt())) return i
        }
        return -1
    }

    private fun abrirAreaPintada(x: Float, y: Float) {
        val i = areaSelecionada(x, y)
        if (i < 0) return
        val ha = hectaresDaArea(areas[i])
        val descricao = if (ha != null)
            String.format(Locale("pt", "BR"), "Área pintada: %.4f ha", ha)
        else "Área não disponível: PDF sem georreferência reconhecida"
        AlertDialog.Builder(context)
            .setTitle("Talhão pintado")
            .setMessage(descricao)
            .setPositiveButton("Editar") { _, _ ->
                beforeEdit=snapshot()
                val vertices = areas.removeAt(i)
                val cor = coresAreas.removeAt(i)
                areaEmEdicao = i
                originalEdicao = vertices.map { PointF(it.x, it.y) }
                corOriginalEdicao = cor
                pontos.clear()
                pontos.addAll(vertices.map { PointF(it.x, it.y) })
                corPintura = Color.rgb(Color.red(cor), Color.green(cor), Color.blue(cor))
                opacidade = Color.alpha(cor)
                modo = 7
                areaFechada = true
                invalidate()
                aoEditarArea?.invoke()
            }
            .setNeutralButton("Apagar") { _, _ ->
                AlertDialog.Builder(context)
                    .setTitle("Apagar esta pintura?")
                    .setMessage(descricao)
                    .setPositiveButton("Apagar") { _, _ ->
                        history.record(snapshot())
                        areas.removeAt(i)
                        coresAreas.removeAt(i)
                        salvar()
                        invalidate()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // Soma a união das pinturas usando a escala de área já validada
    // para os polígonos. Não depende dos quatro cantos do PDF.
    fun hectaresPintados(): Double? {
        if (areas.isEmpty()) return 0.0
        if (imagem == null || geo == null) return null
        val validas = areas.filter { it.size >= 3 }
        if (validas.isEmpty()) return 0.0
        val medidas = validas.map { hectaresDaArea(it) }
        // Use as mesmas medições que aparecem dentro das pinturas.
        // Se a união não puder ser estimada, exiba ao menos a soma das medidas.
        val somaMedidas = medidas.filterNotNull().sum()
        val referencia = validas.firstOrNull { hectaresDaArea(it) != null }
            ?: return if (medidas.isEmpty()) 0.0 else null
        val hectaresReferencia = hectaresDaArea(referencia) ?: return somaMedidas
        val pixelsReferencia = areaPixels(referencia)
        if (pixelsReferencia <= 0.0) return somaMedidas
        // União rasterizada com resolução constante para limitar memória.
        val b = imagem ?: return null
        val w = minOf(1600, b.width)
        val h = maxOf(1, (b.height.toDouble() * w / b.width).toInt())
        val mascara = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(mascara)
            c.scale(w.toFloat() / b.width, h.toFloat() / b.height)
            val tinta = Paint(3).apply { color = Color.WHITE; style = Paint.Style.FILL }
            validas.forEach { c.drawPath(caminho(it, true), tinta) }
            val pixels = IntArray(w * h)
            mascara.getPixels(pixels, 0, w, 0, 0, w, h)
            val preenchidos = pixels.count { Color.alpha(it) != 0 }
            val pixelsUniao = preenchidos.toDouble() * b.width / w * b.height / h
            return hectaresReferencia * pixelsUniao / pixelsReferencia
        } catch (_: Exception) {
            return somaMedidas
        } finally { mascara.recycle() }
    }

    private fun areaPixels(poligono: List<PointF>): Double {
        var soma = 0.0
        for (i in poligono.indices) {
            val j = (i + 1) % poligono.size
            soma += poligono[i].x.toDouble() * poligono[j].y -
                poligono[j].x.toDouble() * poligono[i].y
        }
        return kotlin.math.abs(soma) / 2.0
    }

    fun hectaresEmDestaque(): Double? = when {
        modo==7&&pontos.size<3 -> null
        pontos.size >= 3 -> hectaresDaArea(pontos)
        areas.isNotEmpty() -> hectaresDaArea(areas.last())
        else -> null
    }

    private fun atualizarResumoMapa():Boolean {
        if (id.isEmpty()) return false
        val pref = context.getSharedPreferences("controle_colheita", 0).edit()
        val ha = hectaresPintados()
        if (ha != null) pref.putFloat("ultima_area_pintada_ha", ha.toFloat())
        else pref.remove("ultima_area_pintada_ha")
        pref.putString("ultimo_mapa", id).apply()
        val b = imagem ?: return false
        var saida:Bitmap?=null
        val destination=File(context.filesDir,"mapa_relatorio_$id.png")
        val draft=File(context.filesDir,"mapa_relatorio_$id.tmp")
        return try {
            val escalaImagem = minOf(1f, 2400f / maxOf(b.width, b.height))
            val w = maxOf(1, (b.width * escalaImagem).toInt())
            val h = maxOf(1, (b.height * escalaImagem).toInt())
            saida = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(saida)
            c.scale(w.toFloat() / b.width, h.toFloat() / b.height)
            c.drawBitmap(b, 0f, 0f, null)
            for (i in areas.indices) {
                c.drawPath(caminho(areas[i], true), Paint(3).apply { color = coresAreas.getOrElse(i) { 0x66FACC15 }; style = Paint.Style.FILL })
            }
            for (i in linhas.indices) {
                c.drawPath(caminho(linhas[i], false), Paint(3).apply { color = coresLinhas.getOrElse(i) { 0x66FACC15 }; style = Paint.Style.STROKE; strokeWidth = 17f; strokeCap = Paint.Cap.ROUND })
            }
            draft.outputStream().use {check(saida.compress(Bitmap.CompressFormat.PNG,100,it))}
            check(draft.renameTo(destination))
            true
        } catch (_: OutOfMemoryError) {false}
        catch (_: Exception) {false}
        finally {saida?.recycle();draft.delete()}
    }

    fun pinturaEmAndamento():Boolean = areaEmEdicao>=0||(modo==7&&pontos.isNotEmpty())

    fun salvar():Boolean {
        if (id.isEmpty()) return false

        fun converter(v: List<List<PointF>>): JSONArray {
            val a = JSONArray()

            for (lista in v) {
                val p = JSONArray()
                for (t in lista) {
                    p.put(
                        JSONObject()
                            .put("x", t.x)
                            .put("y", t.y)
                    )
                }
                a.put(p)
            }
            return a
        }

        val savedAreas=areas.map {it.toList()}.toMutableList()
        val savedColors=coresAreas.toMutableList()
        if(areaEmEdicao>=0&&originalEdicao!=null) {val at=areaEmEdicao.coerceAtMost(savedAreas.size);savedAreas.add(at,originalEdicao!!);savedColors.add(at,corOriginalEdicao)}
        saveDraft()
        val j = JSONObject()
            .put("areas", converter(savedAreas))
            .put("linhas", converter(linhas))
            .put("coresAreas", JSONArray(savedColors))
            .put("coresLinhas", JSONArray(coresLinhas))

        val previous=context.getSharedPreferences("pinturas",0).getString(id,"").orEmpty()
        val changed=previous!=j.toString()&&(previous.isNotBlank()||areas.isNotEmpty()||linhas.isNotEmpty())
        dataPinturaPendente=dataPinturaPendente||changed
        context.getSharedPreferences("pinturas", 0)
            .edit()
            .putString(id, j.toString())
            .apply()
        val exported=if(areaEmEdicao>=0) true else atualizarResumoMapa()
        aoAtualizarArea?.invoke()
        if(exported) {aoSalvar?.invoke(dataPinturaPendente);dataPinturaPendente=false}
        return exported
    }

    private fun restaurar() {
        try {
            val s = context.getSharedPreferences("pinturas", 0)
                .getString(id, "") ?: ""

            if (s.isEmpty()) return

            fun ler(
                j: JSONArray,
                d: MutableList<MutableList<PointF>>
            ) {
                for (i in 0 until j.length()) {
                    val arr = j.getJSONArray(i)
                    val pontos = mutableListOf<PointF>()

                    for (k in 0 until arr.length()) {
                        val p = arr.getJSONObject(k)
                        pontos.add(
                            PointF(
                                p.getDouble("x").toFloat(),
                                p.getDouble("y").toFloat()
                            )
                        )
                    }
                    d.add(pontos)
                }
            }

            if (s.trim().startsWith("[")) {
                ler(JSONArray(s), linhas)
                repeat(linhas.size) {
                    coresLinhas.add(0x66FACC15)
                }
            } else {
                val j = JSONObject(s)

                j.optJSONArray("areas")?.let {
                    ler(it, areas)
                }
                j.optJSONArray("linhas")?.let {
                    ler(it, linhas)
                }
                j.optJSONArray("coresAreas")?.let {
                    for (i in 0 until it.length()) {
                        coresAreas.add(it.getInt(i))
                    }
                }
                j.optJSONArray("coresLinhas")?.let {
                    for (i in 0 until it.length()) {
                        coresLinhas.add(it.getInt(i))
                    }
                }

                while (coresAreas.size < areas.size) {
                    coresAreas.add(0x66FACC15)
                }
                while (coresLinhas.size < linhas.size) {
                    coresLinhas.add(0x66FACC15)
                }
            }
        } catch (_: Exception) {}
    }
}

class GeoPdf private constructor(
    private val zonas: List<Zona>
) {
    private class Zona(
        val bbox: DoubleArray,
        val lpts: DoubleArray,
        val gpts: DoubleArray,
        val area: Double
    ) {
        val latitudeMedia =
            (0 until 4).map { gpts[2 * it] }.average()

        val r = 6378137.0

        val mx = DoubleArray(4) {
            r * Math.toRadians(gpts[2 * it + 1]) *
                cos(Math.toRadians(latitudeMedia))
        }

        val my = DoubleArray(4) {
            r * Math.toRadians(gpts[2 * it])
        }

        val lx = DoubleArray(4) { lpts[2 * it] }
        val ly = DoubleArray(4) { lpts[2 * it + 1] }

        private fun ajuste(
            xs: DoubleArray,
            ys: DoubleArray,
            valor: DoubleArray
        ): DoubleArray? {
            val a = Array(3) { DoubleArray(4) }

            for (i in 0 until 4) {
                val v = doubleArrayOf(1.0, xs[i], ys[i])

                for (j in 0..2) {
                    for (k in 0..2) {
                        a[j][k] += v[j] * v[k]
                    }
                    a[j][3] += v[j] * valor[i]
                }
            }

            for (j in 0..2) {
                var p = j

                for (k in j + 1..2) {
                    if (abs(a[k][j]) > abs(a[p][j])) {
                        p = k
                    }
                }

                if (abs(a[p][j]) < 1e-14) return null

                val t = a[p]
                a[p] = a[j]
                a[j] = t

                val z = a[j][j]
                for (k in j..3) {
                    a[j][k] /= z
                }

                for (i in 0..2) {
                    if (i != j) {
                        val f = a[i][j]
                        for (k in j..3) {
                            a[i][k] -= f * a[j][k]
                        }
                    }
                }
            }

            return DoubleArray(3) { a[it][3] }
        }

        private val ax = ajuste(lx, ly, mx)
        private val ay = ajuste(lx, ly, my)

        fun metrosParaPdf(
            lat: Double,
            lon: Double
        ): Pair<Double, Double>? {
            val a = ax ?: return null
            val b = ay ?: return null

            val x = r * Math.toRadians(lon) *
                cos(Math.toRadians(latitudeMedia))
            val y = r * Math.toRadians(lat)

            val det = a[1] * b[2] - a[2] * b[1]
            if (abs(det) < 1e-12) return null

            val u = (
                (x - a[0]) * b[2] -
                    (y - b[0]) * a[2]
                ) / det

            val v = (
                (y - b[0]) * a[1] -
                    (x - a[0]) * b[1]
                ) / det

            if (
                u < -0.01 || u > 1.01 ||
                v < -0.01 || v > 1.01
            ) return null

            return Pair(
                bbox[0] + u * (bbox[2] - bbox[0]),
                bbox[1] + v * (bbox[3] - bbox[1])
            )
        }

        fun pdfParaMetros(
            x: Double,
            y: Double
        ): Pair<Double, Double>? {
            if (
                x < bbox[0] || x > bbox[2] ||
                y < bbox[1] || y > bbox[3]
            ) return null

            val a = ax ?: return null
            val b = ay ?: return null

            val u = (x - bbox[0]) / (bbox[2] - bbox[0])
            val v = (y - bbox[1]) / (bbox[3] - bbox[1])

            return Pair(
                a[0] + a[1] * u + a[2] * v,
                b[0] + b[1] * u + b[2] * v
            )
        }
    }

    private var zLargura = 1.0
    private var zAltura = 1.0

    fun gpsParaPixel(
        lat: Double,
        lon: Double,
        w: Int,
        h: Int
    ): PointF? {
        for (z in zonas) {
            val p = z.metrosParaPdf(lat, lon) ?: continue
            return PointF(
                (p.first * w / zLargura).toFloat(),
                ((1.0 - p.second / zAltura) * h).toFloat()
            )
        }
        return null
    }

    fun pixelParaMetros(
        x: Float,
        y: Float,
        w: Int,
        h: Int
    ): Pair<Double, Double>? {
        val px = x / w * zLargura
        val py = (1.0 - y / h) * zAltura

        for (z in zonas) {
            z.pdfParaMetros(px, py)?.let {
                return it
            }
        }
        return null
    }

    companion object {
        private val nums = Regex(
            """[-+]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][-+]?\d+)?"""
        )

        private fun array(
            s: String,
            chave: String
        ): DoubleArray? {
            val r = Regex(
                Regex.escape(chave) + "\\s*\\[([^]]+)]"
            ).find(s) ?: return null

            return nums.findAll(r.groupValues[1])
                .mapNotNull { it.value.toDoubleOrNull() }
                .toList()
                .toDoubleArray()
        }

        fun ler(f: File): GeoPdf? {
            try {
                if (f.length() > 60000000L) return null

                val pdf = f.readBytes().toString(
                    Charsets.ISO_8859_1
                )
                val zonas = mutableListOf<Zona>()

                val bboxRegex = Regex(
                    "/BBox\\s*\\[([^]]+)]"
                )

                for (m in bboxRegex.findAll(pdf)) {
                    val trecho = pdf.substring(
                        m.range.first,
                        minOf(pdf.length, m.range.first + 14000)
                    )

                    val prox = trecho.indexOf("/BBox", 6)
                    val bloco = if (prox > 0) {
                        trecho.substring(0, prox)
                    } else {
                        trecho
                    }

                    if (
                        !bloco.contains("/Measure") ||
                        !bloco.contains("/GPTS") ||
                        !bloco.contains("/LPTS")
                    ) continue

                    val bbox = array(bloco, "/BBox") ?: continue
                    val gpts = array(bloco, "/GPTS") ?: continue
                    val lpts = array(bloco, "/LPTS") ?: continue

                    if (
                        bbox.size != 4 ||
                        gpts.size != 8 ||
                        lpts.size != 8
                    ) continue

                    if (
                        bbox[2] <= bbox[0] ||
                        bbox[3] <= bbox[1]
                    ) continue

                    if (
                        (0 until 4).any {
                            abs(gpts[it * 2]) > 90 ||
                                abs(gpts[it * 2 + 1]) > 180
                        }
                    ) continue

                    val area = (
                        bbox[2] - bbox[0]
                        ) * (
                        bbox[3] - bbox[1]
                        )

                    zonas.add(
                        Zona(bbox, lpts, gpts, area)
                    )
                }

                if (zonas.isEmpty()) return null

                val tamanho = Regex(
                    "/MediaBox\\s*\\[([^]]+)]"
                ).find(pdf)?.groupValues?.get(1)

                val dimensoes = tamanho?.let { s ->
                    nums.findAll(s)
                        .mapNotNull {
                            it.value.toDoubleOrNull()
                        }
                        .toList()
                }

                val largura =
                    if (
                        dimensoes != null &&
                        dimensoes.size == 4
                    ) {
                        dimensoes[2] - dimensoes[0]
                    } else {
                        595.0
                    }

                val altura =
                    if (
                        dimensoes != null &&
                        dimensoes.size == 4
                    ) {
                        dimensoes[3] - dimensoes[1]
                    } else {
                        842.0
                    }

                return GeoPdf(
                    zonas.sortedByDescending { it.area }
                ).apply {
                    zLargura = largura
                    zAltura = altura
                }

            } catch (_: Exception) {
                return null
            }
        }
    }
}
