package org.aloha.assistant.footprint

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.Writer

/** Optional OS evidence captured on the next user launch/export; never starts tracking. */
internal object ProcessExitReports {
    private fun directory(context:Context)=File(context.filesDir,"footprint-process-exits")
    private fun reasonName(reason:Int)=when(reason) {
        0 -> "unknown"
        1 -> "exit_self"
        2 -> "signaled"
        3 -> "low_memory"
        4 -> "crash"
        5 -> "crash_native"
        6 -> "anr"
        7 -> "initialization_failure"
        8 -> "permission_change"
        9 -> "excessive_resource_usage"
        10 -> "user_requested"
        11 -> "user_stopped"
        12 -> "dependency_died"
        13 -> "other"
        else -> "os_reason_$reason"
    }

    @Synchronized fun collect(context:Context) {
        if(Build.VERSION.SDK_INT<30) return
        val manager=context.getSystemService(ActivityManager::class.java) ?: return
        val exits=manager.getHistoricalProcessExitReasons(context.packageName,0,32)
        val dir=directory(context)
        if(!dir.isDirectory && !dir.mkdirs()) return
        val sessions=SessionReports.readAll(context).mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
        exits.forEach { exit ->
            runCatching {
                val file=File(dir,"${exit.timestamp}-${exit.pid}-${exit.processName.hashCode()}.json")
                if(file.exists()) return@runCatching
                val candidate=sessions.filter {
                    it.optInt("processPid",-1)==exit.pid &&
                        it.has("startEpochMs") && it.has("checkpointEpochMs") &&
                        it.optLong("startEpochMs")<=exit.timestamp &&
                        it.optLong("checkpointEpochMs")<=exit.timestamp
                }.maxByOrNull { it.optLong("startEpochMs") }?.takeUnless { it.optBoolean("completed",true) }
                val row=JSONObject().apply {
                    put("kind","process_exit");put("schemaVersion",1)
                    put("recordedAtEpochMs",System.currentTimeMillis());put("exitEpochMs",exit.timestamp)
                    put("pid",exit.pid);put("processName",exit.processName)
                    put("reason",exit.reason);put("reasonName",reasonName(exit.reason));put("status",exit.status)
                    put("importance",exit.importance);put("pssKiB",exit.pss);put("rssKiB",exit.rss);put("description",exit.description?.take(512) ?: JSONObject.NULL)
                    candidate?.let {
                        put("candidateSessionId",it.getString("sessionId"));put("association","pid_and_time_candidate")
                    }
                }
                val atomic=AtomicFile(file);val output=atomic.startWrite()
                try {
                    output.write(row.toString().toByteArray(Charsets.UTF_8))
                    atomic.finishWrite(output)
                } catch(e:Exception) { atomic.failWrite(output);throw e }
            }
        }
    }

    @Synchronized fun export(context:Context,writer:Writer) {
        val supported=Build.VERSION.SDK_INT>=30
        val collected=if(supported) runCatching { collect(context) }.isSuccess else false
        writer.append(JSONObject().apply {
            put("kind","process_exit_query");put("schemaVersion",1)
            put("epochMs",System.currentTimeMillis());put("supported",supported);put("querySucceeded",collected)
        }.toString()).append('\n')
        directory(context).listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedBy { it.name }?.forEach { file ->
                runCatching { AtomicFile(file).readFully().toString(Charsets.UTF_8) }.getOrNull()
                    ?.let { writer.append(it).append('\n') }
            }
    }
}
