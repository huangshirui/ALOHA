package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test
import org.aloha.assistant.footprint.TraceAnalysis.Quality
import org.aloha.assistant.footprint.SamplingPolicy.Motion
import org.aloha.assistant.footprint.SamplingPolicy.Request

class TraceAnalysisTest {
    // Entirely synthetic equatorial route; no real test data.
    private fun candidate(id:String, t:Long, meters:Double, accuracy:Float=10f,
                          provider:String="gps", speed:Double?=null, age:Long=0L,
                          mock:Boolean=false):TraceCandidate =
        TraceCandidate(id,Observation("synthetic",provider,"WGS84",0.0,meters/111195.0,
            accuracy,t,t*1_000_000,mock,null,speed,null),t+age,age,true,null)
    private fun decision(p:TraceCandidate,quality:Quality=Quality.HIGH,segment:Boolean=false)=
        TraceAnalysis.Decision(p,quality,segment,true,"test")

    @Test fun delayedWindowPrefersConsistentClusterToInstantaneousNetworkJump() {
        val a=TraceAnalysis(ExperimentConfig.v2())
        val points=listOf(candidate("a",0,0.0),candidate("b",1_000,10.0),
            candidate("wrong",1_100,1600.0,30f,"network"),candidate("c",2_000,20.0),
            candidate("d",3_000,30.0))
        assertTrue(points.flatMap(a::offer).isEmpty())
        assertTrue(a.evaluate(10_000).isEmpty())
        val decisions=a.evaluate(34_000)
        assertEquals(5,decisions.size)
        assertEquals(Quality.CONFLICT,decisions.single { it.candidate.id=="wrong" }.quality)
        assertTrue(decisions.filter { it.candidate.id!="wrong" }.all { it.precise })
    }

    @Test fun coarseContextRejectsPreciseButImpossibleFix() {
        val a=TraceAnalysis(ExperimentConfig.v2())
        listOf(candidate("a",0,0.0,550f,"network"),
            candidate("b",10_000,200.0,550f,"network"),
            candidate("wrong",11_000,850_000.0,30f,"network"),
            candidate("c",20_000,400.0,550f,"network"),
            candidate("d",30_000,600.0,550f,"network")).forEach { a.offer(it) }
        val result=a.evaluate(65_000)
        assertEquals(Quality.CONFLICT,result.single { it.candidate.id=="wrong" }.quality)
        assertEquals(4,result.count { it.quality==Quality.COARSE })
    }

    @Test fun discontinuityAfterLongGapStartsNewSegmentWithoutInventingPath() {
        val a=TraceAnalysis(ExperimentConfig.v2())
        a.offer(candidate("old",0,0.0))
        assertTrue(a.evaluate(30_000).single().segmentStart)
        a.offer(candidate("new",300_000,100_000.0))
        assertTrue(a.evaluate(330_000).single().segmentStart)
    }

    @Test fun invalidAndStopFlushAreExplicit() {
        val a=TraceAnalysis(ExperimentConfig.v2())
        assertEquals(Quality.INELIGIBLE,a.offer(candidate("mock",0,0.0,mock=true)).single().quality)
        assertEquals(Quality.INELIGIBLE,a.offer(candidate("stale",0,0.0,age=20_000)).single().quality)
        a.offer(candidate("end",30_000,0.0))
        assertFalse(a.evaluate(31_000,force=true).single().fullWindow)
    }

    @Test fun provisionalRequiresTwoFreshConsistentObservations() {
        val a=TraceAnalysis(ExperimentConfig.v2())
        assertFalse(a.provisionalSupport(candidate("a",0,0.0)))
        assertFalse(a.provisionalSupport(candidate("wrong",1_000,1600.0)))
        assertFalse(a.provisionalSupport(candidate("b",2_000,10.0)))
        assertTrue(a.provisionalSupport(candidate("c",3_000,15.0)))
    }

    @Test fun stationaryRequiresMultipleSpatialObservationsAndDoesNotTrustSingleSpeed() {
        val m=TraceMotion(ExperimentConfig.v2())
        m.accept(decision(candidate("a",0,0.0),segment=true))
        m.accept(decision(candidate("b",60_000,10.0,speed=30.0)))
        assertEquals(Motion.STATIONARY,m.accept(decision(candidate("c",120_000,5.0))))
        assertEquals(Motion.STATIONARY,m.accept(decision(candidate("jump",125_000,90.0,speed=30.0))))
        assertEquals(Motion.MOVING,m.accept(decision(candidate("move",130_000,100.0))))
    }

    @Test fun coarseAloneCannotProveStationary() {
        val m=TraceMotion(ExperimentConfig.v2())
        for(t in 0L..180_000L step 60_000L) {
            assertEquals(Motion.UNKNOWN,m.accept(decision(candidate("p$t",t,0.0,550f,"network"),Quality.COARSE,t==0L)))
        }
    }

    @Test fun samplerRetainsSegmentEndpointsButNotEveryPassivePoint() {
        val s=TraceSampler(ExperimentConfig.v2())
        val selected=(0L..60_000L step 1_000L).flatMap { t ->
            s.accept(decision(candidate("p$t",t,t/1000.0),segment=t==0L),Motion.MOVING)
        }
        assertTrue(selected.size in 2..10)
        assertEquals("p0",selected.first().candidate.id)
        assertTrue(selected.zipWithNext().all { (a,b)->b.candidate.observedMs-a.candidate.observedMs>=5000 })
    }

    @Test fun v2FailureBackoffDoesNotResetOnRepeatedMotionHints() {
        val p=SamplingPolicy(0,ExperimentConfig.v2())
        assertEquals(Request.GPS,p.tick(0,false,false,true,true))
        assertEquals(Request.PASSIVE,p.tick(30_000,false,false,true,true))
        p.motionSignal(35_000)
        assertEquals(Request.PASSIVE,p.tick(59_000,false,false,true,true))
        assertEquals(Request.NETWORK,p.tick(60_000,false,false,true,true))
        assertEquals(Request.PASSIVE,p.tick(80_000,false,false,true,true))
        assertEquals(140_000L,p.nextProbeAt)
    }

    @Test fun chargingDoesNotIncreaseStationaryProbeRateInV2() {
        val p=SamplingPolicy(0,ExperimentConfig.v2())
        p.setMotion(Motion.STATIONARY)
        p.supportedFix(0,false,true,true)
        assertEquals(Request.PASSIVE,p.tick(150_000,true,false,true,true))
        assertEquals(Request.NETWORK,p.tick(181_000,true,false,true,true))
    }

    @Test fun disabledProvidersAreExcluded() {
        val p=SamplingPolicy(0,ExperimentConfig(useGps=false,useNetwork=false,preferFused=false))
        assertEquals(Request.PASSIVE,p.tick(0,false,false,true,true,true))
    }
}
