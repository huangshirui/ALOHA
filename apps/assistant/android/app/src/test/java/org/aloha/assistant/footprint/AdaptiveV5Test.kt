package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test
import org.aloha.assistant.footprint.SamplingPolicy.Motion
import org.aloha.assistant.footprint.SamplingPolicy.Request

class AdaptiveV5Test {
    private fun SamplingPolicy.at(t:Long,low:Boolean=false,gps:Boolean=true)=tick(t,false,low,gps,true,true)
    @Test fun defaultsAndLegacyControl() {
        assertEquals(15,ExperimentConfig.v5().movingSeconds)
        assertEquals(5,ExperimentConfig.v5().algorithmVersion)
        assertEquals(30,ExperimentConfig.v4().movingSeconds)
        assertEquals(4,ExperimentConfig.v4().algorithmVersion)
    }
    @Test fun suspectedMovementGetsOneBoundedGpsOpportunity() {
        val p=SamplingPolicy(0,ExperimentConfig.v5())
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(0,true,false)
        assertTrue(p.discoveryHint(10_000,"step_episode"))
        assertFalse(p.discoveryHint(11_000,"step_episode"))
        assertEquals(Request.GPS,p.at(10_000))
        assertEquals("suspected_motion_step_episode",p.selectionReason)
        assertTrue(p.directFix(11_000,11_000,"gps",10f))
        assertEquals(Request.GPS,p.at(15_000))
        assertEquals(Request.PASSIVE,p.at(25_000))
        assertFalse(p.discoveryHint(60_000,"step_episode"))
        assertEquals(Motion.STATIONARY,p.motion)
    }
    @Test fun lowPowerAndProviderBackoffAreNotBypassed() {
        val low=SamplingPolicy(0,ExperimentConfig.v5())
        low.setMotion(Motion.STATIONARY);low.supportedFixV3(0,true,false)
        assertTrue(low.discoveryHint(10_000,"step_episode"))
        assertEquals(Request.PASSIVE,low.at(10_000,low=true))
        val p=SamplingPolicy(0,ExperimentConfig.v5())
        p.setMotion(Motion.MOVING)
        assertEquals(Request.GPS,p.at(0));assertEquals(Request.PASSIVE,p.at(30_000))
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(30_000,true,false)
        assertTrue(p.discoveryHint(35_000,"step_episode"))
        assertNotEquals(Request.GPS,p.at(35_000))
    }
    @Test fun ordinaryMovementMaintainsUsefulGpsWindow() {
        val p=SamplingPolicy(0,ExperimentConfig.v5())
        p.setMotion(Motion.MOVING)
        assertEquals(Request.GPS,p.at(0))
        assertTrue(p.directFix(1_000,1_000,"gps",10f))
        assertEquals(Request.GPS,p.at(5_000))
        assertEquals(Request.PASSIVE,p.at(15_000))
    }
    @Test fun stepCountBaselineBatchAndResetDoNotInventMovement() {
        val e=StepEpisodeEvidence(ExperimentConfig.v5())
        assertFalse(e.accept(100,1000,1000))
        assertFalse(e.accept(102,2000,3000))
        assertTrue(e.accept(105,4000,5000))
        assertFalse(e.accept(110,5000,6000))
        assertFalse(e.accept(1,6000,6000))
        assertFalse(e.accept(7,7000,100_000))
        assertTrue(e.accept(12,101_000,101_000))
    }
    @Test fun structurallyValidStaleAndMissingAccuracyAreUnschedulable() {
        val p=Observation("synthetic","gps","WGS84",0.0,0.0,10f,100,100,false,null,null,null)
        assertTrue(FixQuality.validCoordinate(p.latitude,p.longitude))
        assertEquals("invalid_or_stale",FixQuality.v5SchedulingReason(p,121_000_000_000))
        assertEquals("missing_or_invalid_accuracy",FixQuality.v5SchedulingReason(p.copy(accuracyM=Float.NaN),0))
        assertNull(FixQuality.v5SchedulingReason(p,0))
        assertFalse(FixQuality.validCoordinate(91.0,0.0))
    }
}
