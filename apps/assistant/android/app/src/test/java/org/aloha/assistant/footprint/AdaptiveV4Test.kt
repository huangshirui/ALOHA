package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test
import org.aloha.assistant.footprint.SamplingPolicy.Motion
import org.aloha.assistant.footprint.SamplingPolicy.Request
import org.aloha.assistant.footprint.TraceAnalysis.Quality

class AdaptiveV4Test {
    private fun SamplingPolicy.at(t:Long,charging:Boolean=false,low:Boolean=false,gps:Boolean=true,
        network:Boolean=true,fused:Boolean=true)=tick(t,charging,low,gps,network,fused)
    private fun fix(t:Long, meters:Double=0.0, source:String="gps", accuracy:Float=10f,
        speed:Double?=1.0, independent:Boolean=true):TraceCandidate =
        TraceCandidate("synthetic-$source-$t",Observation("synthetic",source,"WGS84",
        0.0,meters/111195.0,accuracy,t,t*1_000_000,false,null,speed,null),
        t,0,independent,null)

    @Test fun chargingBoostRequiresSpatialMovementAndNoPowerSave() {
        val c=ExperimentConfig.v4().copy(chargingStationarySeconds=30)
        val bounded=SamplingPolicy(0,c)
        bounded.setMotion(Motion.STATIONARY)
        bounded.supportedFixV3(0,true,false)
        assertFalse(bounded.chargingBoost(0,true,false))
        assertEquals(Request.PASSIVE,bounded.at(31_000,charging=true))
        assertEquals(Request.FUSED,bounded.at(181_000,charging=true))
        val unknown=SamplingPolicy(0,c)
        unknown.supportedFixV3(0,true,false)
        assertFalse(unknown.chargingBoost(0,true,false))
        assertEquals(Request.PASSIVE,unknown.at(9_000,charging=true))
        val moving=SamplingPolicy(0,c)
        moving.setMotion(Motion.MOVING)
        moving.supportedFixV3(0,true,false)
        moving.qualityEvidence(0,10f,true)
        assertTrue(moving.chargingBoost(0,true,false))
        assertFalse(moving.chargingBoost(0,true,true))
        assertEquals(Request.PASSIVE,moving.at(6_000,charging=true))
        assertEquals(Request.GPS,moving.at(9_000,charging=true))
    }

    @Test fun independentPassiveGpsUnlocksCooldownButPreservesFailuresAndSkipsImmediateProbe() {
        val p=SamplingPolicy(0,ExperimentConfig.v4())
        p.setMotion(Motion.MOVING)
        assertEquals(Request.GPS,p.at(0))
        assertEquals(Request.PASSIVE,p.at(30_000))
        assertEquals(60_000L,p.history().getValue(Request.GPS).retryAt)
        assertFalse(p.observeGps(fix(35_000,source="network")))
        assertFalse(p.observeGps(fix(36_000,accuracy=40f)))
        assertFalse(p.observeGps(fix(37_000,independent=false)))
        assertFalse(p.observeGps(fix(38_000)))
        assertTrue(p.observeGps(fix(40_000,2.0)))
        val h=p.history().getValue(Request.GPS)
        assertEquals(1,h.failures)
        assertEquals(0,h.backoffStreak)
        assertEquals(1,h.passiveRecoveries)
        assertEquals(40_000L,h.retryAt)
        assertEquals(Request.PASSIVE,p.at(41_000))
        assertEquals(Request.GPS,p.at(71_000))
        assertEquals(Request.PASSIVE,p.at(101_000))
        assertEquals(131_000L,p.history().getValue(Request.GPS).retryAt)
        assertEquals(2,p.history().getValue(Request.GPS).failures)
    }

    @Test fun repeatedHintsCannotExtendEpisodeAndProbeBudget() {
        val p=SamplingPolicy(0,ExperimentConfig.v4())
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(0,true,false)
        p.motionSignal(10_000)
        assertEquals(130_000L,p.recheckDeadline())
        assertEquals(Request.FUSED,p.at(10_000,gps=false))
        p.directFix(11_000,11_000,"fused",30f)
        assertEquals(Request.PASSIVE,p.at(15_000,gps=false))
        p.motionSignal(25_000)
        assertEquals(130_000L,p.recheckDeadline())
        assertEquals(Request.FUSED,p.at(25_000,gps=false))
        p.directFix(26_000,26_000,"fused",30f)
        assertEquals(Request.PASSIVE,p.at(30_000,gps=false))
        p.motionSignal(40_000)
        assertEquals(Request.FUSED,p.at(40_000,gps=false))
        p.directFix(41_000,41_000,"fused",30f)
        assertEquals(Request.PASSIVE,p.at(45_000,gps=false))
        assertEquals(45_000L,p.recheckDeadline())
        assertTrue(p.nextRecheckAt()>=225_000L)
        for(t in 50_000L..180_000L step 10_000L) {
            p.motionSignal(t)
            assertEquals(Request.PASSIVE,p.at(t,gps=false))
        }
        assertEquals("bounded_location",p.spatialEvidence())
        assertEquals("recent_motion_hint",p.activityEvidence(180_000))
    }

