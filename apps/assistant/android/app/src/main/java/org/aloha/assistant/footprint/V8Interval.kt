package org.aloha.assistant.footprint
import kotlin.math.*
/** Distance/time error budget. Latency margin is applied in the policy. */
internal object V8Interval {
    fun routeDeadlineMs(speedMps:Double, spacingM:Int, maxSeconds:Int):Long =
        min(maxSeconds*1000L,(1000.0*spacingM/max(1.0,speedMps)).toLong()).coerceAtLeast(2_000L)
}
