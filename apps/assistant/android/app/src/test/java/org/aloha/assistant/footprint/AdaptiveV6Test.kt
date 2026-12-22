package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test
import org.aloha.assistant.footprint.SamplingPolicy.Motion
import org.aloha.assistant.footprint.SamplingPolicy.Request

class AdaptiveV6Test {
    private fun point(t:Long, provider:String="gps") =
        Observation("synthetic",provider,"WGS84",0.0,0.0,10f,t,t*1_000_000,false,null,null,null)
    private fun passive(t:Long)=TraceCandidate("test-$t",point(t),t,0,true,null)
    private fun SamplingPolicy.at(t:Long,low:Boolean=false)=tick(t,false,low,true,true,true)

    @Test fun independentPassiveClocksAndDirectReceipts() {
        val g=PassiveIntervalGate(ExperimentConfig.v6())
        assertTrue(g.allow(point(0),true,0,true))
        assertFalse(g.allow(point(1000),true,1000,true))
        assertTrue(g.allow(point(1000,"network"),true,1000,true))
        assertTrue(g.allow(point(2000),false,2000,true))
        assertTrue(g.allow(point(2000),true,2000,false))
        assertTrue(g.allow(point(3000).copy(source="alternate"),true,3000,true))
        assertFalse(g.allow(point(4999),true,4999,true))
        assertTrue(g.allow(point(5000),true,5000,true))
        assertFalse(g.allow(point(5000,"network"),true,5000,true))
        assertTrue(g.allow(point(6000,"network"),true,6000,true))
    }

    @Test fun intervalCanBeDisabledAndV5IsUnchanged() {
        for(c in listOf(ExperimentConfig.v6().copy(enforcePassiveInterval=false),
            ExperimentConfig.v6().copy(passiveIntervalSeconds=0),ExperimentConfig.v5())) {
            val g=PassiveIntervalGate(c)
            assertTrue(g.allow(point(0),true,0,true))
            assertTrue(g.allow(point(1),true,1,true))
        }
    }

    private fun failedTwice(c:ExperimentConfig=ExperimentConfig.v6()):SamplingPolicy {
        val p=SamplingPolicy(0,c)
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(0,true,false)
        assertTrue(p.discoveryHint(10_000,"step_episode"))
        assertEquals(Request.GPS,p.at(10_000))
        assertEquals(Request.PASSIVE,p.at(40_000))
        p.supportedFixV3(190_000,true,false)
        assertTrue(p.discoveryHint(190_000,"step_episode"))
        assertEquals(Request.GPS,p.at(190_000))
        assertEquals(Request.PASSIVE,p.at(220_000))
        return p
    }

    @Test fun repeatedFailuresLimitOnlyStepDiscovery() {
        val p=failedTwice()
        assertEquals(580_000L,p.nextStepDiscoveryAt())
        p.supportedFixV3(370_000,true,false)
        assertFalse(p.discoveryHint(370_000,"step_episode"))
        assertEquals(Request.PASSIVE,p.at(375_000))
        assertTrue(p.discoveryHint(380_000,"motion_and_position_shift"))
        assertEquals(Request.GPS,p.at(380_000))
        assertEquals("suspected_motion_motion_and_position_shift",p.selectionReason)
        assertEquals(Request.PASSIVE,p.at(410_000))
        assertEquals(1_130_000L,p.nextStepDiscoveryAt())
        val old=failedTwice(ExperimentConfig.v5())
        assertTrue(old.discoveryHint(380_000,"step_episode"))
    }

    @Test fun independentHighQualityGpsRecoversButDoesNotRewriteHistory() {
        val p=failedTwice()
        assertFalse(p.observeGps(passive(300_000)))
        assertTrue(p.observeGps(passive(305_000)))
        assertEquals(305_000L,p.nextStepDiscoveryAt())
        val h=p.history().getValue(Request.GPS)
        assertEquals(2,h.failures)
        assertEquals(0,h.backoffStreak)
        assertEquals(0,h.successes)
        assertEquals(1,h.passiveRecoveries)
        assertFalse(p.discoveryHint(310_000,"step_episode")) // shared cooldown still applies
        assertTrue(p.discoveryHint(370_000,"step_episode"))
    }

    @Test fun movingBypassesOnlyStepPenaltyAndSuccessClearsIt() {
        val p=failedTwice()
        p.setMotion(Motion.MOVING)
        assertNotEquals(Request.GPS,p.at(230_000)) // independent source cooldown
        // Finish possible low-power provider request before checking moving GPS.
        p.at(260_000)
        p.at(270_000)
        p.at(300_000)
        val q=failedTwice()
        q.setMotion(Motion.MOVING)
        assertEquals(Request.GPS,q.at(380_000))
        assertTrue(q.directFix(381_000,381_000,"gps",10f))
        assertEquals(Request.PASSIVE,q.at(395_000))
        assertEquals(395_000L,q.nextStepDiscoveryAt())
    }

    @Test fun powerPolicyAndStrongerEvidencePreserveBounds() {
        val p=failedTwice()
        assertFalse(p.discoveryHint(230_000,"motion_and_position_shift"))
        p.supportedFixV3(380_000,true,false)
        assertTrue(p.discoveryHint(380_000,"motion_and_position_shift"))
        assertEquals(Request.PASSIVE,p.at(380_000,low=true))
        assertEquals(Request.GPS,p.at(385_000))
    }
}
