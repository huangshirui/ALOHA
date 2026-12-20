package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test
import org.aloha.assistant.footprint.SamplingPolicy.Motion
import org.aloha.assistant.footprint.SamplingPolicy.Request
import org.aloha.assistant.footprint.TraceAnalysis.Quality

class AdaptiveV3Test {
    private fun SamplingPolicy.at(t:Long,gps:Boolean=true,network:Boolean=true,fused:Boolean=true,low:Boolean=false) =
        tick(t,false,low,gps,network,fused)
    private fun fix(t:Long, meters:Double=0.0, accuracy:Float=30f, segment:Boolean=false):TraceAnalysis.Decision {
        val p=TraceCandidate("synthetic-$t",Observation("synthetic","network","WGS84",
            0.0,meters/111195.0,accuracy,t,t*1_000_000,false,null,null,null),
            t,0,true,null)
        return TraceAnalysis.Decision(p,Quality.PRECISE,segment,true,"test")
    }
    private fun stationary():TraceMotion = TraceMotion(ExperimentConfig.v3()).apply {
        accept(fix(0,segment=true));accept(fix(60_000));accept(fix(120_000))
        assertEquals(Motion.STATIONARY,state)
    }

    @Test fun trajectoryGapDoesNotExpireStationaryAnchor() {
        val m=stationary()
        m.expire(301_000)
        assertEquals(Motion.STATIONARY,m.state)
        assertEquals(Motion.STATIONARY,m.accept(fix(305_000,3.0,segment=true)))
        m.expire(635_000)
        assertEquals(Motion.STATIONARY,m.state)
        assertEquals(Motion.STATIONARY,m.accept(fix(635_000,2.0,segment=true)))
        m.expire(1_235_001)
        assertEquals(Motion.UNKNOWN,m.state)
    }

    @Test fun walkingDisplacementAcrossGeometryGapStillConfirmsMoving() {
        val m=stationary()
        m.hint()
        assertEquals(Motion.STATIONARY,m.state)
        assertEquals(Motion.STATIONARY,m.accept(fix(305_000,80.0,segment=true)))
        assertEquals(Motion.MOVING,m.accept(fix(315_000,95.0)))
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(315_000,true,false)
        p.setMotion(m.state)
        assertEquals(Request.GPS,p.at(345_000))
    }

    @Test fun startupAndStationaryRefreshPreferLowPowerAndLearnSuccessfulSource() {
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        assertEquals(Request.FUSED,p.at(0))
        assertEquals(Request.PASSIVE,p.at(20_000))
        assertEquals(Request.NETWORK,p.at(25_000))
        assertTrue(p.directFix(26_000,26_100,"network",30f))
        assertEquals(Request.PASSIVE,p.at(30_000))
        assertEquals("usable_direct",p.lastResult?.outcome)
        p.setMotion(Motion.STATIONARY)
        assertEquals(Request.PASSIVE,p.at(206_000))
        assertEquals(Request.NETWORK,p.at(207_000))
        assertEquals(1,p.history().getValue(Request.FUSED).failures)
    }

    @Test fun gpsBackoffSurvivesOtherSourceSuccessAndDelaysGrowIndependently() {
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        p.setMotion(Motion.MOVING)
        assertEquals(Request.GPS,p.at(0))
        assertEquals(Request.PASSIVE,p.at(30_000))
        assertEquals(60_000L,p.history().getValue(Request.GPS).retryAt)
        assertEquals(Request.FUSED,p.at(35_000))
        assertTrue(p.directFix(36_000,36_000,"network",30f))
        assertEquals(Request.PASSIVE,p.at(40_000))
        p.supportedFixV3(41_000,true,false)
        assertEquals(1,p.history().getValue(Request.GPS).failures)
        assertEquals(60_000L,p.history().getValue(Request.GPS).retryAt)
        assertEquals(Request.GPS,p.at(72_000))
        assertEquals(Request.PASSIVE,p.at(102_000))
        assertEquals(162_000L,p.history().getValue(Request.GPS).retryAt)
        assertEquals(Request.FUSED,p.at(107_000))
        p.directFix(108_000,108_000,"network",30f)
        assertEquals(Request.PASSIVE,p.at(112_000))
        assertEquals(Request.FUSED,p.at(139_000))
        assertEquals(2,p.history().getValue(Request.GPS).failures)
    }