    @Test fun boundedVerificationCooldownSurvivesRepeatedMotionCues() {
        val p=SamplingPolicy(0,ExperimentConfig.v4())
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(0,true,false)
        p.motionSignal(10_000)
        assertEquals(Request.FUSED,p.at(10_000))
        p.directFix(11_000,11_000,"fused",30f)
        assertEquals(Request.PASSIVE,p.at(15_000))
        p.motionSignal(25_000)
        assertEquals(Request.GPS,p.at(25_000))
        assertEquals("repeated_motion_hint_verification",p.selectionReason)
        assertEquals(Request.PASSIVE,p.at(55_000))
        p.supportedFixV3(300_000,true,false)
        p.motionSignal(320_000)
        assertEquals(Request.FUSED,p.at(320_000))
        p.directFix(321_000,321_000,"fused",30f)
        assertEquals(Request.PASSIVE,p.at(325_000))
        p.motionSignal(340_000)
        assertEquals(Request.FUSED,p.at(340_000))
        assertEquals(1,p.history().getValue(Request.GPS).attempts)
    }

    @Test fun crossSourceSlowGpsSequenceRejectsSyntheticReturnJumpButKeepsRawCandidateAssessment() {
        val a=TraceAnalysis(ExperimentConfig.v4())
        val pts=listOf(fix(0,0.0),fix(10_000,7.0),fix(15_000,-200.0,"network",30f,null),
            fix(20_000,15.0),fix(30_000,20.0))
        pts.forEach { a.offer(it) }
        val ds=a.evaluate(60_000)
        assertEquals(pts.size,ds.size)
        val conflict=ds.single { it.candidate.point.provider=="network" }
        assertEquals(Quality.CONFLICT,conflict.quality)
        assertEquals("cross_source_slow_gps_conflict",conflict.reason)
        assertTrue(ds.filter { it.candidate.point.provider=="gps" }.all { it.precise })
    }

    @Test fun oneGpsPointOrVehicleMotionDoesNotApplySlowCrossSourceGate() {
        val a=TraceAnalysis(ExperimentConfig.v4())
        listOf(fix(0,0.0,speed=15.0),fix(10_000,100.0,"network",30f,null),fix(20_000,300.0,speed=15.0))
            .forEach { a.offer(it) }
        assertTrue(a.evaluate(60_000).all { it.precise })
    }

    @Test fun corroboratedFastGpsEvidenceEscalatesBeforeDelayedStateAndExpires() {
        val p=SamplingPolicy(0,ExperimentConfig.v4())
        p.observeGps(fix(0,0.0,speed=12.0))
        assertEquals(Motion.UNKNOWN,p.effectiveMotion(1_000))
        p.observeGps(fix(5_000,60.0,speed=12.0))
        assertEquals(Motion.FAST,p.effectiveMotion(5_000))
        // Existing independent passive pair covers current fast target.
        assertEquals(Request.PASSIVE,p.at(5_000))
        assertEquals(Request.GPS,p.at(14_000))
        assertEquals(45_000L,p.durationMs(Request.GPS))
        p.directFix(15_000,15_000,"gps",10f)
        assertEquals(Request.GPS,p.at(19_000))
        assertEquals(Request.PASSIVE,p.at(29_000))
        assertEquals(Motion.UNKNOWN,p.effectiveMotion(65_001))
    }

    @Test fun gpsBelowHighTargetDoesNotCauseImmediateRepeat() {
        val p=SamplingPolicy(0,ExperimentConfig.v4())
        p.setMotion(Motion.FAST)
        assertEquals(Request.GPS,p.at(0))
        p.directFix(1_000,1_000,"gps",30f)
        assertEquals(Request.GPS,p.at(15_000))
        assertEquals(Request.PASSIVE,p.at(45_000))
        assertEquals("usable_below_high_target",p.lastResult?.outcome)
        assertEquals(75_000L,p.history().getValue(Request.GPS).retryAt)
        assertEquals(Request.FUSED,p.at(50_000))
    }

    @Test fun trueFastMovementCapsGpsFailureBackoffAndPowerSaveDoesNotUseFastLimit() {
        val p=SamplingPolicy(0,ExperimentConfig.v4())
        p.setMotion(Motion.FAST)
        assertEquals(Request.GPS,p.at(0,network=false,fused=false))
        assertEquals(Request.PASSIVE,p.at(45_000))
        assertEquals(Request.GPS,p.at(75_000,network=false,fused=false))
        assertEquals(Request.PASSIVE,p.at(120_000))
        assertEquals(Request.GPS,p.at(180_000,network=false,fused=false))
        assertEquals(Request.PASSIVE,p.at(225_000))
        assertEquals(285_000L,p.history().getValue(Request.GPS).retryAt)
        val low=SamplingPolicy(0,ExperimentConfig.v4())
        low.setMotion(Motion.FAST)
        assertEquals(Request.GPS,low.at(0,charging=true,low=true,network=false,fused=false))
        assertEquals(30_000L,low.durationMs(Request.GPS))
    }
}
