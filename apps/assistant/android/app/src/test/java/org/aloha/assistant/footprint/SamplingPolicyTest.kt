package org.aloha.assistant.footprint

import org.junit.Assert.assertEquals
import org.junit.Test
import org.aloha.assistant.footprint.SamplingPolicy.Request

class SamplingPolicyTest {
    private fun SamplingPolicy.tickAt(t: Long, charging: Boolean = false, low: Boolean = false,
        gps: Boolean = true, network: Boolean = true) = tick(t, charging, low, gps, network)

    @Test fun activeProbeStopsAfterGoodFixAndIndependentPassiveKeepsItOff() {
        val p = SamplingPolicy(0, ExperimentConfig.v1())
        assertEquals(Request.GPS, p.tickAt(0))
        p.goodFix(5_000, null, null, false)
        assertEquals(Request.PASSIVE, p.tickAt(5_000))
        for (t in 15_000L..95_000L step 10_000L) {
            p.goodFix(t, 10.0, 2.0, true)
            assertEquals(Request.PASSIVE, p.tickAt(t))
        }
        assertEquals(Request.GPS, p.tickAt(120_000))
    }

    @Test fun noFixEndsGpsProbeAndTriesNetwork() {
        val p = SamplingPolicy(0, ExperimentConfig.v1())
        assertEquals(Request.GPS, p.tickAt(0))
        assertEquals(Request.PASSIVE, p.tickAt(30_000))
        assertEquals(Request.PASSIVE, p.tickAt(34_000))
        assertEquals(Request.NETWORK, p.tickAt(35_000))
        assertEquals(Request.PASSIVE, p.tickAt(55_000))
        assertEquals(Request.PASSIVE, p.tickAt(60_000))
        assertEquals(Request.GPS, p.tickAt(65_000))
    }

    @Test fun stationaryEvidenceRequiresTimeAndMotionOverridesFreshness() {
        val p = SamplingPolicy(0, ExperimentConfig.v1())
        p.goodFix(0, -5.0, 0.0, true)
        p.goodFix(60_000, -5.0, 0.0, true)
        p.goodFix(120_000, -5.0, 0.0, true)
        assertEquals(SamplingPolicy.Motion.STATIONARY, p.motion)
        assertEquals(Request.PASSIVE, p.tickAt(240_000))
        p.motionSignal(240_000)
        assertEquals(Request.GPS, p.tickAt(240_000))
    }

    @Test fun stationaryNetworkFailureFallsBackToGps() {
        val p = SamplingPolicy(0, ExperimentConfig.v1())
        p.goodFix(0, -5.0, 0.0, true)
        p.goodFix(60_000, -5.0, 0.0, true)
        p.goodFix(120_000, -5.0, 0.0, true)
        assertEquals(Request.NETWORK, p.tickAt(301_000))
        assertEquals(Request.PASSIVE, p.tickAt(321_000))
        assertEquals(Request.GPS, p.tickAt(326_000))
    }

    @Test fun chargingAndLowPowerUseDifferentFreshnessTargets() {
        val charged = SamplingPolicy(0, ExperimentConfig.v1())
        val low = SamplingPolicy(0, ExperimentConfig.v1())
        charged.goodFix(0, null, null, true)
        low.goodFix(0, null, null, true)
        assertEquals(Request.GPS, charged.tickAt(10_000, charging = true))
        assertEquals(Request.PASSIVE, low.tickAt(10_000, low = true))
        assertEquals(Request.GPS, low.tickAt(46_000, low = true))
    }

    @Test fun adaptiveFallsBackToNativeFusedBeforeNetworkAndSupportsDisablingIt() {
        val p = SamplingPolicy(0, ExperimentConfig.v1())
        assertEquals(Request.GPS, p.tick(0, false, false, true, true, true))
        assertEquals(Request.PASSIVE, p.tick(30_000, false, false, true, true, true))
        assertEquals(Request.FUSED, p.tick(35_000, false, false, true, true, true))
        assertEquals(Request.PASSIVE, p.tick(55_000, false, false, true, true, true))
        assertEquals(Request.NETWORK, p.tick(65_000, false, false, true, true, true))
        val legacy = SamplingPolicy(0, ExperimentConfig.legacy())
        assertEquals(Request.NETWORK, legacy.tick(0, false, false, false, true, true))
    }

    @Test fun controlsAndFastMovementHaveDifferentCadences() {
        val fast = SamplingPolicy(0, ExperimentConfig.v1())
        fast.goodFix(0, 10.0, 12.0, true)
        assertEquals(SamplingPolicy.Motion.FAST, fast.motion)
        assertEquals(Request.GPS, fast.tickAt(9_000))
        val passive = SamplingPolicy(0, ExperimentConfig.passive())
        passive.motionSignal(0)
        assertEquals(Request.PASSIVE, passive.tickAt(100_000))
        val continuous = SamplingPolicy(0, ExperimentConfig.continuous())
        assertEquals(Request.GPS, continuous.tickAt(0))
        assertEquals(null, continuous.durationMs(Request.GPS))
        assertEquals(Request.GPS, continuous.tickAt(500_000))
        assertEquals(Request.PASSIVE, continuous.tickAt(500_001, gps = false))
    }

    @Test fun softwareBoundaryRespectsUncertaintyAndCoordinateSystem() {
        val boundary = SpatialEvidence(35)
        val p = Observation("synthetic", "test", "WGS84", 0.0, 0.0, 15f,
            0, 0, false, null, null, null)
        assertEquals(null, boundary.displacementExcess(p))
        org.junit.Assert.assertTrue(boundary.displacementExcess(p.copy(latitude = 0.0001))!! < 0)
        org.junit.Assert.assertTrue(boundary.displacementExcess(p.copy(latitude = 0.001))!! > 0)
        assertEquals(null, boundary.displacementExcess(p.copy(coordinateSystem = "other")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidConfigIsRejected() { ExperimentConfig(intervalSeconds = 0) }

    @Test fun missingProvidersNeverStartUnavailableRequest() {
        val p = SamplingPolicy(0, ExperimentConfig.v1())
        assertEquals(Request.PASSIVE, p.tickAt(0, gps = false, network = false))
        assertEquals(Request.NETWORK, p.tickAt(5_000, gps = false))
        assertEquals(Request.PASSIVE, p.tickAt(10_000, gps = false, network = false))
    }
}
