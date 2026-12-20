package org.aloha.assistant.footprint

/** Provider-neutral inputs. The source owns coordinate system and timestamp semantics.
 * An SDK without monotonic observation time must explicitly derive/validate one.
 */
internal data class Observation(
    val source: String, val provider: String, val coordinateSystem: String,
    val latitude: Double, val longitude: Double, val accuracyM: Float,
    val epochMs: Long, val elapsedNanos: Long, val mock: Boolean,
    val altitudeM: Double?, val speedMps: Double?, val bearingDeg: Double?,
    val speedAccuracyMps: Double? = null, val bearingAccuracyDeg: Double? = null,
    val verticalAccuracyM: Double? = null, val elapsedTimeUncertaintyNanos: Double? = null
)
internal data class StepObservation(val observedNanos:Long, val count:Long, val sensorName:String)
internal data class GnssObservation(val kind:String, val observedNanos:Long,
    val visible:Int?=null, val used:Int?=null, val meanCn0DbHz:Double?=null, val firstFixMs:Int?=null)
internal interface PositionSource : AutoCloseable {
    val id: String
    fun available(): Set<SamplingPolicy.Request>
    fun startPassive()
    fun startActive(request: SamplingPolicy.Request, intervalMs: Long, durationMs: Long?)
    fun stopActive()
}
internal interface MotionSource : AutoCloseable {
    val armed: Boolean
    fun arm()
}
/** Local software geofence/anchor: uncertainty-aware movement evidence.
 * An optional future OS/SDK geofence or activity recognizer can also emit motion
 * signals, without controlling requests or modifying L0.
 */
internal interface BoundaryEvidence {
    fun displacementExcess(point: Observation): Double?
}
internal class SpatialEvidence(private val radiusM: Int) : BoundaryEvidence {
    private var anchor: Observation? = null
    override fun displacementExcess(point: Observation): Double? {
        val old = anchor
        if (old == null || old.coordinateSystem != point.coordinateSystem) {
            anchor = point
            return null
        }
        val lat1 = Math.toRadians(old.latitude)
        val lat2 = Math.toRadians(point.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(point.longitude - old.longitude)
        val a = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(lat1) * kotlin.math.cos(lat2) *
            kotlin.math.sin(dLon / 2).let { it * it }
        val distance = 12_742_000 * kotlin.math.asin(kotlin.math.sqrt(a.coerceIn(0.0, 1.0)))
        val excess = distance - maxOf(radiusM.toDouble(), old.accuracyM + point.accuracyM.toDouble())
        if (excess > 0) anchor = point
        return excess
    }
}
