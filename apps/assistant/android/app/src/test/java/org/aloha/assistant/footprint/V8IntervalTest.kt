package org.aloha.assistant.footprint
import org.junit.Test
import org.junit.Assert.*
class V8IntervalTest {
    @Test fun fasterRequiresShorterInterval() {
        assertEquals(30_000L,V8Interval.routeDeadlineMs(1.0,50,30))
        assertEquals(5_000L,V8Interval.routeDeadlineMs(10.0,50,30))
        assertEquals(2_000L,V8Interval.routeDeadlineMs(100.0,50,30))
    }
    @Test fun retainsV7Preset() {
        assertEquals(7,ExperimentConfig().algorithmVersion)
        assertEquals(8,ExperimentConfig.v8().algorithmVersion)
    }
}
