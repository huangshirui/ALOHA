package org.aloha.assistant.footprint

import org.junit.Test
import org.junit.Assert.*
import org.aloha.assistant.footprint.SamplingPolicy.Request
import org.aloha.assistant.footprint.SamplingPolicy.Motion

class V7L1Test {
    private val c=ExperimentConfig()
    private fun p(t:Long,x:Double=0.0,y:Double=0.0,accuracy:Float=8f,speed:Double?=null,independent:Boolean=true):TraceCandidate {
        val o=Observation("synthetic","gps","WGS84",y/111195,x/111195,accuracy,
            1_700_000_000_000L+t,t*1_000_000,false,null,speed,null,1.0)
        return TraceCandidate("synthetic-$t",o,t,0,independent,null)
    }
    @Test fun passiveEvidenceSatisfiesMovingDemand() {
        val policy=V7Policy(0,c)
        val sources=setOf(Request.GPS,Request.NETWORK,Request.FUSED)
        policy.observe(p(1_000,0.0,speed=10.0))
        policy.observe(p(5_000,40.0,speed=10.0))
        assertEquals(Request.PASSIVE,policy.tick(5_000,false,false,sources))
        assertTrue(policy.evidence.motion(5_000) in setOf(Motion.MOVING,Motion.FAST))
        policy.observe(p(10_000,90.0,speed=10.0))
        assertEquals(Request.PASSIVE,policy.tick(10_000,false,false,sources))
        assertTrue(policy.tick(60_000,false,false,sources)!=Request.PASSIVE)
    }
    @Test fun globalBackoffAfterAllFail() {
        val policy=V7Policy(0,c);val choices=setOf(Request.GPS,Request.NETWORK,Request.FUSED)
        var t=0L
        repeat(3) {
            assertTrue(policy.tick(t,false,false,choices)!=Request.PASSIVE)
            t+=policy.limitMs
            assertEquals(Request.PASSIVE,policy.tick(t,false,false,choices))
            t+=3_000
        }
        assertTrue(policy.globalUntil>t)
        assertEquals(Request.PASSIVE,policy.tick(t,false,false,choices))
    }
    @Test fun admissionKeepsDistanceAndSuppressesRedundancy() {
        val gate=V7Admission(c)
        assertTrue(gate.allow(p(1_000),Motion.MOVING))
        assertFalse(gate.allow(p(2_000,1.0),Motion.MOVING))
        assertTrue(gate.allow(p(10_000,60.0),Motion.MOVING))
    }
    private fun lp(t:Long,x:Double=0.0,y:Double=0.0,speed:Double?=null):L1Trace.Point {
        val c=p(t,x,y,speed=speed);return L1Trace.Point(c.id,t,c.point.epochMs,c.point)
    }
    @Test fun stationaryAndGapAndMovement() {
        val input=listOf(lp(1_000),lp(121_000,3.0),lp(241_000,1.0),lp(321_000,4.0),
            lp(340_000,80.0,speed=8.0),lp(350_000,160.0,speed=8.0),lp(360_000,160.0,80.0,speed=8.0),
            lp(900_000,1000.0,speed=8.0),lp(910_000,1080.0,speed=8.0))
        val result=L1Trace.build(input,c)
        assertEquals(1,result.stops.size)
        assertEquals(1,result.gaps.size)
        assertEquals("location_gap",result.gaps.single().reason)
        assertEquals(2,result.moves.size)
        assertTrue(result.moves.first().samples.any { !it.interpolated && it.refs.contains("synthetic-350000") })
        assertTrue(result.moves.first().samples.any { it.interpolated })
    }
    @Test fun runtimeGapOverridesLocationInterval() {
        val result=L1Trace.build(listOf(lp(1_000),lp(10_000,100.0)),c,listOf(2_000L..9_000L))
        assertEquals("runtime_gap",result.gaps.single().reason)
        assertTrue(result.moves.isEmpty())
    }
}