    @Test fun otherCallbackDoesNotCreditGpsOrClearPreviousFailure() {
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        p.setMotion(Motion.MOVING)
        assertEquals(Request.GPS,p.at(0))
        assertEquals(Request.PASSIVE,p.at(30_000))
        assertEquals(Request.PASSIVE,p.at(59_000,network=false,fused=false))
        assertEquals(Request.GPS,p.at(60_000,network=false,fused=false))
        assertFalse(p.directFix(59_000,61_000,"gps",10f)) // cached pre-request
        assertFalse(p.directFix(61_000,61_000,"network",10f))
        p.supportedFixV3(62_000,false,false)
        assertEquals(Request.PASSIVE,p.at(65_000))
        assertEquals("satisfied_by_other_callback",p.lastResult?.outcome)
        assertEquals(0,p.history().getValue(Request.GPS).successes)
        assertEquals(1,p.history().getValue(Request.GPS).failures)
        assertEquals(Request.GPS,p.at(93_000))
        assertTrue(p.directFix(94_000,95_000,"gps",12f))
        assertEquals(Request.PASSIVE,p.at(98_000))
        assertEquals(0,p.history().getValue(Request.GPS).failures)
        assertEquals(1,p.history().getValue(Request.GPS).successes)
        assertEquals(2_000L,p.lastResult?.latencyMs)
    }

    @Test fun stationaryFallbackDoesNotStarveGpsWhenBothLowPowerSourcesFail() {
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        p.setMotion(Motion.STATIONARY)
        assertEquals(Request.FUSED,p.at(0))
        assertEquals(Request.PASSIVE,p.at(20_000))
        assertEquals(Request.NETWORK,p.at(25_000))
        assertEquals(Request.PASSIVE,p.at(45_000))
        assertEquals(Request.GPS,p.at(50_000)) // fused cooldown just elapsed, but GPS not tried yet
        assertEquals(Request.PASSIVE,p.at(80_000))
        assertEquals(110_000L,p.history().getValue(Request.GPS).retryAt)
    }

    @Test fun motionHintRechecksLowPowerFirstAndRepeatedSpacedHintsAllowBoundedGpsVerification() {
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        p.setMotion(Motion.STATIONARY);p.supportedFixV3(0,true,false)
        assertEquals(Request.PASSIVE,p.at(20_000))
        p.motionSignal(20_000)
        assertEquals(Motion.STATIONARY,p.motion)
        assertEquals(Request.FUSED,p.at(20_000))
        p.directFix(21_000,21_000,"fused",30f)
        assertEquals(Request.PASSIVE,p.at(25_000))
        p.motionSignal(26_000) // repeated rapidly; not a distinct cue
        assertEquals(Request.PASSIVE,p.at(30_000))
        p.motionSignal(36_000)
        assertEquals(Request.GPS,p.at(36_000))
        assertEquals("repeated_motion_hint_verification",p.selectionReason)
        p.directFix(37_000,37_000,"gps",10f)
        assertEquals(Request.PASSIVE,p.at(41_000))
        p.motionSignal(54_000);p.motionSignal(70_000)
        assertEquals(Request.FUSED,p.at(70_000)) // bound on verification
    }

    @Test fun providerRemovalIsNotFailureAndUnavailableProvidersStayOff() {
        val p=SamplingPolicy(0,ExperimentConfig.v3())
        assertEquals(Request.PASSIVE,p.at(0,false,false,false))
        assertEquals(Request.NETWORK,p.at(5_000,false,true,false))
        assertEquals(Request.PASSIVE,p.at(10_000,false,false,false))
        assertEquals("unavailable",p.lastResult?.outcome)
        assertEquals(0,p.history().getValue(Request.NETWORK).failures)
    }

    @Test(expected=IllegalArgumentException::class)
    fun stationaryEvidenceBudgetMustCoverRefreshAndConfirmation() {
        ExperimentConfig(algorithmVersion=3,motionEvidenceSeconds=180)
    }
}
