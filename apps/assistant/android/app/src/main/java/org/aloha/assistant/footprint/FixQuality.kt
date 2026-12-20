package org.aloha.assistant.footprint

/** Reject invalid/stale fixes, not merely low-accuracy observations. */
internal object FixQuality {
    fun validCoordinate(lat:Double,lon:Double)=lat.isFinite() && lat in -90.0..90.0 &&
        lon.isFinite() && lon in -180.0..180.0
    fun v5SchedulingReason(p:Observation, age:Long):String?=when {
        p.epochMs<=0 || p.elapsedNanos<=0 -> "invalid_time"
        !p.accuracyM.isFinite() || p.accuracyM<=0 -> "missing_or_invalid_accuracy"
        !accepts(p.latitude,p.longitude,p.accuracyM,age) -> "invalid_or_stale"
        else -> null
    }
    fun accepts(lat: Double, lon: Double, accuracy: Float, ageNanos: Long): Boolean =
        lat.isFinite() && lat in -90.0..90.0 &&
            lon.isFinite() && lon in -180.0..180.0 &&
            accuracy.isFinite() && accuracy >= 0f &&
            ageNanos in -5_000_000_000L..120_000_000_000L
}
