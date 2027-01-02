package org.aloha.assistant.footprint

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.util.concurrent.atomic.AtomicLong

/** Local-only, bounded diagnostic journal. No endpoints, identifiers, credentials,
 * observation payloads, exception messages or OS network identifiers are recorded.
 * Checkpoints are durable before starting the next potentially blocking stage. */
internal object SyncDiagnostics {
    private const val MAX_BYTES=256L*1024
    private val sequence=AtomicLong()
    private fun current(c:Context)=File(c.filesDir,"perception-sync-diagnostics.jsonl")
    private fun previous(c:Context)=File(c.filesDir,"perception-sync-diagnostics.previous.jsonl")

    class Attempt(private val context:Context, private val jobId:Int) {
        private val attempt=sequence.incrementAndGet()
        private val start=SystemClock.elapsedRealtime()
        fun event(stage:String, records:Int?=null, bytes:Int?=null, http:Int?=null, error:Throwable?=null) {
            try {
                val row=JSONObject().apply {
                    put("kind","sync_diagnostic");put("schemaVersion",1)
                    put("epochMs",System.currentTimeMillis());put("elapsedMs",SystemClock.elapsedRealtime())
                    put("attemptElapsedMs",SystemClock.elapsedRealtime()-start)
                    put("pid",Process.myPid());put("jobId",jobId);put("attempt",attempt);put("stage",stage)
                    records?.let{put("records",it)};bytes?.let{put("bytes",it)};http?.let{put("httpStatus",it)}
                    val rt=Runtime.getRuntime()
                    put("heapUsedBytes",rt.totalMemory()-rt.freeMemory());put("heapCommittedBytes",rt.totalMemory())
                    put("heapMaxBytes",rt.maxMemory());put("nativeHeapAllocatedBytes",Debug.getNativeHeapAllocatedSize())
                    runCatching {
                        val m=Debug.MemoryInfo();Debug.getMemoryInfo(m);put("pssKiB",m.totalPss)
                        val sys=ActivityManager.MemoryInfo()
                        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(sys)
                        put("systemAvailableBytes",sys.availMem);put("systemThresholdBytes",sys.threshold);put("systemLowMemory",sys.lowMemory)
                    }
                    runCatching {
                        val cm=context.getSystemService(ConnectivityManager::class.java)
                        val caps=cm?.getNetworkCapabilities(cm.activeNetwork)
                        put("networkAvailable",caps!=null)
                        if(caps!=null) {
                            put("vpn",caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                            put("validated",caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                        }
                    }
                    error?.let{put("error",errorFields(it))}
                }
                append(context,row.toString())
            } catch (_:Exception) { /* Diagnostics must never interrupt acquisition or sync. */ }
        }
    }

    internal fun errorFields(error:Throwable)=JSONObject().apply {
        put("type",error.javaClass.name)
        put("frames",JSONArray(error.stackTrace.take(12).map { frame ->
            // No Throwable.message, cause messages, URL, file path or response body.
            "${frame.className}.${frame.methodName}:${frame.lineNumber}"
        }))
        error.cause?.let { put("causeType",it.javaClass.name) }
    }

    @Synchronized private fun append(c:Context,line:String) {
        val file=current(c);val old=previous(c)
        val data=(line+"\n").toByteArray(Charsets.UTF_8)
        if(data.size>MAX_BYTES)return
        if(file.length()+data.size>MAX_BYTES) {
            if(old.exists()&&!old.delete())return
            if(!file.renameTo(old))return
        }
        FileOutputStream(file,true).use{out->out.write(data);out.fd.sync()}
    }

    @Synchronized fun export(c:Context,writer:Writer) {
        for(file in listOf(previous(c),current(c))) {
            if(!file.isFile)continue
            file.bufferedReader(Charsets.UTF_8).useLines{lines->
                lines.forEach{line->
                    // A killed process may leave a partial last line.
                    if(runCatching{JSONObject(line)}.isSuccess)writer.append(line).append('\n')
                }
            }
        }
    }
}
