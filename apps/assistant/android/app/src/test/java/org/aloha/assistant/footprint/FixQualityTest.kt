package org.aloha.assistant.footprint

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixQualityTest {
    @Test fun acceptsValidAndLowAccuracyFixes() {
        assertTrue(FixQuality.accepts(0.0, 0.0, 10f, 0L))
        assertTrue(FixQuality.accepts(90.0, -180.0, 5000f, 1L))
    }
    @Test fun rejectsInvalidCoordinatesAndAccuracy() {
        assertFalse(FixQuality.accepts(Double.NaN, 0.0, 1f, 0L))
        assertFalse(FixQuality.accepts(91.0, 0.0, 1f, 0L))
        assertFalse(FixQuality.accepts(0.0, 181.0, 1f, 0L))
        assertFalse(FixQuality.accepts(0.0, 0.0, Float.NaN, 0L))
        assertFalse(FixQuality.accepts(0.0, 0.0, -1f, 0L))
    }
    @Test fun rejectsStaleOrFutureFixes() {
        assertFalse(FixQuality.accepts(0.0, 0.0, 1f, 120_000_000_001L))
        assertFalse(FixQuality.accepts(0.0, 0.0, 1f, -5_000_000_001L))
    }
}
