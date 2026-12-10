package com.colheitagps.app

import android.app.Activity
import android.content.Intent
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object AccessRepository {
    private val offline by lazy { OfflineEntryStore(FirebaseApp.getInstance().applicationContext) }
    @Volatile private var offlineUid: String? = null
    private val entry by lazy {
        val auth = FirebaseAuth.getInstance()
        EntrySession({ auth.currentUser?.uid }).also { session ->
            auth.addAuthStateListener { session.authChanged(it.currentUser?.uid) }
        }
    }
    fun forgetEntry() { entry.clear(); offlineUid=null; offline.clear() }
    fun observeProfile(uid: String, data: Map<String, Any>?) {
        entry.observe(uid,data);offline.observe(uid,data)
        if(offlineUid==uid&&offline.read(uid)==null) {offlineUid=null;entry.reject(uid)}
    }
    fun offlineEntry() = offlineUid?.let {it==FirebaseAuth.getInstance().currentUser?.uid}==true
    fun offlineEntryExpired():Boolean = offlineEntry() && recentEntry()==null
    private fun hasValidatedInternet(context: Context): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = network.activeNetwork ?: return false
        return network.getNetworkCapabilities(active)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }
    fun recentEntry(): TeamAccess? = FirebaseAuth.getInstance().currentUser?.uid?.let { uid ->
        if (PersonalOfflineAccess.eligible(uid, BetaWorkspace.personalUse) &&
            !hasValidatedInternet(FirebaseApp.getInstance().applicationContext)) {
            return PersonalOfflineAccess.forOwner(uid, BetaWorkspace.personalUse)
        }
        if (offlineUid == uid) offline.read(uid).also {
            if (it == null) { offlineUid = null; entry.reject(uid) }
        } else entry.recent(uid)
    }
    private fun rejected(uid: String, error: Exception) {
        if (AccessFailures.code(error) in setOf("PERMISSION_DENIED", "UNAUTHENTICATED", "SESSION_CHANGED", "PROFILE_INVALID")) {
            entry.reject(uid);offline.remove(uid);if(offlineUid==uid) offlineUid=null
        }
    }
    private val reads=Executors.newCachedThreadPool {work->Thread(work,"dm-agro-access").apply {isDaemon=true}}
    private fun document(user:FirebaseUser,readiness:Boolean=false):Task<Map<String,Any>?> {
        val request=Tasks.call(reads,java.util.concurrent.Callable<Map<String,Any>?> {
            val project=FirebaseApp.getInstance().options.projectId?:throw AccessFailure("INVALID_RESPONSE")
            fun read(forceRefresh:Boolean):Map<String,Any>? {
                if(FirebaseAuth.getInstance().currentUser?.uid!=user.uid) throw AccessFailure("SESSION_CHANGED")
                val token=Tasks.await(user.getIdToken(forceRefresh),6,TimeUnit.SECONDS).token?:throw AccessFailure("UNAUTHENTICATED")
                if(FirebaseAuth.getInstance().currentUser?.uid!=user.uid) throw AccessFailure("SESSION_CHANGED")
                val data=FirestoreAccessHttp.get(project,user.uid,token,readiness)
                return data
            }
            try {read(false)} catch(error:AccessFailure) {if(error.code=="UNAUTHENTICATED") read(true) else throw error}
        })
        // This deadline also bounds DNS, which can outlast a socket connect timeout.
        return Tasks.withTimeout(request,20,TimeUnit.SECONDS)
    }
    fun load(activity: Activity, success: (Map<String, Any>?) -> Unit, failure: (Exception) -> Unit) {
        val user=FirebaseAuth.getInstance().currentUser?:return failure(AccessFailure("UNAUTHENTICATED"))
        document(user).onSuccessTask {data->resolveFront(activity,data)}.addOnSuccessListener {data->
            observeProfile(user.uid, data)
            if(!activity.isDestroyed&&!activity.isFinishing&&FirebaseAuth.getInstance().currentUser?.uid==user.uid) success(data)
        }.addOnFailureListener {error->
            rejected(user.uid, error)
            if(!activity.isDestroyed&&!activity.isFinishing&&FirebaseAuth.getInstance().currentUser?.uid==user.uid) failure(error)
        }
    }
    private fun resolveFront(context:Context,data:Map<String,Any>?):Task<Map<String,Any>?> {
        FrontCatalog.load(context)
        val front=data?.get("frenteId") as? String
        if(front==null||front in TeamPolicy.fronts) return Tasks.forResult(data)
        val result=com.google.android.gms.tasks.TaskCompletionSource<Map<String,Any>?>()
        FrontCatalog.refresh(context) {
            if(front in TeamPolicy.fronts) result.setResult(data)
            else result.setException(AccessFailure("UNAVAILABLE"))
        }
        return result.task
    }
    fun loadEntry(activity: Activity, success: (Map<String, Any>?) -> Unit, failure: (Exception) -> Unit) {
        FrontCatalog.load(activity)
        val user = FirebaseAuth.getInstance().currentUser ?: return failure(AccessFailure("UNAUTHENTICATED"))
        val personal = PersonalOfflineAccess.forOwner(user.uid, BetaWorkspace.personalUse)
        if (personal != null && !hasValidatedInternet(activity.applicationContext)) {
            offlineUid = null
            return success(personal.profile)
        }
        entry.request(user.uid) {
            val network=activity.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cached=if(network.activeNetwork==null) offline.read(user.uid) else null
            val request:Task<Map<String,Any>?> = if(cached!=null) {
                offlineUid=user.uid
                Tasks.forResult<Map<String,Any>?>(cached.profile)
            } else {
              val server=document(user).onSuccessTask {data->resolveFront(activity,data)}.continueWithTask { read ->
                  val data = read.result
                  if (!TeamPolicy.allowed(user.uid, data)) Tasks.forResult(data)
                  else document(user, true).continueWith { ready -> ready.result; data }
              }
              // Bound both server reads before fallback: an outer deadline must not
              // race the fallback and discard an otherwise valid offline lease.
              Tasks.withTimeout(server,20,TimeUnit.SECONDS).continueWithTask { checked ->
                if(FirebaseAuth.getInstance().currentUser?.uid!=user.uid) Tasks.forException(AccessFailure("SESSION_CHANGED"))
                else if(checked.isSuccessful) {
                    offlineUid=null
                    // A device key/storage failure must not prevent a valid online login.
                    try {offline.remember(user.uid,checked.result)} catch(_:Exception) {offline.remove(user.uid)}
                    Tasks.forResult(checked.result)
                } else {
                    val error=checked.exception?:AccessFailure("CONNECTION_FAILED")
                    rejected(user.uid,error)
                    val saved = if (OfflineEntryPolicy.networkFailure(error)) {
                        personal ?: offline.read(user.uid)
                    } else null
                    if (saved != null) {
                        offlineUid = if (personal == null) user.uid else null
                        Tasks.forResult(saved.profile)
                    } else Tasks.forException(error)
                }
              }
            }
            request
        }.addOnSuccessListener { data ->
            if (!activity.isDestroyed && !activity.isFinishing && FirebaseAuth.getInstance().currentUser?.uid == user.uid) success(data)
        }.addOnFailureListener { error ->
            if (!activity.isDestroyed && !activity.isFinishing && FirebaseAuth.getInstance().currentUser?.uid == user.uid) failure(error)
        }
    }
    fun loadEntryTeamAccess(activity: Activity, success: (TeamAccess) -> Unit, failure: (Exception) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser ?: return failure(AccessFailure("UNAUTHENTICATED"))
        loadEntry(activity, { data ->
            if (TeamPolicy.allowed(user.uid, data)) success(TeamAccess(user.uid, data.orEmpty()))
            else failure(AccessFailure("PROFILE_INVALID"))
        }, failure)
    }
    fun loadTeamAccess(activity: Activity, success: (TeamAccess) -> Unit, failure: (Exception) -> Unit) {
        val user=FirebaseAuth.getInstance().currentUser?:return failure(AccessFailure("UNAUTHENTICATED"))
        load(activity,{data->
            if(!TeamPolicy.allowed(user.uid,data)) failure(AccessFailure("PROFILE_INVALID"))
            else document(user,true).addOnSuccessListener {
                if(!activity.isDestroyed&&!activity.isFinishing&&FirebaseAuth.getInstance().currentUser?.uid==user.uid) success(TeamAccess(user.uid,data.orEmpty()))
            }.addOnFailureListener {error->
                rejected(user.uid, error)
                if(!activity.isDestroyed&&!activity.isFinishing&&FirebaseAuth.getInstance().currentUser?.uid==user.uid) failure(error)
            }
        },failure)
    }
    fun logout(activity: Activity) {
        forgetEntry()
        AgroNotifications.logout(activity)
        FirebaseAuth.getInstance().signOut()
        activity.startActivity(Intent(activity, LoginActivity::class.java).apply {flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK})
        activity.finish()
    }
}
