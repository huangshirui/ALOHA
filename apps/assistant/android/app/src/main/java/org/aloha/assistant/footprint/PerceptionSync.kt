package org.aloha.assistant.footprint

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

internal object PerceptionSync {
    private const val PERIODIC=8201
    private const val NOW=8202
    private const val ALIAS="aloha.perception.credentials.v1"
    private fun prefs(c:Context)=c.getSharedPreferences("perception_sync",Context.MODE_PRIVATE)
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return (ks.getKey(ALIAS,null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    fun enabled(c:Context)=prefs(c).getBoolean("enabled",false)
    fun endpoint(c:Context)=prefs(c).getString("endpoint","")?:""
    fun source(c:Context)=prefs(c).getString("source","")?:""
    fun load(c:Context):PerceptionDestination? {
        val p=prefs(c);val encoded=p.getString("token",null)?:return null
        val nonce=Base64.getDecoder().decode(p.getString("nonce",""))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,nonce))
        cipher.updateAAD((endpoint(c)+"\n"+source(c)).toByteArray(Charsets.UTF_8))
        val token=String(cipher.doFinal(Base64.getDecoder().decode(encoded)),Charsets.UTF_8)
        return PerceptionDestination.create(endpoint(c),source(c),token)
    }
    @Synchronized fun configure(c:Context,endpoint:String,source:String,token:String) {
        val dest=PerceptionDestination.create(endpoint,source,token)
        // Verify the credential before enabling is deferred to HTTPS job; no historical backfill.
        FootprintStore(c).use{it.activateScope(dest.scope)}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD((dest.endpoint+"\n"+dest.source).toByteArray(Charsets.UTF_8))
        val encrypted=cipher.doFinal(dest.token.toByteArray(Charsets.UTF_8))
        check(prefs(c).edit().putString("endpoint",dest.endpoint).putString("source",dest.source)
            .putString("token",Base64.getEncoder().encodeToString(encrypted))
            .putString("nonce",Base64.getEncoder().encodeToString(cipher.iv)).putBoolean("enabled",true).commit())
        schedule(c)
        now(c)
    }
    fun pause(c:Context) {
        check(prefs(c).edit().putBoolean("enabled",false).commit())
        c.getSystemService(JobScheduler::class.java).apply{cancel(PERIODIC);cancel(NOW)}
    }
    fun schedule(c:Context) {
        if(!enabled(c))return
        val scheduler=c.getSystemService(JobScheduler::class.java)
        if(scheduler.getPendingJob(PERIODIC)==null)check(scheduler.schedule(JobInfo.Builder(PERIODIC,ComponentName(c,PerceptionSyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60*1000L).setPersisted(true).build())==JobScheduler.RESULT_SUCCESS)
    }
    fun now(c:Context) {
        if(!enabled(c))return
        val scheduler=c.getSystemService(JobScheduler::class.java)
        if(scheduler.getPendingJob(NOW)==null)check(scheduler.schedule(JobInfo.Builder(NOW,ComponentName(c,PerceptionSyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())==JobScheduler.RESULT_SUCCESS)
    }
    fun status(c:Context):String {
        val dest=load(c)?:return "云同步未配置 / Not configured"
        val count=FootprintStore(c).use{it.syncPendingCount(dest.scope)}
        val p=prefs(c);val last=p.getLong("last_"+dest.scope,0)
        val accepted=if(last==0L)"尚未确认" else java.time.Instant.ofEpochMilli(last).toString()
        return "云同步：${if(enabled(c))"已开启" else "已暂停"} · 待上传 $count\n最近 Accepted: $accepted\n最近归档：${p.getString("archive_"+dest.scope,"未知")} · ${p.getString("result_"+dest.scope,"等待网络")}"
    }
    private fun record(c:Context,d:PerceptionDestination,code:String) {prefs(c).edit().putString("result_"+d.scope,code).apply()}
    fun run(c:Context,stopped:AtomicBoolean,diagnostics:SyncDiagnostics.Attempt):Boolean {
        diagnostics.event("job_start")
        val d=try{load(c)}catch(e:Exception){diagnostics.event("credential_error",error=e);return false}?:return false
        if(!enabled(c))return false
        val transport=PerceptionTransport(d) { stage,bytes,http -> diagnostics.event(stage,bytes=bytes,http=http) }
        try {
            FootprintStore(c).use {store ->
                // Bound work per invocation; persistent batch IDs survive network loss and process death.
                var sent=0
                while(sent<8&&!stopped.get()&&enabled(c)&&load(c)?.scope==d.scope) {
                    diagnostics.event("db_batch_start")
                    val batch=store.syncBatch(d.scope)
                    if(batch==null){diagnostics.event("db_batch_empty");break}
                    diagnostics.event("db_batch_ready",records=batch.ids.size,bytes=batch.bytes.size)
                    val ack=transport.send(batch)
                    diagnostics.event("ack_commit_start",records=ack.size)
                    store.finishBatch(d.scope,batch,ack)
                    diagnostics.event("ack_commit_done",records=ack.size)
                    check(prefs(c).edit().putLong("last_"+d.scope,System.currentTimeMillis())
                        .putString("capture_"+d.scope,batch.captureId).putString("archive_"+d.scope,"accepted").commit())
                    sent++
                }
                val p=prefs(c);val id=p.getString("capture_"+d.scope,null)
                if(id!=null&&!stopped.get()&&enabled(c)&&load(c)?.scope==d.scope) {
                    diagnostics.event("archive_status_start")
                    val archive=transport.status(id)
                    diagnostics.event("archive_status_done")
                    p.edit().putString("archive_"+d.scope,archive).apply()
                }
                record(c,d,"连接正常")
                diagnostics.event("pending_count_start")
                val pending=store.syncPendingCount(d.scope)>0
                diagnostics.event("pending_count_done")
                return pending
            }
        }catch(e:SyncFailure){diagnostics.event("sync_protocol_error",error=e);record(c,d,e.code);return e.retry}
        catch(e:Exception){diagnostics.event("sync_exception",error=e);record(c,d,"network_or_local_error");return true}
    }
}
class PerceptionSyncJob:JobService() {
    private val tasks=mutableMapOf<Int,AtomicBoolean>()
    override fun onStartJob(params:JobParameters):Boolean {
        val stopped=AtomicBoolean(false)
        tasks[params.jobId]=stopped
        Thread {
            val diagnostic=SyncDiagnostics.Attempt(applicationContext,params.jobId)
            val retry=if(running.compareAndSet(false,true)) {
                try{PerceptionSync.run(applicationContext,stopped,diagnostic)}
                catch(e:Exception){diagnostic.event("job_exception",error=e);true}
                catch(e:Error){runCatching{diagnostic.event("fatal_error",error=e)};throw e}
                finally{running.set(false);runCatching{diagnostic.event(if(stopped.get())"job_stopped" else "job_end")}}
            } else {diagnostic.event("job_overlap_skipped");true}
            android.os.Handler(mainLooper).post {
                if(tasks[params.jobId]===stopped&&!stopped.get()){
                    tasks.remove(params.jobId)
                    jobFinished(params,retry&&PerceptionSync.enabled(this))
                }
            }
        }.start()
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        tasks.remove(params.jobId)?.set(true)
        return PerceptionSync.enabled(this)
    }
    companion object {private val running=AtomicBoolean(false)}
}
