package org.aloha.assistant.footprint

import org.json.JSONObject
import java.net.URI
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.UUID

internal data class TraceBatch(val captureId:String,val ids:List<String>,val bytes:ByteArray,val from:Long,val until:Long) {
    fun envelope(source:String):ByteArray=JSONObject().apply {
        put("version",1);put("capture_id",captureId);put("source_id",source)
        put("captured_at",Instant.ofEpochMilli(from).toString());put("captured_until",Instant.ofEpochMilli(until).toString())
        put("metadata",JSONObject().put("kind","trace"))
        put("payloads",org.json.JSONArray().put(JSONObject().apply {
            put("media_type","application/json");put("data",Base64.getEncoder().encodeToString(bytes))
            put("size",bytes.size);put("sha256",digest(bytes))
        }))
    }.toString().toByteArray(Charsets.UTF_8)
    companion object {
        const val MAX_BATCH_BYTES=2*1024*1024
        fun timestamp(row:FootprintStore.Pending):Long {
            val json=JSONObject(row.payload)
            require(json.getString("id")==row.id && row.id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
            require(json.getString("kind") in setOf("fix","event","confirmation"))
            return listOf("observedAtEpochMs","epochMs","timestamp").firstNotNullOfOrNull { key ->
                (json.opt(key) as? Number)?.toLong()
            } ?: error("Missing observation time")
        }
        fun select(rows:List<FootprintStore.Pending>):TraceBatch? {
            if(rows.isEmpty())return null
            val sorted=rows.sortedWith(compareBy({timestamp(it)},{it.id}))
            val day=Math.floorDiv(timestamp(sorted.first()),86400000L)
            var size=2
            val selected=mutableListOf<FootprintStore.Pending>()
            for(row in sorted) {
                if(selected.size==100||Math.floorDiv(timestamp(row),86400000L)!=day)break
                val n=row.payload.toByteArray(Charsets.UTF_8).size+1
                if(size+n>MAX_BATCH_BYTES)break
                selected.add(row);size+=n
            }
            check(selected.isNotEmpty())
            return build(UUID.randomUUID().toString(),selected)
        }
        fun build(id:String,rows:List<FootprintStore.Pending>):TraceBatch {
            require(rows.isNotEmpty()&&rows.size<=100&&rows.map{it.id}.distinct().size==rows.size)
            val times=rows.map(::timestamp)
            val bytes=rows.joinToString(",",prefix="[",postfix="]"){it.payload}.toByteArray(Charsets.UTF_8)
            require(bytes.size<=MAX_BATCH_BYTES)
            return TraceBatch(id,rows.map{it.id},bytes,times.min(),times.max())
        }
    }
}
internal fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
internal class PerceptionDestination(val endpoint:String,val source:String,val token:String) {
    val scope get()=digest("$endpoint\n$source".toByteArray(Charsets.UTF_8))
    companion object {
        fun create(endpoint:String,source:String,token:String):PerceptionDestination {
            val uri=URI(endpoint.trim().trimEnd('/'))
            require(uri.scheme=="https" && uri.host!=null && uri.userInfo==null && uri.rawQuery==null && uri.rawFragment==null &&
                (uri.port==-1||uri.port==443) && uri.rawPath==uri.path && uri.path.matches(Regex("(/[A-Za-z0-9_-]+)*")))
            require(source.matches(Regex("[A-Za-z0-9_-]{1,128}")) && token.matches(Regex("[!-~]{32,256}")))
            return PerceptionDestination(uri.toASCIIString(),source,token)
        }
    }
}
internal class SyncFailure(val code:String,val retry:Boolean=true):Exception(code)
internal class PerceptionTransport(private val destination:PerceptionDestination,
    private val observe:(String,Int?,Int?)->Unit={_,_,_->}) {
    fun send(batch:TraceBatch):Set<String> {
        observe("envelope_start",batch.bytes.size,null)
        val body=batch.envelope(destination.source)
        observe("envelope_ready",body.size,null)
        val (status,reply)=request("POST","/v1/capture",body)
        if(status !in listOf(200,202))throw failure(status)
        return validateAck(batch,reply)
    }
    fun status(id:String):String {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        val (status,reply)=request("GET","/v1/capture/$id",null)
        if(status!=200)throw failure(status)
        if(reply.optString("capture_id")!=id)throw SyncFailure("invalid_receipt")
        return reply.optString("status").takeIf{it in setOf("accepted","saving","retry_wait","reconciling","blocked","stored")}?:throw SyncFailure("invalid_receipt")
    }
    private fun failure(status:Int)=SyncFailure("http_$status",status==429||status>=500||status==408)
    private fun request(method:String,path:String,body:ByteArray?):Pair<Int,JSONObject> {
        observe("http_start",body?.size,null)
        val c=URI(destination.endpoint+path).toURL().openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=10000;c.readTimeout=20000;c.requestMethod=method
            c.setRequestProperty("Authorization","Bearer "+destination.token)
            c.setRequestProperty("Accept","application/json")
            if(body!=null){c.doOutput=true;c.setRequestProperty("Content-Type","application/vnd.aloha.capture+json");c.setFixedLengthStreamingMode(body.size);c.outputStream.use{it.write(body)};observe("http_body_written",body.size,null)}
            val status=c.responseCode
            observe("http_status",null,status)
            if(status !in 200..299)return status to JSONObject()
            val bytes=c.inputStream.use{ stream ->
                val result=java.io.ByteArrayOutputStream();val buffer=ByteArray(4096)
                while(true){val n=stream.read(buffer);if(n<0)break;if(result.size()+n>128*1024)throw SyncFailure("receipt_too_large");result.write(buffer,0,n)}
                result.toByteArray()
            }
            observe("http_receipt_read",bytes.size,status)
            return status to JSONObject(String(bytes,Charsets.UTF_8))
        } finally {c.disconnect()}
    }
    companion object {
        fun validateAck(batch:TraceBatch,reply:JSONObject):Set<String> {
            if(reply.optString("capture_id")!=batch.captureId || reply.opt("accepted")!=true ||
                reply.optString("status") !in setOf("accepted","saving","retry_wait","reconciling","blocked","stored"))throw SyncFailure("invalid_receipt")
            val a=reply.optJSONArray("ack")?:throw SyncFailure("invalid_receipt")
            val ids=(0 until a.length()).map { a.opt(it) as? String ?: throw SyncFailure("invalid_receipt") }
            if(ids.size!=batch.ids.size||ids.toSet()!=batch.ids.toSet())throw SyncFailure("invalid_receipt")
            return ids.toSet()
        }
    }
}
