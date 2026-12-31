package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray

class PerceptionTransportTest {
    private fun row(id:String,t:Long)=FootprintStore.Pending(id,"""{"id":"$id","kind":"fix","observedAtEpochMs":$t,"latitude":0,"longitude":0}""")
    @Test fun sameDayBoundariesAndStableBytes(){
        val day=86400000L
        val first=TraceBatch.select(listOf(row("b",day+1),row("a",day-1),row("c",day-2)))!!
        assertEquals(listOf("c","a"),first.ids)
        val retry=TraceBatch.build(first.captureId,listOf(row("c",day-2),row("a",day-1)))
        assertArrayEquals(first.envelope("example"),retry.envelope("example"))
    }
    @Test fun onlyFullExplicitAcceptedAcknowledges(){
        val batch=TraceBatch.build("synthetic-batch",listOf(row("a",0),row("b",1)))
        val reply=JSONObject().put("capture_id",batch.captureId).put("accepted",true).put("status","accepted").put("ack",JSONArray(listOf("a","b")))
        assertEquals(setOf("a","b"),PerceptionTransport.validateAck(batch,reply))
        for(ids in listOf(listOf("a"),listOf("a","c"),listOf("a","a"))){
            reply.put("ack",JSONArray(ids));assertThrows(SyncFailure::class.java){PerceptionTransport.validateAck(batch,reply)}
        }
        reply.put("ack",JSONArray(listOf("a","b"))).put("accepted",false)
        assertThrows(SyncFailure::class.java){PerceptionTransport.validateAck(batch,reply)}
    }
    @Test fun secureDestinationAndScope(){
        val token="x".repeat(32)
        val d=PerceptionDestination.create("https://example.com","example",token)
        assertEquals(d.scope,PerceptionDestination.create("https://example.com/","example","y".repeat(32)).scope)
        assertNotEquals(d.scope,PerceptionDestination.create("https://example.com","other",token).scope)
        for(url in listOf("http://example.com","https://user@example.com","https://example.com?q=x"))
            assertThrows(IllegalArgumentException::class.java){PerceptionDestination.create(url,"example",token)}
    }
}
